package top.maimaioo.cnbapp.android.diagnostics

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.OutputStream
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import top.maimaioo.cnbapp.android.BuildConfig

@Serializable
enum class DiagnosticLevel { INFO, WARN, ERROR }

@Serializable
enum class DiagnosticResult { EVENT, START, SUCCESS, FAILURE, CANCELLED }

internal fun String?.toSafeDiagnosticIdentifier(): String? =
    this?.takeIf { value ->
        value.length in 1..128 && value.all { char -> char.isLetterOrDigit() || char in "-_.:" }
    }

@Serializable
data class DiagnosticEntry(
    val timestampMillis: Long,
    val level: DiagnosticLevel,
    val category: String,
    val message: String,
    val result: DiagnosticResult = DiagnosticResult.EVENT,
    val session: String = "",
    val sequence: Long = 0,
    val thread: Long = 0,
) {
    /** 稳定字段供控制台、文件和 logcat 共用；进程会话与序号便于关联前后事件。 */
    fun asLogMessage(): String =
        metadata() + message

    internal fun metadata(): String =
        "category=$category level=${level.name} result=${result.name.lowercase(Locale.ROOT)} " +
            "session=$session seq=$sequence thread=$thread "

    fun asLine(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.ROOT).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(Date(timestampMillis)) + " " + asLogMessage()
}

/** Debug/Alpha 的本地脱敏诊断；Release 关闭。禁止传入请求正文、凭据或业务文本。 */
object AppDiagnostics {
    private const val TAG = "CNBDebug"
    private const val MAX_ENTRIES = 1000
    private const val MAX_MESSAGE_CHARS = 16_000
    val enabled: Boolean get() = BuildConfig.DEBUG || BuildConfig.CNB_ALPHA_API_DIAGNOSTICS
    private val session = UUID.randomUUID().toString().take(12)
    private val sequence = AtomicLong()
    private val dropped = AtomicLong()
    private val writeFailures = AtomicLong()
    private val lock = Any()
    private var memoryGeneration = 0L
    private val executor = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(1024)) {
        runnable -> Thread(runnable, "cnb-diagnostic-writer").apply { isDaemon = true }
    }
    @Volatile private var store: DiagnosticLogStore? = null
    private var reportDirectory: File? = null
    private val _entries = MutableStateFlow<List<DiagnosticEntry>>(emptyList())
    val entries: StateFlow<List<DiagnosticEntry>> = _entries.asStateFlow()

    /** 在初始化认证和网络前安装；私有 noBackup 目录覆盖更新保留，卸载或清数据删除。 */
    fun initialize(context: Context) {
        if (!enabled || store != null) return
        synchronized(lock) {
            if (store != null) return
            val storage = DiagnosticLogStore(context.noBackupFilesDir.resolve("diagnostics"))
            reportDirectory = context.cacheDir.resolve("diagnostic-reports")
            store = storage
            val generation = memoryGeneration
            enqueue {
                val previous = storage.recent(MAX_ENTRIES)
                synchronized(lock) {
                    if (generation == memoryGeneration) {
                        _entries.value = (previous + _entries.value).distinctBy { it.session to it.sequence }.takeLast(MAX_ENTRIES)
                    }
                }
            }
        }
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, failure ->
            runCatching {
                val entry = createEntry("crash", "uncaught=true", DiagnosticLevel.ERROR, DiagnosticResult.FAILURE, failure)
                publish(entry)
                // 尽力等待已排队的前文，再同步保存崩溃；不能因日志故障拦截系统崩溃处理。
                runCatching { executor.submit {}.get(2, TimeUnit.SECONDS) }
                store?.append(entry, durable = true)
            }
            if (previousHandler != null) previousHandler.uncaughtException(thread, failure) else {
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
    }

    fun record(
        category: String,
        message: String,
        level: DiagnosticLevel = DiagnosticLevel.INFO,
        result: DiagnosticResult = if (level == DiagnosticLevel.INFO) DiagnosticResult.EVENT else DiagnosticResult.FAILURE,
        error: Throwable? = null,
    ) {
        if (!enabled) return
        // 新增诊断不能改变正常业务的返回值或异常分类。
        runCatching {
            synchronized(lock) {
                val entry = createEntry(category, message, level, result, error)
                publish(entry)
                store?.let { storage -> enqueue { storage.append(entry) } }
            }
        }
    }

    /** 清空文件和内存按同一队列排序，清除后的新事件不会被旧任务删除。 */
    fun clear() {
        synchronized(lock) {
            memoryGeneration++
            _entries.value = emptyList()
            store?.let { storage -> enqueue { storage.clear() } }
        }
    }

    /** 用户清空操作需确认磁盘删除完成，不能只清空控制台显示。 */
    suspend fun clearStoredLogs() = withContext(Dispatchers.IO) {
        val pending = synchronized(lock) {
            executor.submit {
                store?.clear()
            }.also {
                memoryGeneration++
                _entries.value = emptyList()
            }
        }
        pending.get()
    }

    /** 完整导出读取全部轮转文件，筛选不受内存最近 1000 条的限制。调用方在返回后关闭流。 */
    suspend fun writeReport(output: OutputStream, filter: DiagnosticFilter? = null) = withContext(Dispatchers.IO) {
        check(enabled) { "Diagnostics disabled" }
        val storage = checkNotNull(store) { "Diagnostics not initialized" }
        val directory = checkNotNull(reportDirectory)
        val report = executor.submit<File> {
            check(directory.isDirectory || directory.mkdirs())
            directory.listFiles()?.filter { it.name.startsWith("report-") && it.lastModified() < System.currentTimeMillis() - 86_400_000L }
                ?.forEach { it.delete() }
            val snapshot = File.createTempFile("report-", ".log", directory)
            try {
                snapshot.outputStream().use { storage.export(it, filter, reportHeader(filter != null)) }
                snapshot
            } catch (failure: Exception) {
                snapshot.delete()
                throw failure
            }
        }.get()
        // SAF 可能写入慢速云盘；在日志写入队列之外复制，继续正常收集后续事件。
        try { report.inputStream().use { it.copyTo(output) } } finally { report.delete() }
    }

    private fun reportHeader(filtered: Boolean): String = buildString {
        appendLine("CNB Android 脱敏诊断日志 schema=1")
        appendLine("app=${BuildConfig.APPLICATION_ID} version=${BuildConfig.VERSION_NAME} version_code=${BuildConfig.VERSION_CODE}")
        appendLine("channel=${BuildConfig.CNB_UPDATE_CHANNEL} oauth=${BuildConfig.CNB_OAUTH_MODE} android_api=${Build.VERSION.SDK_INT}")
        appendLine("commit=${BuildConfig.CNB_BUILD_COMMIT}")
        appendLine("exported_at=${Date()} timezone=${TimeZone.getDefault().id} filtered=$filtered")
        appendLine("retention_days=7 max_storage_bytes=${DiagnosticLogStore.FILE_COUNT * DiagnosticLogStore.FILE_BYTES}")
        appendLine("dropped_this_process=${dropped.get()} storage_failures_this_process=${writeFailures.get()}")
        appendLine("时间为 UTC；异常保留类型、调用栈、原因链，不包含原始异常消息。")
        appendLine()
    }

    private fun createEntry(category: String, message: String, level: DiagnosticLevel, result: DiagnosticResult, error: Throwable?) =
        DiagnosticEntry(
            System.currentTimeMillis(), level, category.toSafeDiagnosticIdentifier() ?: "event",
            sanitize(message + (error?.let { "\n" + safeThrowable(it) } ?: "")).take(MAX_MESSAGE_CHARS),
            result, session, sequence.incrementAndGet(), Thread.currentThread().id,
        )

    private fun publish(entry: DiagnosticEntry) {
        synchronized(lock) { _entries.value = (_entries.value + entry).takeLast(MAX_ENTRIES) }
        // logcat 单条有限长，完整调用栈按行输出；磁盘文件仍是一条结构化事件。
        runCatching {
            entry.message.lineSequence().flatMap { it.chunked(900).asSequence() }.forEachIndexed { index, line ->
                Log.println(entry.level.logPriority, TAG, entry.metadata() + "line=$index " + line)
            }
        }
    }

    private fun enqueue(action: () -> Unit) {
        try {
            executor.execute {
                runCatching(action).onFailure {
                    writeFailures.incrementAndGet()
                    runCatching { Log.w(TAG, "category=diagnostics level=WARN result=failure storage_write_failed=true") }
                }
            }
        } catch (_: RejectedExecutionException) { dropped.incrementAndGet() }
    }

    /** 不复制 Throwable.toString/message；可能包含 URL、凭据、服务器正文或评论内容。 */
    internal fun safeThrowable(error: Throwable): String = buildString {
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
        fun appendFailure(failure: Throwable, prefix: String, depth: Int) {
            if (depth >= 8 || !seen.add(failure)) return
            appendLine("$prefix${failure.javaClass.name}")
            failure.stackTrace.take(48).forEach { frame -> appendLine("  at $frame") }
            if (failure.stackTrace.size > 48) appendLine("  stack_truncated=true")
            failure.suppressed.take(4).forEach { appendFailure(it, "suppressed=", depth + 1) }
            failure.cause?.let { appendFailure(it, "caused_by=", depth + 1) }
        }
        appendFailure(error, "exception=", 0)
    }

    fun fingerprint(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }.take(12)

    internal fun sanitize(value: String): String {
        val fields = "access_token|refresh_token|client_secret|device_code|poll_token|code_verifier|account_session_token|session_token|user_code|invitation_code|invitationCode|password|authorization_code|token"
        return value.replace(
            Regex("(?i)\\b($fields)\\b\\s*[\\\"']?\\s*([:=])\\s*[\\\"']?[^\\\"'\\s,;&}]+"), "$1$2<redacted>",
        ).replace(
            Regex("(?i)\\bAuthorization\\b\\s*[\\\"']?\\s*([:=])\\s*[\\\"']?(?:Bearer|Basic)\\s+[^\\\"'\\s,;&]+"),
            "Authorization$1 <redacted>",
        ).replace(Regex("(?i)https?://[^\\s\\\"'<>]+"), "<url-redacted>")
            .replace(Regex("\\beyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\b"), "<redacted>")
    }

    private val DiagnosticLevel.logPriority: Int get() = when (this) {
        DiagnosticLevel.INFO -> Log.INFO
        DiagnosticLevel.WARN -> Log.WARN
        DiagnosticLevel.ERROR -> Log.ERROR
    }
}
