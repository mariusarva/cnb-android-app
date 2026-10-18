package top.maimaioo.cnbapp.android.repository

import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticResult
import top.maimaioo.cnbapp.android.diagnostics.diagnosticName

import top.maimaioo.cnbapp.android.AppIdentity
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.Response
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.auth.AccountSessionProvider
import top.maimaioo.cnbapp.android.auth.AccountSessionException
import top.maimaioo.cnbapp.android.auth.StoredAccountSession
import top.maimaioo.cnbapp.android.auth.InstallationIdProvider
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationRequest
import top.maimaioo.cnbapp.android.data.model.UpdateCheckResponse
import top.maimaioo.cnbapp.android.data.model.UpdateInfo
import top.maimaioo.cnbapp.android.network.UpdateApiService
import java.io.IOException
import java.util.Locale
import top.maimaioo.cnbapp.android.utils.parseRetryAfterMillis

sealed interface UpdateCheckResult {
    val eligibleChannels: Set<String>

    data class UpToDate(
        val channel: String,
        override val eligibleChannels: Set<String>,
    ) : UpdateCheckResult

    data class Available(
        val update: UpdateInfo,
        override val eligibleChannels: Set<String>,
    ) : UpdateCheckResult
}

sealed interface AlphaEligibilityState {
    object NotRequired : AlphaEligibilityState
    object SignedOut : AlphaEligibilityState
    object NotChecked : AlphaEligibilityState
    object Checking : AlphaEligibilityState
    object RecoveringSession : AlphaEligibilityState
    object Eligible : AlphaEligibilityState
    object Ineligible : AlphaEligibilityState
    object ProfileRequired : AlphaEligibilityState
    object Unsupported : AlphaEligibilityState
    object Unavailable : AlphaEligibilityState
    data class RateLimited(val retryAfterSeconds: Long) : AlphaEligibilityState
}

class InvalidInvitationException : IOException("Invitation is not valid")

class ChannelNotAllowedException(
    val eligibleChannels: Set<String>,
) : IOException("Account is not eligible for the selected channel")

class RateLimitedException(
    val retryAfterSeconds: Long,
) : IOException("Update service rate limit reached")

class InvalidUpdateManifestException : IOException("Invalid update manifest")

class UpdateResourceNotFoundException(
    val channel: String,
) : IOException("No update resource is available for channel $channel")

class UpdateServiceHttpException(
    val statusCode: Int,
    val errorCode: String?,
) : IOException("Update service request failed ($statusCode${errorCode?.let { " $it" }.orEmpty()})")

class UpdateRepository(
    private val api: UpdateApiService,
    private val installationIdProvider: InstallationIdProvider,
    private val accountSessionProvider: AccountSessionProvider,
    private val currentVersionCode: Long = BuildConfig.VERSION_CODE.toLong(),
    private val currentVersionName: String = BuildConfig.VERSION_NAME,
    private val appId: String = AppIdentity.cnbAppId,
    private val packageName: String = BuildConfig.APPLICATION_ID,
    private val abi: String = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
    private val allowedDownloadHosts: Set<String> = BuildConfig.CNB_UPDATE_DOWNLOAD_HOSTS
        .split(',')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .map { it.lowercase(Locale.ROOT) }
        .toSet(),
    private val updateChannel: String = BuildConfig.CNB_UPDATE_CHANNEL,
    private val elapsedRealtimeMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val currentTimeMillis: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val operationMutex = Mutex()
    private val stateLock = Any()
    private val activeJobs = mutableSetOf<Job>()
    private val cooldownScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastResetAccountGeneration = accountSessionProvider.accountGeneration.value
    @Volatile private var resetGeneration = 0L
    @Volatile private var cooldownUntilMillis = 0L
    private var cooldownJob: Job? = null
    private val _alphaEligibility = MutableStateFlow(readInitialEligibility().state)
    val alphaEligibility: StateFlow<AlphaEligibilityState> = _alphaEligibility.asStateFlow()
    private val _eligibleAccountGeneration = MutableStateFlow<Long?>(null)
    val eligibleAccountGeneration: StateFlow<Long?> = _eligibleAccountGeneration.asStateFlow()
    private val _lastCheckResult = MutableStateFlow<UpdateCheckResult?>(null)
    val lastCheckResult: StateFlow<UpdateCheckResult?> = _lastCheckResult.asStateFlow()

    /** 登录、退出或切换账号时同步失效；旧请求即使迟到也不能重新放行账号。 */
    fun resetAccount() {
        // 登录态读取会取得凭据锁。退出通知可能在该锁内同步重入此方法，不能反向持有仓库锁。
        val account = readInitialEligibility()
        val jobs = synchronized(stateLock) {
            val accountGeneration = account.generation
            if (accountGeneration != accountSessionProvider.accountGeneration.value) return
            if (lastResetAccountGeneration == accountGeneration) return
            lastResetAccountGeneration = accountGeneration
            ++resetGeneration
            cooldownUntilMillis = 0L
            cooldownJob?.cancel()
            cooldownJob = null
            _eligibleAccountGeneration.value = null
            _lastCheckResult.value = null
            _alphaEligibility.value = account.state
            activeJobs.toList()
        }
        jobs.forEach { it.cancel(CancellationException("账号已切换")) }
    }

    suspend fun verifyAlphaEligibility(force: Boolean = false) {
        try {
            runOperation(name = "verify-alpha", authenticated = true, preserveConfirmedEligibility = true) { operation ->
                operation.authenticated = true
                operation.allowSessionRecovery = force
                if (!force && _alphaEligibility.value == AlphaEligibilityState.Eligible &&
                    _eligibleAccountGeneration.value == operation.accountGeneration
                ) return@runOperation
                // 文件/图片选择器返回时也会重新登记；同一账号已确认的资格保留到结果返回，避免销毁评论页。
                if (!operation.eligibilityConfirmed) publishState(operation, AlphaEligibilityState.Checking)
                val channels = register(operation, invitationCode = null, authenticated = true)
                publishEligibility(operation, channels)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // runOperation 已按错误分类更新状态；验证失败不能误判为无资格。
        }
    }

    /** 邀请码只用于本次认领请求，不保存、不放入更新查询，也不用于换机恢复。 */
    suspend fun registerAlphaInvitation(invitationCode: String) {
        val cleanInvitation = invitationCode.trim().takeIf(String::isNotEmpty)
            ?: throw InvalidInvitationException()
        runOperation(name = "claim-alpha", authenticated = true) { operation ->
            operation.authenticated = true
            publishState(operation, AlphaEligibilityState.Checking)
            val channels = register(operation, cleanInvitation, authenticated = true)
            publishEligibility(operation, channels)
            if ("alpha" !in channels) throw ChannelNotAllowedException(channels)
        }
    }

    /** Release 始终匿名；Alpha 必须使用账号会话，并以登记结果确认资格。 */
    suspend fun check(channel: String): UpdateCheckResult = runOperation(
        name = "check-update",
        authenticated = channel.trim().equals("alpha", ignoreCase = true),
        preserveConfirmedEligibility = true,
    ) { operation ->
        val normalizedChannel = channel.trim().lowercase(Locale.ROOT)
        if (normalizedChannel !in ALLOWED_CHANNELS) throw InvalidUpdateManifestException()
        val authenticated = normalizedChannel == "alpha"
        operation.authenticated = authenticated
        var channels = register(operation, invitationCode = null, authenticated = authenticated)
        if (authenticated) publishEligibility(operation, channels)
        if (normalizedChannel !in channels) throw ChannelNotAllowedException(channels)

        suspend fun confirmRefreshedAccountSession(checked: ServiceResponse<UpdateCheckResponse>): Boolean {
            // 明确收到限流后先遵守冷却，不继续为新会话发出登记请求。
            if (checked.response.code() == 429) ensureSuccessful(checked)
            if (!authenticated || !operation.needsAccountRegistration) return false
            channels = register(operation, invitationCode = null, authenticated = true)
            publishEligibility(operation, channels)
            if ("alpha" !in channels) throw ChannelNotAllowedException(channels)
            return true
        }
        var checked = checkApi(operation, normalizedChannel)
        val registeredAfterCheck = confirmRefreshedAccountSession(checked)
        if (checked.response.code() == 403 && checked.error?.error == "installation_required") {
            if (!registeredAfterCheck) {
                channels = register(operation, invitationCode = null, authenticated = authenticated)
                if (authenticated) publishEligibility(operation, channels)
                if (normalizedChannel !in channels) throw ChannelNotAllowedException(channels)
            }
            checked = checkApi(operation, normalizedChannel)
            // 安装重试也可能触发会话续期，返回更新结果前仍需重新确认账号资格。
            confirmRefreshedAccountSession(checked)
        }
        ensureSuccessful(checked, missingReleaseChannel = normalizedChannel)
        checkCurrent(operation)
        val body = checked.response.body() ?: throw InvalidUpdateManifestException()
        validateEnvelope(body, normalizedChannel)
        val release = body.update.release
        val result = if (!body.update.available || release == null || release.versionCode <= currentVersionCode) {
            UpdateCheckResult.UpToDate(normalizedChannel, channels)
        } else {
            UpdateCheckResult.Available(
                release.toUpdateInfo(normalizedChannel, body.packageName, body.update.required), channels,
            )
        }
        synchronized(stateLock) {
            checkCurrent(operation)
            _lastCheckResult.value = result
        }
        AppDiagnostics.record("update", "channel=$normalizedChannel available=${result is UpdateCheckResult.Available}", result = DiagnosticResult.SUCCESS)
        result
    }

    private suspend fun register(
        operation: AccountOperation,
        invitationCode: String?,
        authenticated: Boolean,
    ): Set<String> {
        val registered = request(operation, authenticated) { authorization ->
            api.registerInstallation(
                appId = appId,
                appHeader = appId,
                installationId = installationIdProvider.getOrCreate(),
                request = InstallationRegistrationRequest(
                    packageName = packageName,
                    versionCode = currentVersionCode,
                    versionName = currentVersionName,
                    platform = PLATFORM,
                    abi = abi.takeIf(String::isNotBlank),
                    invitationCode = invitationCode,
                ),
                authorization = authorization,
            )
        }
        ensureSuccessful(registered, invitationRequest = invitationCode != null)
        checkCurrent(operation)
        val body = registered.response.body() ?: throw IOException("安装登记响应为空")
        if (body.appId != appId || body.installationStatus != "active" || body.status != "registered") {
            throw IOException("安装登记响应无效")
        }
        return body.eligibleChannels.asSequence()
            .map { it.channel.trim().lowercase(Locale.ROOT) }
            .filter { it in ALLOWED_CHANNELS }
            // 匿名登记即使返回意外 Alpha 字段，也不能作为账号资格。
            .filter { authenticated || it == "release" }
            .toSet()
    }

    private suspend fun checkApi(operation: AccountOperation, channel: String): ServiceResponse<UpdateCheckResponse> =
        request(operation, authenticated = channel == "alpha") { authorization ->
            api.check(
                appId = appId,
                appHeader = appId,
                installationId = installationIdProvider.getOrCreate(),
                platform = PLATFORM,
                channel = channel,
                versionCode = currentVersionCode,
                abi = abi.takeIf(String::isNotBlank),
                authorization = authorization,
            )
        }

    /** 每轮操作只恢复一次账号会话，不能在登记和检查之间分别无限刷新。 */
    private suspend fun <T> request(
        operation: AccountOperation,
        authenticated: Boolean,
        call: suspend (String?) -> Response<T>,
    ): ServiceResponse<T> {
        while (true) {
            checkCurrent(operation)
            val authorization = if (authenticated) {
                val session = operation.session ?: requireSession(operation, force = false)
                "Bearer ${session.token}"
            } else null
            val response = call(authorization)
            checkCurrent(operation)
            val error = if (response.isSuccessful) null else response.parseError()
            if (authenticated && response.code() == 401 &&
                error?.error in setOf("invalid_account_session", "account_session_required") &&
                !operation.sessionRecoveryUsed
            ) {
                operation.sessionRecoveryUsed = true
                operation.needsAccountRegistration = operation.eligibilityConfirmed
                operation.eligibilityConfirmed = false
                publishState(operation, AlphaEligibilityState.RecoveringSession)
                requireSession(operation, force = true)
                publishState(operation, AlphaEligibilityState.Checking)
                continue
            }
            return ServiceResponse(response, error)
        }
    }

    private suspend fun requireSession(operation: AccountOperation, force: Boolean): StoredAccountSession {
        checkCurrent(operation)
        if (!accountSessionProvider.isLoggedIn) throw AccountSessionException.SignedOut()
        val session = try {
            accountSessionProvider.requireAccountSession(forceRefresh = force)
        } catch (failure: AccountSessionException) {
            val recoverable = failure is AccountSessionException.Unsupported ||
                (failure is AccountSessionException.Unavailable && failure.retryAfterSeconds == null)
            if (force || !operation.allowSessionRecovery || operation.sessionRecoveryUsed || !recoverable) throw failure
            operation.sessionRecoveryUsed = true
            publishState(operation, AlphaEligibilityState.RecoveringSession)
            accountSessionProvider.requireAccountSession(forceRefresh = true)
        }
        checkCurrent(operation)
        if (session.token.isBlank() || session.expiresAtMillis <= currentTimeMillis()) {
            throw AccountSessionException.Unavailable()
        }
        operation.session = session
        return session
    }

    private suspend fun <T> runOperation(
        name: String,
        authenticated: Boolean = false,
        preserveConfirmedEligibility: Boolean = false,
        block: suspend (AccountOperation) -> T,
    ): T = withContext(Dispatchers.IO) {
        val job = requireNotNull(currentCoroutineContext()[Job])
        val operation = synchronized(stateLock) {
            AccountOperation(accountSessionProvider.accountGeneration.value, resetGeneration, job).also {
                it.authenticated = authenticated
                it.eligibilityConfirmed = preserveConfirmedEligibility &&
                    _alphaEligibility.value == AlphaEligibilityState.Eligible &&
                    _eligibleAccountGeneration.value == it.accountGeneration
                activeJobs += job
            }
        }
        try {
            operationMutex.withLock {
                checkCurrent(operation)
                AppDiagnostics.record("update", "operation=$name generation=${operation.accountGeneration} authenticated=$authenticated", result = DiagnosticResult.START)
                try {
                    val remaining = synchronized(stateLock) {
                        remainingCooldownSeconds().also { seconds ->
                            if (seconds == 0L && cooldownUntilMillis != 0L) {
                                cooldownUntilMillis = 0L
                                cooldownJob?.cancel()
                                cooldownJob = null
                            }
                        }
                    }
                    if (remaining > 0L) throw RateLimitedException(remaining)
                    block(operation).also { AppDiagnostics.record("update", "operation=$name completed=true", result = DiagnosticResult.SUCCESS) }
                } catch (cancelled: CancellationException) {
                    AppDiagnostics.record("update", "operation=$name cancelled=true", result = DiagnosticResult.CANCELLED)
                    val account = readInitialEligibility()
                    synchronized(stateLock) {
                        if (operation.resetGeneration == resetGeneration &&
                            operation.accountGeneration == accountSessionProvider.accountGeneration.value &&
                            operation.accountGeneration == account.generation &&
                            _alphaEligibility.value in setOf(AlphaEligibilityState.Checking, AlphaEligibilityState.RecoveringSession)
                        ) {
                            _eligibleAccountGeneration.value = null
                            _alphaEligibility.value = account.state
                        }
                    }
                    throw cancelled
                } catch (failure: Exception) {
                    AppDiagnostics.record("update", "operation=$name failed=true", DiagnosticLevel.WARN, error = failure)
                    // 在锁内发布失败，避免下一轮操作已成功后被上一轮迟到错误覆盖。
                    publishFailure(operation, failure)
                    throw failure
                }
            }
        } finally {
            synchronized(stateLock) { activeJobs -= job }
        }
    }

    /** 外部凭据读取必须在仓库锁外；使用快照前在锁内核对账号代次。 */
    private fun readInitialEligibility(): AccountEligibilitySnapshot {
        val generation = accountSessionProvider.accountGeneration.value
        val state = when {
            updateChannel != "alpha" -> AlphaEligibilityState.NotRequired
            !accountSessionProvider.isLoggedIn -> AlphaEligibilityState.SignedOut
            else -> AlphaEligibilityState.NotChecked
        }
        return AccountEligibilitySnapshot(generation, state)
    }

    private data class AccountEligibilitySnapshot(val generation: Long, val state: AlphaEligibilityState)

    private fun checkCurrent(operation: AccountOperation) {
        if (operation.resetGeneration != resetGeneration ||
            operation.accountGeneration != accountSessionProvider.accountGeneration.value || !operation.job.isActive
        ) throw CancellationException("旧账号请求已失效")
    }

    private fun publishState(operation: AccountOperation, state: AlphaEligibilityState) {
        synchronized(stateLock) {
            checkCurrent(operation)
            _eligibleAccountGeneration.value = if (state == AlphaEligibilityState.Eligible) operation.accountGeneration else null
            _alphaEligibility.value = state
            AppDiagnostics.record("account", "eligibility=${state.diagnosticName()} generation=${operation.accountGeneration}")
        }
    }

    private fun publishEligibility(operation: AccountOperation, channels: Set<String>) {
        operation.eligibilityConfirmed = "alpha" in channels
        operation.needsAccountRegistration = false
        publishState(operation, if ("alpha" in channels) AlphaEligibilityState.Eligible else AlphaEligibilityState.Ineligible)
    }

    private fun publishFailure(operation: AccountOperation, failure: Exception) {
        synchronized(stateLock) {
            checkCurrent(operation)
            _lastCheckResult.value = null
            val retry = when (failure) {
                is RateLimitedException -> failure.retryAfterSeconds
                is AccountSessionException.RateLimited -> failure.retryAfterSeconds
                is AccountSessionException.Unavailable -> failure.retryAfterSeconds
                else -> null
            }
            if (retry != null) {
                val remaining = remainingCooldownSeconds()
                if (remaining > 0L && failure is RateLimitedException) {
                    if (operation.authenticated && !operation.eligibilityConfirmed) {
                        publishState(operation, AlphaEligibilityState.RateLimited(remaining))
                    }
                    return
                }
                startCooldown(operation, retry)
                return
            }
            if (!operation.authenticated) return
            if (operation.eligibilityConfirmed && failure !is AccountSessionException &&
                failure !is InvalidInvitationException && failure !is ChannelNotAllowedException
            ) return
            val state = when (failure) {
                is AccountSessionException.SignedOut -> AlphaEligibilityState.SignedOut
                is AccountSessionException.ProfileRequired -> AlphaEligibilityState.ProfileRequired
                is AccountSessionException.Unsupported -> AlphaEligibilityState.Unsupported
                is InvalidInvitationException, is ChannelNotAllowedException -> AlphaEligibilityState.Ineligible
                else -> AlphaEligibilityState.Unavailable
            }
            publishState(operation, state)
        }
    }

    private fun startCooldown(operation: AccountOperation, retryAfterSeconds: Long) {
        val waitSeconds = retryAfterSeconds.coerceAtLeast(1L)
        AppDiagnostics.record("update", "cooldown_seconds=$waitSeconds", DiagnosticLevel.WARN)
        val millis = if (waitSeconds > Long.MAX_VALUE / 1_000L) Long.MAX_VALUE else waitSeconds * 1_000L
        val now = elapsedRealtimeMillis()
        cooldownUntilMillis = maxOf(cooldownUntilMillis, if (millis > Long.MAX_VALUE - now) Long.MAX_VALUE else now + millis)
        if (operation.authenticated && !operation.eligibilityConfirmed) {
            publishState(operation, AlphaEligibilityState.RateLimited(remainingCooldownSeconds()))
        }
        cooldownJob?.cancel()
        val generation = operation.accountGeneration
        val reset = operation.resetGeneration
        cooldownJob = cooldownScope.launch {
            while (true) {
                delay(1_000L)
                val account = readInitialEligibility()
                val remaining = synchronized(stateLock) {
                    if (generation != accountSessionProvider.accountGeneration.value ||
                        generation != account.generation || reset != resetGeneration
                    ) return@launch
                    val seconds = remainingCooldownSeconds()
                    // 冷却期间另一轮验证可能转为 RateLimited，按当前状态倒计时。
                    if (_alphaEligibility.value is AlphaEligibilityState.RateLimited) {
                        _alphaEligibility.value = if (seconds > 0L) AlphaEligibilityState.RateLimited(seconds) else account.state
                    }
                    seconds
                }
                if (remaining == 0L) return@launch
            }
        }
    }

    private fun remainingCooldownSeconds(): Long {
        val millis = (cooldownUntilMillis - elapsedRealtimeMillis()).coerceAtLeast(0L)
        return millis / 1_000L + if (millis % 1_000L > 0L) 1L else 0L
    }

    private class AccountOperation(val accountGeneration: Long, val resetGeneration: Long, val job: Job) {
        var authenticated = false
        var eligibilityConfirmed = false
        var needsAccountRegistration = false
        var session: StoredAccountSession? = null
        var sessionRecoveryUsed = false
        var allowSessionRecovery = false
    }

    private data class ServiceResponse<T>(val response: Response<T>, val error: ApiErrorBody?)

    private fun validateEnvelope(response: UpdateCheckResponse, requestedChannel: String) {
        if (response.schemaVersion != 1 || response.appId != appId ||
            response.packageName != packageName || response.platform != PLATFORM ||
            response.channel != requestedChannel || !response.channelEligible ||
            response.currentVersionCode != currentVersionCode
        ) {
            throw InvalidUpdateManifestException()
        }
    }

    private fun top.maimaioo.cnbapp.android.data.model.ReleasePayload.toUpdateInfo(
        channel: String,
        responsePackageName: String,
        required: Boolean,
    ): UpdateInfo {
        val url = artifact.url.toHttpUrlOrNull()
        val checksum = artifact.sha256.trim().lowercase(Locale.ROOT)
        val certificates = certificateSha256.map { it.normalizeSha256() }
        if (versionCode <= currentVersionCode || versionName.isBlank() || releaseId.isBlank() ||
            responsePackageName != packageName || url == null || !url.isHttps ||
            url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.host.lowercase(Locale.ROOT) !in allowedDownloadHosts ||
            artifact.sizeBytes <= 0L || artifact.sizeBytes > MAX_APK_SIZE_BYTES ||
            !checksum.matches(SHA256_PATTERN) ||
            artifact.contentType.substringBefore(';').trim().lowercase(Locale.ROOT) != APK_CONTENT_TYPE ||
            certificates.isEmpty() || certificates.any { !it.matches(SHA256_PATTERN) }
        ) {
            throw InvalidUpdateManifestException()
        }

        return UpdateInfo(
            channel = channel,
            required = required,
            releaseId = releaseId,
            packageName = responsePackageName,
            versionName = versionName,
            versionCode = versionCode,
            releaseNotes = notes,
            downloadUrl = url.toString(),
            sha256 = checksum,
            sizeBytes = artifact.sizeBytes,
            contentType = APK_CONTENT_TYPE,
            certificateSha256 = certificates.toSet(),
        )
    }

    private fun String.normalizeSha256(): String = trim()
        .replace(":", "")
        .lowercase(Locale.ROOT)

    private fun <T> ensureSuccessful(
        result: ServiceResponse<T>,
        invitationRequest: Boolean = false,
        missingReleaseChannel: String? = null,
    ) {
        val response = result.response
        if (response.isSuccessful) return
        val errorCode = result.error?.error
        when {
            response.code() == 429 -> throw RateLimitedException(response.retryAfterSeconds(result.error?.retryAfter))
            invitationRequest && response.code() == 403 && errorCode == "invalid_invitation" -> throw InvalidInvitationException()
            response.code() == 403 && errorCode == "channel_not_allowed" -> throw ChannelNotAllowedException(emptySet())
            response.code() == 401 && errorCode in setOf("account_session_required", "invalid_account_session") ->
                throw AccountSessionException.Unavailable()
            missingReleaseChannel != null && response.code() == 404 && errorCode == "not_found" ->
                throw UpdateResourceNotFoundException(missingReleaseChannel)
            else -> throw UpdateServiceHttpException(response.code(), errorCode)
        }
    }

    private fun <T> Response<T>.parseError(): ApiErrorBody? = try {
        errorBody()?.string()?.let { json.decodeFromString<ApiErrorBody>(it) }
            ?.takeIf { it.error.matches(Regex("[a-z][a-z0-9_]{0,63}")) }
    } catch (_: Exception) {
        null
    }

    private fun <T> Response<T>.retryAfterSeconds(bodySeconds: Long?): Long {
        val millis = parseRetryAfterMillis(headers()["Retry-After"])
        if (millis != null) return (millis / 1_000L + if (millis % 1_000L > 0L) 1L else 0L).coerceAtLeast(1L)
        return bodySeconds?.coerceAtLeast(1L) ?: DEFAULT_RETRY_AFTER_SECONDS
    }

    private companion object {
        const val PLATFORM = "android"
        const val APK_CONTENT_TYPE = "application/vnd.android.package-archive"
        const val MAX_APK_SIZE_BYTES = 512L * 1024L * 1024L
        const val DEFAULT_RETRY_AFTER_SECONDS = 30L
        val SHA256_PATTERN = Regex("[a-f0-9]{64}")
        val ALLOWED_CHANNELS = setOf("release", "alpha")
    }
}

@Serializable
private data class ApiErrorBody(
    val error: String = "",
    @kotlinx.serialization.SerialName("retry_after") val retryAfter: Long? = null,
)
