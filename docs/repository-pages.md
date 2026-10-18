# 仓库列表与详情（2026-10-14）

## 2026-10-18 更新时间修复

仓库卡片、详情信息和“最近更新”排序统一优先读取官方 `dto.Repos4User.last_updated_at`（最新代码更新时间），不随当前或默认分支切换。兼容 ISO 字符串及 `convert.NullTime` 对象的 `time/valid`；空值或无效值才回退旧字段。合并多套仓库目录时保留较新的代码更新时间。避免为每个仓库逐分支请求提交，增加首页和仓库列表的 API 压力。

协议依据为 2026-10-18 官方 Swagger。已补充解析、空值、数据源合并和排序回归；真实 CNB 非默认分支更新后的回显仍需账号联调。

本轮基于已合入协作模块的 `main / f3018c8`，开发分支为 `feat/repository-page`，只修改 Android 仓库。

## 用户行为

- 仓库列表在当前账号可见目录中按名称、完整路径及描述搜索，提供全部/公开/私有/密钥筛选，以及最近更新、名称、Star 数量排序。最近更新按解析后的时间排序，同名仓库保留不同路径。
- 列表的加载、失败与重试独立于组织、Star 和 Issue；刷新显式绕过 30 秒账号目录缓存，同时同步首页与构建使用的目录。暂时失败保留原列表，权限终态清除旧目录。切换主 Tab 保留搜索、筛选及滚动状态，重启使用默认条件。
- 首页、仓库列表与组织仓库使用同一仓库卡片，显示完整路径、可见性、归档标记、描述、Star/Fork、语言和设备本地更新时间。
- 详情先核实仓库信息，默认直接展示代码；主标签按“代码、提交、Issue、PR”排列并均分整行宽度，消除 PR 右侧余量。描述、统计、许可证、时间与上游移至右上角“仓库信息”面板，打开复用现有元数据，可独立刷新，关闭保留代码位置。移除概览和独立分支标签，以及“已加载 N 项”提示。提交、Issue、PR 各自分页，每页 20 条，点击“加载更多”继续；重复页、空页与短页终止分页。Issue/PR 的条件和滚动位置分别保留。
- 每个标签独立显示加载、空态、失败与重试。刷新仅更新当前标签；失败保留已有内容，失败的后续页从原页重试。刷新成功重新从第一页展示，后续页重新读取，避免拼接旧数据。
- Issue 和 PR 默认开启，可切换关闭；PR 使用共享卡片正确区分已关闭和已合并，进入详情使用实际目标仓库路径。
- 代码顶部显示当前版本，点击打开分支/标签选择面板，支持搜索和触底自动分页。选择其他版本回到该版本根目录，并取消旧读取、清理旧目录缓存；文件和目录后续读取始终使用当前 ref。仓库信息中的默认分支直接返回代码标签的对应根目录。提交列表顶部也可搜索并选择分支；分页和刷新使用官方 `sha` 参数固定到当前分支，切换时取消旧请求并重置游标，返回列表保留分支。卡片右侧的“浏览此版本”仍打开独立的提交 SHA 代码页，与代码标签共用组件；路由分别编码仓库路径、ref 和文件路径。
- 代码与提交首次展示默认版本时，通过 HEAD 读取并直接显示实际分支名，未打开分支面板也可辨识当前版本。读取中显示“读取分支…”，失败提供重试；不猜测 `main`/`master`，不再用“默认分支”代替名称。指定提交 SHA 的独立代码页直接使用该版本。
- 代码读取提供网络/授权/不存在/空仓库/429 提示及重试，冷却期间禁用新请求；返回键从文件逐层退至目录，在代码根目录退出仓库，在其他标签直接退出仓库。切换标签、打开信息面板或重组不重置分支、文件与滚动位置。刷新代码读取当前分支下的当前文件/目录并失效旧目录缓存。空目录不再把自身作为子目录。代码页先核实仓库信息，Secret 仓库复用网页提示；信息刷新失去权限或发现 Secret 时取消代码读取并清空旧内容。

## API、缓存和权限

2026-10-14 读取官方 `https://api.cnb.cool/swagger.json`，核对 [ListBranches](https://api.cnb.cool/#/operations/ListBranches)、[ListTags](https://api.cnb.cool/#/operations/ListTags)、[ListCommits](https://api.cnb.cool/#/operations/ListCommits)、[ListIssues](https://api.cnb.cool/#/operations/ListIssues) 和 [ListPulls](https://api.cnb.cool/#/operations/ListPulls)。分支/标签使用官方 `page` 与 `page_size`；提交保留 `sha`。后续核对 GetContent/GetContentWithoutPath：目录 `type=tree` 返回 `entries`，文件 `type=blob` 返回 Base64 内容；代码读取通过查询参数 `ref` 指定分支或提交，需要 `repo-code:r` 权限。匿名访问真实仓库内容返回 401，不能以此认定登录用户权限失败。Issue 仅传 `open` 或 `closed`，不假设支持 `all`。

2026-10-15 重新核对官方 Swagger：仓库基本信息的 `dto.Repos4User` 不包含 `default_branch`；[GetHead](https://api.cnb.cool/#/operations/GetHead) 的 `GET /{repo}/-/git/head` 返回 `name`、`protected`，需 `repo-code:r`。默认分支解析先核实仓库非 Secret，再读取该接口；兼容旧响应已有非空 `default_branch` 的情况。代码与提交共享按仓库隔离的 HEAD 缓存，最多 100 项、5 分钟有效；退出/换账号清空，元数据权限终态或 Secret 清理该仓库 HEAD，迟到响应受账号代次保护。

仓库概览缓存最多 100 项、1 分钟有效；分支、标签、提交和 Issue 各最多 100 页，前者 5 分钟有效，Issue 1 分钟有效。旧值最多保留 1 小时，全部为有界内存缓存，没有新增磁盘存储。分页按仓库路径、页码、页大小及分支/状态隔离，网络第一页更新会移除对应旧后续页。

PR 复用原分页缓存、请求队列、404 暂停和 429 冷却。其他仓库读取也遵守完整 Retry-After，冷却中禁用刷新/重试，不自动重试失败接口。401/403/404 清理相关旧内容。退出/换账号通过已有会话清理同时清空新增缓存，并用代次拦截迟到响应。

已标记的密钥仓库在首帧显示网页提示，不读取概览或内容；概览进一步发现 Secret 时也拦截后续内容请求。未开放 Issue 管理写操作，账号资格、OAuth、更新下载校验和 Auth-Service 协议不变。

## Issue / PR 创建与关闭接口预留（2026-10-15）

当前仅预留数据层方法，不增加创建或关闭入口、不申请新 OAuth 权限。`CollaborationWriteAvailability` 的 Issue、PR 开关均为 `false`，仓库层 `createIssue`、`closeIssue`、`createPull`、`closePull` 在任何请求及缓存变更前拒绝调用。既有 Issue 管理界面复用同一 Issue 开关；查看和评论继续使用已有权限。

按官方 Swagger 核对的契约：

| 操作 | 官方接口 | 请求要点 | 未来所需权限 |
| --- | --- | --- | --- |
| 创建 Issue | `POST /{repo}/-/issues` | `title`、可选 `body`；现有 `description` 参数序列化为 `body` | `repo-issue:rw` |
| 关闭 Issue | `PATCH /{repo}/-/issues/{number}` | 同时传 `state=closed` 和 `state_reason=completed/not_planned` | `repo-issue:rw` |
| 创建 PR | `POST /{repo}/-/pulls` | `title`、`head`、`base`、可选 `body`/`head_repo`；路径始终为目标仓库 | `repo-pr:rw` |
| 关闭 PR | `PATCH /{repo}/-/pulls/{number}` | 仅传 `state=closed`，关闭与合并独立 | `repo-pr:rw` |

预留方法包含基础参数校验及写入成功后的仓库分页缓存失效，PR 关闭另清理对应详情和摘要缓存。PR 写请求复用现有队列/429 冷却，不自动重放；排队期间换账号会取消旧操作。今后启用前仍需接入实际写授权与仓库角色判断、确认交互、失败处理及真实账号验收，不能仅将开关改为 `true`。本次契约测试由本地拦截器模拟，不访问真实创建/关闭接口。

本地验证：273 项 JVM 测试全部通过，新增 6 项覆盖请求方法/路径/字段、跨仓 PR 目标路径、关闭与合并区别、只读状态下零创建/关闭请求，以及查看和评论回归。`lintDebug`、Debug 和本地未签名 Alpha Release 构建通过；lint 0 错误、31 项警告、3 项信息，本轮改动文件无 lint 警告。未启用写开关、未对真实仓库创建或关闭 Issue/PR；未安装手机日常包。

## 原版验证（9105e86）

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

## 简化版本选择后的验证（09a5f94）

- 当前 263 项 JVM 测试全部通过。新增回归验证带斜杠、空格、中文的 ref 在根目录、子目录及文件读取中保持一致，Base64 文件解码，以及空目录/空仓库不生成伪节点。
- Debug/androidTest 与本地未签名 Alpha Release 构建通过；lint 0 错误、22 项既有警告、3 项信息。
- Mi MIX 2S 独立 `.eligibilitytest` 包 4 项 fixture 回归通过：默认分支直接进入、搜索读取第二页分支、从旧分支文件切换到新分支根目录并读取/返回、标签选择、失败文件重试及返回、提交分页重试和 Secret 仓库拦截。不覆盖日常 Alpha 包。
- 当前手机的脱敏日志没有代码读取记录，匿名真实内容请求返回 401。原反馈的真实账号失败原因尚未复现；不能把 fixture 通过当成真实 CNB 授权接口验收。远端新提交 CI、发行固定签名和版本分配分别核对。

## 提交分支筛选与布局验证

- 264 项 JVM 测试全部通过；新增提交缓存回归确认带斜杠、空格、中文的分支通过 `sha` 请求，分页与强制刷新隔离不同分支。
- 本地 Debug/androidTest、未签名 Alpha Release 构建与 lint 通过；lint 0 错误、22 项既有警告、3 项信息。
- Mi MIX 2S 隔离 `.eligibilitytest` 包 5 项 fixture 回归通过，包含提交分支搜索第二页、切换清理旧列表、当前分支分页/刷新、指定 SHA 跳转及返回保留筛选，以及原代码分支/标签和 Secret 仓库回归。布局断言确认四个标签填满整行、PR 贴齐右边界、版本操作位于提交摘要右侧，并保存截图供核对。
- 用户反馈的“分支打不开”发生在更新前；上述测试使用 fixture，不代表用户已更新并体验新版。PR 标题/正文依用户要求暂不修改，后续继续打磨。

## 默认代码标签与仓库信息面板验证

- 264 项 JVM 测试全部通过；Debug/androidTest、本地未签名 Alpha Release 构建与 lint 通过，lint 0 错误、22 项既有警告、3 项信息。
- Mi MIX 2S 隔离包验证 8 项仓库 fixture 回归：默认代码标签、信息面板复用元数据/系统返回/独立刷新、切换标签保留分支和文件、当前版本刷新、默认分支返回根目录、信息刷新 403 清理代码并重新授权后重读根目录，以及提交、分支/标签、失败重试和 Secret 拦截。首轮面板返回用例直接调用 Activity 返回接口而绕过弹窗；改为 Espresso 系统返回键，并补充父页面关闭处理后，该用例重跑通过，其余 7 项首轮通过。
- 截图保存于隔离测试包，核对四个主标签为“代码、提交、Issue、PR”且填满整行，仓库信息由右上角图标打开。手机 fixture 验证不代表真实 CNB 授权接口或日常 Alpha 包的体验验收。PR 标题/正文继续暂缓修改。

## 直接显示默认分支名验证（2026-10-15）

- 267 项 JVM 测试通过，新增 HEAD 路径编码、按仓库缓存/刷新、换账号清理及迟到响应、Secret 跳过、兼容已知名称和空名称不猜测的回归。Debug/androidTest、本地未签名 Alpha Release 和 lint 通过，lint 0 错误、31 项警告（含 9 项依赖版本更新提示）、3 项信息；本次改动文件无 lint 警告。
- Mi MIX 2S 隔离包 9 项仓库 fixture 回归全部通过。基本信息 fixture 不再提供 `default_branch`；新增 HEAD 读取失败/重试后直接在代码与提交页显示 `release/稳定 + Android`，实际 `ref`/`sha` 与显示名称一致，未打开分支列表，成功 HEAD 跨页面共用缓存。其余分支/标签、提交分页、信息面板、权限及 Secret 门禁回归通过。
- 核对代码和提交页截图；不代表真实 CNB 登录接口或用户日常安装包已体验验证。PR 说明仍暂缓修改。
