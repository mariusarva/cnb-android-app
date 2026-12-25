import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// 构建期注入的公开配置。
//
// OAuth 模式可以显式选择；缺省为 Broker：APK 不配置 CNB client_id，
// AuthService 在服务端持有 CNB 应用凭据。只有 CNB 明确登记为
// token_endpoint_auth_method=none 时，才允许构建 public_client 版本。
val cnbOAuthModeValue = providers.gradleProperty("CNB_OAUTH_MODE")
    .orElse(providers.environmentVariable("CNB_OAUTH_MODE"))
    .orNull
val cnbOAuthAuthStyle = providers.gradleProperty("CNB_OAUTH_AUTH_STYLE")
    .orElse(providers.environmentVariable("CNB_OAUTH_AUTH_STYLE"))
    .orNull
val cnbOAuthModeInput = (cnbOAuthModeValue ?: when (cnbOAuthAuthStyle?.trim()?.lowercase()) {
    "none" -> "public_client"
    "basic", "body" -> "broker"
    else -> "broker"
}).trim().lowercase()
val cnbOAuthMode = when (cnbOAuthModeInput) {
    "broker", "auth_service", "authservice" -> "broker"
    "public", "public_client", "none" -> "public_client"
    else -> throw GradleException("CNB_OAUTH_MODE 必须是 broker 或 public_client")
}
require(cnbOAuthMode == "broker" || cnbOAuthMode == "public_client") {
    "CNB_OAUTH_MODE 必须是 broker 或 public_client"
}

// 仅解析依赖（如 .cnb/Dockerfile 的镜像预热、IDE 的 Gradle Sync）不需要 client_id，
// 此时允许显式声明跳过校验，避免把校验误伤到不产出 APK 的调用上。
// 打包 APK 时绝不允许设置这个开关——verify-apk.sh 会兜底拦截。
val skipClientIdCheck = providers.gradleProperty("cnbSkipOAuthClientIdCheck")
    .orElse(providers.environmentVariable("CNB_SKIP_OAUTH_CLIENT_ID_CHECK"))
    .orNull
    ?.equals("true", ignoreCase = true)
    ?: false

// 依赖预热只需要完成 Gradle 配置，不会产出 APK；Dockerfile 可在该阶段使用
// 缓存占位值。实际 CI 打包必须由共享配置仓库注入 APP_ID。
val skipBuildConfigValidation = providers.gradleProperty("cnbSkipBuildConfigValidation")
    .orElse(providers.environmentVariable("CNB_SKIP_BUILD_CONFIG_VALIDATION"))
    .orNull
    ?.equals("true", ignoreCase = true)
    ?: false

val configuredCnbAppId = providers.gradleProperty("CNB_APP_ID")
    .orElse(providers.environmentVariable("CNB_APP_ID"))
    .orNull
    ?.trim()
    ?.takeIf { it.isNotBlank() }
    ?: if (skipBuildConfigValidation) "build-cache-placeholder" else throw GradleException(
        "必须注入 CNB_APP_ID（共享配置仓库中的 APP_ID），实际 APK 构建不允许缺少 App ID",
    )
require(configuredCnbAppId.matches(Regex("[A-Za-z0-9._-]+"))) {
    "CNB_APP_ID 只能包含字母、数字、点、下划线和连字符"
}

val configuredCnbOAuthClientId = providers.gradleProperty("CNB_OAUTH_CLIENT_ID")
    .orElse(providers.environmentVariable("CNB_OAUTH_CLIENT_ID"))
    .orNull
    ?.takeIf { it.isNotBlank() }
    ?: ""

// Broker APK 永远不配置 CNB client_id，即使构建环境残留了 public-client 配置。
// 只有显式选择 public_client 时才把公开 client_id 写入 BuildConfig。
val cnbOAuthClientId = if (cnbOAuthMode == "public_client") {
    configuredCnbOAuthClientId
} else {
    ""
}

if (cnbOAuthMode == "public_client") {
    if (!skipClientIdCheck) {
        require(cnbOAuthClientId.isNotBlank()) {
            "public_client 模式必须注入公开 CNB_OAUTH_CLIENT_ID；Broker 模式不需要它"
        }
    }
}

logger.lifecycle("CNB OAuth build mode: $cnbOAuthMode")

val alphaApiDiagnosticsEnabled = providers.gradleProperty("CNB_ALPHA_API_DIAGNOSTICS")
    .map { value -> value.toBooleanStrict() }
    .orElse(false)

// 仅使用公开提交号定位对应的混淆映射；本地构建未注入时明确记为 local。
val cnbBuildCommit = providers.gradleProperty("CNB_BUILD_COMMIT")
    .orElse(providers.environmentVariable("CNB_COMMIT"))
    .orElse(providers.environmentVariable("CNB_COMMIT_SHA"))
    .orElse("local")
    .get().takeIf { it.matches(Regex("[0-9a-fA-F]{7,64}")) } ?: "local"

// 新版只接受统一服务地址，不读取旧授权/更新变量，也不回退旧域名。
val rawCnbAppServiceBaseUrl = providers.gradleProperty("CNB_APP_SERVICE_BASE_URL")
    .orElse(providers.environmentVariable("CNB_APP_SERVICE_BASE_URL"))
    .orElse(providers.environmentVariable("APP_SERVICE_BASE_URL"))
    .orNull
    ?.trim()
    ?.takeIf { it.isNotBlank() }
    ?: if (skipBuildConfigValidation) "https://build-cache.invalid/" else throw GradleException(
        "必须注入 CNB_APP_SERVICE_BASE_URL（共享配置 APP_SERVICE_BASE_URL），新版不再读取旧地址变量",
    )
val cnbAppServiceUri = runCatching { URI(rawCnbAppServiceBaseUrl) }.getOrElse {
    throw GradleException("CNB_APP_SERVICE_BASE_URL 不是有效的 HTTPS 基础地址", it)
}
require(cnbAppServiceUri.scheme == "https" &&
    !cnbAppServiceUri.host.isNullOrBlank() && cnbAppServiceUri.rawUserInfo == null &&
    cnbAppServiceUri.rawQuery == null && cnbAppServiceUri.rawFragment == null
) {
    "CNB_APP_SERVICE_BASE_URL 必须是不含凭据、查询或片段的 HTTPS 基础地址"
}
require(cnbAppServiceUri.host.lowercase().trimEnd('.') != "auth.maimaioo.top") {
    "CNB_APP_SERVICE_BASE_URL 使用了已停用的旧域名，请改用新服务域名"
}
require(skipBuildConfigValidation || cnbAppServiceUri.host.lowercase() != "build-cache.invalid") {
    "CNB_APP_SERVICE_BASE_URL 不能使用依赖预热占位地址"
}
val cnbAppServiceBaseUrl = rawCnbAppServiceBaseUrl.trimEnd('/') + "/"

// CI 的 Debug 和 Release 共用受控密钥仓库注入的固定签名，保证同包名 APK 可以覆盖安装。
// 本地开发未配置这些变量时，Debug 使用 Android 默认 debug keystore，Release 保持未签名；
// CI 的 resolve-build-env.sh 会通过 CNB_REQUIRE_STABLE_SIGNING 强制要求完整配置。
val cnbSigningKeystorePath = providers.gradleProperty("CNB_SIGNING_KEYSTORE_PATH")
    .orElse(providers.environmentVariable("CNB_SIGNING_KEYSTORE_PATH"))
    .orNull
    ?.trim()
    ?.takeIf { it.isNotBlank() }
val cnbSigningStorePassword = providers.gradleProperty("CNB_SIGNING_STORE_PASSWORD")
    .orElse(providers.environmentVariable("CNB_SIGNING_STORE_PASSWORD"))
    .orNull
    ?.takeIf { it.isNotBlank() }
val cnbSigningKeyAlias = providers.gradleProperty("CNB_SIGNING_KEY_ALIAS")
    .orElse(providers.environmentVariable("CNB_SIGNING_KEY_ALIAS"))
    .orNull
    ?.takeIf { it.isNotBlank() }
val cnbSigningKeyPassword = providers.gradleProperty("CNB_SIGNING_KEY_PASSWORD")
    .orElse(providers.environmentVariable("CNB_SIGNING_KEY_PASSWORD"))
    .orNull
    ?.takeIf { it.isNotBlank() }
val cnbRequireStableSigning = providers.gradleProperty("CNB_REQUIRE_STABLE_SIGNING")
    .orElse(providers.environmentVariable("CNB_REQUIRE_STABLE_SIGNING"))
    .orNull
    ?.equals("true", ignoreCase = true)
    ?: false
val cnbHasStableSigning = listOf(
    cnbSigningKeystorePath,
    cnbSigningStorePassword,
    cnbSigningKeyAlias,
    cnbSigningKeyPassword,
).all { it != null }

if (cnbRequireStableSigning) {
    require(cnbHasStableSigning) {
        "CI Debug/Release 构建必须注入完整的固定签名配置；请检查 Android signing secret"
    }
}
require(cnbHasStableSigning || listOf(
    cnbSigningKeystorePath,
    cnbSigningStorePassword,
    cnbSigningKeyAlias,
    cnbSigningKeyPassword,
).all { it == null }) {
    "CNB_SIGNING_* 必须同时提供 keystore、store password、key alias 和 key password"
}

fun String.asBuildConfigString(): String =
    "\"${replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")}\""

val cnbVersionName = providers.gradleProperty("CNB_VERSION_NAME")
    .orElse(providers.environmentVariable("CNB_VERSION_NAME"))
    .orElse("1.0.0")
    .get()
    .trim()
val cnbSemVer = Regex(
    """^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?(?:\+([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?$""",
).matchEntire(cnbVersionName)
    ?: throw GradleException("CNB_VERSION_NAME 必须是标准 SemVer，例如 0.1.15-alpha.1 或 0.1.15")
val cnbUpdateChannel = if (cnbSemVer.groupValues[4].split('.').firstOrNull() == "alpha") {
    "alpha"
} else {
    "release"
}
require(cnbSemVer.groupValues[4]
    .takeIf(String::isNotEmpty)
    ?.split('.')
    ?.all { identifier ->
        !identifier.all(Char::isDigit) || identifier == "0" || !identifier.startsWith('0')
    } != false
) {
    "CNB_VERSION_NAME 的数字 prerelease 标识符不能有前导零"
}

val cnbVersionCode = providers.gradleProperty("CNB_VERSION_CODE")
    .orElse(providers.environmentVariable("CNB_VERSION_CODE"))
    .orElse("1000000")
    .get()
    .toIntOrNull()
    ?: throw GradleException("CNB_VERSION_CODE 必须是 Android 支持范围内的正整数")
require(cnbVersionCode in 1..2_100_000_000) {
    "CNB_VERSION_CODE 必须在 1 到 2100000000 之间"
}

val cnbUpdateDownloadHosts = providers.gradleProperty("CNB_UPDATE_DOWNLOAD_HOSTS")
    .orElse(providers.environmentVariable("CNB_UPDATE_DOWNLOAD_HOSTS"))
    .orElse("cnb.cool,api.cnb.cool,asset.cnb.cool,github.com,release-assets.githubusercontent.com,objects.githubusercontent.com")
    .get()
    .split(',')
    .map(String::trim)
    .filter(String::isNotEmpty)
    .map(String::lowercase)
    .distinct()
require(cnbUpdateDownloadHosts.all {
    it.matches(Regex("^[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?$")) &&
        !it.contains("..")
}) {
    "CNB_UPDATE_DOWNLOAD_HOSTS 必须是逗号分隔的精确主机名，不包含协议、路径或端口"
}

android {
    namespace = "top.maimaioo.cnbapp.android"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "top.maimaioo.cnbapp.android"
        minSdk = 24
        targetSdk = 37
        versionCode = cnbVersionCode
        versionName = cnbVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        buildConfigField("String", "CNB_OAUTH_MODE", cnbOAuthMode.asBuildConfigString())
        buildConfigField("String", "CNB_APP_ID", configuredCnbAppId.asBuildConfigString())
        buildConfigField("String", "CNB_UPDATE_CHANNEL", cnbUpdateChannel.asBuildConfigString())
        buildConfigField("String", "CNB_BUILD_COMMIT", cnbBuildCommit.asBuildConfigString())
        // 仅 public_client 构建会写入公开 client_id；Broker 构建为空。
        buildConfigField("String", "CNB_OAUTH_CLIENT_ID", cnbOAuthClientId.asBuildConfigString())
        // 微信开放平台 AppId
        buildConfigField("String", "WECHAT_APP_ID", "\"${project.findProperty("WECHAT_APP_ID") ?: "YOUR_WECHAT_APP_ID"}\"")
        buildConfigField("String", "CNB_API_BASE_URL", "\"https://api.cnb.cool/\"")
        buildConfigField("String", "CNB_WEB_BASE_URL", "\"https://cnb.cool\"")
        buildConfigField("String", "CNB_APP_SERVICE_BASE_URL", cnbAppServiceBaseUrl.asBuildConfigString())
        buildConfigField(
            "boolean",
            "CNB_ALPHA_API_DIAGNOSTICS",
            (alphaApiDiagnosticsEnabled.get() && cnbUpdateChannel == "alpha").toString(),
        )
        buildConfigField(
            "String",
            "CNB_UPDATE_DOWNLOAD_HOSTS",
            cnbUpdateDownloadHosts.joinToString(",").asBuildConfigString(),
        )
    }

    signingConfigs {
        if (cnbHasStableSigning) {
            create("ciStable") {
                storeFile = file(cnbSigningKeystorePath!!)
                storePassword = cnbSigningStorePassword
                keyAlias = cnbSigningKeyAlias
                keyPassword = cnbSigningKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            manifestPlaceholders["diagnosticsEnabled"] = "true"
            if (cnbHasStableSigning) {
                signingConfig = signingConfigs.getByName("ciStable")
            }
        }
        release {
            manifestPlaceholders["diagnosticsEnabled"] = (alphaApiDiagnosticsEnabled.get() && cnbUpdateChannel == "alpha").toString()
            signingConfig = if (cnbHasStableSigning) {
                signingConfigs.getByName("ciStable")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions {
            jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // AndroidX 核心
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")

    // Compose
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-text-google-fonts")

    // Miuix（Compose Multiplatform）UI：与 androidx compose 1.13.1 同代
    implementation("androidx.navigationevent:navigationevent-compose:1.2.0")
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.5-rc06")
    // 玻璃质感 + 模糊底层（与 miuix-ui 同版本 rc06）
    implementation("top.yukonga.miuix.kmp:miuix-glass-android:0.9.5-rc06")
    implementation("top.yukonga.miuix.kmp:miuix-blur-android:0.9.5-rc06")
    constraints {
        implementation("androidx.compose.material3:material3-window-size-class:1.5.0")
    }

    // 导航
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // 网络
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-kotlinx-serialization:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // 序列化
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.1")
    implementation("org.yaml:snakeyaml:2.3")

    // 协程
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // 图片加载
    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("io.coil-kt:coil-svg:2.6.0")

    // CommonMark 与常用 GFM 扩展；各业务页面共用同一套原生渲染。
    implementation("org.commonmark:commonmark:0.22.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.22.0")
    implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.22.0")
    implementation("org.commonmark:commonmark-ext-task-list-items:0.22.0")
    // 仅解析 CNB 生成的图片/附件 HTML 标签，不使用 WebView 执行 HTML。
    implementation("org.jsoup:jsoup:1.18.3")

    // 安全存储令牌
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("com.google.errorprone:error_prone_annotations:2.27.1")

    // 微信 SDK 暂保留供后续服务端绑定接入，当前应用不开放微信登录入口
    implementation("com.tencent.mm.opensdk:wechat-sdk-android:6.8.0")

    // 测试
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
