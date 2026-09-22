package top.maimaioo.cnbapp.android.network

import top.maimaioo.cnbapp.android.data.model.UpdateCheckRequest
import top.maimaioo.cnbapp.android.data.model.UpdateCheckResponse
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.POST

/** Private update-policy API; it is intentionally separate from CNB OAuth/API traffic. */
interface UpdateApiService {
    @POST("v1/apps/{appId}/update/check")
    suspend fun check(
        @Path("appId") appId: String,
        @Header("Authorization") authorization: String?,
        @Body request: UpdateCheckRequest,
    ): UpdateCheckResponse
}
