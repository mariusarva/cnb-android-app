// 依赖仓库统一在此声明。
//
// 背景：CNB 公共构建节点访问 repo.maven.apache.org 时频繁返回 429（Too Many Requests），
// 官方源放在前面时，Gradle 会先把 POM 解析到官方源并缓存"源归属"，
// 随后下载 JAR 时仍走被限流的官方源并直接失败，无法自动降级到镜像。
// 因此这里把可用性稳定的国内镜像放在前面，官方源作为末尾兜底。
// 镜像顺序：腾讯云 > 阿里云 > 华为云（腾讯云置前，解析与下载都优先走腾讯云）。
//
// 如需改回官方源优先，调整下列顺序即可；镜像不可用时删除对应条目。

val mavenCentralMirrors = listOf(
    "https://mirrors.cloud.tencent.com/nexus/repository/maven-public",
    "https://maven.aliyun.com/repository/public",
    "https://mirrors.huaweicloud.com/repository/maven",
)

val gradlePluginPortalMirrors = listOf(
    "https://mirrors.cloud.tencent.com/nexus/repository/maven-public",
    "https://maven.aliyun.com/repository/gradle-plugin",
    "https://mirrors.huaweicloud.com/repository/maven",
)

val googleMirrors = listOf(
    "https://mirrors.cloud.tencent.com/nexus/repository/maven-public",
    "https://maven.aliyun.com/repository/google",
)

// pluginManagement 内不能引用外部脚本变量，因此该块使用等价的内联字面量
// （内容与上面三个列表保持一致，修改时请同步）。
pluginManagement {
    repositories {
        maven("https://mirrors.cloud.tencent.com/nexus/repository/maven-public")
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://mirrors.huaweicloud.com/repository/maven")
        google()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        googleMirrors.forEach { maven(it) }
        mavenCentralMirrors.forEach { maven(it) }
        maven("https://jitpack.io")
        // 官方源兜底：镜像同步滞后或不可用时回退
        google()
        mavenCentral()
    }
}

rootProject.name = "CNBApp"
include(":app")
