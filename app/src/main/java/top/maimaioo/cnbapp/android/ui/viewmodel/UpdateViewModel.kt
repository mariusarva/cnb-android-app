package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.UpdateInfo
import top.maimaioo.cnbapp.android.repository.AlphaEligibilityState
import top.maimaioo.cnbapp.android.repository.ChannelNotAllowedException
import top.maimaioo.cnbapp.android.repository.InvalidInvitationException
import top.maimaioo.cnbapp.android.repository.InvalidUpdateManifestException
import top.maimaioo.cnbapp.android.repository.RateLimitedException
import top.maimaioo.cnbapp.android.repository.UpdateCheckResult
import top.maimaioo.cnbapp.android.repository.UpdateResourceNotFoundException
import top.maimaioo.cnbapp.android.repository.UpdateServiceHttpException
import top.maimaioo.cnbapp.android.update.ApkDownloader
import top.maimaioo.cnbapp.android.update.ApkInstaller
import top.maimaioo.cnbapp.android.update.InstallResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

data class UpdateUiState(
    val currentVersionName: String = BuildConfig.VERSION_NAME,
    val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Int = 0,
    val selectedChannel: String = "release",
    val eligibleChannels: Set<String> = emptySet(),
    val alphaEligibility: AlphaEligibilityState = AlphaEligibilityState.NotRequired,
    val update: UpdateInfo? = null,
    val downloaded: Boolean = false,
    val upToDate: Boolean = false,
    val retryAfterSeconds: Long = 0L,
    val error: String? = null,
)

class UpdateViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = (app as CNBApplication).updateRepository
    private val downloader = ApkDownloader(app)
    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()
    private var downloadedApk: File? = null
    private var retryUntilMillis = 0L
    private var retryCountdownJob: Job? = null

    init {
        if (BuildConfig.CNB_UPDATE_CHANNEL == "alpha") {
            viewModelScope.launch {
                var initialCheckStarted = false
                repository.alphaEligibility.collect { eligibility ->
                    val eligibleChannels = when (eligibility) {
                        AlphaEligibilityState.Eligible -> setOf("release", "alpha")
                        AlphaEligibilityState.Ineligible,
                        AlphaEligibilityState.Unavailable,
                        is AlphaEligibilityState.RateLimited -> setOf("release")
                        else -> _state.value.eligibleChannels
                    }
                    _state.update {
                        it.copy(
                            alphaEligibility = eligibility,
                            eligibleChannels = eligibleChannels,
                        )
                    }

                    if (initialCheckStarted) return@collect
                    when (eligibility) {
                        AlphaEligibilityState.Eligible -> {
                            initialCheckStarted = true
                            checkForUpdates("alpha")
                        }
                        AlphaEligibilityState.Ineligible -> {
                            initialCheckStarted = true
                            checkForUpdates("release")
                        }
                        AlphaEligibilityState.Unavailable -> {
                            initialCheckStarted = true
                            checkForUpdates("release")
                        }
                        is AlphaEligibilityState.RateLimited -> {
                            initialCheckStarted = true
                            checkForUpdates("release")
                            startRetryCountdown(eligibility.retryAfterSeconds)
                        }
                        else -> Unit
                    }
                }
            }
        } else {
            checkForUpdates("release")
        }
    }

    fun selectChannel(channel: String) {
        if (channel !in setOf("release", "alpha")) return
        if (_state.value.isChecking || _state.value.isDownloading || _state.value.update?.required == true) return
        _state.update {
            it.copy(
                selectedChannel = channel,
                error = null,
                update = null,
                upToDate = false,
                downloaded = false,
            )
        }
        downloadedApk?.delete()
        downloadedApk = null
        if (channel in _state.value.eligibleChannels) {
            checkForUpdates(channel)
        } else {
            _state.update {
                it.copy(error = if (channel == "alpha") "Alpha 通道需要先登记邀请码" else "当前安装实例无法使用 Release 通道")
            }
        }
    }

    fun checkForUpdates(channel: String = _state.value.selectedChannel, invitationCode: String? = null) {
        if (_state.value.isChecking || _state.value.isDownloading || _state.value.retryAfterSeconds > 0L) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    isChecking = true,
                    error = null,
                    update = null,
                    downloaded = false,
                    upToDate = false,
                    selectedChannel = channel,
                )
            }
            downloadedApk?.delete()
            downloadedApk = null
            try {
                when (val result = repository.check(channel, invitationCode)) {
                    is UpdateCheckResult.Available -> {
                        _state.update {
                            it.copy(
                                isChecking = false,
                                selectedChannel = result.update.channel,
                                eligibleChannels = result.eligibleChannels,
                                update = result.update,
                            )
                        }
                    }
                    is UpdateCheckResult.UpToDate -> {
                        _state.update {
                            it.copy(
                                isChecking = false,
                                selectedChannel = result.channel,
                                eligibleChannels = result.eligibleChannels,
                                upToDate = true,
                            )
                        }
                    }
                }
            } catch (error: ChannelNotAllowedException) {
                _state.update {
                    it.copy(
                        isChecking = false,
                        eligibleChannels = error.eligibleChannels.ifEmpty { it.eligibleChannels },
                        error = "当前安装实例没有 ${channel.uppercase()} 通道资格，请登记邀请码",
                    )
                }
            } catch (_: InvalidInvitationException) {
                _state.update { it.copy(isChecking = false, error = "邀请码无效或当前不可用，请重新输入") }
            } catch (error: RateLimitedException) {
                startRetryCountdown(error.retryAfterSeconds)
            } catch (error: UpdateResourceNotFoundException) {
                _state.update {
                    it.copy(isChecking = false, error = "更新服务中找不到 ${error.channel.uppercase()} 通道的发布记录")
                }
            } catch (error: UpdateServiceHttpException) {
                val code = error.errorCode?.let { " $it" }.orEmpty()
                _state.update {
                    it.copy(isChecking = false, error = "更新服务请求失败（HTTP ${error.statusCode}$code）")
                }
            } catch (_: InvalidUpdateManifestException) {
                _state.update { it.copy(isChecking = false, error = "更新服务返回了无效的 APK 信息") }
            } catch (_: IOException) {
                _state.update { it.copy(isChecking = false, error = "暂时无法连接更新服务") }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _state.update { it.copy(isChecking = false, error = "检查更新失败") }
            }
        }
    }

    fun retryAlphaEligibility() {
        if (BuildConfig.CNB_UPDATE_CHANNEL != "alpha" ||
            _state.value.isChecking || _state.value.isDownloading ||
            _state.value.retryAfterSeconds > 0L
        ) return

        viewModelScope.launch {
            repository.verifyAlphaEligibility(force = true)
            when (val eligibility = repository.alphaEligibility.value) {
                AlphaEligibilityState.Eligible -> checkForUpdates("alpha")
                AlphaEligibilityState.Ineligible -> checkForUpdates("release")
                is AlphaEligibilityState.RateLimited -> startRetryCountdown(eligibility.retryAfterSeconds)
                else -> Unit
            }
        }
    }

    fun downloadUpdate() {
        val update = _state.value.update ?: return
        if (_state.value.isDownloading) return
        viewModelScope.launch {
            _state.update { it.copy(isDownloading = true, downloadProgress = 0, error = null) }
            try {
                downloadedApk = downloader.download(update) { downloaded, total ->
                    val progress = if (total > 0L) {
                        ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                    } else {
                        0
                    }
                    _state.update { it.copy(downloadProgress = progress) }
                }
                _state.update { it.copy(isDownloading = false, downloadProgress = 100, downloaded = true) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                downloadedApk = null
                _state.update {
                    it.copy(
                        isDownloading = false,
                        error = "下载或校验 APK 失败：${downloadErrorMessage(error)}",
                    )
                }
            }
        }
    }

    private fun startRetryCountdown(seconds: Long) {
        retryUntilMillis = System.currentTimeMillis() + seconds * 1_000L
        retryCountdownJob?.cancel()
        retryCountdownJob = viewModelScope.launch {
            while (true) {
                val remaining = ((retryUntilMillis - System.currentTimeMillis() + 999L) / 1_000L)
                    .coerceAtLeast(0L)
                _state.update {
                    it.copy(
                        isChecking = false,
                        retryAfterSeconds = remaining,
                        error = if (remaining > 0L) "请求过于频繁，请在 ${remaining} 秒后重试" else null,
                    )
                }
                if (remaining == 0L) break
                delay(1_000L)
            }
        }
    }

    fun install(context: Context): InstallResult? {
        val apk = downloadedApk ?: return null
        return try {
            val installResult = ApkInstaller.install(context, apk)
            when (installResult) {
                InstallResult.PermissionRequired -> {
                    _state.update { it.copy(error = "请在系统设置中允许本应用安装未知来源应用，然后再次点击安装") }
                }
                InstallResult.Started -> Unit
            }
            installResult
        } catch (_: Exception) {
            _state.update { it.copy(error = "无法打开系统安装器") }
            null
        }
    }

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
    "Invalid APK metadata" -> "更新服务返回的 APK 信息无效"
    else -> "请稍后重试"
}
