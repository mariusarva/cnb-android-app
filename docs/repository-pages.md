# 仓库列表与详情（2026-10-14）

本轮基于已合入协作模块的 `main / f3018c8`，开发分支为 `feat/repository-page`，只修改 Android 仓库。

## 用户行为

- 仓库列表在当前账号可见目录中按名称、完整路径及描述搜索，提供全部/公开/私有/密钥筛选，以及最近更新、名称、Star 数量排序。最近更新按解析后的时间排序，同名仓库保留不同路径。
- 列表的加载、失败与重试独立于组织、Star 和 Issue；刷新显式绕过 30 秒账号目录缓存，同时同步首页与构建使用的目录。暂时失败保留原列表，权限终态清除旧目录。切换主 Tab 保留搜索、筛选及滚动状态，重启使用默认条件。
- 首页、仓库列表与组织仓库使用同一仓库卡片，显示完整路径、可见性、归档标记、描述、Star/Fork、语言和设备本地更新时间。
- 详情先读取仓库概览，随后只读取已选择的标签。提交、分支、标签、Issue、PR 各自分页，每页 20 条，点击“加载更多”继续；重复页、空页与短页终止分页。分支/标签与 Issue/PR 的条件和滚动位置分别保留。
- 每个标签独立显示加载、空态、失败与重试。刷新仅更新当前标签；失败保留已有内容，失败的后续页从原页重试。刷新成功重新从第一页展示，后续页重新读取，避免拼接旧数据。
- Issue 和 PR 默认开启，可切换关闭；PR 使用共享卡片正确区分已关闭和已合并，进入详情使用实际目标仓库路径。
- 概览补充默认分支、许可证、时间与上游入口。点击分支、标签、提交可按指定 ref 浏览代码，路由分别编码仓库路径、ref 和文件路径。

## API、缓存和权限

2026-10-14 读取官方 `https://api.cnb.cool/swagger.json`，核对 [ListBranches](https://api.cnb.cool/#/operations/ListBranches)、[ListTags](https://api.cnb.cool/#/operations/ListTags)、[ListCommits](https://api.cnb.cool/#/operations/ListCommits)、[ListIssues](https://api.cnb.cool/#/operations/ListIssues) 和 [ListPulls](https://api.cnb.cool/#/operations/ListPulls)。分支/标签新增官方 `page` 与 `page_size`；提交保留 `sha`。Issue 仅传 `open` 或 `closed`，不假设支持 `all`。

仓库概览缓存最多 100 项、1 分钟有效；分支、标签、提交和 Issue 各最多 100 页，前者 5 分钟有效，Issue 1 分钟有效。旧值最多保留 1 小时，全部为有界内存缓存，没有新增磁盘存储。分页按仓库路径、页码、页大小及分支/状态隔离，网络第一页更新会移除对应旧后续页。

PR 复用原分页缓存、请求队列、404 暂停和 429 冷却。其他仓库读取也遵守完整 Retry-After，冷却中禁用刷新/重试，不自动重试失败接口。401/403/404 清理相关旧内容。退出/换账号通过已有会话清理同时清空新增缓存，并用代次拦截迟到响应。

已标记的密钥仓库在首帧显示网页提示，不读取概览或内容；概览进一步发现 Secret 时也拦截后续内容请求。未开放 Issue 管理写操作，账号资格、OAuth、更新下载校验和 Auth-Service 协议不变。

## 验证

- SDK `/private/tmp/cnb-account-sdk`，JDK 21，使用占位 Broker 地址；Alpha 构建通过临时 init 脚本把 Debug 隔离为 `.eligibilitytest`。切换通道使用 `clean --no-build-cache`。
- JVM 回归覆盖列表搜索/时区排序、显式刷新、权限失败清理、缓存隔离/会话清理、分页失败重试、重复页终止、迟到响应和 429 冷却。全部 `testDebugUnitTest` 为 260 项，0 失败、0 跳过。
- `lintDebug`、Debug/androidTest 与本地未签名 Alpha Release 构建通过；lint 0 错误、22 项警告及 3 项信息。发行固定签名、远端 CI 和最新发行状态另行核对。
- Mi MIX 2S 上独立包的 4 项 fixture 回归通过：搜索/筛选及 Tab 返回、按需分页/失败重试/标签代码跳转、密钥仓库拦截，以及原有跨仓 PR 导航。未覆盖日常包，不代表真实 CNB 授权接口、限流阈值或微信输入法已完成实测。

命令：

```sh
JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home \
ANDROID_HOME=/private/tmp/cnb-account-sdk ./gradlew clean \
  testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assembleRelease \
  -I /private/tmp/cnb-eligibilitytest.init.gradle \
  -PCNB_APP_ID=cnb-android-app -PCNB_AUTH_SERVICE_BASE_URL=https://auth.example/ \
  -PCNB_VERSION_NAME=0.1.14-alpha.1 -PCNB_VERSION_CODE=140001 \
  --no-build-cache --no-daemon --console=plain
```
