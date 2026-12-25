package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.auth.AccountSessionException
import top.maimaioo.cnbapp.android.data.model.UpdateInfo
import top.maimaioo.cnbapp.android.repository.AlphaEligibilityState
import top.maimaioo.cnbapp.android.repository.ChannelNotAllowedException
import top.maimaioo.cnbapp.android.repository.CnbUpdateSource
import top.maimaioo.cnbapp.android.repository.GithubUpdateHttpException
import top.maimaioo.cnbapp.android.repository.GithubUpdateSource
import top.maimaioo.cnbapp.android.repository.InvalidInvitationException
import top.maimaioo.cnbapp.android.repository.InvalidUpdateManifestException
import top.maimaioo.cnbapp.android.repository.RateLimitedException
import top.maimaioo.cnbapp.android.repository.UpdateCheckResult
import top.maimaioo.cnbapp.android.repository.UpdateResourceNotFoundException
import top.maimaioo.cnbapp.android.repository.UpdateServiceHttpException
import top.maimaioo.cnbapp.android.update.ApkDownloader
import top.maimaioo.cnbapp.android.update.ApkInstaller
import top.maimaioo.cnbapp.android.update.InstallResult
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

data class UpdateUiState(
    val currentVersionName: String = BuildConfig.VERSION_NAME,
    val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    val isChecking: Boolean = false,
    val isResolvingAccount: Boolean = false,
    val isClaimingInvitation: Boolean = false,
    val isDownloading: Boolean = false,
    val isLoggedIn: Boolean = false,
    val downloadProgress: Int = 0,
    val selectedChannel: String = "cnb",
    val eligibleChannels: Set<String> = setOf("release"),
    val alphaEligibility: AlphaEligibilityState = AlphaEligibilityState.NotRequired,
    val update: UpdateInfo? = null,
    val downloaded: Boolean = false,
    val upToDate: Boolean = false,
    val retryAfterSeconds: Long = 0L,
    val error: String? = null,
)

/** 公开 Release 与账号 Alpha 分开处理；所有任务按账号代次取消并隔离返回结果。 */
class UpdateViewModel(app: Application) : AndroidViewModel(app) {
    private val cnbApp = app as CNBApplication
    private val repository = cnbApp.updateRepository
    private val oauthManager = cnbApp.oauthManager
    private val downloader = ApkDownloader(app)
    private val cnbSource by lazy {
        CnbUpdateSource(
            releasesProvider = { cnbApp.apiRepository.getReleases("fta-fork/cnb-android-app", 1) },
            currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
            packageName = BuildConfig.APPLICATION_ID,
            currentCertificates = readCurrentCertificates(app),
        )
    }
    private val githubOkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }
    private val githubSource by lazy {
        GithubUpdateSource(
            fetchJson = {
                withContext(Dispatchers.IO) {
                    val req = Request.Builder()
                        .url("https://api.github.com/repos/mariusarva/cnb-android-app/releases?per_page=20")
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "cnb-android-app-updater")
                        .get().build()
                    githubOkHttpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) throw GithubUpdateHttpException(resp.code)
                        resp.body?.string() ?: throw java.io.IOException("empty GitHub releases body")
                    }
                }
            },
            currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
            packageName = BuildConfig.APPLICATION_ID,
            currentCertificates = readCurrentCertificates(app),
        )
    }
    private val _state = MutableStateFlow(UpdateUiState(isLoggedIn = oauthManager.isLoggedIn))
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()
    @Volatile private var accountGeneration = oauthManager.accountGeneration.value
    private var checkJob: Job? = null
    private var eligibilityJob: Job? = null
    private var checkRequestVersion = 0L
    private var eligibilityRequestVersion = 0L
    private var downloadJob: Job? = null
    private var downloadedApk: File? = null
    private var downloadAttempt = 0L
    @Volatile private var currentDownloadKey: String? = null
    private var retryUntilMillis = 0L
    private var retryCountdownJob: Job? = null

    init {
        viewModelScope.launch {
            combine(oauthManager.accountGeneration, repository.alphaEligibility, repository.eligibleAccountGeneration) {
                generation, eligibility, eligibleGeneration -> Triple(generation, eligibility, eligibleGeneration)
            }.collect { (generation, eligibility, eligibleGeneration) ->
                if (generation != accountGeneration) resetForAccountChange(generation)
                val currentEligibility = if (eligibility == AlphaEligibilityState.Eligible && eligibleGeneration != generation) {
                    if (oauthManager.isLoggedIn) AlphaEligibilityState.NotChecked else AlphaEligibilityState.SignedOut
                } else eligibility
                _state.update {
                    it.copy(
                        isLoggedIn = oauthManager.isLoggedIn,
                        alphaEligibility = currentEligibility,
                        eligibleChannels = if (currentEligibility == AlphaEligibilityState.Eligible) setOf("release", "alpha") else setOf("release"),
                    )
                }
                if (currentEligibility is AlphaEligibilityState.RateLimited) {
                    startRetryCountdown(currentEligibility.retryAfterSeconds, generation)
                }
                if (currentEligibility in listOf(AlphaEligibilityState.SignedOut, AlphaEligibilityState.Ineligible,
                        AlphaEligibilityState.ProfileRequired, AlphaEligibilityState.Unsupported, AlphaEligibilityState.Unavailable) ||
                    currentEligibility is AlphaEligibilityState.RateLimited
                ) {
                    if (_state.value.update?.channel == "alpha") clearDownloadAndManifest()
                }
            }
        }
    }

    /** 退出或切换账号立即丢弃旧页面结果；不让取消回调覆盖新账号状态。 */
    fun resetForAccountChange(generation: Long = oauthManager.accountGeneration.value) {
        accountGeneration = generation
        ++checkRequestVersion
        ++eligibilityRequestVersion
        checkJob?.cancel()
        eligibilityJob?.cancel()
        downloadJob?.cancel()
        retryCountdownJob?.cancel()
        retryUntilMillis = 0L
        downloadedApk?.delete()
        downloadedApk = null
        currentDownloadKey = null
        _state.value = UpdateUiState(
            isLoggedIn = oauthManager.isLoggedIn,
            alphaEligibility = if (!oauthManager.isLoggedIn) AlphaEligibilityState.SignedOut else AlphaEligibilityState.NotChecked,
        )
    }

    private fun isCurrent(generation: Long): Boolean = generation == accountGeneration &&
        generation == oauthManager.accountGeneration.value

    private fun isBusy(): Boolean = _state.value.let {
        it.isChecking || it.isResolvingAccount || it.isClaimingInvitation || it.isDownloading
    }

    /** 检查更新固定走「我的 CNB 通道」。 */
    fun showReleaseUpdates() {
        ++checkRequestVersion
        ++eligibilityRequestVersion
        checkJob?.cancel()
        eligibilityJob?.cancel()
        clearDownloadAndManifest()
        _state.update {
            it.copy(selectedChannel = "cnb", isChecking = false, isResolvingAccount = false,
                isClaimingInvitation = false, error = null)
        }
        checkForUpdates("cnb")
    }

    fun selectChannel(channel: String) {
        val target = if (channel == "github") "github" else "cnb"
        if (target == _state.value.selectedChannel || isBusy() || _state.value.retryAfterSeconds > 0L) return
        checkForUpdates(target)
    }

    fun checkForUpdates(channel: String = _state.value.selectedChannel) {
        val target = if (channel == "github") "github" else "cnb"
        if (isBusy() || _state.value.retryAfterSeconds > 0L) return
        val generation = oauthManager.accountGeneration.value
        val requestVersion = ++checkRequestVersion
        clearDownloadAndManifest()
        _state.update { it.copy(isChecking = true, error = null, selectedChannel = target, update = null, upToDate = false, downloaded = false) }
        checkJob = viewModelScope.launch {
            try {
                val result = if (target == "github") githubSource.check() else cnbSource.check()
                if (!isCurrent(generation) || requestVersion != checkRequestVersion) return@launch
                when (result) {
                    is UpdateCheckResult.Available -> _state.update {
                        it.copy(selectedChannel = target, eligibleChannels = setOf(target), update = result.update, upToDate = false)
                    }
                    is UpdateCheckResult.UpToDate -> _state.update {
                        it.copy(selectedChannel = target, eligibleChannels = setOf(target), update = null, upToDate = true)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (isCurrent(generation) && requestVersion == checkRequestVersion) handleFailure(failure, generation)
            } finally {
                if (isCurrent(generation) && requestVersion == checkRequestVersion) _state.update { it.copy(isChecking = false) }
            }
        }
    }

    /** 启动和回到前台重新登记资格，不能依赖是否有可用更新。 */
    fun verifyAlphaOnForeground() {
        if (BuildConfig.CNB_UPDATE_CHANNEL != "alpha" || !oauthManager.isLoggedIn) return
        val generation = oauthManager.accountGeneration.value
        if (generation != accountGeneration) resetForAccountChange(generation)
        retryAlphaEligibility(foregroundCheck = true)
    }

    fun retryAlphaEligibility(checkUpdateOnSuccess: Boolean = false, foregroundCheck: Boolean = false) {
        if ((!foregroundCheck && isBusy()) || eligibilityJob?.isActive == true ||
            _state.value.retryAfterSeconds > 0L || !oauthManager.isLoggedIn) return
        val generation = oauthManager.accountGeneration.value
        val requestVersion = ++eligibilityRequestVersion
        _state.update { it.copy(isResolvingAccount = true, error = null) }
        eligibilityJob = viewModelScope.launch {
            try {
                repository.verifyAlphaEligibility(force = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (isCurrent(generation) && requestVersion == eligibilityRequestVersion) handleFailure(failure, generation)
            } finally {
                if (isCurrent(generation) && requestVersion == eligibilityRequestVersion) _state.update { it.copy(isResolvingAccount = false) }
            }
            if (isCurrent(generation) && requestVersion == eligibilityRequestVersion && checkUpdateOnSuccess && repository.alphaEligibility.value == AlphaEligibilityState.Eligible &&
                repository.eligibleAccountGeneration.value == generation
            ) checkForUpdates("alpha")
        }
    }

    /** 邀请码仅用于认领请求，不保存在本地，也不会传给更新检查。 */
    fun claimAlphaInvitation(invitationCode: String, onClaimed: () -> Unit = {}) {
        if (invitationCode.isBlank() || isBusy() || _state.value.retryAfterSeconds > 0L || !oauthManager.isLoggedIn ||
            _state.value.alphaEligibility != AlphaEligibilityState.Ineligible
        ) return
        val generation = oauthManager.accountGeneration.value
        val requestVersion = ++eligibilityRequestVersion
        _state.update { it.copy(isClaimingInvitation = true, error = null) }
        eligibilityJob = viewModelScope.launch {
            try {
                repository.registerAlphaInvitation(invitationCode)
                if (isCurrent(generation) && requestVersion == eligibilityRequestVersion && repository.alphaEligibility.value == AlphaEligibilityState.Eligible &&
                    repository.eligibleAccountGeneration.value == generation
                ) onClaimed()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (isCurrent(generation) && requestVersion == eligibilityRequestVersion) handleFailure(failure, generation)
            } finally {
                if (isCurrent(generation) && requestVersion == eligibilityRequestVersion) _state.update { it.copy(isClaimingInvitation = false) }
            }
        }
    }

    fun downloadUpdate() {
        val update = _state.value.update ?: return
        if (isBusy()) return
        val generation = oauthManager.accountGeneration.value
        if (update.channel == "alpha" && (repository.alphaEligibility.value != AlphaEligibilityState.Eligible ||
                repository.eligibleAccountGeneration.value != generation)) return
        val requestKey = "$generation-${++downloadAttempt}"
        currentDownloadKey = requestKey
        _state.update { it.copy(isDownloading = true, downloadProgress = 0, error = null) }
        downloadJob = viewModelScope.launch {
            try {
                val file = downloader.download(update, requestKey) { downloaded, total ->
                    if (isCurrent(generation) && currentDownloadKey == requestKey) {
                        val progress = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                        _state.update { it.copy(downloadProgress = progress) }
                    }
                }
                if (!isCurrent(generation) || currentDownloadKey != requestKey) { file.delete(); return@launch }
                downloadedApk = file
                _state.update { it.copy(isDownloading = false, downloadProgress = 100, downloaded = true) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (isCurrent(generation) && currentDownloadKey == requestKey) {
                    downloadedApk = null
                    _state.update { it.copy(isDownloading = false, error = "下载或校验 APK 失败：${downloadErrorMessage(failure)}") }
                }
            }
        }
    }

    private fun clearDownloadAndManifest() {
        currentDownloadKey = null
        downloadJob?.cancel()
        downloadedApk?.delete()
        downloadedApk = null
        _state.update { it.copy(update = null, downloaded = false, isDownloading = false, downloadProgress = 0, upToDate = false) }
    }

    private fun knownEligibleChannels(channels: Set<String>): Set<String> =
        if (repository.alphaEligibility.value == AlphaEligibilityState.Eligible &&
            repository.eligibleAccountGeneration.value == oauthManager.accountGeneration.value
        ) channels + "alpha" else channels

    private fun handleFailure(failure: Exception, generation: Long) {
        when (failure) {
            is RateLimitedException -> startRetryCountdown(failure.retryAfterSeconds, generation)
            is AccountSessionException.RateLimited -> startRetryCountdown(failure.retryAfterSeconds, generation)
            is AccountSessionException.Unavailable -> {
                failure.retryAfterSeconds?.let { startRetryCountdown(it, generation) }
                _state.update { it.copy(error = "账号身份验证暂时不可用，请稍后重试") }
            }
            else -> _state.update { it.copy(error = updateErrorMessage(failure, it.selectedChannel)) }
        }
    }

    private fun startRetryCountdown(seconds: Long, generation: Long) {
        if (!isCurrent(generation)) return
        val boundedSeconds = seconds.coerceIn(1L, 86_400L)
        val deadline = SystemClock.elapsedRealtime() + boundedSeconds * 1_000L
        if (deadline <= retryUntilMillis) return
        retryUntilMillis = deadline
        retryCountdownJob?.cancel()
        retryCountdownJob = viewModelScope.launch {
            while (isCurrent(generation)) {
                val remaining = ((retryUntilMillis - SystemClock.elapsedRealtime() + 999L) / 1_000L).coerceAtLeast(0L)
                _state.update { it.copy(retryAfterSeconds = remaining) }
                if (remaining == 0L) break
                delay(1_000L)
            }
        }
    }

    fun install(context: Context): InstallResult? {
        val apk = downloadedApk ?: return null
        if (_state.value.update?.channel == "alpha" && (repository.alphaEligibility.value != AlphaEligibilityState.Eligible ||
            repository.eligibleAccountGeneration.value != oauthManager.accountGeneration.value)) return null
        return try {
            ApkInstaller.install(context, apk).also { result ->
                if (result == InstallResult.PermissionRequired) _state.update {
                    it.copy(error = "请在系统设置中允许本应用安装未知来源应用，然后再次点击安装")
                }
            }
        } catch (_: Exception) {
            _state.update { it.copy(error = "无法打开系统安装器") }
            null
        }
    }
}

private fun updateErrorMessage(error: Exception, channel: String): String = when (error) {
    is ChannelNotAllowedException -> "当前账号没有 ${channel.uppercase()} 通道资格"
    is InvalidInvitationException -> "邀请码无效或当前不可用，请重新输入"
    is AccountSessionException.SignedOut -> "请先登录 CNB 账号"
    is AccountSessionException.ProfileRequired -> "缺少账号资料访问权限，请重新登录并授权"
    is AccountSessionException.Unsupported -> "账号资格服务暂不支持此功能，请稍后重试或检查 Release 更新"
    is UpdateResourceNotFoundException -> if (channel == "github") "GitHub 通道中找不到可用的发布记录" else "CNB 通道中找不到可用的发布记录"
    is UpdateServiceHttpException -> "${if (channel == "github") "GitHub" else "CNB"} 更新源请求失败（HTTP ${error.statusCode}）"
    is GithubUpdateHttpException -> "GitHub 更新源请求失败（HTTP ${error.statusCode}）"
    is retrofit2.HttpException -> "${if (channel == "github") "GitHub" else "CNB"} 更新源请求失败（HTTP ${error.code()}）"
    is InvalidUpdateManifestException -> if (channel == "github") "GitHub 通道返回了无效的 APK 信息" else "CNB 通道返回了无效的 APK 信息"
    is IOException -> if (channel == "github") "暂时无法连接 GitHub 更新源" else "暂时无法连接 CNB 更新源"
    else -> "请求失败，请稍后重试"
}

private fun downloadErrorMessage(error: Exception): String = when (error.message) {
    "APK download failed" -> "下载请求失败"
    "APK response was empty" -> "服务器没有返回文件"
    "APK content type mismatch" -> "服务器返回的文件类型不正确"
    "APK size mismatch" -> "文件大小与发布信息不一致"
    "APK exceeded the declared size" -> "文件超过发布信息声明的大小"
    "Downloaded APK checksum mismatch" -> "文件 SHA-256 校验不一致"
    "Downloaded file is not a valid APK" -> "下载内容不是有效 APK"
    "APK package name mismatch" -> "APK 包名不匹配"
    "APK version code mismatch" -> "APK 版本号不匹配"
    "APK signing certificate is missing", "APK signing certificate mismatch" -> "APK 签名证书不匹配"
    "APK download host is not allowed" -> "下载地址不在允许的主机范围内"
    "Invalid APK metadata" -> "更新源返回的 APK 信息无效"
    else -> "请稍后重试"
}

@Suppress("DEPRECATION")
private fun readCurrentCertificates(app: Application): Set<String> {
    val fallback = setOf("50b8a68ded7691bbd6bfca477d3cc222d4a4f48431e83526df139a67c84af0ee")
    return runCatching {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val packageInfo = app.packageManager.getPackageInfo(app.packageName, flags)
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.signingInfo?.apkContentsSigners
        } else {
            packageInfo.signatures
        }
        val certs = signatures.orEmpty().map { signature ->
            MessageDigest.getInstance("SHA-256")
                .digest(signature.toByteArray())
                .joinToString("") { "%02x".format(it).lowercase(Locale.ROOT) }
        }.toSet()
        certs.ifEmpty { fallback }
    }.getOrDefault(fallback)
}
