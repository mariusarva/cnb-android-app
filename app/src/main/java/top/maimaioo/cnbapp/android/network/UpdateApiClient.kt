package top.maimaioo.cnbapp.android.network

import top.maimaioo.cnbapp.android.BuildConfig
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

object UpdateApiClient {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    fun create(): UpdateApiService = Retrofit.Builder()
        .baseUrl(BuildConfig.CNB_UPDATE_API_BASE_URL)
        .client(
            OkHttpClient.Builder()
                .addInterceptor(DiagnosticInterceptor("update-api"))
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .build()
        )
        .addConverterFactory(
            json.asConverterFactory("application/json; charset=utf-8".toMediaType())
        )
        .build()
        .create(UpdateApiService::class.java)
}
