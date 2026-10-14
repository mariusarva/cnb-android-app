# PR 缓存与重复打开优化

## 行为与范围

PR 列表分页、概览、提交及文件共用 `CNBApplication.apiRepository` 的有界内存缓存，页面重建或返回后仍可复用。个人 PR 列表分页另保存在独立加密存储中，应用进程结束或覆盖升级后可以恢复；概览、文件和提交仍使用内存缓存。

- 列表按仓库、状态、作者、负责人、页码和分页大小区分缓存；跨仓 PR 概览、提交和文件以目标仓库路径及 PR 编号作为身份。
- 列表、提交和文件在成功读取后 5 分钟内复用，概览为 1 分钟；列表旧值最多保留 7 天，其余内容为一小时供先展示，超过有效期后后台回读。磁盘恢复使用原始读取时间，不延长有效期；未来时间或超出保留期的记录丢弃。缓存命中不进入网络限流队列。
- 冷启动先在 IO 线程恢复个人列表，不等待仓库目录请求；作者/负责人、开启/关闭、分页及目标仓库身份均保留。空页也保存，避免每次重新查询没有匹配 PR 的仓库。仓库目录确认不可见、接口返回 401/403/404 或分页缩短时，同步清除相关磁盘条目。
- 列表摘要可立即展示在概览，但不能将其当作完整详情；点开 PR 即启动文件、完整提交与概览读取，已有统计从缓存立即计算，缺少的数据在后台补齐，不等待概览返回。统计和内容页复用同一缓存，实际网络请求仍遵守共享限流队列。点击文件差异页继续复用 patch。
- 手动刷新和重试绕过有效期；列表回读按查询替换成功页，避免已关闭、取消分配或删除的旧条目一直保留。暂时网络失败保留已有内容，权限/资源失败清除对应缓存和显示值。
- 列表默认只显示开启条目，混合显示时开启排在关闭/已合并之前。每个仓库分别按当前账号作者和负责人查询 `state=all`，在本地筛选状态和归属；先扫所有仓库第一页，再逐轮渐进读取后续页。账号通过资格校验并进入主界面后即开始扫描，不要求先打开协作页或切到 PR。主界面内进入 PR 详情仍继续扫描，返回列表直接展示新增结果。应用退到后台、离开主界面、失去账号资格或切换账号时暂停；恢复后续载取消前未完成的查询。评论继续前台轮询，不纳入 PR 内容缓存。
- 同键并发读取去重；退出、会话失效或切换账号时清除缓存并推进代次，旧请求不能返回旧数据、回填缓存或与新账号请求共享结果。
- 持久化复用 Keystore 加密首选项，按登录资料的账号 ID 与用户名绑定，禁止明文降级。只保存当前账号创建/负责的列表查询，不保存评论与凭据；应用已有 `allowBackup=false` 保留。缓存格式损坏、不受支持或加密存储异常时使用网络数据，诊断只记录分页数量及通用失败信息。
- 分页最多 200 项缓存、摘要 200 项、完整概览 100 项、提交 40 项、文件 12 项；单个文件列表 patch 总长度超过 1 Mi 字符不缓存，避免大量差异长期占用内存。
- 磁盘列表最多 200 页、编码内容共 2 MiB，单页最多 128 KiB，超限按读取时间移除旧页；超大页保留内存与网络行为，但不落盘。成功页逐页写入，不等待完整扫描结束；磁盘保存、删除和账号清理共用缓存代次锁，旧响应不能在清理后重新写入或删除新账号数据。

## 两组个人查询与旧上游 404（2026-10-14）

官方 [ListPulls](https://api.cnb.cool/#/operations/ListPulls) 声明 `state=all`。每仓库的首轮由作者/负责人 × 开启/关闭四组查询减为两组；作者与负责人仍分别查询，不能假定两种字段同时传入表示 OR。切换筛选仅处理已有数据，不新增请求。同一 PR 符合两类归属时保留两个标记，以目标仓库路径与编号去重。分页仍经过共享 500ms 节奏及原有 429/Retry-After 冷却，减少查询不能保证服务端永不限流。全部状态混在同一响应中，无法再严格承诺网络上的开启页先于关闭页；默认展示和排序继续开启优先。

持久化格式保持 schema 1，允许保存 `all` 个人查询。旧 `open/closed` 页仅供升级后的首屏展示，不重用其分页位置；相同仓库/归属的 `all` 第一页成功后替换旧状态页并删除对应旧磁盘记录。未成功回读的其他仓库缓存继续保留。

某仓库的列表接口首次返回 404 时，在释放共享请求队列前记录脱敏失败，暂停该仓库其他归属和后续页，清除该仓库列表缓存；内存暂停标记有界保存 30 分钟，退出/换账号时清除。界面按仓库合并为一项失败，保留原请求 ID。其他仓库继续扫描，不要求先修好这个旧路径。

失败重试重新读取账号仓库目录，只重新查询失败仓库及服务端新增路径；完整手动刷新才回读所有候选。路径由 CNB 的仓库/fork 来源字段决定，不根据相似名称改写。404 可能是删除、迁移后的旧来源关系或访问权限问题：若服务端仍返回旧路径且访问 404，客户端只能暂停并提示；需要仓库维护者或 CNB 修正来源关系/权限，不能通过客户端请求恢复已失效的仓库。

验证使用临时 SDK `/private/tmp/cnb-account-sdk`，配置 App ID 和示例 Auth-Service HTTPS 地址，不生成或安装 APK。首次受限执行因无法创建现有 Gradle 缓存锁文件失败，使用现有 Gradle 运行环境后 Kotlin 编译与 lint 通过；lint 0 错误、25 项警告。已有设备 fixture 的查询字段、混合状态页及请求数量断言同步更新，`compileDebugAndroidTestKotlin` 通过，本轮未运行设备回归。

新增 4 项仓库回归，覆盖并发 404 只实际请求一次且其他仓库继续、强制重新读取服务端路径/解除暂停、旧账号迟到 404 不能影响新账号，以及 `all` 第一页只替换同归属的旧状态缓存。运行 `testDebugUnitTest`（通过 `--tests` 选择 `CNBApiRepositoryPullRequestTest`、`KeyedCachedRequestTest`、`PullRequestRequestGateTest`、`PullRequestListFilterTest`），相关 21 项全部通过，并再次通过设备 fixture 编译与 lint。首次回归因新测试方法返回类型不符合 JUnit void 要求未启动该测试类，已修正并重跑通过。真实服务上的旧路径恢复与请求频率仍需验证；`git diff --check` 通过，推送后的 CI/CD 状态另行核对。

## PR 时间范围（2026-10-14）

协作 PR 筛选行新增时间菜单：最近 1、3、6、12 个月及全部时间，默认最近 3 个月；按**最近更新时间**筛选，不按创建时间。早年创建、近期更新过的 PR 仍保留；超过范围且未更新的开启 PR 也会隐藏，可选择全部时间查看。选项在当前账号的页面生命周期内保留，重启应用恢复默认 3 个月。Issue 时间范围不变。

每个仓库的两组个人查询附带官方 `updated_time_begin=YYYY-MM-DD` 参数，全部时间不传此参数。下限按 UTC 日历月回推，包含起始日，并在一次扫描期间保持一致；不是固定 90 天。时间菜单说明“按最近更新时间”，显示用的时间继续转换为手机时区。日期字段加入内存和加密分页缓存键，旧格式缺少该字段仍可恢复。旧范围缓存先按当前日期下限过滤预览，不能复用其分页游标；当前范围第一页成功后替换同归属预览。各范围落盘分别保存，返回已有有效范围无需重复网络请求；完整手动刷新只回读当前范围。

切换范围取消并等待旧扫描，清除旧的失败/分页状态再按新范围加载；取消的旧响应不覆盖新列表。范围改变不清空账号缓存，也不解除旧上游 404 暂停标记；旧路径失败仍有独立重试入口。缓存日期/边界解析共用 ISO 时间工具，支持 UTC、偏移及不同精度小数秒，避免有效时间因精度不同被误排除。

实查 CNB 网页：`wuyin.keji/docker-training-basic` 仍可访问，从其比较页点击“跨仓比较”后，网站导航到 `opencamp/learning-docker/docker-training-basic/-/compare/main...wuyin.keji:docker-training-basic:main` 并返回“页面不存在，或您暂无访问权限”（Trace ID `2069fca4c78624ab6adae1a1f719d5ba`）。这是网页端继续使用旧来源路径的直接证据，不能据此区分删除、迁移或权限变更，也不能证明名字相似的 `docker-training-basic-2` 是同一个仓库。需要 CNB 或维护者核实有效上游身份及 fork 关联。

### 本轮验证

使用临时 SDK `/private/tmp/cnb-account-sdk`，执行 `testDebugUnitTest`（选择 `*Pull*Test`、`KeyedCachedRequestTest`、`PullRequestListFilterTest`、`BuildFormattingTest`）、`compileDebugAndroidTestKotlin`、`lintDebug --no-daemon --console=plain`，29 项相关 JVM 测试全部通过，Kotlin 与设备测试编译、lint 通过（0 错误，25 项既有警告）。首次新增仓库测试因返回类型不符合 JUnit void 要求失败，修正为显式 `Unit` 后重跑通过。

隔离 `.eligibilitytest` 包用 `clean assembleDebug assembleDebugAndroidTest -I /private/tmp/cnb-eligibilitytest.init.gradle -PCNB_VERSION_NAME=0.1.14-alpha.1 --no-build-cache --no-daemon --console=plain` 构建通过。Mi MIX 2S 上先清空独立测试包数据，验证默认三个月、切换全部时间后显示旧 PR、切回有效范围不增加请求，以及跨仓详情导航、开启/关闭本地筛选和页面重建复用分页，共 4 项设备 fixture 回归通过。首次状态筛选测试未滚动到小屏可见范围内的按钮而超时，调整测试先横向滚动后重跑通过；日常 Alpha 包的数据未修改。结束后移除两个隔离测试包。

上述设备测试使用 API fixture，不等于真实 CNB 日期筛选、线上限流或旧上游恢复已联调。`git diff --check` 通过。上一轮提交 `1cde555` 已核对 push Alpha 流水线 `cnb-ulg-1k4r3vttq` 和 PR 流水线 `cnb-o2f-1k4r3vttb` 均通过，Alpha 单测、构建、APK 校验、上传和元数据发布均成功；本轮提交的 CI/CD 结果另行核对。

## 验证记录（2026-10-13）

临时 SDK `/private/tmp/cnb-account-sdk` 可用。Alpha 使用隔离 `.eligibilitytest` 包；切换 Alpha/Release 与应用 ID 时使用 `clean --no-build-cache`，避免复用内联错误的 BuildConfig。通用命令为 `testDebugUnitTest lintDebug compileDebugKotlin assembleDebug assembleRelease --no-build-cache --no-daemon --continue --console=plain`，Alpha 另执行 `assembleDebugAndroidTest`。

新增单测覆盖缓存有效/过期/保留期、强制刷新、网络失败保留、403 失效、LRU 与大内容边界、并发去重、切换账号拒绝旧请求、分页键隔离、目标仓库缓存身份、列表摘要不能替代完整详情、评论不缓存及会话清理。

设备回归使用 test-only fixture 与真实 MainActivity/导航/账号存储，检查不切页即可取得完整统计、退出重开和切换内容页不重复请求、手动刷新重新请求，以及返回协作后复用分页。真实 CNB 服务的延迟和限流阈值不由 fixture 推断。

最终 Alpha 与 Release 通道各 229 项 JVM 测试全部通过；Kotlin、Debug 及本地未签名 Release 构建通过，lint 0 错误、16 项已有警告。清空独立测试包数据后，小米 MIX 2S 全部 27 项设备回归通过，83.884 秒，测试后卸载两个隔离测试包，日常 Alpha 包及数据保留。`git diff --check` 通过。

2026-10-13 后续调整将 PR 列表 ViewModel 移到当前账号导航作用域；加载条件使用账号资格、Activity 前台状态和当前路由。列表与 PR 详情之间切换不改变加载条件，因此不会取消现有任务。退出/切换账号销毁整个业务 ViewModelStore，原缓存代次隔离仍生效。原“详情暂停扫描”设备回归预期同步改为“详情继续、后台和切出主界面暂停”；上面的设备/单测结果属于首次缓存交付，本次验证结果另行记录。

本次在临时 SDK `/private/tmp/cnb-account-sdk` 下执行 `compileDebugKotlin compileDebugAndroidTestKotlin lintDebug`，三项均通过，`git diff --check` 通过。本次未执行单元测试或设备回归，设备测试仅完成编译，详情继续加载及后台暂停的实际设备行为仍待验证。推送后由当前提交的 PR 与 Alpha CI/CD 继续验证。

2026-10-13 列表持久化调整：临时 SDK 下执行 `compileDebugKotlin lintDebug -PCNB_APP_ID=cnb-android-app -PCNB_AUTH_SERVICE_BASE_URL=<配置的服务地址> --no-daemon --console=plain`，编译与 lint 通过。受限执行首次无法加载 Gradle 原生库 `libnative-platform.dylib`，改用现有 Gradle 运行环境后通过；`git diff --check` 通过。本轮未添加或执行本地单元测试、未安装设备包，持久化重启恢复、账号清理与分页失效的实际设备行为尚未验证，CI/CD 结果以本次推送提交为准。

CI/CD 以推送后的提交为准。不合并 main，不创建 Tag，不修改 Auth-Service。

2026-10-13 后续调整将列表扫描提前到进入合格账号主界面时启动，Activity 前台期间持续加载；后台、离开主界面、失去资格或账号切换时暂停。`compileDebugKotlin`、`compileDebugAndroidTestKotlin`、`lintDebug` 与 `git diff --check` 均通过；本轮未运行单元测试或设备回归。
