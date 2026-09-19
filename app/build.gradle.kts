import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// 构建期注入的公开配置。CNB_OAUTH_CLIENT_ID 会随 public client APK 发布，
// 但必须由环境/密钥仓库注入；缺失时不再静默回退占位符，否则会产出无法登录的 APK。
val placeholderClientId = "YOUR_CLIENT_ID"

// 仅解析依赖（如 .cnb/Dockerfile 的镜像预热、IDE 的 Gradle Sync）不需要 client_id，
// 此时允许显式声明跳过校验，避免把校验误伤到不产出 APK 的调用上。
// 打包 APK 时绝不允许设置这个开关——verify-apk.sh 会兜底拦截。
val skipClientIdCheck = providers.gradleProperty("cnbSkipOAuthClientIdCheck")
    .orElse(providers.environmentVariable("CNB_SKIP_OAUTH_CLIENT_ID_CHECK"))
    .orNull
    ?.equals("true", ignoreCase = true)
    ?: false

val cnbOAuthClientId = providers.gradleProperty("CNB_OAUTH_CLIENT_ID")
    .orElse(providers.environmentVariable("CNB_OAUTH_CLIENT_ID"))
    .orNull
    ?.takeIf { it.isNotBlank() }
    ?: run {
        if (skipClientIdCheck) placeholderClientId
        else throw GradleException(
            "CNB_OAUTH_CLIENT_ID 未注入：请在 CI 密钥仓库 env.cnbapp.yml 中配置，" +
                "或本地使用 -PCNB_OAUTH_CLIENT_ID=... / 同名环境变量。",
        )
    }

if (!skipClientIdCheck) {
    require(cnbOAuthClientId != placeholderClientId) {
        "CNB_OAUTH_CLIENT_ID 不能是占位符 $placeholderClientId，请注入真实 client_id"
    }
}
val cnbOAuthRedirectUri = providers.gradleProperty("CNB_OAUTH_REDIRECT_URI")
    .orElse(providers.environmentVariable("CNB_OAUTH_REDIRECT_URI"))
    .getOrElse("top.maimaioo.cnbapp.android://oauth/callback")
val parsedCnbOAuthRedirectUri = runCatching { URI(cnbOAuthRedirectUri) }
    .getOrElse { throw GradleException("CNB_OAUTH_REDIRECT_URI must be an absolute URI") }
require(
    parsedCnbOAuthRedirectUri.isAbsolute &&
        !parsedCnbOAuthRedirectUri.scheme.isNullOrBlank() &&
        !parsedCnbOAuthRedirectUri.host.isNullOrBlank() &&
        parsedCnbOAuthRedirectUri.rawPath == "/callback" &&
        parsedCnbOAuthRedirectUri.rawUserInfo == null &&
        parsedCnbOAuthRedirectUri.port == -1 &&
        parsedCnbOAuthRedirectUri.rawQuery == null &&
        parsedCnbOAuthRedirectUri.rawFragment == null
) { "CNB_OAUTH_REDIRECT_URI must have a scheme, host, and /callback path only" }

val cnbUpdateApiBaseUrl = providers.gradleProperty("CNB_UPDATE_API_BASE_URL")
    .orElse(providers.environmentVariable("CNB_UPDATE_API_BASE_URL"))
    .getOrElse("https://auth.maimaioo.top/")
fun String.asBuildConfigString(): String =
    "\"${replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")}\""
require(cnbUpdateApiBaseUrl.endsWith('/')) {
    "CNB_UPDATE_API_BASE_URL must end with / for Retrofit"
}
android {
    namespace = "top.maimaioo.cnbapp.android"
    compileSdk = 34

    defaultConfig {
        applicationId = "top.maimaioo.cnbapp.android"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        manifestPlaceholders["cnbOAuthRedirectScheme"] = parsedCnbOAuthRedirectUri.scheme
        manifestPlaceholders["cnbOAuthRedirectHost"] = parsedCnbOAuthRedirectUri.host
        manifestPlaceholders["cnbOAuthRedirectPath"] = parsedCnbOAuthRedirectUri.rawPath

        // 可通过 -P 参数或同名环境变量注入；client_id 会随 public client APK 发布。
        // 编译期即写入 BuildConfig，并在生成 BuildConfig 前再次校验，避免占位符进包。
        buildConfigField("String", "CNB_OAUTH_CLIENT_ID", cnbOAuthClientId.asBuildConfigString())
        buildConfigField("String", "CNB_OAUTH_REDIRECT_URI", cnbOAuthRedirectUri.asBuildConfigString())
        // 微信开放平台 AppId
        buildConfigField("String", "WECHAT_APP_ID", "\"${project.findProperty("WECHAT_APP_ID") ?: "YOUR_WECHAT_APP_ID"}\"")
        buildConfigField("String", "CNB_API_BASE_URL", "\"https://api.cnb.cool\"")
        buildConfigField("String", "CNB_WEB_BASE_URL", "\"https://cnb.cool\"")
        buildConfigField("String", "CNB_UPDATE_API_BASE_URL", cnbUpdateApiBaseUrl.asBuildConfigString())
    }

    buildTypes {
        release {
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
    kotlinOptions {
        jvmTarget = "17"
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
    val composeBom = platform("androidx.compose:compose-bom:2024.08.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-text-google-fonts")

    // 导航
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // 网络
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-kotlinx-serialization:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

    // 序列化
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.1")

    // 协程
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // 图片加载
    implementation("io.coil-kt:coil-compose:2.6.0")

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
