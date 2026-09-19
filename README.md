# CNB Android App

一个基于 **CNB 云原生构建平台 Open API** 的第三方 Android 客户端。本软件为非官方软件，与 CNB 官方无关，也不代表 CNB。

## ✨ 功能特性

- 🔐 **CNB 授权登录**：原生 public client，使用 OAuth 2.0 Device Authorization Grant，在浏览器完成授权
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

1. 向 CNB 管理员申请上架 OAuth 应用并获取 `client_id`。CNB 支持 **OAuth 2.0 设备授权模式（RFC 8628）**，Android 端作为 public client 只凭 `client_id` 换取令牌，**不需要回调地址，也不需要 `client_secret`**
2. 本地构建时通过 Gradle 参数或同名环境变量配置。不要把个人配置写入并提交仓库中的 `gradle.properties`：

```bash
# CNB OAuth
export CNB_OAUTH_CLIENT_ID=你的client_id

# 更新策略服务（默认值为 https://auth.maimaioo.top/）
export CNB_UPDATE_API_BASE_URL=https://auth.maimaioo.top/

./gradlew assembleDebug
```

也可以使用命令行参数：

```bash
./gradlew \
  -PCNB_OAUTH_CLIENT_ID=你的client_id \
  -PCNB_UPDATE_API_BASE_URL=https://auth.maimaioo.top/ \
  assembleDebug
```

在 CNB 流水线中，将 `CNB_OAUTH_CLIENT_ID` 和 `CNB_UPDATE_API_BASE_URL` 注入为同名环境变量，Gradle 会自动读取。它们可以由 CNB 共享变量/密钥仓库集中提供，作为 Android、iOS 和其他客户端仓库的统一配置来源，避免每个仓库重复维护。
其中 `CNB_OAUTH_CLIENT_ID` 是原生 public client 的公开标识，不是 `client_secret`；它最终会被编译进 APK，集中存储的作用是统一维护，不是隐藏它。`CNB_UPDATE_API_BASE_URL` 也不是秘密。真正的敏感值，例如未来的 Release 签名密钥、上传凭据或服务端 secret，不能进入 APK 或打印到 CI 日志。
`CNB_OAUTH_CLIENT_ID` 缺失时构建会直接失败（`app/build.gradle.kts` fail-fast），不会再把占位符 `YOUR_CLIENT_ID` 打进 APK；流水线 `verify-apk.sh` 也会在打包后二次拦截占位符。

密钥文件 `env.cnbapp.yml` 里存的是 `OAUTH_CLIENT_ID` / `UPDATE_API_BASE_URL`（不带 `CNB_` 前缀），流水线通过 `.cnb/resolve-build-env.sh` 统一映射成 Gradle 约定的 `CNB_*` 名字，各打包 stage 必须 `source` 这个脚本。

若 CI 日志出现「未找到 client_id」，按顺序排查：

1. **打包 stage 是否 source 了 `.cnb/resolve-build-env.sh`** —— 解析函数若写成 `VAR=$(fn ...)`，命令替换的子 shell 会让 `export` 失效，打包阶段静默拿不到值；
2. **密钥文件是否授权给本仓库引用** —— `env.cnbapp.yml` 没有声明 `allow_slugs` 时，只有密钥仓库的管理员/负责人触发的流水线才有权引用，其他成员触发会静默拿不到变量。建议在密钥文件里显式声明：
   ```yaml
   allow_slugs:
     - wuyin.keji/Project/**
   allow_events:
     - push
   allow_images:
     - "*"
   ```
   `allow_images` 是必须的：`upload-debug-apk` 用的是第三方插件镜像 `cnbcool/attachments`，`imports` 的文件只要被插件任务引用就会被计入引用鉴权；插件任务下 `imports` 变量不传递给插件本体，但 `settings` 里的变量替换会用到。
3. **变量名是否被日志打印出来** —— 脚本失败时会列出该 stage 实际可见的变量名（仅名字，不含值），据此修正 `env.cnbapp.yml` 即可。

3. Android 标识为 `top.maimaioo.cnbapp.android`，**不声明任何 OAuth 回调 Deep Link**：设备授权由应用轮询令牌端点取回结果，浏览器不回调应用。
4. 授权流程：
   - `POST /oauth2/device/auth`（body：`client_id`）→ 返回 `device_code`、`user_code`、`verification_uri`、`verification_uri_complete`、`expires_in`、`interval`；
   - 应用打开 `verification_uri_complete` 让用户在浏览器完成授权，并在界面上展示 `user_code` 便于核对；
   - 应用按 `interval` 轮询 `POST /oauth2/token`，body 为 `grant_type=urn:ietf:params:oauth:grant-type:device_code`、`device_code`、`client_id`；
   - 未授权时服务端返回 `authorization_pending`（继续轮询），`slow_down` 时增大间隔，`access_denied` / `expired_token` 时终止并提示用户；
   - 令牌刷新与撤销同样只发送 `client_id`，不发送 `client_secret` 或 Basic 凭据。

Debug 诊断控制台：

   - 仅 Debug APK 的登录页显示“打开 Debug 控制台”入口，Release 不合并对应 Activity 和 Manifest；
   - 控制台显示 OAuth、更新和 API 请求的阶段、HTTP 状态、耗时、异常类型和 client_id 脱敏指纹；
   - 不记录请求体、Authorization、`client_secret`、access token、refresh token、device code 或授权码；
   - 可用“复制脱敏日志”导出诊断内容，提交日志前仍应人工检查是否包含业务隐私。

端点实测（2026-09-19，`https://cnb.cool`）：

| 请求 | 结果 |
|---|---|
| `POST /oauth2/device/auth`（`client_id=cnb_cli`） | 200 + 完整设备码字段 |
| `POST /oauth2/device/auth`（未知 client_id） | 401 `invalid_client` |
| `POST /oauth2/device/auth`（缺 `client_id`） | 400 `invalid_request` |
| `POST /oauth2/token`（device_code grant，未授权） | 400 `authorization_pending` |
| `POST /oauth2/token`（device_code grant，无效 device_code） | 400 `invalid_grant` |

参考实现：CNB 官方 CLI 使用同一套流程，见 `cnb/skills/cnb-api-generate` 的 `client/lib/login.ts` 与 `client/utils/device-auth.ts`。

OAuth 认证边界：Android 直接访问 CNB 的设备授权端点、令牌端点和撤销端点。流程是“申请设备码 → 打开浏览器授权并展示 user_code → 轮询令牌 → 加密保存令牌”。设备授权模式是 public client 的标准做法（官方 CLI 同样如此），因此 CNB OAuth 不需要增加 `auth.maimaioo.top`，也不能把 CNB `client_secret` 放到这个 Android 应用或自建服务中。

微信 SDK 相关源码暂留作后续开发，但未完成服务端身份交换与 CNB 账号绑定；当前应用不注册微信回调 Activity、不显示微信登录入口，也不将微信登录作为可用功能。若后续恢复该能力，微信开放平台登记的 Android 包名应为 `top.maimaioo.cnbapp.android`，并需重新核验发布签名。

Debug 构建包含独立的演示截图页面，页面标有“Debug 功能预览”，使用静态演示数据，不读取或修改正式登录状态。该 Activity 只声明在 Debug Manifest 中，不进入 Release APK。

### 2. 应用更新服务

更新页位于“我的 → 应用更新”。客户端默认检查 Release；邀请码只提交给 `https://auth.maimaioo.top/v1/apps/cnb-android/update/check`，由服务端校验并决定是否开放 Alpha 或 Debug 通道。服务端返回的 `grant_token` 仅以加密形式保存，邀请码不会持久化。

当前应用仍处于 Debug 迭代阶段，`auth.maimaioo.top` 更新授权服务尚未部署；客户端暂不执行 Alpha 安装后的首次启动资格激活。未来正式分发 Alpha 时，再由服务端验证内测资格并决定是否允许继续使用和更新。

更新服务协议示例：

```http
POST /v1/apps/cnb-android/update/check
Content-Type: application/json
Authorization: Bearer <短期 grant_token>   # 稳定版首次检查可省略

{
  "package_name": "top.maimaioo.cnbapp.android",
  "version_code": 1,
  "platform": "android",
  "invite_code": "可选"
}
```

服务端根据是否有邀请码和授权令牌选择 `stable`、`alpha` 或 `debug`，并返回 `available`、`channel`、`version_name`、`version_code`、`download_url`、`sha256`、`size` 和可选的 `grant_token`。APK 下载后客户端会校验 SHA-256，再交给 Android 系统安装器；普通应用不能静默安装，且新 APK 必须与已安装版本使用同一签名。当前 CI 发布的 unsigned Release 不能作为正式覆盖升级包，发布更新前需要接入受控 Release 签名。

`auth.maimaioo.top` 需要在服务器端保存邀请码规则，并负责从 CNB 获取或代理对应 Release/Alpha/Debug APK 元数据。CNB 访问凭据、邀请码数据库和签名密钥只放在服务器，不进入 APK。该服务是更新授权服务，不是 CNB OAuth 授权服务器，也不应接收或代存 CNB 用户的 access token。

### 3. 构建运行

使用 **Android Studio**（Hedgehog 及以上）打开项目，等待 Gradle 同步后直接运行：

```bash
# 或命令行构建
./gradlew assembleDebug
```

产物位于 `app/build/outputs/apk/debug/`。

### 4. CI/CD

仓库根目录的 `.cnb.yml` 提供 CNB 云原生构建流水线：

- Pull Request：仅运行 OAuth 单元测试，不生成 APK；CNB 使用预合并 Commit 验证合并结果。
- `main` 推送：合并后的主分支运行 CI 单元测试，不自动发布 Debug 或 Release 软件。
- 非 `main` 开发分支推送：先运行 CI 单元测试，再构建、校验并附加最新 Debug APK。
- 推送 Tag：运行 CI、构建 Release，创建 CNB Release 并上传 unsigned APK。
- `$: vscode`：使用 `default-code-env` 作为 CNB 云原生开发环境，并提供 VS Code 与 Docker 服务。

Android 构建镜像由 `.cnb/Dockerfile` 在 CNB 流水线中自行构建，基础镜像使用 Debian Bookworm，目标架构固定为 `linux/amd64`，不依赖不存在的 `cnbcool/android-sdk`。流水线执行容器也使用 Debian；镜像会安装 JDK 17、Android SDK command-line tools、Platform 34、Build Tools 34.0.0 和 Platform Tools。Gradle 依赖通过同一 `docker:cache` 镜像缓存，`versionBy` 绑定 Dockerfile、Gradle Wrapper、Gradle 配置和模块构建脚本。Release 当前是 unsigned APK，正式分发前应接入受控签名密钥，不应将 keystore 或密码提交到仓库。

流水线中的构建、测试和 APK 校验命令由 `.cnb/run-with-log-upload.sh` 包装。命令输出会先过滤包含常见凭据字段的整行，再保留在 CNB 构建日志中；命令失败时，同一份脱敏输出会上传到 `https://peg.maimaioo.top`，便于定位问题。可通过流水线环境变量 `PEG_LOG_UPLOAD_URL` 覆盖上传地址。Peg 内容按公开 Pastebin 处理，不应在构建输出中打印密钥、令牌或个人数据。日志上传失败不会改变原始命令的退出码。

若构建失败，先查看 CI 中的 Kotlin/Gradle 原始错误；Peg 只保存脱敏后的失败输出，不能作为密钥存储或长期构建日志归档。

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
