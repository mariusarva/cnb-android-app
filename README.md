# CNB Android App

一个基于 **CNB 云原生构建平台 Open API** 的第三方 Android 客户端。本软件为非官方软件，与 CNB 官方无关，也不代表 CNB。

## ✨ 功能特性

- 🔐 **CNB 授权登录**：支持 App Service Broker 与 CNB public client 两种显式 OAuth 2.0 Device Authorization Grant 模式
- 🏠 **首页**：常用项目钉住、排序、项目卡片/紧凑布局、我的组织；支持账号首页配置同步（需服务端部署，见 [接入说明](docs/home-preferences-sync-client.md)）
- 📦 **仓库**：列表搜索、可见性筛选、排序与刷新；详情标签按需分页，支持按分支、Tag 或提交浏览代码（[加载与验证说明](docs/repository-pages.md)）
- 🗂 **Issue**：分配给我和我创建的 Issue（开启/已关闭）、仓库归属、详情与评论，状态、处理人、标签、优先级及起止日期展示（管理编辑待开放）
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
│   ├── OAuthManager.kt         # 两套 OAuth provider 的统一门面
│   ├── BrokerOAuthProvider.kt   # App Service Broker
│   ├── PublicClientOAuthProvider.kt # CNB public client 直连
│   └── InstallationIdStore.kt  # 加密保存安装实例 ID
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

### 1. CNB OAuth 应用与模式选择

应用支持两套互斥的 OAuth 2.0 Device Authorization Grant（RFC 8628）模式。模式由 `CNB_OAUTH_MODE` 显式选择，网络失败时不会自动切换。

| 对比项 | App Service Broker | CNB public client 直连 |
|---|---|---|
| secret 暴露面 | CNB 应用凭据只在 App Service 服务端 | 不存在 CNB secret；公开 `client_id` 会进入 APK |
| CNB 登记要求 | 可使用需要服务端认证的 confidential client | 必须明确登记 `token_endpoint_auth_method=none` |
| 授权状态 | `device_code` 留在 Broker，Android 只拿一次性 `poll_token` | Android 在内存中短暂持有 CNB `device_code` |
| 离线/弱网 | 需要访问 App Service；轮询由 Broker 继续对接 CNB | Android 直接访问 CNB，少一层服务但更依赖 CNB 网络 |
| 服务端依赖 | 依赖 App Service、SQLite 和 CNB 服务端配置 | 不依赖 App Service OAuth API |
| token 交付 | Broker 成功 poll 后一次性交付 token | CNB token endpoint 直接交付 token |
| 限流与撤销 | App Service 可按 IP、安装实例和应用统一限流，统一 refresh/revoke | 由 CNB endpoint 直接限流和撤销，安装实例不进入 OAuth 请求 |
| 伪造 APK 风险 | 公开 header 仍可伪造；真正的设备证明需后续 Keystore/Play Integrity | 公开 `client_id` 本来就可复制，且 device flow 由伪造 APK 直接承担 |
| 迁移成本 | 需要部署并维护 Broker API | 接入简单，但 CNB 登记变为 none 后才能启用 |

两种模式取得 token 后，普通 CNB Open API 仍由 Android 直接访问 `https://api.cnb.cool`；App Service 不代理普通 API。Broker 并非单纯“更安全”，核心差异是 `device_code` 是否经过 Broker，以及服务端能否统一限流、撤销和未来的安装实例绑定。

默认模式是 `broker`，因为当前 CNB 应用已验证需要服务端凭据。模式是构建期参数，参数优先级高于同名环境变量；构建出的 APK 只包含被选中的 provider 配置，不在运行时自动切换。

Broker 本地构建：

```bash
./gradlew assembleDebug \
  -PCNB_APP_ID=cnb-android-app \
  -PCNB_OAUTH_MODE=broker \
  -PCNB_APP_SERVICE_BASE_URL=https://app-service.example/
```

只有在 CNB 书面确认该应用登记为 public client/`none` 后，才使用 public client 构建。public client 构建统一使用 `CNB_OAUTH_MODE=public_client`：

```bash
./gradlew assembleDebug \
  -PCNB_APP_ID=cnb-android-app \
  -PCNB_OAUTH_MODE=public_client \
  -PCNB_OAUTH_CLIENT_ID=公开的client_id \
  -PCNB_APP_SERVICE_BASE_URL=https://app-service.example/
```

也可以使用环境变量构建：

```bash
CNB_APP_ID=cnb-android-app CNB_OAUTH_MODE=broker CNB_APP_SERVICE_BASE_URL=https://app-service.example/ ./gradlew assembleDebug
CNB_APP_ID=cnb-android-app CNB_OAUTH_MODE=public_client CNB_OAUTH_CLIENT_ID=公开的client_id CNB_APP_SERVICE_BASE_URL=https://app-service.example/ ./gradlew assembleDebug
```

`CNB_APP_ID`、`-PCNB_OAUTH_MODE` 和 `-PCNB_OAUTH_CLIENT_ID` 不是 secret；但命令行参数可能出现在本机进程列表或 CI 日志中，CI 优先使用受控环境变量注入。Broker 模式即使构建环境中残留了 `CNB_OAUTH_CLIENT_ID`，Gradle 也会强制将 APK 中的值置空。

public client 模式的 `client_id` 是公开标识，不是 secret；它可以进入 APK，但 Android 永远不发送或猜测任何 CNB secret。Broker 模式的 `CNB_OAUTH_CLIENT_ID` 会被强制置空，Android 不配置、不发送 CNB client_id。任何 CNB secret、Redis 凭据、签名私钥和上传凭据都不能进入 APK、源码、Gradle 配置文件或日志；CI 的 Alpha CD 和 Tag Release CD 所需签名私钥只能通过受控 secret 变量临时注入。

CNB 流水线的受控配置仓库可提供 `ANDROID_APP_ID`（推荐）或 `APP_ID`、`OAUTH_MODE`、`OAUTH_CLIENT_ID`、`APP_SERVICE_BASE_URL`。当前 Android App ID 值仍为 `cnb-android-app`，由流水线注入为 `CNB_APP_ID`，不会在 Android 源码中硬编码。多平台共享配置时可并存 `IOS_APP_ID`、`MACOS_APP_ID` 等字段，Android 只读取 `ANDROID_APP_ID`；区分平台的是配置变量名，不改变 Android App ID 的实际值。

登录、账号会话、首页同步和更新共用 `APP_SERVICE_BASE_URL`，不必再单独配置 `UPDATE_API_BASE_URL`。本地 Gradle 对应 `-PCNB_APP_SERVICE_BASE_URL` 或同名环境变量，也可直接读取 `APP_SERVICE_BASE_URL` 环境变量。新版 APK 和发布脚本只读取统一服务地址，BuildConfig 使用 `CNB_APP_SERVICE_BASE_URL`。旧 `AUTH_SERVICE_BASE_URL`、`BROKER_BASE_URL`、`UPDATE_API_BASE_URL` 及其别名不再作为输入；缺少统一地址会停止构建，不回退任何旧地址。构建与 APK 发布校验均拒绝已停用的旧服务域名。public client 模式不使用 Broker OAuth API。

`OAUTH_MODE` 是唯一模式开关，允许值为 `broker` 或 `public_client`；`OAUTH_CLIENT_ID` 只在 `public_client` 模式读取。CD 需要私密变量 `APPSERVICE_RELEASE_PUBLISH_TOKEN`（App Service 版本号分配及 Release 元数据写入凭据）。`UPDATE_DOWNLOAD_HOSTS` 可选，用于增加 APK 下载的精确 HTTPS 主机 allowlist；流水线始终包含 CNB 附件主机 `cnb.cool` 和下载存储主机 `asset.cnb.cool`。当前 Alpha 基线 `0.1.15` 由 `.cnb.yml` 同时用于版本分配和 CNB Release 标签。`CNB_TOKEN` 和 `CNB_REPO_SLUG` 用于 CNB Release 查询。各打包 stage 必须先按 `CNB_ENV_STAGE=<stage 名>` + `. ./.cnb/resolve-build-env.sh` 的方式 source 它。**不要在 `.` 后面直接写 `<stage>`**：Debian 的 `/bin/sh` 是 dash，POSIX 不保证 `.` 内建命令支持位置参数，dash 会把 `. ./.cnb/resolve-build-env.sh <stage>` 里的 `<stage>` 静默丢掉（bash 支持，所以本机用 bash 复现不出来），导致签名注入分支整体跳过、流水线在 verify 阶段报 `CNB_SIGNING_CERT_SHA256 is required`。赋值传参不依赖 `.` 的位置参数语义，在 dash 与 bash 下行为一致。最终 APK 由 `.cnb/verify-apk.sh` 检查：Broker 不含 client_id，public client 含公开 client_id，且 App ID 已注入。

Alpha CD 和 Tag Release CD 为了支持同包名覆盖安装，必须使用同一套固定签名。以下 5 个变量应放在受控密钥仓库中，由 CNB `imports` 注入；不要把真实值写入 Android 仓库：

| 变量 | 用途 |
|------|------|
| `ANDROID_SIGNING_KEYSTORE_BASE64` | Alpha/Release 共用固定 keystore 的 Base64 内容，私密 |
| `ANDROID_SIGNING_STORE_PASSWORD` | keystore 密码，私密 |
| `ANDROID_SIGNING_KEY_ALIAS` | keystore 中的签名 alias |
| `ANDROID_SIGNING_KEY_PASSWORD` | 签名 key 密码，私密 |
| `ANDROID_SIGNING_CERT_SHA256` | 可选的证书 SHA-256 指纹；流水线会从 keystore 自动计算并校验 |

生成 keystore 后可用 `base64` 编码内容填入 `ANDROID_SIGNING_KEYSTORE_BASE64`。CD 会把 keystore 解码到临时目录，Gradle 的 Debug 和 Release 构建直接使用同一 signingConfig；校验阶段从 keystore 自动读取证书 SHA-256，并在提供 `ANDROID_SIGNING_CERT_SHA256` 时额外做一致性校验。

打包 stage 在注入签名前会**实际探测一次私钥能否解锁**（把该 alias 转成 PKCS12，转换过程必须解锁私钥），这是 Gradle 签名阶段真正依赖的能力，也是 `keytool -list` 测不到的环节：`-list` 只用 store password 打开容器、不触碰私钥，所以它能通过并不代表 `ANDROID_SIGNING_KEY_PASSWORD` 可用。口令语义取决于 keystore 格式，配置前务必分清：

| 格式 | store / key 口令 | `ANDROID_SIGNING_KEY_PASSWORD` |
|------|------------------|-------------------------------|
| PKCS12（`-storetype PKCS12`，当前示例） | 必须相同 | JDK 会忽略它，只认 store password；两者填同值只是保持一致 |
| JKS / BCFKS | 可以不同 | 必须与该 alias 的 key password 一致 |

PKCS12 是单一口令格式：两个变量填了不同值时，JDK 会忽略 key password 而不是报错，所以「口令不匹配」实际就等价于 store password 填错；Gradle 给出的 `keystore password was incorrect` 属于这一类。`UnrecoverableKeyException: Cannot recover key` 才对应「key password 单独错」，只可能出现在 JKS / BCFKS 这类允许 store / key 口令不同的格式上。

校验和重命名阶段会阻止未签名或证书不匹配的 APK 进入上传阶段。共用签名支持 Debug → Release 覆盖安装，但 Debug 构建链路接触 Release 私钥会扩大泄露影响，必须严格限制密钥仓库权限。签名密钥一旦启用应长期保留；丢失私钥后，已安装版本无法无损升级。

示例命令（密码只在交互提示中输入，不要写入命令历史或仓库）：

```bash
keytool -genkeypair -v -storetype PKCS12 \
  -keystore cnb-stable-signing.jks \
  -alias cnb-android-app -keyalg RSA -keysize 2048 -validity 10000
base64 < cnb-stable-signing.jks | tr -d '\n'
keytool -list -v -keystore cnb-stable-signing.jks
```

如果设备已经安装过其他签名的 `top.maimaioo.cnbapp.android`，即使新旧 APK 都是 Debug，也必须先卸载一次旧版本；之后所有 CD APK 使用上述同一 keystore 即可覆盖安装。若能找回设备当前版本使用的旧私钥，则应优先把旧 keystore 配置为上述固定签名，这样可以避免这次一次性卸载。

共享配置引用位置为 [env.cnbapp.yml](https://cnb.cool/wuyin.keji/cnbapp/api-token-key/-/blob/main/env.cnbapp.yml)，Alpha 和正式 Release 流水线共用该文件。以下示例只展示变量名和占位值；真实签名变量必须存放在受控密钥仓库，不放入 Android 源码仓库：

```yaml
# Android 客户端
ANDROID_APP_ID: cnb-android-app
# IOS_APP_ID: IOS-cnb-ios-app
# MACOS_APP_ID: MACOS-cnb-macos-app
OAUTH_MODE: broker
APP_SERVICE_BASE_URL: https://app-service.example/

# 只有构建 public_client 版本时才配置公开 client_id；Broker 版本不要配置它。
# OAUTH_MODE: public_client
# OAUTH_CLIENT_ID: <公开的 CNB client_id>

# Alpha CD 与 Tag Release CD 共用固定签名；以下值必须由受控密钥仓库管理，不要提交真实值。
# ANDROID_SIGNING_KEYSTORE_BASE64: <base64-keystore>
# ANDROID_SIGNING_STORE_PASSWORD: <keystore-password>
# ANDROID_SIGNING_KEY_ALIAS: cnb-android-app
# ANDROID_SIGNING_KEY_PASSWORD: <key-password>
# 可选：用于和 keystore 自动计算结果做一致性校验。
# ANDROID_SIGNING_CERT_SHA256: <certificate-sha256-with-or-without-colons>

# 更新发布参数
# 可选：增加额外的 APK 下载精确 HTTPS 主机；CNB 必需主机始终保留。
# UPDATE_DOWNLOAD_HOSTS: downloads.example.com
# APPSERVICE_RELEASE_PUBLISH_TOKEN: <App Service 发布凭据，存为 secret>

# 允许本仓库引用；按你的共享仓库权限规则调整。
allow_slugs:
  - wuyin.keji/cnbapp/cnb-android-app
allow_events:
  - "*"
allow_images:
  - "*"
```

发布凭据主用 `APPSERVICE_RELEASE_PUBLISH_TOKEN`，兼容旧名 `AUTHSERVICE_RELEASE_PUBLISH_TOKEN`。新名或旧名单独配置均可；两者同时配置时必须完全相同，否则版本分配和元数据发布会在发送请求前失败，日志只显示变量名。迁移时沿用原凭据值，保留旧键供历史流水线使用。共享服务地址只配置 `APP_SERVICE_BASE_URL`，新版停止使用旧服务域名，也没有自动回退。推送本次代码前应先在受控配置文件中填入已接入 HTTPS 的新地址；旧提交若仍需重建，旧键可单独保留供历史流水线使用，新代码会忽略它们。已安装的旧版 APK 仍使用编译时地址，因此旧域名应继续直接连接原服务以提供过渡更新；这不表示新版仍支持旧域名。既有 HTTP/JSON/SSE 接口不变。

Android 仓库引用的配置文件不得包含 `CNB_CLIENT_SECRET`、`OAUTH_CLIENT_SECRET`、`client_secret`、TOTP、Broker 固定 token 或其他服务端凭据。`APPSERVICE_RELEASE_PUBLISH_TOKEN` 和 Android 签名私钥必须作为受控 secret 注入，不能写入源码或普通配置文件。如果同一个配置仓库还服务于 App Service，应该为 Android 单独提供只含上述客户端配置和所需签名 secret 的受控 env 文件；App Service 的 CNB client_id/client_secret 只留在 App Service 的服务端部署环境，不通过本仓库的 `imports` 注入。

若 CI 日志出现模式或配置错误，按顺序排查：

1. **打包 stage 是否按正确方式 source 了 `.cnb/resolve-build-env.sh`** —— 两个已知坑：① 解析函数若写成 `VAR=$(fn ...)`，命令替换的子 shell 会让 `export` 失效，打包阶段静默拿不到值；② `. ./resolve-build-env.sh <stage>` 在 dash 下会丢掉 `<stage>`（`.` 带位置参数不是 POSIX 行为），使 `CNB_ENV_STAGE` 退化为 `pipeline` 并跳过全部签名注入，表现为 verify 阶段秒退并报 `CNB_SIGNING_CERT_SHA256 is required`。正确写法是 `.` 之前先赋值 `CNB_ENV_STAGE=<stage>`；
2. **密钥文件是否授权给本仓库引用** —— `env.cnbapp.yml` 没有声明 `allow_slugs` 时，只有密钥仓库的管理员/负责人触发的流水线才有权引用，其他成员触发会静默拿不到变量。建议在密钥文件里显式声明：
   ```yaml
   allow_slugs:
     - wuyin.keji/cnbapp/cnb-android-app
   allow_events:
     - push
     - tag_push
   allow_images:
     - "*"
   ```
   `allow_images` 是必须的：`upload-debug-apk` 用的是第三方插件镜像 `cnbcool/attachments`，`imports` 的文件只要被插件任务引用就会被计入引用鉴权；插件任务下 `imports` 变量不传递给插件本体，但 `settings` 里的变量替换会用到。
3. **变量名是否被日志打印出来** —— 脚本失败时会列出该 stage 实际可见的变量名（仅名字，不含值），据此修正 `env.cnbapp.yml` 即可。
4. **keystore 的 base64 是否有效** —— `ANDROID_SIGNING_KEYSTORE_BASE64` 必须是 keystore 文件的真实 base64。脚本会先归一化（去换行/空白/首尾引号、兼容 URL-safe、补 padding）再解码；仍失败时只打印取值形状（长度、首尾字符、非 base64 字符），不泄漏内容。若日志出现 `非base64字符=[<>]` 或值形如 `<base64-keystore>`，说明密钥仓库里还是占位符，必须替换为真实 keystore；缺少该变量则报 `未找到 Android 固定签名 keystore`。
5. **keystore 与密码是否匹配** —— base64 能解码后，若 Gradle 在 `:app:packageDebug`/`packageRelease` 报 `KeytoolException: Failed to read key ... keystore password was incorrect`，先看 keystore 格式：PKCS12 下这个报错就是 `ANDROID_SIGNING_STORE_PASSWORD` 不对（key password 会被忽略，不存在「单独的 key password 配错」）；JKS / BCFKS 下才需要分别核对 store password 与 key password。也需排除 keystore 文件本身被改过。这一层是密钥内容问题，需在受控密钥仓库修正，流水线脚本无法代修。
   打包 stage 注入前会先探测私钥可解锁性（`-importkeystore` 转 PKCS12，必须解锁私钥）。失败时日志会直接给出 keytool 诊断首行：`keystore password was incorrect`（store password 错）、`UnrecoverableKeyException: Cannot recover key`（JKS 的 key password 错）或 `Alias <x> does not exist`（alias 错），据此区分。同时日志会打印**不泄密的对账信息**：CI 解码出的 keystore 字节数与 SHA-256（用 `shasum -a 256 <你的 jks>` 本地对账，不一致即密钥仓库里的 keystore 与你本地这份不是同一份文件）、store password 的形状（长度、首尾空白、末字节、非 ASCII 计数，不输出内容；「尾部空白=是」或「末字节=10/13」即复制噪声，如尾随空格、`\n`、`\r`）。**密码与 alias 在注入前会自动剥掉首尾空白**（含 `\n`/`\r`/空格/制表符）——密钥仓库 YAML 里写成 `KEY: |` 块标量时值尾会带一个换行，环境变量注入不会经过 shell 命令替换、换行不会被剥掉，keytool 会把它当作密码的一部分；归一化后这类污染不再导致 `keystore password was incorrect`。校验与重命名阶段另用 `keytool -list -v -storepass <store password> -alias <alias>` 读证书。注意：`keytool` 不读 stdin，校验必须用 `-storepass` 传参；用管道喂密码会让交互提示 `Enter keystore password:` 顶到输出前面，把真实的错误原因冲掉。

1. Android 标识为 `top.maimaioo.cnbapp.android`，**不声明任何 OAuth 回调 Deep Link**：设备授权由应用轮询取回结果，浏览器不回调应用。
2. Broker 流程：
   - 首次使用生成并以 Android 加密存储保存 16-128 字符的随机 `installation_id`；
   - `POST /v1/oauth/cnb/device-authorizations`，发送 JSON `{}`、`X-App-ID: cnb-android-app` 和 `X-Installation-ID`；
   - 只在内存中保存 App Service 返回的 `id`、`poll_token`、`user_code`、验证地址和过期信息，不解析或持久化 CNB `device_code`；
   - 按 `interval`/`Retry-After` 轮询 `/{id}/poll`，发送 `Authorization: Bearer <poll_token>`；`202` 继续，`200` 一次性取得 token，`403/404/410` 清理会话；
   - refresh/revoke 只调用 App Service 的 JSON endpoint，退出登录先清除本地凭据。
3. public client 流程：
   - `POST /oauth2/device/auth`、`POST /oauth2/token`、`POST /oauth2/revoke` 只发送公开 `client_id`；
   - `device_code` 只在内存中保留到本次轮询结束，不写入日志、诊断界面或持久化存储；
   - 使用 CNB 返回的 `interval`、`slow_down`、`expires_in` 和 `Retry-After`；CNB 返回 `invalid_client`/401 时明确停用该 provider，绝不把 secret 塞进 APK。

Debug / Alpha 诊断日志：

- 登录页、Alpha 资格页与“我的 → 设置 → 诊断日志”均可进入；不需要先通过资格门禁。Release 发行包关闭记录和入口，Alpha 继续由现有 `CNB_ALPHA_API_DIAGNOSTICS=true` 构建参数启用。
- 记录启动/版本/公开提交号、Activity 与页面切换、网络连通状态、OAuth/账号资格恢复、更新检查/下载/校验、API、PR 扫描/缓存/429 冷却、头像/NPC 预加载和业务异常。Java 未捕获异常保留类型、原因链和调用栈；Android 11 及以上补充系统的历史退出分类（包含 ANR、低内存等 reason），不读取系统 bugreport。
- 私有本地日志覆盖升级、进程重启后保留；最多 5 × 2 MiB，导出最近 7 天。控制台只显示最近 1000 条，“导出完整日志”读取全部保留的轮转文件，“导出筛选日志”对全部历史事件应用当前条件。保存位置由用户选择，不自动上传。
- 不记录请求/响应正文、query 值、Authorization、token、邀请码、授权码、评论或文件正文、SSID/IP；异常只保存类型和栈，不保存原始 message。每条有 `category/level/result/session/seq/thread`，网络增加 `call_id/endpoint/resource_ref/request_id`、耗时和归一化 `Retry-After`。`resource_ref` 是路径指纹，`endpoint` 优先采用 API 方法名。
- 筛选支持 `category=avatar result=success`、`level=warn,error`、`query=后台`、`query="HTTP 429"`；多个字段按 AND 匹配，逗号值按 OR 匹配。`result` 支持 `event/start/success/failure/cancelled`。取消请求记为 cancelled，不误报为网络故障。
- 完整文件附版本、通道、Android API、提交号、导出时区以及本进程日志丢弃/存储失败计数。异常最多 48 帧/原因、8 层原因链，总事件限 16000 字符；超限会裁剪。磁盘轮转、强制杀进程或写入失败可能造成记录缺口。清空只删除本地诊断记录，已导出的文件需自行管理。

```sh
# 一次保存当前 logcat 缓冲；不依赖 rg，不清空手机日志
bash .cnb/collect-app-logs.sh --output cnbapp.log
# 持续记录复现过程，Ctrl+C 停止；多设备时指定序列号
bash .cnb/collect-app-logs.sh --device your-device-serial --follow --output cnbapp-live.log
# 也可以直接使用 adb；每行调用栈都带相同筛选字段和 session/seq
adb logcat -d -v threadtime -s 'CNBDebug:*' > cnbapp.log
grep -E 'category=avatar .*result=success' cnbapp.log
grep -E 'category=cnb-api .*result=failure' cnbapp.log
grep -E 'category=(pr-list|pr-rate-limit|pr-cache)' cnbapp.log
grep -E 'category=(oauth|account|update|crash)' cnbapp.log
# Debug 保留原有 ADB 控制台入口，可预设筛选
adb shell 'am start -n top.maimaioo.cnbapp.android/.debug.DebugConsoleActivity --es diagnostic_filter "category=avatar result=success"'
```

logcat 缓冲可能被系统覆盖；需要跨重启的完整历史时，在 App 中导出完整日志并选择 Download，再用 `adb pull /sdcard/Download/<实际文件名>.log .` 取回。Alpha 的诊断 Activity 不对其他应用导出，ADB 不能直接启动它；可从登录、资格或“我的”进入。

CI 将 Alpha/Release APK 上传到 Release，同名 `-mapping.txt` 混淆映射单独上传到对应提交的构建附件，显式设置 `commit: $CNB_COMMIT` 和 `ttl: 0` 永久保留。可从对应构建记录的“附件”或提交的附件页下载；文件名保留版本号、渠道和提交号，排查调用栈时必须使用与 APK 匹配的映射，使用 Android SDK 的 `retrace <mapping.txt> <stacktrace.txt>` 还原。源码行号继续保留。公开提交号来自 `CNB_COMMIT`/`CNB_COMMIT_SHA`，本地可用 `-PCNB_BUILD_COMMIT=<公开 SHA>` 注入，缺省标为 `local`，不改变版本分配或更新协议。

头像成功的 `cache_source` 为 `memory_cache/disk/network`，记录首次读取来源，避免磁盘预热到内存后误判为仅命中内存；日志不保存图片内容。详见 [完整诊断记录与排查](docs/app-diagnostics.md)。

NPC 头像缓存在固定的 `filesDir/coil_image_cache` 目录，沿用 48 MiB 容量上限；首次升级将旧 `cacheDir/coil_image_cache` 原子迁移，迁移失败时继续使用旧目录。NPC 图片按本地期限复用，避免公开源的 `Cache-Control: no-cache` 导致每次重启重新联网验证。缓存键与 App 版本无关，首次接管沿用旧 URL 键；在登录预热或目录刷新时，仅对对应仓库版本、头像配置有变化或上次成功读取已超过 90 天的图片更新缓存。首次命中旧磁盘缓存补记时间，常规缓存命中和失败不会续期；系统容量淘汰、清除应用数据或卸载后仍需重新下载。

端点实测（2026-09-19，`https://cnb.cool`）：

| 请求 | 结果 |
|---|---|
| `POST /oauth2/device/auth`（`client_id=cnb_cli`） | 200 + 完整设备码字段 |
| `POST /oauth2/device/auth`（未知 client_id） | 401 `invalid_client` |
| `POST /oauth2/device/auth`（缺 `client_id`） | 400 `invalid_request` |
| `POST /oauth2/token`（device_code grant，未授权） | 400 `authorization_pending` |
| `POST /oauth2/token`（device_code grant，无效 device_code） | 400 `invalid_grant` |

参考实现：CNB 官方 CLI 使用同一类设备授权流程，见 `cnb/skills/cnb-api-generate` 的 `client/lib/login.ts` 与 `client/utils/device-auth.ts`。这只能说明协议形态，不能证明本应用的 `client_id` 已登记为 public/`none`；Android 只有在 CNB 明确确认登记后才允许构建 public client 版本。

OAuth 认证边界：默认 Android 访问 App Service Broker；只有明确配置 `public_client` 时才直接访问 CNB OAuth。两种模式都使用“申请设备授权 → 打开浏览器 → 轮询令牌 → 加密保存令牌”，且都不需要 Android 回调地址。App Service 的 CNB secret 只允许由服务端持有。

微信 SDK 相关源码暂留作后续开发，但未完成服务端身份交换与 CNB 账号绑定；当前应用不注册微信回调 Activity、不显示微信登录入口，也不将微信登录作为可用功能。若后续恢复该能力，微信开放平台登记的 Android 包名应为 `top.maimaioo.cnbapp.android`，并需重新核验发布签名。

Debug 构建包含独立的演示截图页面，页面标有“Debug 功能预览”，使用静态演示数据，不读取或修改正式登录状态。该 Activity 只声明在 Debug Manifest 中，不进入 Release APK。

### 2. 应用更新服务

更新页位于“我的 → 设置 → 应用更新”，可选 Release 和 Alpha。Alpha 启动顺序为“CNB 登录 → App Service 账号会话 → 安装登记确认账号资格 → 主界面”。服务端确认无资格时才显示邀请码认领；网络、会话恢复或服务暂不支持时显示恢复入口。Release 登记和检查保持匿名。客户端下载前继续校验 HTTPS 下载主机、MIME 类型、文件大小、SHA-256、包名、versionCode 和签名证书，之后交给 Android 系统安装器确认。

账号资格实现依据共同协议 `cnb-android-app-account-eligibility-contract.md` v1，需具备该协议的后端才能真实联调。OAuth poll 在嵌套 CNB `token` 的同层交付 `account_session`，refresh 在顶层交付；客户端先保存 CNB 凭据与轮换的 refresh token，再处理账号会话结果。两类凭据使用独立加密存储，所有刷新共用协调器。缺少会话字段不能视为账号无资格。

安装 ID 用于安装索引和限流；重装、清除数据或换设备后，登录已有资格账号即可恢复，无需复制旧安装 ID 或邀请码。邀请码只在用户明确认领时提交，不长期保存；覆盖升级会清除旧邀请码并重新确认账号资格。退出和切换账号清理会话、资格与旧请求结果；Alpha 后台预加载在当前账号资格确认后启动。

安装登记请求：

```http
POST /v1/apps/{app_id}/installations
Content-Type: application/json
X-App-ID: cnb-android-app
X-Installation-ID: <本机安装实例 ID>
Authorization: Bearer <App Service 账号会话，仅 Alpha 登记或认领时使用>

{
  "package_name": "top.maimaioo.cnbapp.android",
  "platform": "android",
  "version_code": 14,
  "version_name": "0.1.13",
  "abi": "arm64-v8a",
  "invitation_code": "Alpha 邀请码，可选"
}
```

按通道检查：

```http
GET /v1/apps/{app_id}/updates/check?platform=android&channel=release&version_code=14&abi=arm64-v8a
X-App-ID: cnb-android-app
X-Installation-ID: <本机安装实例 ID>
```

Alpha 检查添加 `Authorization: Bearer <App Service 账号会话>`；匿名 Release 省略该 header。更新检查不发送邀请码或 CNB token，APK 下载也不携带账号会话。账号资格由有效会话下安装登记的 `eligible_channels` 确认，与是否有新版本或 Alpha 发布记录无关。

检查响应继续包含通道、是否有更新、是否必须更新、更新版本和更新说明，以及 APK 的下载地址、大小、MIME 类型、SHA-256 和签名证书指纹。账号会话只发给签发它的 App Service 源，禁止随重定向传递；服务异常和限流不会自动切换通道。实现与验证状态见 [账号资格交付记录](docs/account-eligibility-handoff.md)。

流水线版本规则：除 `main` 外的分支 push 在 Android App 或构建配置文件变更时发布 Alpha；只有指向 `main` 历史中提交的稳定 `vX.Y.Z` tag 才发布正式版本。CNB 的 `tag_push` 规则按 tag 名匹配，不携带创建 tag 时所在分支的信息，因此流水线会在构建前验证 tag 格式和提交是否可从 `main` 到达。当前 Alpha 基线 `0.1.15` 由 `.cnb.yml` 同时用于 App Service 版本分配和 CNB Release 标签。构建前流水线将 release line、通道、Git commit SHA 和幂等键提交给 App Service；服务端返回并负责生成 `versionName` 与全局单调的 `versionCode`。Alpha 版本名为 `0.1.15-alpha.<序号>`，正式版按最终 Tag 确定，可直接以更高版本（例如 `0.2.0`）收尾，无需中途新开 Alpha Tag（需部署支持版本周期收尾的 App Service）。同一 commit 重试会复用原 allocation。CNB 新分支首次 push 无法计算文件差异，可能忽略 `ifModify` 筛选并执行 Alpha 流水线。

App 流水线当前约定的内部接口为：

```http
POST /internal/admin/apps/{app_id}/version-allocations
Authorization: Bearer <APPSERVICE_RELEASE_PUBLISH_TOKEN>
Content-Type: application/json

{"release_line":"0.1.15","channel":"alpha","source_revision":"<commit-sha>","idempotency_key":"alpha:0.1.15:<commit-sha>"}
```

App Service 返回的 `allocation_id`、`version_name` 和 `version_code` 会用于构建，并在发布元数据时连同 release line、commit SHA、APK 下载信息、更新说明和证书指纹一并提交。App Service 的 `release_id` 是内部逻辑 ID；CNB Release ID 只用于查询附件。Alpha 构建复用同一个 `v0.1.15-alpha` CNB Release，附件永久保留，Release 描述按 `版本号 + 更新内容` 逐条累积；正式版每个 `vX.Y.Z` tag 建立独立 Release。CNB Release 列表由 `CNB_TOKEN` 按 tag 查询，不需要手工维护 Release ID。

正式 Release 的更新内容默认读取 CNB 内置变量 [`CNB_TAG_MESSAGE`](https://docs.cnb.cool/zh/build/build-in-env.html#cnb_tag_message)，即附注 Tag 的消息，保留换行、列表和其他 Markdown，显示在 Release 正文的“更新内容”下，并通过同一份 `.cnb/release-notes.txt` 发布给 App Service，供 App 更新页展示。优先级为显式 `CNB_RELEASE_NOTES` 覆盖 → `CNB_TAG_MESSAGE` → 已有的 `CNB_TAG_RELEASE_DESC` → `CNB_COMMIT_MESSAGE_TITLE`；全部为空时终止发布。创建正式 Tag 时应将完整更新说明写入消息，例如 `git tag -a vX.Y.Z -F /path/to/release-notes.md`。Alpha 继续默认使用提交标题并累积说明。

正式 Release 正文依次展示 `CNB Android App v<实际版本号>`、声明“本软件为第三方开发的非官方客户端，与 CNB 官方无关。”和“更新内容”。版本号使用经过 Tag 校验的版本分配结果，无需在 Tag 消息中手写；标题和声明只用于 Release 正文，App 更新说明继续只包含更新内容。

发布说明脚本的离线回归可执行 `sh .cnb/tests/prepare-release-test.sh`，只使用临时目录及模拟接口，不分配真实版本、不发布 Release；PR、主分支验证及正式 Release 流水线会执行，Alpha 发布流程不变。

### 3. 构建运行

使用 **Android Studio**（Hedgehog 及以上）打开项目，等待 Gradle 同步后直接运行：

```bash
# 或命令行构建
./gradlew assembleDebug
```

产物位于 `app/build/outputs/apk/debug/`。

### 4. CI/CD

仓库根目录的 `.cnb.yml` 提供 CNB 云原生构建流水线：

- Pull Request：仅运行单元测试，不生成 APK；CNB 使用预合并 Commit 验证合并结果。
- `main` 推送：合并后的主分支运行 CI 单元测试，不自动发布 Debug 或 Release 软件。
- `main` 以外分支推送：在 `app/**`、Gradle、流水线配置或发布脚本变更时运行脚本回归和单元测试，向 App Service 申请版本，使用受控固定签名构建 Alpha APK，更新 Alpha Release 并上传附件，再发布校验后的更新元数据。
- 推送 `vX.Y.Z` Tag：运行单元测试，使用相同固定签名构建正式 Release APK，创建对应 CNB Release、永久上传附件并发布更新元数据。
- `$: vscode`：使用 `default-code-env` 作为 CNB 云原生开发环境，并提供 VS Code 与 Docker 服务。

Android 构建镜像由 `.cnb/Dockerfile` 在 CNB 流水线中自行构建，基础镜像使用 Debian Bookworm，目标架构固定为 `linux/amd64`，不依赖不存在的 `cnbcool/android-sdk`。流水线执行容器也使用 Debian；镜像会安装 JDK 17、Android SDK command-line tools、Platform 34、Build Tools 34.0.0 和 Platform Tools。Gradle 依赖通过同一 `docker:cache` 镜像缓存，`versionBy` 绑定 Dockerfile、Gradle Wrapper、Gradle 配置和模块构建脚本。CI 的 Alpha 与正式 Release 使用同一受控固定签名；本地未注入签名变量时，Release 仍保持未签名，仅适合构建检查，不适合安装覆盖或正式分发。

流水线中的构建、测试和 APK 校验命令由 `.cnb/run-with-log-upload.sh` 包装。命令输出会先过滤包含常见凭据字段的整行，再保留在 CNB 构建日志中；命令失败时，同一份脱敏输出会上传到 `https://peg.maimaioo.top`，便于定位问题。可通过流水线环境变量 `PEG_LOG_UPLOAD_URL` 覆盖上传地址。Peg 内容按公开 Pastebin 处理，不应在构建输出中打印密钥、令牌或个人数据。日志上传失败不会改变原始命令的退出码。

若构建失败，先查看 CI 中的 Kotlin/Gradle 原始错误；Peg 只保存脱敏后的失败输出，不能作为密钥存储或长期构建日志归档。

## 🔌 覆盖的 CNB Open API

| 模块 | 接口 |
|------|------|
| 用户 | `/user`、`/user/groups`、`/user/repos`、`/user/issues` |
| 组织 | `/{group}`、`/{slug}/-/sub-groups`、`/{slug}/-/repos` |
| 仓库 | `/{repo}`、`/{repo}/-/git/branches`、`tags`、`commits`、`contents`、`raw` |
| Issue | `/{repo}/-/issues`、`/{number}`、`/{number}/comments`、`/{number}/assignees`、`/{number}/labels`、`/{repo}/-/labels` |
| PR | `/{repo}/-/pulls`、`/{number}`、`/{number}/commits`、`/{number}/files`、`merge` |
| 流水线 | `/{repo}/-/build/start`、`status/{sn}`、`logs`、`stop/{sn}` |
| 制品库 | `/{slug}/-/packages` |
| 搜索 | `/search/public-repos` |
| Release | `/{repo}/-/releases` |

### Issue 管理

当前 Issue 管理为只读占位：显示状态、处理人、标签、优先级及起止日期，编辑按钮暂不可用，不请求管理写入接口或用于编辑的仓库标签列表。评论保持现有能力。管理功能已预留完整实现，由 `IssueManagementAvailability.isEnabled` 统一控制；后续取得写入授权后再启用。

预留管理功能包括关闭（已完成/未计划）与重新打开、多选处理人、多选仓库标签、优先级及起止日期。修改需要 OAuth `repo-issue:rw` 和仓库对应的写入/Triage 权限；读取仓库标签需要 `repo-notes:r`。处理人最多 8 人，其资格由服务端校验；标签最多 10 个。起止日期作为 `YYYY-MM-DD` 日历日期保存，不随设备时区偏移；日期或优先级清空语义尚待确认。启用管理后，保存失败保留草稿，429 遵守 `Retry-After`，返回上级时同步 Issue 列表。

本轮本地验证：`git diff --check` 通过；尝试 `gradle compileDebugKotlin -PcnbSkipBuildConfigValidation=true -PcnbSkipOAuthClientIdCheck=true --no-daemon --offline`，因临时 SDK 缺少可识别的 Android 34 平台包（`Failed to find target with hash string 'android-34'`）未能编译。测试与 APK 构建结果以对应提交的 CI/CD 为准。

## 📄 License

MIT
