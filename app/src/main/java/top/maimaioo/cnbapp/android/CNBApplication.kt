package top.maimaioo.cnbapp.android

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.SvgDecoder
import coil.disk.DiskCache
import coil.imageLoader
import coil.memory.MemoryCache
import top.maimaioo.cnbapp.android.auth.InstallationIdStore
import top.maimaioo.cnbapp.android.auth.OAuthManager
import top.maimaioo.cnbapp.android.data.local.TokenStore
import top.maimaioo.cnbapp.android.data.local.EncryptedPullRequestPageStore
import top.maimaioo.cnbapp.android.data.local.UserProfileCache
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticResult
import top.maimaioo.cnbapp.android.diagnostics.RuntimeDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.diagnosticName
import top.maimaioo.cnbapp.android.network.ApiClient
import top.maimaioo.cnbapp.android.network.UpdateApiClient
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import top.maimaioo.cnbapp.android.repository.NpcCatalogPreloader
import top.maimaioo.cnbapp.android.repository.SharedPreferencesNpcSettingsCache
import top.maimaioo.cnbapp.android.repository.UpdateRepository
import top.maimaioo.cnbapp.android.repository.AlphaEligibilityState
import top.maimaioo.cnbapp.android.ui.components.NpcAvatarPrefetcher
import top.maimaioo.cnbapp.android.ui.components.NpcAvatarCachePolicy
import top.maimaioo.cnbapp.android.ui.components.npcRoleAvatarUrls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect

/**
 * CNB 应用入口。
 * 负责初始化全局单例（网络层与加密令牌存储）。
 */
class CNBApplication : Application(), ImageLoaderFactory {

    val homePreferences by lazy {
        top.maimaioo.cnbapp.android.data.local.HomePreferences(
            top.maimaioo.cnbapp.android.data.local.EncryptedHomePreferencesStorage(this),
        )
    }
    val homeSyncClient by lazy {
        top.maimaioo.cnbapp.android.network.HomeSyncClient(oauthManager, installationIdStore)
    }

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 公开 NPC 图片按本地缓存复用；进程重启后也能读取 no-cache 响应已保存的图片。 */
    val npcAvatarImageLoader by lazy { imageLoader.newBuilder().respectCacheHeaders(false).build() }
    val contentImageLoader by lazy {
        imageLoader.newBuilder().okHttpClient(ApiClient.createContentHttpClient(tokenStore, oauthManager)).build()
    }
    val commentAttachmentUploader by lazy {
        top.maimaioo.cnbapp.android.repository.CommentAttachmentUploader(
            apiRepository, accountGeneration = { oauthManager.accountGeneration.value },
        )
    }
    internal val npcAvatarCachePolicy by lazy { NpcAvatarCachePolicy(this) }
    private val npcAvatarPrefetcher by lazy {
        NpcAvatarPrefetcher(this, npcAvatarImageLoader, applicationScope, npcAvatarCachePolicy)
    }
    private val npcCatalogPreloader by lazy {
        NpcCatalogPreloader(
            applicationScope,
            apiRepository.npcCatalog.state,
            loadCatalog = { force -> apiRepository.npcCatalog.load(force) },
            preloadEntries = { entries ->
                npcAvatarCachePolicy.updateCatalog(entries)
                preloadNpcAvatars(npcRoleAvatarUrls(entries))
            },
        )
    }

    fun startNpcPreloading() {
        if (canUseAccountFeatures()) npcCatalogPreloader.start()
    }

    fun stopNpcPreloading() {
        npcCatalogPreloader.stop()
        npcAvatarPrefetcher.stop()
    }

    fun refreshNpcCatalog(force: Boolean = false) {
        if (canUseAccountFeatures()) npcCatalogPreloader.refresh(force)
    }

    fun preloadNpcAvatars(urls: List<String>) {
        if (canUseAccountFeatures()) npcAvatarPrefetcher.enqueue(urls)
    }

    /** Alpha 的后台业务加载与主界面共用当前账号的服务端资格。 */
    private fun canUseAccountFeatures(): Boolean = tokenStore.isLoggedIn &&
        (BuildConfig.CNB_UPDATE_CHANNEL != "alpha" ||
            (updateRepository.alphaEligibility.value == AlphaEligibilityState.Eligible &&
                updateRepository.eligibleAccountGeneration.value == oauthManager.accountGeneration.value))

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(0.15)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(avatarCacheDirectory())
                .maxSizeBytes(48L * 1024 * 1024)
                .build()
        }
        .components {
            add(SvgDecoder.Factory())
        }
        .build()

    /** 覆盖更新保留固定目录；原目录原子迁移失败时继续复用旧缓存，避免重新下载。 */
    private fun avatarCacheDirectory(): java.io.File {
        val persistentDirectory = filesDir.resolve("coil_image_cache")
        val legacyDirectory = cacheDir.resolve("coil_image_cache")
        if (persistentDirectory.exists() || !legacyDirectory.isDirectory) return persistentDirectory
        val migrated = runCatching { legacyDirectory.renameTo(persistentDirectory) }.getOrDefault(false)
        AppDiagnostics.record(
            "avatar",
            "头像缓存目录迁移 ${if (migrated) "成功 storage=files" else "暂不可用 storage=legacy"}",
            if (migrated) DiagnosticLevel.INFO else DiagnosticLevel.WARN,
            result = if (migrated) DiagnosticResult.SUCCESS else DiagnosticResult.FAILURE,
        )
        return if (migrated) persistentDirectory else legacyDirectory
    }

    lateinit var tokenStore: TokenStore
        private set

    lateinit var installationIdStore: InstallationIdStore
        private set

    lateinit var oauthManager: OAuthManager
        private set

    lateinit var apiRepository: CNBApiRepository
        private set

    lateinit var updateRepository: UpdateRepository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        runCatching {
            AppDiagnostics.initialize(this)
            RuntimeDiagnostics.install(this)
        }.onFailure {
            AppDiagnostics.record("diagnostics", "initialization_failed=true", DiagnosticLevel.WARN, error = it)
        }
        AppDiagnostics.record(
            "app",
            "启动 ${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}); OAuth mode=${BuildConfig.CNB_OAUTH_MODE} commit=${BuildConfig.CNB_BUILD_COMMIT}",
        )
        tokenStore = TokenStore(this)
        installationIdStore = InstallationIdStore(this)
        // 旧邀请码不能证明当前账号身份；只保留清理逻辑，不参与启动或更新检查。
        installationIdStore.clearAlphaInvitation()
        oauthManager = OAuthManager(
            credentialStore = tokenStore,
            installationIdProvider = installationIdStore,
        )
        val profileCache = UserProfileCache(tokenStore)
        apiRepository = CNBApiRepository(
            ApiClient.create(tokenStore, oauthManager),
            SharedPreferencesNpcSettingsCache(this),
            EncryptedPullRequestPageStore(this) { profileCache.cachedUser() },
        )
        updateRepository = UpdateRepository(
            api = UpdateApiClient.create(),
            installationIdProvider = installationIdStore,
            accountSessionProvider = oauthManager,
        )
        applicationScope.launch {
            var previousGeneration = oauthManager.accountGeneration.value
            var previousEligibility: String? = null
            combine(
                oauthManager.accountGeneration,
                updateRepository.alphaEligibility,
                updateRepository.eligibleAccountGeneration,
            ) { generation, _, _ -> generation }.collect { generation ->
                val eligibility = updateRepository.alphaEligibility.value.diagnosticName()
                if (eligibility != previousEligibility || generation != previousGeneration) {
                    AppDiagnostics.record("account", "generation=$generation logged_in=${oauthManager.isLoggedIn} eligibility=$eligibility")
                    previousEligibility = eligibility
                }
                if (generation != previousGeneration) {
                    previousGeneration = generation
                    stopNpcPreloading()
                    updateRepository.resetAccount()
                }
                if (canUseAccountFeatures()) startNpcPreloading() else stopNpcPreloading()
            }
        }
    }

    companion object {
        lateinit var instance: CNBApplication
            private set
    }
}
