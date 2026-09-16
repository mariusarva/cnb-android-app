package top.maimaioo.cnbapp.android.update

import android.content.Context
import top.maimaioo.cnbapp.android.data.model.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class ApkDownloader(
    private val context: Context,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build(),
) {

    suspend fun download(
        update: UpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        val filename = "cnbapp-${update.channel}-${update.versionCode}.apk"
        val temporaryFile = File(directory, "$filename.part")
        val apkFile = File(directory, filename)
        temporaryFile.delete()

        try {
            val request = Request.Builder().url(update.downloadUrl).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("APK download failed")
                }
                val body = response.body ?: throw IOException("APK response was empty")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: update.size
                val digest = MessageDigest.getInstance("SHA-256")
                var downloadedBytes = 0L
                body.byteStream().use { input ->
                    temporaryFile.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            output.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            downloadedBytes += count
                            onProgress(downloadedBytes, totalBytes)
                        }
                    }
                }

                val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha256.equals(update.sha256, ignoreCase = true)) {
                    throw IOException("Downloaded APK checksum mismatch")
                }
            }

            if (apkFile.exists()) apkFile.delete()
            if (!temporaryFile.renameTo(apkFile)) {
                throw IOException("Unable to prepare APK for installation")
            }
            apkFile
        } catch (error: Exception) {
            temporaryFile.delete()
            throw error
        }
    }
}
