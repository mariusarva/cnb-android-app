package top.maimaioo.cnbapp.android.repository

import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.AppIdentity
import top.maimaioo.cnbapp.android.data.local.UpdateGrantStore
import top.maimaioo.cnbapp.android.data.model.UpdateCheckRequest
import top.maimaioo.cnbapp.android.data.model.UpdateCheckResponse
import top.maimaioo.cnbapp.android.data.model.UpdateInfo
import top.maimaioo.cnbapp.android.network.UpdateApiService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.HttpException
import java.io.IOException

sealed interface UpdateCheckResult {
    data class UpToDate(val channel: String) : UpdateCheckResult
    data class Available(val update: UpdateInfo) : UpdateCheckResult
}

class UpdateAccessRequiredException : IOException("Update access grant is required")

class InvalidUpdateManifestException : IOException("Invalid update manifest")

class UpdateRepository(
    private val api: UpdateApiService,
    private val grantStore: UpdateGrantStore,
    private val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    private val appId: String = AppIdentity.cnbAppId,
) {

    fun hasGrant(): Boolean = !grantStore.grantToken.isNullOrBlank()

    fun clearGrant() = grantStore.clear()

    suspend fun check(inviteCode: String? = null): UpdateCheckResult = withContext(Dispatchers.IO) {
        val cleanInviteCode = inviteCode?.trim()?.takeIf(String::isNotEmpty)
        val authorization = grantStore.grantToken
            ?.takeIf(String::isNotBlank)
            ?.let { "Bearer $it" }

        val request = UpdateCheckRequest(
            packageName = BuildConfig.APPLICATION_ID,
            versionCode = currentVersionCode,
            inviteCode = cleanInviteCode,
        )
        val response = try {
            api.check(appId = appId, authorization = authorization, request = request)
        } catch (error: HttpException) {
            if (error.code() == 401 || error.code() == 403) {
                grantStore.clear()
                if (cleanInviteCode != null) {
                    try {
                        return@withContext checkWithoutGrant(request)
                    } catch (_: HttpException) {
                        throw UpdateAccessRequiredException()
                    }
                }
                throw UpdateAccessRequiredException()
            }
            throw IOException("Update service request failed", error)
        }

        response.grantToken
            ?.takeIf(String::isNotBlank)
            ?.let { grantStore.grantToken = it }

        if (!response.available || response.versionCode <= currentVersionCode) {
            return@withContext UpdateCheckResult.UpToDate(response.channel.safeChannel())
        }

        UpdateCheckResult.Available(response.toUpdateInfo())
    }

    private suspend fun checkWithoutGrant(request: UpdateCheckRequest): UpdateCheckResult {
        val response = try {
            api.check(appId = appId, authorization = null, request = request)
        } catch (error: HttpException) {
            if (error.code() == 401 || error.code() == 403) {
                throw UpdateAccessRequiredException()
            }
            throw IOException("Update service request failed", error)
        }
        response.grantToken
            ?.takeIf(String::isNotBlank)
            ?.let { grantStore.grantToken = it }
        if (!response.available || response.versionCode <= currentVersionCode) {
            return UpdateCheckResult.UpToDate(response.channel.safeChannel())
        }
        return UpdateCheckResult.Available(response.toUpdateInfo())
    }

    private fun UpdateCheckResponse.toUpdateInfo(): UpdateInfo {
        val url = downloadUrl?.toHttpUrlOrNull()
        val checksum = sha256?.trim()?.lowercase()
        if (versionCode <= 0 || versionName.isNullOrBlank() || url == null || !url.isHttps ||
            checksum == null || !checksum.matches(SHA256_PATTERN)
        ) {
            throw InvalidUpdateManifestException()
        }

        return UpdateInfo(
            channel = channel.safeChannel(),
            versionName = versionName,
            versionCode = versionCode,
            releaseName = releaseName?.takeIf(String::isNotBlank) ?: "CNB App $versionName",
            releaseNotes = releaseNotes.orEmpty(),
            downloadUrl = url.toString(),
            sha256 = checksum,
            size = size,
        )
    }

    private fun String.safeChannel(): String = lowercase()
        .takeIf { it in ALLOWED_CHANNELS }
        ?: "stable"

    private companion object {
        val SHA256_PATTERN = Regex("[a-f0-9]{64}")
        val ALLOWED_CHANNELS = setOf("stable", "alpha", "debug")
    }
}
