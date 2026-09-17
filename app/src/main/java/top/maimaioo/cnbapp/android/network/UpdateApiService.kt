package top.maimaioo.cnbapp.android.network

import top.maimaioo.cnbapp.android.data.model.UpdateCheckRequest
import top.maimaioo.cnbapp.android.data.model.UpdateCheckResponse
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

/** Private update-policy API; it is intentionally separate from CNB OAuth/API traffic. */
interface UpdateApiService {
    @POST("v1/apps/cnb-android/update/check")
    suspend fun check(
        @Header("Authorization") authorization: String?,
        @Body request: UpdateCheckRequest,
    ): UpdateCheckResponse
}
