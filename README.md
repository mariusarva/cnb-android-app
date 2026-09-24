# CNB Android App

一个基于 **CNB 云原生构建平台 Open API** 的第三方 Android 客户端。本软件为非官方软件，与 CNB 官方无关，也不代表 CNB。

## ✨ 功能特性

- 🔐 **CNB 授权登录**：支持 AuthService Broker 与 CNB public client 两种显式 OAuth 2.0 Device Authorization Grant 模式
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
│   ├── OAuthManager.kt         # 两套 OAuth provider 的统一门面
│   ├── BrokerOAuthProvider.kt   # AuthService Broker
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

| 对比项 | AuthService Broker | CNB public client 直连 |
|---|---|---|
| secret 暴露面 | CNB 应用凭据只在 AuthService 服务端 | 不存在 CNB secret；公开 `client_id` 会进入 APK |
| CNB 登记要求 | 可使用需要服务端认证的 confidential client | 必须明确登记 `token_endpoint_auth_method=none` |
| 授权状态 | `device_code` 留在 Broker，Android 只拿一次性 `poll_token` | Android 在内存中短暂持有 CNB `device_code` |
| 离线/弱网 | 需要访问 AuthService；轮询由 Broker 继续对接 CNB | Android 直接访问 CNB，少一层服务但更依赖 CNB 网络 |
| 服务端依赖 | 依赖 AuthService、Redis、CNB 服务端配置 | 不依赖 AuthService OAuth API |
| token 交付 | Broker 成功 poll 后一次性交付 token | CNB token endpoint 直接交付 token |
| 限流与撤销 | AuthService 可按 IP、安装实例和应用统一限流，统一 refresh/revoke | 由 CNB endpoint 直接限流和撤销，安装实例不进入 OAuth 请求 |
| 伪造 APK 风险 | 公开 header 仍可伪造；真正的设备证明需后续 Keystore/Play Integrity | 公开 `client_id` 本来就可复制，且 device flow 由伪造 APK 直接承担 |
| 迁移成本 | 需要部署并维护 Broker API | 接入简单，但 CNB 登记变为 none 后才能启用 |

两种模式取得 token 后，普通 CNB Open API 仍由 Android 直接访问 `https://api.cnb.cool`；AuthService 不代理普通 API。Broker 并非单纯“更安全”，核心差异是 `device_code` 是否经过 Broker，以及服务端能否统一限流、撤销和未来的安装实例绑定。

默认模式是 `broker`，因为当前 CNB 应用已验证需要服务端凭据。模式是构建期参数，参数优先级高于同名环境变量；构建出的 APK 只包含被选中的 provider 配置，不在运行时自动切换。

Broker 本地构建：

```bash
./gradlew assembleDebug \
  -PCNB_APP_ID=cnb-android-app \
  -PCNB_OAUTH_MODE=broker \
  -PCNB_AUTH_SERVICE_BASE_URL=https://auth.maimaioo.top \
  -PCNB_UPDATE_API_BASE_URL=https://auth.maimaioo.top
```

只有在 CNB 书面确认该应用登记为 public client/`none` 后，才使用 public client 构建。public client 构建统一使用 `CNB_OAUTH_MODE=public_client`：

```bash
./gradlew assembleDebug \
  -PCNB_APP_ID=cnb-android-app \
  -PCNB_OAUTH_MODE=public_client \
  -PCNB_OAUTH_CLIENT_ID=公开的client_id \
  -PCNB_UPDATE_API_BASE_URL=https://auth.maimaioo.top
```

也可以使用环境变量构建：

```bash
CNB_APP_ID=cnb-android-app CNB_OAUTH_MODE=broker ./gradlew assembleDebug
CNB_APP_ID=cnb-android-app CNB_OAUTH_MODE=public_client CNB_OAUTH_CLIENT_ID=公开的client_id ./gradlew assembleDebug
```

`CNB_APP_ID`、`-PCNB_OAUTH_MODE` 和 `-PCNB_OAUTH_CLIENT_ID` 不是 secret；但命令行参数可能出现在本机进程列表或 CI 日志中，CI 优先使用受控环境变量注入。Broker 模式即使构建环境中残留了 `CNB_OAUTH_CLIENT_ID`，Gradle 也会强制将 APK 中的值置空。

public client 模式的 `client_id` 是公开标识，不是 secret；它可以进入 APK，但 Android 永远不发送或猜测任何 CNB secret。Broker 模式的 `CNB_OAUTH_CLIENT_ID` 会被强制置空，Android 不配置、不发送 CNB client_id。任何 CNB secret、Redis 凭据、签名私钥和上传凭据都不能进入 APK、源码、Gradle 配置文件或日志；CI 的 Debug CD 和 Tag Release CD 所需签名私钥只能通过受控 secret 变量临时注入。

CNB 流水线的受控配置仓库可提供 `ANDROID_APP_ID`（推荐）或 `APP_ID`、`OAUTH_MODE`、`OAUTH_CLIENT_ID`、`AUTH_SERVICE_BASE_URL` 和 `UPDATE_API_BASE_URL`。当前 Android App ID 值仍为 `cnb-android-app`，由流水线注入为 `CNB_APP_ID`，不会在 Android 源码中硬编码。多平台共享配置时可并存 `IOS_APP_ID`、`MACOS_APP_ID` 等字段，Android 只读取 `ANDROID_APP_ID`；区分平台的是配置变量名，不改变 Android App ID 的实际值。Broker 模式必须单独提供 `AUTH_SERVICE_BASE_URL`，它是授权 Broker 地址，不会再默认复用更新服务地址；`BROKER_BASE_URL` 也作为兼容别名支持。public client 模式不需要 Broker 地址。`OAUTH_MODE` 是唯一模式开关，允许值为 `broker` 或 `public_client`；`OAUTH_CLIENT_ID` 只在 `public_client` 模式读取。各打包 stage 必须先按 `CNB_ENV_STAGE=<stage 名>` + `. ./.cnb/resolve-build-env.sh` 的方式 source 它。**不要在 `.` 后面直接写 `<stage>`**：Debian 的 `/bin/sh` 是 dash，POSIX 不保证 `.` 内建命令支持位置参数，dash 会把 `. ./.cnb/resolve-build-env.sh <stage>` 里的 `<stage>` 静默丢掉（bash 支持，所以本机用 bash 复现不出来），导致签名注入分支整体跳过、流水线在 verify 阶段报 `CNB_SIGNING_CERT_SHA256 is required`。赋值传参不依赖 `.` 的位置参数语义，在 dash 与 bash 下行为一致。最终 APK 由 `.cnb/verify-apk.sh` 检查：Broker 不含 client_id，public client 含公开 client_id，且 App ID 已注入。

非 `main` 分支的 Debug CD 和 Tag Release CD 为了支持同包名覆盖安装，必须使用同一套固定签名。以下 5 个变量应放在受控密钥仓库中，由 CNB `imports` 注入；不要把真实值写入 Android 仓库：

| 变量 | 用途 |
|------|------|
| `ANDROID_SIGNING_KEYSTORE_BASE64` | Debug/Release 共用固定 keystore 的 Base64 内容，私密 |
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

共享配置仓库 `env.cnbapp.yml` 示例（只展示变量名和占位值；真实签名变量必须存放在受控密钥仓库，不放入 Android 源码仓库）：

```yaml
# Android 客户端
ANDROID_APP_ID: cnb-android-app
# IOS_APP_ID: IOS-cnb-ios-app
# MACOS_APP_ID: MACOS-cnb-macos-app
OAUTH_MODE: broker
AUTH_SERVICE_BASE_URL: https://auth.maimaioo.top
UPDATE_API_BASE_URL: https://auth.maimaioo.top

# 只有构建 public_client 版本时才配置公开 client_id；Broker 版本不要配置它。
# OAUTH_MODE: public_client
# OAUTH_CLIENT_ID: <公开的 CNB client_id>

# Debug CD 与 Tag Release CD 共用固定签名；以下值必须由受控密钥仓库管理，不要提交真实值。
# ANDROID_SIGNING_KEYSTORE_BASE64: <base64-keystore>
# ANDROID_SIGNING_STORE_PASSWORD: <keystore-password>
# ANDROID_SIGNING_KEY_ALIAS: cnb-android-app
# ANDROID_SIGNING_KEY_PASSWORD: <key-password>
# 可选：用于和 keystore 自动计算结果做一致性校验。
# ANDROID_SIGNING_CERT_SHA256: <certificate-sha256-with-or-without-colons>

# 允许本仓库引用；按你的共享仓库权限规则调整。
allow_slugs:
  - wuyin.keji/Project/**
allow_events:
  - "*"
allow_images:
  - "*"
```

Android 仓库引用的配置文件不得包含 `CNB_CLIENT_SECRET`、`OAUTH_CLIENT_SECRET`、`client_secret`、TOTP、Broker 固定 token 或其他服务端凭据。Debug CD 与 Tag Release CD 的签名私钥是 Android 构建流程需要使用的受控密钥，必须通过 secret 仓库变量注入，不能写入源码或普通配置文件。如果同一个配置仓库还服务于 AuthService，应该为 Android 单独提供只含上述客户端配置和签名 secret 的受控 env 文件；AuthService 的 CNB client_id/client_secret 只留在 AuthService 的服务端部署环境，不通过本仓库的 `imports` 注入。

若 CI 日志出现模式或配置错误，按顺序排查：

1. **打包 stage 是否按正确方式 source 了 `.cnb/resolve-build-env.sh`** —— 两个已知坑：① 解析函数若写成 `VAR=$(fn ...)`，命令替换的子 shell 会让 `export` 失效，打包阶段静默拿不到值；② `. ./resolve-build-env.sh <stage>` 在 dash 下会丢掉 `<stage>`（`.` 带位置参数不是 POSIX 行为），使 `CNB_ENV_STAGE` 退化为 `pipeline` 并跳过全部签名注入，表现为 verify 阶段秒退并报 `CNB_SIGNING_CERT_SHA256 is required`。正确写法是 `.` 之前先赋值 `CNB_ENV_STAGE=<stage>`；
2. **密钥文件是否授权给本仓库引用** —— `env.cnbapp.yml` 没有声明 `allow_slugs` 时，只有密钥仓库的管理员/负责人触发的流水线才有权引用，其他成员触发会静默拿不到变量。建议在密钥文件里显式声明：
   ```yaml
   allow_slugs:
     - wuyin.keji/Project/**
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
   - 只在内存中保存 AuthService 返回的 `id`、`poll_token`、`user_code`、验证地址和过期信息，不解析或持久化 CNB `device_code`；
   - 按 `interval`/`Retry-After` 轮询 `/{id}/poll`，发送 `Authorization: Bearer <poll_token>`；`202` 继续，`200` 一次性取得 token，`403/404/410` 清理会话；
   - refresh/revoke 只调用 AuthService 的 JSON endpoint，退出登录先清除本地凭据。
3. public client 流程：
   - `POST /oauth2/device/auth`、`POST /oauth2/token`、`POST /oauth2/revoke` 只发送公开 `client_id`；
   - `device_code` 只在内存中保留到本次轮询结束，不写入日志、诊断界面或持久化存储；
   - 使用 CNB 返回的 `interval`、`slow_down`、`expires_in` 和 `Retry-After`；CNB 返回 `invalid_client`/401 时明确停用该 provider，绝不把 secret 塞进 APK。

Debug 诊断控制台：

   - 仅 Debug APK 的登录页显示“打开 Debug 控制台”入口，Release 不合并对应 Activity 和 Manifest；
   - 控制台显示 OAuth、更新和 API 请求的阶段、HTTP 状态、耗时、异常类型和公开 client_id 脱敏指纹；
   - 不记录请求体、Authorization、任何 secret、access token、refresh token、device code、poll_token 或授权码；
   - 可用“复制脱敏日志”导出诊断内容，提交日志前仍应人工检查是否包含业务隐私。

端点实测（2026-09-19，`https://cnb.cool`）：

| 请求 | 结果 |
|---|---|
| `POST /oauth2/device/auth`（`client_id=cnb_cli`） | 200 + 完整设备码字段 |
| `POST /oauth2/device/auth`（未知 client_id） | 401 `invalid_client` |
| `POST /oauth2/device/auth`（缺 `client_id`） | 400 `invalid_request` |
| `POST /oauth2/token`（device_code grant，未授权） | 400 `authorization_pending` |
| `POST /oauth2/token`（device_code grant，无效 device_code） | 400 `invalid_grant` |

参考实现：CNB 官方 CLI 使用同一类设备授权流程，见 `cnb/skills/cnb-api-generate` 的 `client/lib/login.ts` 与 `client/utils/device-auth.ts`。这只能说明协议形态，不能证明本应用的 `client_id` 已登记为 public/`none`；Android 只有在 CNB 明确确认登记后才允许构建 public client 版本。

OAuth 认证边界：默认 Android 访问 AuthService Broker；只有明确配置 `public_client` 时才直接访问 CNB OAuth。两种模式都使用“申请设备授权 → 打开浏览器 → 轮询令牌 → 加密保存令牌”，且都不需要 Android 回调地址。AuthService 的 CNB secret 只允许由服务端持有。

微信 SDK 相关源码暂留作后续开发，但未完成服务端身份交换与 CNB 账号绑定；当前应用不注册微信回调 Activity、不显示微信登录入口，也不将微信登录作为可用功能。若后续恢复该能力，微信开放平台登记的 Android 包名应为 `top.maimaioo.cnbapp.android`，并需重新核验发布签名。

Debug 构建包含独立的演示截图页面，页面标有“Debug 功能预览”，使用静态演示数据，不读取或修改正式登录状态。该 Activity 只声明在 Debug Manifest 中，不进入 Release APK。

### 2. 应用更新服务

更新页位于“我的 → 应用更新”。客户端默认检查 Release；邀请码只提交给 `https://auth.maimaioo.top/v1/apps/cnb-android-app/update/check`，由服务端校验并决定是否开放 Alpha 或 Debug 通道。服务端返回的 `grant_token` 仅以加密形式保存，邀请码不会持久化。

当前应用仍处于 Debug 迭代阶段，`auth.maimaioo.top` 更新授权服务尚未部署；客户端暂不执行 Alpha 安装后的首次启动资格激活。未来正式分发 Alpha 时，再由服务端验证内测资格并决定是否允许继续使用和更新。

更新服务协议示例：

```http
POST /v1/apps/cnb-android-app/update/check
Content-Type: application/json
Authorization: Bearer <短期 grant_token>   # 稳定版首次检查可省略

{
  "package_name": "top.maimaioo.cnbapp.android",
  "version_code": 1,
  "platform": "android",
  "invite_code": "可选"
}
```

服务端根据是否有邀请码和授权令牌选择 `stable`、`alpha` 或 `debug`，并返回 `available`、`channel`、`version_name`、`version_code`、`download_url`、`sha256`、`size` 和可选的 `grant_token`。APK 下载后客户端会校验 SHA-256，再交给 Android 系统安装器；普通应用不能静默安装，且新 APK 必须与已安装版本使用同一签名。CI 发布的 Release 使用与 Debug 相同的受控固定签名，可用于同包名版本覆盖升级。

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
- 非 `main` 开发分支推送：先运行 CI 单元测试，再使用受控固定签名构建、校验并附加最新 Debug APK；同一设备后续可直接覆盖安装。
- 推送 Tag：运行 CI、使用与 Debug 相同的受控固定签名构建 Release，创建 CNB Release 并上传已签名 APK。
- `$: vscode`：使用 `default-code-env` 作为 CNB 云原生开发环境，并提供 VS Code 与 Docker 服务。

Android 构建镜像由 `.cnb/Dockerfile` 在 CNB 流水线中自行构建，基础镜像使用 Debian Bookworm，目标架构固定为 `linux/amd64`，不依赖不存在的 `cnbcool/android-sdk`。流水线执行容器也使用 Debian；镜像会安装 JDK 17、Android SDK command-line tools、Platform 34、Build Tools 34.0.0 和 Platform Tools。Gradle 依赖通过同一 `docker:cache` 镜像缓存，`versionBy` 绑定 Dockerfile、Gradle Wrapper、Gradle 配置和模块构建脚本。CI 的 Release 使用与 Debug 相同的受控固定签名；本地未注入签名变量时，Release 仍保持未签名，仅适合构建检查，不适合安装覆盖或正式分发。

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
