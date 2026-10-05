package top.maimaioo.cnbapp.android.repository

import top.maimaioo.cnbapp.android.AppIdentity
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
import top.maimaioo.cnbapp.android.auth.AlphaInvitationProvider
import top.maimaioo.cnbapp.android.auth.InstallationIdProvider
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationRequest
import top.maimaioo.cnbapp.android.data.model.UpdateCheckResponse
import top.maimaioo.cnbapp.android.data.model.UpdateInfo
import top.maimaioo.cnbapp.android.network.UpdateApiService
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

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
    object NotChecked : AlphaEligibilityState
    object Checking : AlphaEligibilityState
    object Eligible : AlphaEligibilityState
    object Ineligible : AlphaEligibilityState
    object Unavailable : AlphaEligibilityState
    data class RateLimited(val retryAfterSeconds: Long) : AlphaEligibilityState
}

class InvalidInvitationException : IOException("Invitation is not valid")

class ChannelNotAllowedException(
    val eligibleChannels: Set<String>,
) : IOException("Installation is not eligible for the selected channel")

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
    private val alphaInvitationProvider: AlphaInvitationProvider? = null,
    private val updateChannel: String = BuildConfig.CNB_UPDATE_CHANNEL,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val alphaEligibilityMutex = Mutex()
    private val _alphaEligibility = MutableStateFlow<AlphaEligibilityState>(
        if (updateChannel == "alpha") {
            AlphaEligibilityState.NotChecked
        } else {
            AlphaEligibilityState.NotRequired
        },
    )
    val alphaEligibility: StateFlow<AlphaEligibilityState> = _alphaEligibility.asStateFlow()

    suspend fun verifyAlphaEligibility(force: Boolean = false) = withContext(Dispatchers.IO) {
        if (updateChannel != "alpha") return@withContext
        if (!force && _alphaEligibility.value != AlphaEligibilityState.NotChecked) return@withContext

        alphaEligibilityMutex.withLock {
            if (!force && _alphaEligibility.value != AlphaEligibilityState.NotChecked) return@withLock

            _alphaEligibility.value = AlphaEligibilityState.Checking
            try {
                // 先读取安装实例已有资格。已绑定 Alpha 时不再重复提交邀请码，避免过期窗口影响已登记设备。
                val registeredChannels = register(invitationCode = null)
                val eligibleChannels = if ("alpha" in registeredChannels) {
                    registeredChannels
                } else {
                    alphaInvitationProvider?.getAlphaInvitation()
                        ?.let { register(invitationCode = it) }
                        ?: registeredChannels
                }
                updateAlphaEligibility(eligibleChannels)
            } catch (_: InvalidInvitationException) {
                alphaInvitationProvider?.clearAlphaInvitation()
                _alphaEligibility.value = AlphaEligibilityState.Ineligible
            } catch (_: ChannelNotAllowedException) {
                _alphaEligibility.value = AlphaEligibilityState.Ineligible
            } catch (error: RateLimitedException) {
                _alphaEligibility.value = AlphaEligibilityState.RateLimited(error.retryAfterSeconds)
            } catch (error: CancellationException) {
                _alphaEligibility.value = AlphaEligibilityState.Unavailable
                throw error
            } catch (_: Exception) {
                _alphaEligibility.value = AlphaEligibilityState.Unavailable
            }
        }
    }

    suspend fun registerAlphaInvitation(invitationCode: String) = withContext(Dispatchers.IO) {
        if (updateChannel != "alpha") return@withContext
        val cleanInvitation = invitationCode.trim().takeIf(String::isNotEmpty)
            ?: throw InvalidInvitationException()
        alphaEligibilityMutex.withLock {
            try {
                val registeredChannels = register(invitationCode = null)
                val eligibleChannels = if ("alpha" in registeredChannels) {
                    registeredChannels
                } else {
                    register(cleanInvitation)
                }
                if ("alpha" !in eligibleChannels) {
                    throw ChannelNotAllowedException(eligibleChannels)
                }
                alphaInvitationProvider?.saveAlphaInvitation(cleanInvitation)
                updateAlphaEligibility(eligibleChannels)
            } catch (error: InvalidInvitationException) {
                alphaInvitationProvider?.clearAlphaInvitation()
                _alphaEligibility.value = AlphaEligibilityState.Ineligible
                throw error
            } catch (error: ChannelNotAllowedException) {
                _alphaEligibility.value = AlphaEligibilityState.Ineligible
                throw error
            } catch (error: RateLimitedException) {
                _alphaEligibility.value = AlphaEligibilityState.RateLimited(error.retryAfterSeconds)
                throw error
            } catch (error: CancellationException) {
                _alphaEligibility.value = AlphaEligibilityState.Unavailable
                throw error
            } catch (error: Exception) {
                _alphaEligibility.value = AlphaEligibilityState.Unavailable
                throw error
            }
        }
    }

    suspend fun check(channel: String, invitationCode: String? = null): UpdateCheckResult =
        withContext(Dispatchers.IO) {
            val normalizedChannel = channel.trim().lowercase(Locale.ROOT)
            if (normalizedChannel !in ALLOWED_CHANNELS) throw InvalidUpdateManifestException()
            val cleanInvitation = invitationCode?.trim()?.takeIf(String::isNotEmpty)
            var eligibleChannels = register(invitationCode = null)
            var invitationSubmitted = false
            if (normalizedChannel !in eligibleChannels && cleanInvitation != null) {
                eligibleChannels = register(cleanInvitation)
                invitationSubmitted = true
            }
            if (invitationSubmitted && cleanInvitation != null && "alpha" in eligibleChannels) {
                alphaInvitationProvider?.saveAlphaInvitation(cleanInvitation)
            }
            updateAlphaEligibility(eligibleChannels)
            if (normalizedChannel !in eligibleChannels) {
                throw ChannelNotAllowedException(eligibleChannels)
            }

            var response = checkApi(normalizedChannel)
            var responseErrorCode = if (response.isSuccessful) null else response.errorCode()
            if (responseErrorCode == "installation_required") {
                eligibleChannels = register(cleanInvitation)
                response = checkApi(normalizedChannel)
                responseErrorCode = if (response.isSuccessful) null else response.errorCode()
            }
            ensureSuccessful(
                response,
                missingReleaseChannel = normalizedChannel,
                parsedErrorCode = responseErrorCode,
            )
            val body = response.body() ?: throw InvalidUpdateManifestException()
            validateEnvelope(body, normalizedChannel)

            val release = body.update.release
            if (!body.update.available || release == null || release.versionCode <= currentVersionCode) {
                return@withContext UpdateCheckResult.UpToDate(
                    normalizedChannel,
                    eligibleChannels,
                )
            }

            UpdateCheckResult.Available(
                release.toUpdateInfo(normalizedChannel, body.packageName, body.update.required),
                eligibleChannels,
            )
        }

    private fun updateAlphaEligibility(eligibleChannels: Set<String>) {
        if (updateChannel != "alpha") return
        _alphaEligibility.value = if ("alpha" in eligibleChannels) {
            AlphaEligibilityState.Eligible
        } else {
            AlphaEligibilityState.Ineligible
        }
    }

    private suspend fun register(invitationCode: String?): Set<String> {
        val installationId = installationIdProvider.getOrCreate()
        val response = api.registerInstallation(
            appId = appId,
            appHeader = appId,
            installationId = installationId,
            request = InstallationRegistrationRequest(
                packageName = packageName,
                versionCode = currentVersionCode,
                versionName = currentVersionName,
                platform = PLATFORM,
                abi = abi.takeIf(String::isNotBlank),
                invitationCode = invitationCode,
            ),
        )
        ensureSuccessful(response, invitationRequest = invitationCode != null)
        val body = response.body() ?: throw IOException("Update service returned an empty response")
        if (body.appId != appId || body.installationStatus != "active") {
            throw IOException("Update service registration response is invalid")
        }
        return body.eligibleChannels
            .asSequence()
            .map { it.channel.trim().lowercase(Locale.ROOT) }
            .filter { it in ALLOWED_CHANNELS }
            .toSet()
    }

    private suspend fun checkApi(channel: String): Response<UpdateCheckResponse> = api.check(
        appId = appId,
        appHeader = appId,
        installationId = installationIdProvider.getOrCreate(),
        platform = PLATFORM,
        channel = channel,
        versionCode = currentVersionCode,
        abi = abi.takeIf(String::isNotBlank),
    )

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
        response: Response<T>,
        invitationRequest: Boolean = false,
        missingReleaseChannel: String? = null,
        parsedErrorCode: String? = response.errorCode(),
    ) {
        if (response.isSuccessful) return
        val errorCode = parsedErrorCode
        when {
            response.code() == 429 -> throw RateLimitedException(response.retryAfterSeconds())
            invitationRequest && errorCode == "invalid_invitation" -> throw InvalidInvitationException()
            errorCode == "channel_not_allowed" -> throw ChannelNotAllowedException(emptySet())
            missingReleaseChannel != null && response.code() == 404 && errorCode == "not_found" ->
                throw UpdateResourceNotFoundException(missingReleaseChannel)
            else -> throw UpdateServiceHttpException(response.code(), errorCode)
        }
    }

    private fun <T> Response<T>.errorCode(): String? = try {
        errorBody()?.string()?.let { json.decodeFromString<ApiErrorBody>(it).error }
    } catch (_: Exception) {
        null
    }

    private fun <T> Response<T>.retryAfterSeconds(): Long {
        val raw = headers()["Retry-After"]?.trim() ?: return DEFAULT_RETRY_AFTER_SECONDS
        raw.toLongOrNull()?.let { return it.coerceIn(1L, MAX_RETRY_AFTER_SECONDS) }
        return try {
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
                isLenient = false
            }
            ((format.parse(raw)?.time ?: Date().time) - Date().time)
                .coerceAtLeast(1_000L)
                .let { (it + 999L) / 1_000L }
                .coerceAtMost(MAX_RETRY_AFTER_SECONDS)
        } catch (_: Exception) {
            DEFAULT_RETRY_AFTER_SECONDS
        }
    }

    private companion object {
        const val PLATFORM = "android"
        const val APK_CONTENT_TYPE = "application/vnd.android.package-archive"
        const val MAX_APK_SIZE_BYTES = 512L * 1024L * 1024L
        const val DEFAULT_RETRY_AFTER_SECONDS = 30L
        const val MAX_RETRY_AFTER_SECONDS = 3_600L
        val SHA256_PATTERN = Regex("[a-f0-9]{64}")
        val ALLOWED_CHANNELS = setOf("release", "alpha")
    }
}

@Serializable
private data class ApiErrorBody(
    val error: String = "",
)
