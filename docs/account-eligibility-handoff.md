# Android 账号资格交付记录

## 开发基线与边界

- Android 分支：`feat/account-eligibility`，从已包含 Alpha 门禁、更新及协作模块的 `141dd8641dc7b6f45523d722d8e912062ca97648` 创建。
- 实现提交：`e6950c2`（会话与刷新协调）、`b5a5bd1`（后台加载取消）、`82e1149`（资格流程、导航与验证）；交付文档另行提交，最终推送 HEAD 和 CI 链接在 agent 交付消息中提供。
- 协议：Auth-Service `docs/cnb-android-app-account-eligibility-contract.md`，账号资格协同开发协议 v1。
- 本轮读取的协议 SHA-256：`33bdd75a8e82c06b79a9c60cacf989a483b4f6e52fec47cfbdd0d00be2967504`。
- 后端交付基线：`feat/update-api` / `ff4f6a6eee6ea0217b220a92a91262e05f449628`，已交付本地协议与 fixture；截至本次核对尚未推送或部署。
- 只修改 Android 仓库；Auth-Service 源码、协议、部署与迁移由后端 agent 负责。
- 不创建 Tag，不增加设备证明、APK 固定秘密、公有客户端回退或额外接口。

## 调用路径与身份隔离

1. 新 Alpha 安装先打开 CNB 登录页，无需本地邀请码。Broker poll 成功从嵌套 `token` 同层读取 `account_session` / `account_session_error`；refresh 从顶层读取。CNB token 和轮换 refresh token 先原子保存，账号会话随后保存在独立加密 preferences。账号会话存储附带本地凭据摘要绑定，存储失败后重启也不能把旧账号会话用于新 CNB 凭据；该摘要不发送到网络或日志。
2. 普通 CNB API 刷新与账号会话恢复共用 OAuthManager 协调器，按失败 token、刷新版本和登录代次去重。恢复协程被取消但已收到轮换响应时，仍保存同一账号的新 refresh token；退出或换账号后的迟到响应丢弃。
3. 有效账号会话下调用 `POST /v1/apps/{app_id}/installations`，以 `eligible_channels` 确认当前账号 Alpha 资格。请求仍为 `X-App-ID`、`X-Installation-ID` 与原包名、版本、platform、ABI 字段；不新增客户端账号身份字段。
4. Alpha 登记和更新检查使用 `Authorization: Bearer <Auth-Service account session>`。匿名 Release 登记和检查不携带 Authorization。更新服务验证签发源同源且 HTTPS，并禁止重定向；CNB API、APK 下载均不接收账号会话。
5. 邀请码仅出现在用户明确认领的安装登记请求体中，成功后清空界面输入，启动清理旧版持久化邀请码；更新查询不接收邀请码。
6. 账号资格与版本资源分开：登记确认资格后，无新版本、缺少 Alpha release 或更新资源故障不会抹掉账号资格。明确的 `channel_not_allowed` 或无法恢复的会话验证会撤销本地放行。
7. 登录代次变化清理旧导航、业务 ViewModel、资格、更新结果及下载任务；后台 NPC 目录/头像仅在当前账号资格确认后预加载。Alpha 启动及回到前台重新确认服务端资格。

## 错误处理

| 情况 | Android 行为 |
| --- | --- |
| 未登录 | 登录页，登录/取消始终可达 |
| poll/refresh 缺少新增字段 | 服务暂不支持或恢复入口，不能视为无资格 |
| `account_identity_unavailable` | 保留成功 CNB token，遵守 retry_after 后恢复 |
| `account_profile_required` | 提示重新授权账号资料权限，不无限重试 |
| `invalid_grant` / `invalid_token` | 清理两类凭据与资格，重新登录 |
| 网络、其他 HTTP 或身份服务错误 | 保留凭据，可重试，不自动切换通道 |
| `account_session_required` / `invalid_account_session` | 一次受控会话恢复，然后按 OAuth 结果处理 |
| `channel_not_allowed` | 明确无资格，提供认领及换账号 |
| `invalid_invitation` | 通用认领失败，不显示服务端原始描述 |
| `installation_required` | 同一账号会话重新登记后重试检查一次 |
| 429 / Retry-After | 倒计时与真实请求冷却，禁止提前重试 |

## 验证与待交付项

本轮使用生产模型与 v1 fake/mock 验证；线上行为不能以 mock 结果代替。后端完整 17 例 fixture 原样收录于 `app/src/test/resources/account-eligibility-v1/auth-service-account-eligibility-v1.json`，源文件与副本 SHA-256 均为 `6b11ae4cb5927038a65a103112b9d1dd68f69a0fe859fc7a60a8191e5a8b9f63`。未发现字段层级、TTL 或错误码的实质差异；登记样例省略可选 `version_name`，Android 主动发送与协议一致。

单元 fixture 位于 `app/src/test/resources/account-eligibility-v1/`。OAuth 测试覆盖缺字段、部分成功、会话 TTL、CNB refresh token 轮换、并发刷新、取消恢复、网络错误、认证终态、限流和退出/换账号迟到响应。更新测试覆盖新安装无邀请码恢复、无新 release、匿名 Release、认领、错误分类、请求冷却、账号隔离和 APK manifest 安全边界。

本地 SDK 原先缺失，本轮从官方工具安装至临时目录 `/private/tmp/cnb-account-sdk`，现已可执行 Gradle 验证。Release clean 执行 `testDebugUnitTest lintDebug compileDebugKotlin assembleDebug assembleRelease`，205 项测试通过，lint 0 错误、16 项警告，Debug 和 unsigned Release APK 构建通过。Alpha clean 使用同组任务并追加 `assembleDebugAndroidTest`，同样 205 项测试通过、lint 0 错误和 16 项警告，Debug、设备测试及 unsigned Alpha Release APK 构建通过。仅测试文件最后修改后再次执行 `lintDebug assembleDebugAndroidTest`，通过。`git diff --check` 通过。

可复现命令（使用本机 Gradle 8.7 或仓库 wrapper；服务地址使用实际配置，不含凭据）：

```sh
ANDROID_HOME=/private/tmp/cnb-account-sdk gradle clean \
  testDebugUnitTest lintDebug compileDebugKotlin assembleDebug assembleRelease \
  -PCNB_APP_ID=cnb-android-app \
  -PCNB_AUTH_SERVICE_BASE_URL=https://your-auth-service.example/ --no-daemon --continue

ANDROID_HOME=/private/tmp/cnb-account-sdk gradle clean \
  testDebugUnitTest lintDebug compileDebugKotlin assembleDebug assembleDebugAndroidTest assembleRelease \
  -I /private/tmp/cnb-eligibilitytest.init.gradle \
  -PCNB_APP_ID=cnb-android-app \
  -PCNB_AUTH_SERVICE_BASE_URL=https://your-auth-service.example/ \
  -PCNB_VERSION_NAME=0.1.14-alpha.1 -PCNB_VERSION_CODE=14 --no-daemon --continue
```

独立设备包通过临时 Gradle init script 仅给 Debug 增加 `applicationIdSuffix = '.eligibilitytest'`，不改变提交中的生产构建配置。将以下内容保存在命令中的 `/private/tmp/cnb-eligibilitytest.init.gradle`：

```groovy
gradle.beforeProject { project ->
    project.pluginManager.withPlugin('com.android.application') {
        project.android.buildTypes.getByName('debug').applicationIdSuffix = '.eligibilitytest'
    }
}
```

跨 Release/Alpha 验证必须 clean：本轮发现仅切换版本参数的增量构建可能保留 Kotlin 内联的旧通道常量；clean 后设备门禁行为正确。

设备测试使用独立 `.eligibilitytest` Alpha 包及 test-only fake，真实 `MainActivity`、安全存储和导航参与验证；不清除日常 App 的数据。测试凭据为固定 fixture，业务及更新请求不发送至网络。使用 ADB 清空独立测试包数据后启动，不能按覆盖安装替代首次启动验收。Application 后台 collector 在 test-only 仓库替换前创建，因此设备 mock 只证明被拦截时不启动业务预加载；有资格账号的真实后台预加载仍需真实服务联调。

Mi MIX 2S 上最终执行 `AccountEligibilityStartupTest,ApkValidationTest`，10 项全部通过（14.476 秒）：7 项账号场景包括未登录首次启动、已有资格、明确无资格、资料权限不足、切换账号、新 installation ID 恢复、资格撤销后回到前台；3 项使用测试包自身真实 APK 验证正确身份/签名通过、错误身份/版本/证书拒绝及不安全下载元数据拒绝。换设备与卸载重装的服务端资格恢复仍是 mock 场景，不冒充真实账号联调。

设备命令先安装独立 Debug 与 androidTest APK，再执行：

```sh
adb shell pm clear top.maimaioo.cnbapp.android.eligibilitytest
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell am instrument -w -r \
  -e class top.maimaioo.cnbapp.android.auth.AccountEligibilityStartupTest,top.maimaioo.cnbapp.android.update.ApkValidationTest \
  top.maimaioo.cnbapp.android.eligibilitytest.test/androidx.test.runner.AndroidJUnitRunner
```

真实联调仍需可用联调地址和部署。本轮已收到后端协议 fixture 与分支/commit，但不能把原生产 URL 视为已部署账号功能。上线依赖仍包括存量安装资格的明确认领/迁移流程和旧客户端兼容期限。真实账号的新设备登录恢复、换账号、后台/前台资格撤销以及邀请码事务幂等需在真实服务上再次验证；不得据本轮 mock 声称已上线完成。

CI 继续仅使用 Release / Alpha 通道；版本分配、发布元数据和 Tag 规则保持既有流程。本轮没有修改 `.cnb.yml` 或发布脚本，现有 APK 校验脚本仅接受 Alpha/Release 参数。APK URL、大小、SHA-256、包名、versionCode 及签名校验保持启用；本地 unsigned 产物不作为固定发布证书验证结果，最终 CI 与受控签名 APK 校验在推送后核对真实流水线证据。

## Alpha 退出和切换账号死锁回归

修复分支 `fix/alpha-account-switch` 从 `389ec0a` 创建。用户在新设备以无资格账号登录，点击“退出并切换账号”后发生 ANR。设备线程记录确认：主线程在 OAuth 清理持有凭据 monitor 时，同步响应会话失效通知并等待资格仓库 monitor；后台账号代次 collector 已持有资格仓库 monitor，又在读取登录态时等待凭据 monitor，两者互相等待。原设备测试在测试线程直接清除会话，未覆盖按钮在主线程触发的同步重入。

`UpdateRepository` 的账号重置、取消清理和限流冷却恢复均改为先在仓库锁外读取登录态快照，再于仓库锁内核对账号代次后更新资格。取消和冷却恢复额外核对操作的重置代次，防止旧账号快照覆盖新账号资格。协议、凭据和邀请码处理规则不变。

新增两项有界并发单测：凭据读取等待期间仓库 monitor 仍可取得；延迟的旧账号快照不能覆盖新账号已确认的资格。将新测试复制到修复前 `389ec0a` 的临时源码快照，执行 `testDebugUnitTest --tests top.maimaioo.cnbapp.android.repository.AccountResetConcurrencyTest`，两项都按预期失败；修复后两项通过。Alpha 和 Release 分别执行上文构建任务（Release 使用 clean），均为 207 项单测通过、lint 0 错误/16 项警告，Kotlin 编译及 Debug/unsigned Release 构建通过。`git diff --check` 通过。

新增设备回归使用真实 Compose 点击“退出并切换账号”及登录按钮，循环三次无资格账号退出/重新授权，并同时运行后台账号代次重置；检查凭据、会话和旧资格清除、账号代次变化及认领页重新显示。OAuth 请求/轮询/撤销均由 test-only provider 拦截，假凭据不发送到生产服务。仍使用独立 `.eligibilitytest` 包，不清除日常 App 数据。LG 设备首轮因屏幕锁定，8 项 Compose 场景未能取得页面而失败；解锁后清空独立包数据重跑 `AccountEligibilityStartupTest,ApkValidationTest`，11 项全部通过（15.585 秒），包括新增真实按钮的三次退出/重新授权及 3 项 APK 校验。该结果验证真实界面与并发状态流，OAuth 和服务端资格仍为 mock，不代替真实账号的线上联调。

修复提交 `b9ff94f5cb064f29e3c5bdfe46e48f3f0a248d8c` 已推送；[Alpha CI/CD](https://cnb.cool/wuyin.keji/Project/cnb-android-app/-/build/logs/cnb-itg-1k4o3658m) 全部通过，包括单测、构建、固定签名及 APK 校验、上传与更新元数据发布，产出 `0.1.14-alpha.63` / `140063`。后续验证记录提交只更新本文档，不改变经过验证的 Android 源码或 APK。

## Alpha 待验证状态自动恢复回归

在 `feat/issue-management` / `a75c6b6` 基线上排查“测试后停留在资格页，点重新验证才能进入”的反馈。日常 Alpha 的现存脱敏日志没有保留资格请求失败证据，不能据此断言用户当次中断的具体来源。代码和隔离手机回归确认了一条恢复缺口：资格请求取消、或 429 冷却结束后，仓库回到 `NotChecked`；根导航只在登录代次变化或 Activity `ON_START` 时触发验证，同一前台页面的待验证状态不能自动恢复，展示还把待验证误写成正在验证。

资格页改为在导航页面 `RESUMED` 时观察待验证状态，并调用现有 ViewModel 重试入口；请求去重、忙碌检查、登录代次和 Retry-After 限制继续由原入口处理。打开公开更新页时，下层资格页停止自动触发，返回后自动续验。服务异常、明确无资格和授权终态不按待验证状态循环请求；手动恢复和换账号入口仍可用。待验证文案改为“账号 Alpha 资格尚未验证”，仅真正验证或恢复会话时显示转圈。

新增设备用例覆盖取消登记后进入匿名 Release 更新页再返回、429 冷却结束自动恢复且不提前请求，以及 503 服务异常等待显式重试。fixture 增加仅测试使用的可取消阻塞和响应队列，并允许匿名 Release 登记；匿名结果只包含 Release，不能产生 Alpha 资格。修复前在独立手机包执行，返回资格页和冷却结束两项均在等待主界面时失败；修复后的这两项通过。

本地 Alpha 与 Release 分别执行 `testDebugUnitTest lintDebug compileDebugKotlin assembleDebug assembleRelease`，Alpha 另加 `assembleDebugAndroidTest` 和隔离包 init script；两通道均为 224 项单测通过，Kotlin、Debug 及 unsigned Release 构建通过，lint 0 错误。最终隔离 Alpha 的 lint 为 16 项警告。构建使用上文配置参数并追加 `--no-build-cache`；跨通道或隔离包切换使用 `clean`。本轮确认构建缓存曾恢复内联了普通包名的 Kotlin class，单独 `clean` 仍会命中该缓存；隔离包验证须同时禁用构建缓存，以免测试更新响应被错误包名拒绝。

Mi MIX 2S 清空独立 `.eligibilitytest` 包数据后，运行完整 `AndroidJUnitRunner`，25 项全部通过（67.643 秒），包含新增三项恢复用例、首次登录/资格恢复、换账号/资格撤销、PR 页面及 APK 校验。首轮手动重试用例把后续 Alpha 更新检查的正常登记也计入了两次恢复登记断言；校正为完整三次请求后重跑全套通过。测试包与日常 Alpha 包隔离；资格/OAuth 使用 fixture，结果不替代用户当次真实服务请求的日志证据。`git diff --check` 通过；推送后另核对当前提交 CI 和固定发布签名校验。
