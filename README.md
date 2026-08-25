# CNB Android App

一个基于 **CNB 云原生构建平台 Open API** 的 Android 客户端，支持 **微信登录** 与 **CNB 账号授权登录**，可在手机上使用 CNB 的绝大部分功能。

## ✨ 功能特性

- 🔐 **双通道登录**
  - **微信登录**：集成微信开放平台 SDK（`wechat-sdk-android`），一键拉起微信授权
  - **CNB 授权登录**：基于 CNB OAuth 2.0（`authorization_code`），通过系统浏览器完成授权
- 🏠 **首页**：欢迎卡片、我的组织、最近仓库
- 📦 **仓库**：仓库列表、仓库详情、代码浏览（目录树 + 文件内容）、分支、Tag
- 🗂 **任务 Issue**：我创建的 Issue（开启/已关闭）、Issue 详情、发表评论
- 🔀 **Pull Request**：PR 列表、PR 详情、提交记录、文件变更
- 🏗 **流水线构建**：最近构建记录、构建状态
- 🔎 **搜索**：搜索公开仓库
- 👤 **我的**：个人资料、统计信息、退出登录（撤销令牌）

## 🛠 技术栈

- **语言**：Kotlin
- **UI**：Jetpack Compose + Material 3
- **架构**：MVVM（ViewModel + StateFlow）
- **网络**：Retrofit + OkHttp + kotlinx.serialization
- **导航**：Navigation Compose
- **图片**：Coil
- **微信 SDK**：`com.tencent.mm.opensdk:wechat-sdk-android`

## 📁 项目结构

```
app/src/main/java/club/sshnuke/cnbapp/
├── CNBApplication.kt          # 应用入口，初始化网络/令牌/微信 SDK
├── MainActivity.kt             # 主 Activity，承载导航
├── auth/
│   └── OAuthManager.kt         # CNB OAuth 2.0 授权流程
├── data/
│   ├── local/TokenStore.kt     # 令牌安全存储
│   └── model/Models.kt         # 数据模型（用户/仓库/Issue/PR 等）
├── network/
│   ├── ApiClient.kt            # Retrofit/OkHttp 工厂 + 鉴权拦截器
│   └── CNBApiService.kt        # CNB Open API 接口定义
├── repository/
│   └── CNBApiRepository.kt     # 数据仓库
├── ui/
│   ├── navigation/CNBAuthGraph.kt
│   ├── screens/                # 登录、首页、仓库、Issue、PR、代码浏览等
│   ├── theme/
│   └── viewmodel/              # AuthViewModel、MainViewModel 等
└── wx/WeChatHelper.kt          # 微信 SDK 封装
└── wxapi/WXEntryActivity.kt    # 微信回调 Activity
```

## ⚙️ 配置指南（必读）

### 1. 微信开放平台

1. 前往 [微信开放平台](https://open.weixin.qq.com) 注册应用，获取 **AppID**
2. 在 `app/build.gradle.kts` 的 `buildConfigField` 或 `gradle.properties` 中填写 `WECHAT_APP_ID`
3. 微信 SDK 回调要求 `WXEntryActivity` 位于 `wxapi` 包下（已内置）

> ⚠️ 微信登录后需由你的**后端服务**将微信 `code` 换取用户 openid/unionid，再绑定到 CNB 账号换取 CNB token。本仓库已接入微信 SDK 并回调 `code`，绑定逻辑需对接你的业务后端。

### 2. CNB OAuth 应用

1. 向 CNB 运营管理员申请注册 OAuth 应用，获取 `client_id` / `client_secret` 与回调地址
2. 在 `gradle.properties` 中配置：

```properties
# CNB OAuth
CNB_OAUTH_CLIENT_ID=你的client_id
CNB_OAUTH_CLIENT_SECRET=你的client_secret
CNB_OAUTH_REDIRECT_URI=cnbapp://oauth/callback
# 微信
WECHAT_APP_ID=你的微信AppID
```

3. 授权回调使用 Deep Link `cnbapp://oauth/callback`，已配置在 `AndroidManifest.xml`

### 3. 构建运行

使用 **Android Studio**（Hedgehog 及以上）打开项目，等待 Gradle 同步后直接运行：

```bash
# 或命令行构建
./gradlew assembleDebug
```

产物位于 `app/build/outputs/apk/debug/`。

## 🔌 覆盖的 CNB Open API

| 模块 | 接口 |
|------|------|
| 用户 | `/user`、`/user/groups`、`/user/repos`、`/user/issues` |
| 组织 | `/{group}`、`/{slug}/-/sub-groups`、`/{slug}/-/repos` |
| 仓库 | `/{repo}`、`/{repo}/-/git/branches`、`tags`、`commits`、`contents`、`raw` |
| Issue | `/{repo}/-/issues`、`/{number}`、`/{number}/comments` |
| PR | `/{repo}/-/pulls`、`/{number}`、`/{number}/commits`、`/{number}/files`、`merge` |
| 流水线 | `/{repo}/-/build/start`、`status/{sn}`、`logs`、`stop/{sn}` |
| 制品库 | `/{slug}/-/packages` |
| 搜索 | `/search/public-repos` |
| Release | `/{repo}/-/releases` |

## 📄 License

MIT
