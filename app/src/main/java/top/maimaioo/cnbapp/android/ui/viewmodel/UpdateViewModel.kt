package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.UpdateInfo
import top.maimaioo.cnbapp.android.repository.InvalidUpdateManifestException
import top.maimaioo.cnbapp.android.repository.UpdateAccessRequiredException
import top.maimaioo.cnbapp.android.repository.UpdateCheckResult
import top.maimaioo.cnbapp.android.update.ApkDownloader
import top.maimaioo.cnbapp.android.update.ApkInstaller
import top.maimaioo.cnbapp.android.update.InstallResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

data class UpdateUiState(
    val currentVersionName: String = BuildConfig.VERSION_NAME,
    val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Int = 0,
    val channel: String = "stable",
    val update: UpdateInfo? = null,
    val downloaded: Boolean = false,
    val hasGrant: Boolean = false,
    val upToDate: Boolean = false,
    val error: String? = null,
)

class UpdateViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = (app as CNBApplication).updateRepository
    private val downloader = ApkDownloader(app)
    private val _state = MutableStateFlow(UpdateUiState(hasGrant = repository.hasGrant()))
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()
    private var latestUpdate: UpdateInfo? = null
    private var downloadedApk: File? = null

    init {
        checkForUpdates()
    }

    fun checkForUpdates(inviteCode: String? = null) {
        if (_state.value.isChecking || _state.value.isDownloading) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    isChecking = true,
                    error = null,
                    update = null,
                    downloaded = false,
                    upToDate = false,
                    hasGrant = repository.hasGrant(),
                )
            }
            latestUpdate = null
            downloadedApk = null
            try {
                when (val result = repository.check(inviteCode)) {
                    is UpdateCheckResult.Available -> {
                        latestUpdate = result.update
                        _state.update {
                            it.copy(
                                isChecking = false,
                                channel = result.update.channel,
                                update = result.update,
                                hasGrant = repository.hasGrant(),
                            )
                        }
                    }
                    is UpdateCheckResult.UpToDate -> {
                        _state.update {
                            it.copy(
                                isChecking = false,
                                channel = result.channel,
                                upToDate = true,
                                hasGrant = repository.hasGrant(),
                            )
                        }
                    }
                }
            } catch (_: UpdateAccessRequiredException) {
                _state.update {
                    it.copy(
                        isChecking = false,
                        hasGrant = false,
                        error = if (inviteCode.isNullOrBlank()) {
                            "Alpha / Debug 授权已过期，请重新输入邀请码"
                        } else {
                            "邀请码无效或已过期"
                        },
                    )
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

    fun downloadUpdate() {
        val update = latestUpdate ?: return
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
            } catch (_: Exception) {
                downloadedApk = null
                _state.update { it.copy(isDownloading = false, error = "下载或校验 APK 失败") }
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

    fun clearGrant() {
        repository.clearGrant()
        latestUpdate = null
        downloadedApk = null
        _state.update { it.copy(hasGrant = false, update = null, downloaded = false) }
        checkForUpdates()
    }
}
