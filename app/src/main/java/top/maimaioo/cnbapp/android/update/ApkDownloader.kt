package top.maimaioo.cnbapp.android.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.data.model.UpdateInfo
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

class ApkDownloader(
    private val context: Context,
    client: OkHttpClient? = null,
) {
    private val allowedHosts = BuildConfig.CNB_UPDATE_DOWNLOAD_HOSTS
        .split(',')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .map { it.lowercase(Locale.ROOT) }
        .toSet()
    private val httpClient = (client ?: OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build())
        .newBuilder()
        .addNetworkInterceptor { chain ->
            validateUrl(chain.request().url.toString())
            chain.proceed(chain.request())
        }
        .build()

    suspend fun download(
        update: UpdateInfo,
        requestKey: String = UUID.randomUUID().toString(),
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): File {
        val completedFile = AtomicReference<File?>()
        try {
            return withContext(Dispatchers.IO) {
                AppDiagnostics.record("update-download", "channel=${update.channel} version_code=${update.versionCode} expected_bytes=${update.sizeBytes}", result = DiagnosticResult.START)
                validateManifest(update)
                val directory = File(context.cacheDir, "updates").apply { mkdirs() }
                // 每个任务独占产物路径，账号切换取消旧任务时不会删除新任务文件。
                val safeRequestKey = requestKey.replace(Regex("[^A-Za-z0-9-]"), "_")
                val filename = "cnbapp-${update.channel}-${update.versionCode}-$safeRequestKey-${UUID.randomUUID()}.apk"
                val temporaryFile = File(directory, "$filename.part")
                val apkFile = File(directory, filename)
                temporaryFile.delete()

                try {
                    val request = Request.Builder().url(update.downloadUrl).get().build()
                    val call = httpClient.newCall(request)
                    coroutineScope {
                        // 阻塞读取本身不会响应 Job.cancel；独立子协程在取消时终止 OkHttp Call。
                        val cancellationWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
                            try { awaitCancellation() } finally { call.cancel() }
                        }
                        try {
                            call.execute().use { response ->
                                if (!response.isSuccessful) {
                                    throw IOException("APK download failed")
                                }
                                validateUrl(response.request.url.toString())
                                val body = response.body ?: throw IOException("APK response was empty")
                                val responseContentType = body.contentType()?.toString()
                                    ?.substringBefore(';')
                                    ?.trim()
                                    ?.lowercase(Locale.ROOT)
                                if (responseContentType != null &&
                                    responseContentType !in setOf(update.contentType, "application/octet-stream")
                                ) {
                                    throw IOException("APK content type mismatch")
                                }
                                val totalBytes = update.sizeBytes
                                val digest = MessageDigest.getInstance("SHA-256")
                                var downloadedBytes = 0L
                                body.byteStream().use { input ->
                                    temporaryFile.outputStream().use { output ->
                                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                        while (true) {
                                            ensureActive()
                                            val count = input.read(buffer)
                                            if (count < 0) break
                                            if (count == 0) continue
                                            if (downloadedBytes + count > update.sizeBytes) {
                                                throw IOException("APK exceeded the declared size")
                                            }
                                            output.write(buffer, 0, count)
                                            digest.update(buffer, 0, count)
                                            downloadedBytes += count
                                            onProgress(downloadedBytes, totalBytes)
                                        }
                                    }
                                }

                                if (downloadedBytes != update.sizeBytes) {
                                    throw IOException("APK size mismatch")
                                }
                                val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                                if (!actualSha256.equals(update.sha256, ignoreCase = true)) {
                                    throw IOException("Downloaded APK checksum mismatch")
                                }
                            }
                        } finally {
                            cancellationWatcher.cancel()
                        }
                    }

                    ensureActive()
                    verifyApk(temporaryFile, update)
                    ensureActive()
                    if (apkFile.exists()) apkFile.delete()
                    if (!temporaryFile.renameTo(apkFile)) {
                        throw IOException("Unable to prepare APK for installation")
                    }
                    completedFile.set(apkFile)
                    ensureActive()
                    AppDiagnostics.record("update-download", "apk_verified=true channel=${update.channel} version_code=${update.versionCode} bytes=${apkFile.length()}", result = DiagnosticResult.SUCCESS)
                    apkFile
                } catch (error: Exception) {
                    temporaryFile.delete()
                    apkFile.delete()
                    ensureActive()
                    if (error is CancellationException) throw error
                    AppDiagnostics.record(
                        "update-download",
                        "APK 下载或校验失败: ${error::class.java.simpleName}",
                        DiagnosticLevel.ERROR,
                        error = error,
                    )
                    throw error
                }
            }
        } catch (cancelled: CancellationException) {
            AppDiagnostics.record("update-download", "download_cancelled=true", result = DiagnosticResult.CANCELLED)
            // IO 已完成但回到 UI 时被取消，也清理此任务的成品文件。
            completedFile.get()?.delete()
            throw cancelled
        }
    }

    private fun validateManifest(update: UpdateInfo) {
        if (update.sizeBytes <= 0L || update.sizeBytes > MAX_APK_SIZE_BYTES ||
            update.contentType != APK_CONTENT_TYPE ||
            !update.sha256.matches(SHA256_PATTERN) || update.certificateSha256.isEmpty() ||
            update.certificateSha256.any { !it.matches(SHA256_PATTERN) }
        ) {
            throw IOException("Invalid APK metadata")
        }
        validateUrl(update.downloadUrl)
    }

    private fun validateUrl(rawUrl: String) {
        val url = rawUrl.toHttpUrlOrNull()
        if (url == null || !url.isHttps || url.port != 443 ||
            url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.host.lowercase(Locale.ROOT) !in allowedHosts
        ) {
            throw IOException("APK download host is not allowed")
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyApk(file: File, update: UpdateInfo) {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val packageInfo = context.packageManager.getPackageArchiveInfo(file.absolutePath, flags)
            ?: throw IOException("Downloaded file is not a valid APK")
        if (packageInfo.packageName != update.packageName) {
            throw IOException("APK package name mismatch")
        }
        val actualVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.longVersionCode
        } else {
            packageInfo.versionCode.toLong()
        }
        if (actualVersionCode != update.versionCode) {
            throw IOException("APK version code mismatch")
        }

        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.signingInfo?.apkContentsSigners
        } else {
            packageInfo.signatures
        } ?: throw IOException("APK signing certificate is missing")
        val actualCertificates = signatures.map { signature ->
            MessageDigest.getInstance("SHA-256")
                .digest(signature.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }.toSet()
        val expectedCertificates = update.certificateSha256
            .map { it.replace(":", "").lowercase(Locale.ROOT) }
            .toSet()
        if (actualCertificates != expectedCertificates) {
            throw IOException("APK signing certificate mismatch")
        }
    }

    private companion object {
        const val APK_CONTENT_TYPE = "application/vnd.android.package-archive"
        const val MAX_APK_SIZE_BYTES = 512L * 1024L * 1024L
        val SHA256_PATTERN = Regex("[a-f0-9]{64}")
    }
}
