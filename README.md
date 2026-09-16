# CNB Android App

一个基于 **CNB 云原生构建平台 Open API** 的第三方 Android 客户端。本软件为非官方软件，与 CNB 官方无关，也不代表 CNB。

## ✨ 功能特性

- 🔐 **CNB 授权登录**：原生 public client，使用 Authorization Code + PKCE，通过系统浏览器完成授权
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

## 📁 项目结构

```
app/src/main/java/top/maimaioo/cnbapp/android/
├── CNBApplication.kt          # 应用入口，初始化网络与加密令牌存储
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
```

## ⚙️ 配置指南（必读）

### 1. CNB OAuth 应用

1. 向 CNB 管理员登记原生 public client，获取 `client_id` 并登记精确回调地址。Android 不配置 `client_secret`
2. 在 `gradle.properties` 中配置：

```properties
# CNB OAuth
CNB_OAUTH_CLIENT_ID=你的client_id
CNB_OAUTH_REDIRECT_URI=top.maimaioo.cnbapp.android://oauth/callback
```

3. Android 标识为 `top.maimaioo.cnbapp.android`，回调为 `top.maimaioo.cnbapp.android://oauth/callback`。Manifest 的 scheme、host、path 与 BuildConfig 均由这一 URI 配置生成。
4. CNB 尚需确认接受此完整自定义 URI Scheme 并按完整地址精确匹配。令牌交换、刷新与撤销请求只发送 public client 的 `client_id`，不发送 secret 或 Basic 凭据。

微信 SDK 相关源码暂留作后续开发，但未完成服务端身份交换与 CNB 账号绑定；当前应用不注册微信回调 Activity、不显示微信登录入口，也不将微信登录作为可用功能。若后续恢复该能力，微信开放平台登记的 Android 包名应为 `top.maimaioo.cnbapp.android`，并需重新核验发布签名。

Debug 构建包含独立的演示截图页面，页面标有“Debug 功能预览”，使用静态演示数据，不读取或修改正式登录状态。该 Activity 只声明在 Debug Manifest 中，不进入 Release APK。

### 2. 构建运行

使用 **Android Studio**（Hedgehog 及以上）打开项目，等待 Gradle 同步后直接运行：

```bash
# 或命令行构建
./gradlew assembleDebug
```

产物位于 `app/build/outputs/apk/debug/`。

### 3. CI/CD

仓库根目录的 `.cnb.yml` 提供 CNB 云原生构建流水线：

- Pull Request：仅运行 OAuth 单元测试，不生成 APK；CNB 使用预合并 Commit 验证合并结果。
- `main` 推送：合并后的主分支运行 CI 单元测试，不自动发布 Debug 或 Release 软件。
- 非 `main` 开发分支推送：先运行 CI 单元测试，再构建、校验并附加最新 Debug APK。
- 推送 Tag：运行 CI、构建 Release，创建 CNB Release 并上传 unsigned APK。
- `$: vscode`：使用 `default-code-env` 作为 CNB 云原生开发环境，并提供 VS Code 与 Docker 服务。

Android 构建镜像由 `.cnb/android-build.Dockerfile` 在 CNB 流水线中自行构建，基础镜像使用 Debian Bookworm，目标架构固定为 `linux/amd64`，不依赖不存在的 `cnbcool/android-sdk`。流水线执行容器也使用 Debian；镜像会安装 JDK 17、Android SDK command-line tools、Platform 34、Build Tools 34.0.0 和 Platform Tools。Gradle 依赖通过同一 `docker:cache` 镜像缓存，`versionBy` 绑定 Dockerfile、Gradle Wrapper、Gradle 配置和模块构建脚本。Release 当前是 unsigned APK，正式分发前应接入受控签名密钥，不应将 keystore 或密码提交到仓库。

流水线中的构建、测试和 APK 校验命令由 `.cnb/run-with-log-upload.sh` 包装。命令输出会先过滤包含常见凭据字段的整行，再保留在 CNB 构建日志中；命令失败时，同一份脱敏输出会上传到 `https://peg.maimaioo.top`，便于定位问题。可通过流水线环境变量 `PEG_LOG_UPLOAD_URL` 覆盖上传地址。Peg 内容按公开 Pastebin 处理，不应在构建输出中打印密钥、令牌或个人数据。日志上传失败不会改变原始命令的退出码。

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
