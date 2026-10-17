package top.maimaioo.cnbapp.android.repository

import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.auth.AccountSessionException
import top.maimaioo.cnbapp.android.auth.AccountSessionProvider
import top.maimaioo.cnbapp.android.data.local.HomePreferences
import top.maimaioo.cnbapp.android.network.HomeEvent
import top.maimaioo.cnbapp.android.network.HomeReadResult
import top.maimaioo.cnbapp.android.network.HomeSyncFailure
import top.maimaioo.cnbapp.android.network.HomeSyncTransport

enum class HomeSyncPhase(val label: String) {
    IDLE("等待同步"), SYNCING("同步中"), SYNCED("已同步"), OFFLINE("等待联网"),
    FAILED("同步失败"), UNAVAILABLE("暂不可用"), PAUSED("已暂停"),
}

data class HomeSyncStatus(
    val phase: HomeSyncPhase = HomeSyncPhase.IDLE,
    val detail: String = "同步常用项目、钉住状态、顺序和首页布局",
    val lastSuccessMillis: Long? = null,
)

/** 每账号只有一个同步循环；SSE 只唤醒 GET，不推进已确认 revision，也不触发回传。 */
class HomeSyncCoordinator(
    private val preferences: HomePreferences,
    private val transport: HomeSyncTransport,
    private val sessions: AccountSessionProvider,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val debounceMillis: Long = 1000,
) {
    private val _status = MutableStateFlow(HomeSyncStatus())
    val status: StateFlow<HomeSyncStatus> = _status
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val notices = _notices.asSharedFlow()
    @Volatile private var account: String? = null
    @Volatile private var generation = -1L
    private var foreground = false
    private var online = true
    @Volatile private var editing = false
    private var job: Job? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var eventsHealthy = false
    @Volatile private var highestHint = -1L
    @Volatile private var suspended = false
    @Volatile private var retryNotBefore = 0L

    fun bind(account: String?, generation: Long) {
        if (this.account == account && this.generation == generation) return
        job?.cancel(); job = null
        this.account = account; this.generation = generation
        suspended = false; retryNotBefore = 0; highestHint = -1; eventsHealthy = false
        _status.value = HomeSyncStatus(lastSuccessMillis = account?.let { preferences.syncFor(it).lastSuccessMillis })
        restart()
    }

    fun foreground(value: Boolean) {
        if (foreground == value) return
        foreground = value
        restart()
    }

    fun connectivity(value: Boolean) {
        if (online == value) return
        online = value
        restart()
    }

    fun editing(value: Boolean) { editing = value; if (!value) requestCheck() }
    fun requestCheck() { wake.trySend(Unit) }
    fun retry() { suspended = false; requestCheck() }
    fun close() { job?.cancel(); job = null }

    private fun restart() {
        job?.cancel(); job = null
        eventsHealthy = false
        val key = account ?: return
        if (!foreground || !online || !sessions.isLoggedIn) {
            _status.value = _status.value.copy(phase = if (!online) HomeSyncPhase.OFFLINE else HomeSyncPhase.PAUSED)
            return
        }
        val expected = generation
        job = scope.launch {
            fun current() = account == key && generation == expected && sessions.accountGeneration.value == expected && sessions.isLoggedIn
            if (!current()) return@launch
            coroutineScope {
                launch {
                    preferences.state.map { it.syncAccounts[key]?.pending?.map { change -> change.id }.orEmpty() }
                        .distinctUntilChanged().collect { requestCheck() }
                }
                launch {
                    var previousPoll = now()
                    while (isActive && current()) {
                        delay(10_000)
                        if (now() - previousPoll >= if (eventsHealthy) 300_000 else 60_000) {
                            previousPoll = now()
                            requestCheck()
                        }
                    }
                }
                launch { observeEvents(::current) }
                requestCheck()
                var failures = 0
                while (isActive && current()) {
                    wake.receive()
                    if (suspended) continue
                    if (editing) continue
                    val remaining = retryNotBefore - now()
                    if (remaining > 0) delay(remaining)
                    if (!current()) break
                    if (preferences.syncFor(key).pending.isNotEmpty()) delay(debounceMillis)
                    if (editing) continue
                    try {
                        _status.value = _status.value.copy(phase = HomeSyncPhase.SYNCING)
                        synchronize(key, ::current)
                        failures = 0
                        val saved = preferences.syncFor(key)
                        val done = saved.pending.isEmpty() && saved.inFlight == null
                        _status.value = HomeSyncStatus(if (done) HomeSyncPhase.SYNCED else HomeSyncPhase.IDLE,
                            if (done) "本机变更已保存到云端，其他设备将在同步后更新" else "本机修改等待同步", saved.lastSuccessMillis)
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) {
                        if (!current()) break
                        failures++
                        val retrySeconds = retrySeconds(error, failures)
                        val unavailable = error is AccountSessionException.Unsupported ||
                            (error is HomeSyncFailure && (error.status == 404 || error.code == "home_schema_unsupported"))
                        suspended = unavailable || (error is HomeSyncFailure && error.status in listOf(400, 413, 422) ||
                            error is HomeSyncFailure && error.code == "home_mutation_reused") || error is IllegalArgumentException
                        val detail = when {
                            unavailable -> "当前授权服务暂不支持同步，本机设置已保留"
                            error is AccountSessionException.ProfileRequired -> "请重新授权账号资料读取权限"
                            error is HomeSyncFailure && error.status == 422 -> "项目合并超过上限，请调整后重试"
                            error is IllegalArgumentException -> "同步数据无法合并，请调整项目或稍后重试"
                            error is IOException && error !is HomeSyncFailure -> "暂时无法连接同步服务，本机修改已保留"
                            else -> "本机修改已保留，可稍后重试"
                        }
                        _status.value = _status.value.copy(phase = if (unavailable) HomeSyncPhase.UNAVAILABLE else HomeSyncPhase.FAILED, detail = detail)
                        if (!suspended) {
                            retryNotBefore = now() + retrySeconds * 1000
                            // 本账号循环内退避，前后台或账号变化会取消等待。
                            delay(retrySeconds * 1000)
                            requestCheck()
                        }
                    }
                }
            }
        }
    }

    private suspend fun synchronize(key: String, current: () -> Boolean) {
        fun checkAccount() {
            if (!current()) throw CancellationException("账号已改变")
        }
        // 冻结请求优先：丢失响应时不能先 GET、换 ID 或把请求套在新 revision 上。
        preferences.syncFor(key).inFlight?.let { send(key, it, current) }
        currentCoroutineContext().ensureActive(); checkAccount()
        val confirmed = preferences.syncFor(key).confirmed
        when (val result = transport.read(confirmed?.revision)) {
            is HomeReadResult.Snapshot -> {
                awaitEditing(current)
                currentCoroutineContext().ensureActive(); checkAccount()
                val dropped = preferences.acceptRemote(key, result.state, now())
                if (dropped > 0) _notices.tryEmit("部分钉住变更已在其他设备更新")
            }
            is HomeReadResult.Unchanged -> {
                currentCoroutineContext().ensureActive(); checkAccount()
                check(confirmed != null && result.revision == confirmed.revision)
                preferences.recordCheck(key, now())
            }
        }
        var conflicts = 0
        repeat(16) {
            currentCoroutineContext().ensureActive(); checkAccount()
            if (editing) return
            val frozen = preferences.freezeMutation(key) ?: return
            if (send(key, frozen, current)) conflicts = 0 else {
                conflicts++
                if (conflicts >= 3) throw HomeSyncFailure(409, "home_revision_conflict")
            }
        }
        requestCheck()
    }

    private suspend fun send(key: String, frozen: top.maimaioo.cnbapp.android.data.local.FrozenHomeMutation, current: () -> Boolean): Boolean {
        try {
            val result = transport.mutate(frozen.request)
            awaitEditing(current)
            currentCoroutineContext().ensureActive()
            if (!current()) throw CancellationException("账号已改变")
            preferences.acknowledge(key, frozen, result, now())
            return true
        } catch (error: HomeSyncFailure) {
            currentCoroutineContext().ensureActive()
            if (!current()) throw CancellationException("账号已改变")
            if (error.status == 409 && error.code in setOf("home_revision_conflict", "home_pin_conflict") && error.state != null) {
                awaitEditing(current)
                if (preferences.rejectMutation(key, frozen, error.state, error.conflictPaths) > 0)
                    _notices.tryEmit("部分钉住变更已在其他设备更新")
                return false
            } else {
                if (error.status in listOf(400, 413, 422)) preferences.releaseRejected(key, frozen)
                throw error
            }
        }
    }

    private suspend fun awaitEditing(current: () -> Boolean) {
        while (editing && current()) delay(50)
        if (!current()) throw CancellationException("账号已改变")
    }

    private suspend fun observeEvents(current: () -> Boolean) {
        var fallbackOnly = false
        var failures = 0
        while (currentCoroutineContext().isActive && current() && !fallbackOnly) {
            try {
                if (suspended) { delay(60_000); continue }
                transport.events { event ->
                    if (current()) when (event) {
                        HomeEvent.Connected -> { eventsHealthy = true; requestCheck() }
                        is HomeEvent.Changed -> if (event.revision > highestHint) {
                            highestHint = event.revision
                            val revision = account?.let { preferences.syncFor(it).confirmed?.revision } ?: -1
                            if (event.revision > revision) requestCheck()
                        }
                    }
                }
                failures = 0
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                eventsHealthy = false
                fallbackOnly = error is HomeSyncFailure && (error.status == 404 || error.code == "home_events_unavailable") ||
                    error is AccountSessionException.Unsupported
                failures++
                delay(retrySeconds(error, failures) * 1000)
            } finally { eventsHealthy = false }
            if (!fallbackOnly) { delay(1000); requestCheck() }
        }
    }

    private fun retrySeconds(error: Exception, failures: Int): Long {
        val requested = when (error) {
            is HomeSyncFailure -> error.retryAfterSeconds
            is AccountSessionException.RateLimited -> error.retryAfterSeconds
            is AccountSessionException.Unavailable -> error.retryAfterSeconds
            else -> null
        }
        return maxOf(requested ?: 0, (1L shl failures.coerceAtMost(6)) + Random.nextLong(1, 4))
    }
}
