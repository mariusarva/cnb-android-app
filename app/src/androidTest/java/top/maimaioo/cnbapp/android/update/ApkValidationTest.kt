package top.maimaioo.cnbapp.android.update

import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.security.MessageDigest
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.data.model.UpdateInfo

/** 使用独立测试包的真实 APK 回归包名、版本和签名校验，不下载或覆盖日常安装包。 */
@RunWith(AndroidJUnit4::class)
class ApkValidationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun installedApkWithMatchingIdentityAndSignaturePasses() {
        val update = installedManifest()
        invokeValidation("verifyApk", update, File(context.applicationInfo.sourceDir))
    }

    @Test
    fun changedPackageVersionOrCertificateIsRejected() {
        val update = installedManifest()
        val file = File(context.applicationInfo.sourceDir)
        listOf(
            update.copy(packageName = "example.wrong.package"),
            update.copy(versionCode = update.versionCode + 1L),
            update.copy(certificateSha256 = setOf("0".repeat(64))),
        ).forEach { assertRejected("verifyApk", it, file) }
    }

    @Test
    fun unsafeUrlSizeChecksumOrCertificateMetadataIsRejected() {
        val update = installedManifest()
        listOf(
            update.copy(downloadUrl = "http://example.invalid/app.apk"),
            update.copy(downloadUrl = "https://example.invalid/app.apk"),
            update.copy(sizeBytes = 0L),
            update.copy(sizeBytes = 513L * 1024L * 1024L),
            update.copy(sha256 = "invalid"),
            update.copy(certificateSha256 = emptySet()),
            update.copy(certificateSha256 = setOf("invalid")),
            update.copy(contentType = "text/html"),
        ).forEach { assertRejected("validateManifest", it) }
    }

    @Suppress("DEPRECATION")
    private fun installedManifest(): UpdateInfo {
        assumeTrue(context.packageName.endsWith(".eligibilitytest"))
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else PackageManager.GET_SIGNATURES
        val info = context.packageManager.getPackageInfo(context.packageName, flags)
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo!!.apkContentsSigners
        } else info.signatures!!
        val file = File(context.applicationInfo.sourceDir)
        val checksum = MessageDigest.getInstance("SHA-256").run {
            file.inputStream().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    update(buffer, 0, count)
                }
            }
            digest().hex()
        }
        // 本地构建允许下载白名单为空并拒绝全部下载；包身份校验不依赖发布配置。
        val host = BuildConfig.CNB_UPDATE_DOWNLOAD_HOSTS.split(',').firstOrNull { it.isNotBlank() }?.trim()
            ?: "downloads.example.invalid"
        return UpdateInfo(
            channel = "alpha", required = false, releaseId = "local-validation",
            packageName = info.packageName, versionName = info.versionName.orEmpty(),
            versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong(),
            releaseNotes = "", downloadUrl = "https://$host/local-validation.apk",
            sha256 = checksum, sizeBytes = file.length(), contentType = "application/vnd.android.package-archive",
            certificateSha256 = signatures.map {
                MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex()
            }.toSet(),
        )
    }

    /** 反射仅限测试，生产 APK 不增加跳过校验或测试配置入口。 */
    private fun invokeValidation(name: String, update: UpdateInfo, file: File? = null) {
        val downloader = ApkDownloader(context)
        val parameters = if (file == null) arrayOf(UpdateInfo::class.java) else arrayOf(File::class.java, UpdateInfo::class.java)
        val method = ApkDownloader::class.java.getDeclaredMethod(name, *parameters).apply { isAccessible = true }
        try {
            if (file == null) method.invoke(downloader, update) else method.invoke(downloader, file, update)
        } catch (failure: InvocationTargetException) {
            throw failure.targetException
        }
    }

    private fun assertRejected(name: String, update: UpdateInfo, file: File? = null) {
        try {
            invokeValidation(name, update, file)
            fail("不安全的 APK 应被拒绝")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().isNotEmpty())
        }
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
}
