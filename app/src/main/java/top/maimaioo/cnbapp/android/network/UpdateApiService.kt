package top.maimaioo.cnbapp.android.network

import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationRequest
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationResponse
import top.maimaioo.cnbapp.android.data.model.UpdateCheckResponse
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.POST
import retrofit2.http.Query
import retrofit2.http.Body
import retrofit2.Response

/** Private update-policy API; it is intentionally separate from CNB OAuth/API traffic. */
interface UpdateApiService {
    @POST("v1/apps/{appId}/installations")
    suspend fun registerInstallation(
        @Path("appId") appId: String,
        @Header("X-App-ID") appHeader: String,
        @Header("X-Installation-ID") installationId: String,
        @Body request: InstallationRegistrationRequest,
        @Header("Authorization") authorization: String? = null,
    ): Response<InstallationRegistrationResponse>

    @GET("v1/apps/{appId}/updates/check")
    suspend fun check(
        @Path("appId") appId: String,
        @Header("X-App-ID") appHeader: String,
        @Header("X-Installation-ID") installationId: String,
        @Query("platform") platform: String,
        @Query("channel") channel: String,
        @Query("version_code") versionCode: Long,
        @Query("abi") abi: String?,
        @Header("Authorization") authorization: String? = null,
    ): Response<UpdateCheckResponse>
}
