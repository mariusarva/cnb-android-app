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
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.network.ApiClient
import top.maimaioo.cnbapp.android.network.UpdateApiClient
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import top.maimaioo.cnbapp.android.repository.NpcCatalogPreloader
import top.maimaioo.cnbapp.android.repository.SharedPreferencesNpcSettingsCache
import top.maimaioo.cnbapp.android.repository.UpdateRepository
import top.maimaioo.cnbapp.android.ui.components.NpcAvatarPrefetcher
import top.maimaioo.cnbapp.android.ui.components.npcRoleAvatarUrls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * CNB 应用入口。
 * 负责初始化全局单例（网络层与加密令牌存储）。
 */
class CNBApplication : Application(), ImageLoaderFactory {

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val npcAvatarPrefetcher by lazy { NpcAvatarPrefetcher(this, imageLoader, applicationScope) }
    private val npcCatalogPreloader by lazy {
        NpcCatalogPreloader(
            applicationScope,
            apiRepository.npcCatalog.state,
            loadCatalog = { force -> apiRepository.npcCatalog.load(force) },
            preloadEntries = { entries -> preloadNpcAvatars(npcRoleAvatarUrls(entries)) },
        )
    }

    fun startNpcPreloading() {
        if (tokenStore.isLoggedIn) npcCatalogPreloader.start()
    }

    fun stopNpcPreloading() {
        npcCatalogPreloader.stop()
    }

    fun refreshNpcCatalog(force: Boolean = false) {
        if (tokenStore.isLoggedIn) npcCatalogPreloader.refresh(force)
    }

    fun preloadNpcAvatars(urls: List<String>) {
        npcAvatarPrefetcher.enqueue(urls)
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(0.15)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("coil_image_cache"))
                .maxSizeBytes(48L * 1024 * 1024)
                .build()
        }
        .components {
            add(SvgDecoder.Factory())
        }
        .build()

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
        AppDiagnostics.record(
            "app",
            "启动 ${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}); OAuth mode=${BuildConfig.CNB_OAUTH_MODE}",
        )
        tokenStore = TokenStore(this)
        installationIdStore = InstallationIdStore(this)
        oauthManager = OAuthManager(
            credentialStore = tokenStore,
            installationIdProvider = installationIdStore,
        )
        apiRepository = CNBApiRepository(
            ApiClient.create(tokenStore, oauthManager),
            SharedPreferencesNpcSettingsCache(this),
        )
        updateRepository = UpdateRepository(
            api = UpdateApiClient.create(),
            installationIdProvider = installationIdStore,
            alphaInvitationProvider = installationIdStore,
        )
        if (BuildConfig.CNB_UPDATE_CHANNEL == "alpha") {
            applicationScope.launch { updateRepository.verifyAlphaEligibility() }
        }
    }

    companion object {
        lateinit var instance: CNBApplication
            private set
    }
}
