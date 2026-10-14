# 协作模块与账号资格交接（2026-10-14）

本文供下一轮会话接手 `/Users/maimai06/Git/cnb-android-app`。协作模块已完成本轮开发；用户计划合并到 main 后开始下一轮，新的模块需求尚未确定。本文档交付不执行 main 合并，也不创建下一轮分支或 Tag。

## 1. Git 与交付快照

以下状态已于 2026-10-14 同步远端并核对；新会话开始时必须重新读取，不能把快照当作实时状态。

| 项目 | 交接时状态 |
| --- | --- |
| 仓库 | `https://cnb.cool/wuyin.keji/Project/cnb-android-app` |
| 开发分支 | `feat/issue-management` |
| 最新代码提交 | `1117aa065702adc801636885b6e214023c12e63f`，`fix: 在应用内打开 NPC 对应的构建详情` |
| 远端开发分支 | 与上述代码提交一致 |
| `origin/main` | `ab80c2a6f349612ff40ac9f0858d6097e7849165`，`fix: 移除构建列表刷新提示` |
| 未合并代码范围 | main 为当前分支祖先，`origin/main..1117aa0` 共 72 个提交，首个为 `43de98d` |
| PR | [#17](https://cnb.cool/wuyin.keji/Project/cnb-android-app/-/pulls/17)，仍为开启状态，main ← feat/issue-management |
| PR 检查 | 代码提交对应检查 1/1 通过，网页显示无冲突 |
| 工作区 | 写本文档前干净；本文档将单独形成 docs 提交 |

本文档提交不属于上述 72 个代码阶段提交。文档推送后以 `git log -1` 和远端分支获取最终 HEAD；不能把代码提交的 CI 误记为文档提交的 CI。原构建阶段已经在 main，不需要重新合并旧 `fix/build-stage-loading` 分支。

最新代码的验证证据：

- [Alpha CI/CD：cnb-lda-1k4saq3ha](https://cnb.cool/wuyin.keji/Project/cnb-android-app/-/build/logs/cnb-lda-1k4saq3ha)：对应 `1117aa06`，单测、版本分配、APK 构建、固定签名与 APK 校验、上传、更新元数据发布均成功。
- [PR CI：cnb-bvt-1k4saq3og](https://cnb.cool/wuyin.keji/Project/cnb-android-app/-/build/logs/cnb-bvt-1k4saq3og)：对应 `1117aa06`，通过。
- 已产出 `0.1.14-alpha.81` / versionCode `140081`；APK 为 `cnb-android-app-v0.1.14-alpha.81-alpha-1117aa06.apk`。这记录的是该提交产物，不保证下一轮开始时仍为最新发行。
- 最新两轮 NPC 状态及构建跳转改动已完成本地 Kotlin 编译、Debug/Alpha 构建和 lint；最后一次 lint 为 0 错误、24 条既有警告。本地未使用受控发行签名。
- 本次交接仅改文档，执行 `git diff --check`，不重复构建或设备测试。此处不声称已安装最新 APK 或完成最新功能的手机验收。

### 文档交付期间的远端更新

首次推送文档时，远端已新增 `28ae0674a781b05b5ba9a329947571158d7f9cac`（`chore: 清理未使用的颜色资源`）：仅删除 `app/src/main/res/values/colors.xml` 的两个未使用颜色，不改变上述协作行为。该提交通过普通 merge 保留，没有重写双方历史；此处的 merge 仅同步功能分支，main 仍未合并。

因此最终交付包含 `1117aa0` 的 72 个阶段提交、这项远端资源清理，以及交接文档/同步提交。上表保留首次核对快照；实际最新代码基线已为 `28ae067`，最终分支 HEAD 以远端为准。上面的 `1117aa0` CI 不能直接作为后来提交的通过证据，合并 main 前必须核对最终 HEAD 的 CI。

## 2. 已实现的产品行为

### Issue 与协作入口

- 主导航为“协作”，内部包含 Issue 和 PR；Issue 在放假日显示谐音“宜休”，PR 不随假期改名。
- Issue 显示所属仓库，包含“分配给我”和“我创建的”；同一 Issue 可以符合两个归属条件。归属和状态条件可组合，筛选行横向排列，按钮不带数量。
- Issue/PR 默认显示开启状态；取消状态条件时同时显示开启和关闭，开启排前。PR 时间范围另见下节。
- 详情时间转换为手机所在时区；通用 ISO 时间解析同时处理 UTC、偏移与不同小数秒精度。
- 假期从 [holidayCal.ics](https://www.shuyz.com/githubfiles/china-holiday-calender/master/holidayCal.ics) 自动读取，缓存 7 天，获取失败可使用已有日期。
- Issue 管理卡片已提供状态、负责人、日期等信息与占位入口，**当前 `IssueManagementAvailability.isEnabled = false`**。正式写权限尚未开放，不能把已有 mutation 方法视为产品已经可用；评论使用已有权限，不受该开关影响。
- 返回手势按导航栈回到上一级；协作筛选和提及二级列表的滚动状态保留。

### 个人 PR、文件与统计

- 只展示当前账号创建或被分配的 PR，列表带目标仓库；支持从 fork 关系发现上游，补齐个人跨仓 PR。
- 默认最近 3 个月，菜单支持最近 1/3/6/12 个月和全部时间。按**最近更新时间**筛选，使用官方 `updated_time_begin`，按 UTC 日历月计算包含起始日的下限；不是固定 90 天。多年以前创建但近期更新的 PR 仍可显示。
- 超过范围且没有更新的开启 PR 也会隐藏，查找此类 PR 时切到“全部时间”。范围在当前账号页面生命周期内保留，重启恢复默认 3 个月；Issue 没有这个时间限制。
- 每个仓库按作者、负责人各查询一次 `state=all`，本地再筛选归属和状态，取代此前四组查询。首次逐仓库取第一页，再渐进取后续页；已去除“显示更多”。
- 混合结果展示开启在前，但 `state=all` 的服务端分页中可能已经包含关闭项，不能宣称网络只先读取开启项。
- 当前合格账号进入主界面即开始 PR 扫描；切换主 Tab、进入 PR 详情仍继续。应用后台、离开账号主界面、退出/换账号或失去 Alpha 资格时暂停，恢复后续载。
- 点开 PR 立即启动概览、文件和完整提交读取，已有缓存先展示；改动/文件/提交统计来自实际数据，未知数据不显示伪造的 0。
- 修复重复文件名造成的 Lazy 列表 key 冲突和闪退；文件的“查看修改”在 add/modify 等状态同一行右侧。点击显示可选择的差异，二进制或没有 patch 的情况明确提示。
- 旧上游路径返回 404 时，暂停该仓库其他归属/后续页、清理相应缓存，其他仓库继续；暂停记录有界保留 30 分钟。失败重试重新读取目录并只补失败或新增路径，完整刷新才重读全部候选。
- 路径只依据服务端仓库/fork 来源关系，不凭相似名字猜测新上游。旧 `opencamp/learning-docker/docker-training-basic` 的网页跨仓比较也曾返回不存在/无权限；不能证明 `docker-training-basic-2` 是同一仓库，更不能用客户端恢复失效来源关系。

### 评论、提及和 NPC 状态

- Issue/PR 支持评论与自动刷新，用户提及与 NPC 提及共用输入组件。支持按输入的 NPC 名称或 `@npc` 筛选目录，并选择角色/模型；重复“默认角色”已隐藏。
- NPC 来源包括系统入口及用户 star 的相关仓库；读取 `.cnb/settings.yml` 中角色和头像配置。NPC 仓库目录层不显示头像，角色层显示；系统 CodeBuddy 头像复用 `npc/CodeBuddy`。
- 微信输入法的组合输入处理已有修复与历史回归用例；新输入改动仍需真实微信输入法验证，不能仅凭模拟键盘通过认定兼容。
- 评论正文下展示公开 API 的 `statuses.npc`：组使用 `key.name/key.slug/statuses`，状态项使用 `state/context/description/target_url`。
- `pending` 显示“进行中”，不区分排队/执行；其余支持 success/failure/error/skipped，未知值不当作成功。没有字段时不从正文猜测 NPC 是否触发。
- NPC 状态使用已有角色/头像缓存，点击展开说明。“查看构建”解析可信 HTTPS `cnb.cool/{repo}/-/build/logs/{sn}`，使用链接实际仓库和构建号进入 App 构建详情，返回原 Issue/PR 评论页；跨仓构建不会错用评论仓库，非法链接不提供入口。
- 状态读取沿用评论权限 `repo-notes:r`，未引入 NPC observability 权限或网页内部 `auth_context`。
- Issue 详情前台、PR 评论标签前台每 15 秒刷新；首次/手动完整分页，自动刷新首尾页及有 pending NPC 的中间页。共享分页每页 100 条，请求间隔至少 500ms，自动刷新最短 3 秒；失败从 30 秒指数退避，遵守完整 Retry-After，401/403/404 停止自动重试。
- 发送成功后保留已确认的本地评论直到服务器回显，刷新失败保留现有内容；轮询不会重复发送评论。

## 3. 缓存和限流边界

| 数据 | 当前策略 | 下一轮需保留的约束 |
| --- | --- | --- |
| PR 列表分页 | 有界内存 + 独立加密持久化；有效期 5 分钟，旧值最多保留 7 天 | 按账号、目标仓库、归属、状态、页码、大小、时间下限隔离；恢复不能延长原读取时间；空页也缓存 |
| PR 完整概览 | 内存有效期 1 分钟 | 列表摘要不能冒充完整详情；身份为目标仓库 + PR 编号 |
| PR 文件/提交 | 内存有效期 5 分钟，其余 PR 内容旧值最多保留 1 小时 | 详情和统计共用分页结果，不增加重复请求；这些详情内容尚未持久化 |
| NPC 目录 | 持久化快照，7 天有效 | 登录/资格确认后自动预加载；目录指纹及仓库元数据变化决定增量重读 |
| NPC 配置/角色头像 | 配置、头像元数据长缓存 90 天；目录修订变化可提前失效 | 不要每次输入 @ 重拉整个目录；变化较多的用户候选走独立策略 |
| 头像图片 | Coil 内存/磁盘共用，固定 `filesDir/coil_image_cache`，上限 48 MiB | 覆盖升级保留，迁移失败继续复用旧目录；卸载或清除数据会删除，不保证每个头像永久保存 |
| 构建详情/阶段日志 | 复用已有按仓库、构建号、阶段身份的有界缓存 | 活动构建继续刷新；不能把 NPC 状态构建跳转换成另一套缓存 |

PR 共享请求队列协调列表/详情/文件/提交节奏及 429 冷却，缓存命中不入队；头像预取和评论分页也有各自节奏。不同接口的负载不能仅靠减少列表间隔解决。429 排查应结合 endpoint、call_id、Retry-After 和前后台行为；fixture 无法证明 CNB 真实限流阈值。

退出/切换账号必须清除私有缓存和业务状态、取消旧请求，用账号代次阻止迟到响应写回。不能为提速绕过资格门禁或混用前一账号的数据。共享的公开 NPC 图片缓存与账号私有资格/列表职责不同。

## 4. Alpha 账号资格与更新

本分支已经包含账号资格改造和后续修复，不要重新套用旧“安装邀请码先于登录”的方案。

1. 全新 Alpha：未登录先登录 → 恢复/签发独立账号会话 → 安装登记确认资格 → 有资格进入主界面，无资格进入认领页。
2. Broker poll 在 token 同层、refresh 在顶层解析 `account_session/account_session_error`。先保存成功的 CNB token 及轮换 refresh token，再处理账号会话部分成功/失败；缺少新字段不是无资格。
3. 普通 CNB API 刷新和账号会话恢复由 OAuthManager 去重协调，不并发刷新同一个 refresh token。网络失败可恢复，认证终态才要求重新登录。
4. CNB 凭据与 Auth-Service 账号会话独立安全存储；会话 Bearer 只发给 Auth-Service 的登记/Alpha 更新检查，不发给 CNB API 或 APK 下载地址。匿名 Release 不携带账号会话。
5. 资格来自有效账号会话的登记响应，与有无新版本或 Alpha release 分离。邀请码只在用户认领请求中出现，成功清空输入，不长期保存原文，启动只清理旧数据。
6. 退出/换账号清除会话、资格、旧导航/业务 ViewModel 和下载，停止预加载；登录代次隔离旧响应。Alpha 预加载必须等待当前账号资格确认。
7. 已修复“退出并切换账号”锁反转死锁：资格仓库锁外读取凭据快照，锁内只核对代次/更新状态，不恢复旧的嵌套锁顺序。
8. 已修复资格取消或 429 冷却后回到 `NotChecked` 却只能手动点“重新验证”的问题；前台自动恢复待验证，服务异常仍保留明确重试入口。
9. 保留 Release/Alpha 两通道、APK URL/大小/SHA-256/包名/versionCode/固定签名检查；网络失败不自动换通道。不增加设备证明、APK 固定秘密或 CNB public client 回退。

协议基线为 Auth-Service 共同协议 v1，实施时 SHA-256 为 `33bdd75a8e82c06b79a9c60cacf989a483b4f6e52fec47cfbdd0d00be2967504`；17 例后端 fixture 收录于 `app/src/test/resources/account-eligibility-v1/`，详见 [账号资格交付](account-eligibility-handoff.md)。共同文档位于 `/Users/maimai06/Git/Auth-Service/docs/cnb-android-app-account-eligibility-contract.md` 及同目录 plan/api/update-api 文档，仅可读参考，不修改该仓库。

账号文档开头的后端分支/“尚未部署”是当时的历史交付状态，不能当作本次线上部署结论。本次没有重新核对 Auth-Service 线上部署。用户曾反馈手机门禁与换账号功能正常；具体新设备恢复、资格撤销等场景仍需区分真实联调与 fixture 验证，不将所有账号场景标为线上已验收。

## 5. 日志排查入口

完整使用方法见 [App 诊断文档](app-diagnostics.md)。Debug/Alpha 提供登录、资格页和“我的 → 诊断日志”入口；普通 Release 关闭记录、隐藏入口并禁用诊断 Activity。

- App 私有 JSONL 轮转约 10 MiB / 最近 7 天，内存最近 1000 条；覆盖升级与重启保留。
- “导出完整日志”读取保留期内文件，忽略当前筛选；“导出筛选日志”对历史事件按 category/level/result/query 过滤。使用系统文件选择器保存，不自动上传。
- 记录成功/失败/取消、请求编号、API 方法、耗时、429、生命周期、导航模板、账号状态、缓存来源和安全异常栈；不记录凭据、邀请码、授权码、请求/响应正文或评论/文件正文。
- CI APK 同名 `-mapping.txt` 用于混淆栈还原，必须匹配版本与提交。
- 这不是全系统日志；有容量淘汰、异步丢弃、初始化前故障和强杀缺口，不包含 ANR/native 原始 trace。

电脑没有 `rg` 也可使用：

```sh
cd /Users/maimai06/Git/cnb-android-app
bash .cnb/collect-app-logs.sh --output cnbapp.log
grep -E 'category=(pr-list|pr-rate-limit|pr-cache)' cnbapp.log
grep -E 'category=avatar .*result=success' cnbapp.log
grep -E 'level=(WARN|ERROR)' cnbapp.log
```

脚本拒绝覆盖已有文件；用 `--follow` 持续采集，多设备用 `--device`。原始导出文件不提交到 Git，也不把未经核对的日志发给其他 agent。

## 6. 源码与文档索引

Java/Kotlin 路径以下均相对 `app/src/main/java/top/maimaioo/cnbapp/android/`。

| 范围 | 主要入口 |
| --- | --- |
| 导航、账号生命周期与后台预加载 | `ui/navigation/CNBAuthGraph.kt`、`Routes.kt`、`CNBApplication.kt`、`ui/viewmodel/AuthViewModel.kt` |
| Issue 页面/管理 | `ui/screens/IssuesScreen.kt`、`IssueDetailScreen.kt`、`ui/viewmodel/IssueDetailViewModel.kt`、`utils/IssueManagementAvailability.kt` |
| PR 数据与缓存 | `repository/CNBApiRepository.kt`、`PullRequestRequestGate.kt`、`PullRequestPeriod.kt`、`data/local/PullRequestPageStore.kt` |
| PR 页面 | `ui/viewmodel/PullRequestListViewModel.kt`、`PullRequestDetailViewModel.kt`、`ui/screens/PullRequestDetailScreen.kt` |
| 评论与 NPC 状态 | `ui/components/CommentComposer.kt`、`CommentCard.kt`、`ui/comments/CommentPageLoader.kt`、`CommentRefreshPolicy.kt`、`data/model/CommentStatus.kt` |
| NPC/用户提及与头像 | `repository/NpcCatalogRepository.kt`、`NpcCatalogPreloader.kt`、`NpcSettingsCache.kt`、`ui/mentions/CommentMentions.kt`、`ui/components/NpcAvatarPrefetcher.kt`、`NpcAvatarCachePolicy.kt`、`CnbAvatar.kt` |
| 时间、假期与构建链接 | `utils/CnbTimestamp.kt`、`CnbBuildLink.kt`、`repository/ChinaHolidayCalendarRepository.kt`、`ui/format/IssueTabLabel.kt` |
| 账号会话与更新 | `auth/OAuthManager.kt`、`BrokerOAuthProvider.kt`、`OAuthProvider.kt`、`data/local/AccountSessionStore.kt`、`repository/UpdateRepository.kt`、`network/UpdateApiService.kt` |
| 诊断 | `diagnostics/`、`ui/screens/DiagnosticsScreen.kt`、仓库 `.cnb/collect-app-logs.sh` |

补充说明：[PR 缓存/加载/日期范围](pr-cache-and-loading.md)、[默认开启](collaboration-open-first.md)、[跨仓 PR](cross-repository-pr-loading.md)、[文件页崩溃](pr-files-crash-regression.md)、[限流/文件差异](pr-rate-limit-and-file-diff.md)、[概览统计](pr-overview-statistics.md)、[NPC 状态](comment-npc-status.md)。旧文档的测试和策略按提交时间理解；最终行为以本交接和当前源码为准。

## 7. 验证完成度与待确认事项

本机早期没有 SDK；后来安装了临时 SDK `/private/tmp/cnb-account-sdk`，JDK 为 `/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home`。新会话先确认它们仍存在，不能沿用“本机无 SDK”的旧结论。跨 Alpha/Release 通道或隔离包切换使用 `clean --no-build-cache`，防止复用内联错误的 BuildConfig。

| 证据 | 已完成范围 | 不代表的结果 |
| --- | --- | --- |
| 历史账号资格/锁反转/恢复回归 | JVM、真实 MainActivity/安全存储/导航；LG、Mi MIX 2S 清空独立 `.eligibilitytest` 包数据后通过 | OAuth/资格使用 fake，不能替代所有真实服务场景 |
| 历史 PR 缓存与文件回归 | 当时 Alpha/Release 各 229 项 JVM 测试及 27 项手机 fixture 回归；日期范围后续 29 项相关 JVM 和 4 项设备 fixture 回归 | 不是当前 HEAD 全部功能的手机验收，不能推断真实限流与失效上游已恢复 |
| 最新 `1117aa0` | 本地编译/构建/lint、Alpha 单测与完整发行流水线、PR CI 通过 | 最新 NPC 状态/构建跳转未在手机验收 |
| 本文档 | 仅文档检查和交付 | 不新增 APK、不运行测试、不完成 main 合并 |

后续真实设备重点确认：

1. NPC 状态从 pending 到终态、多页评论刷新、角色头像；在 Issue 与 PR 里打开跨仓构建再返回原评论页。示例 Issue：`https://cnb.cool/maimai06/1/-/issues/2`。
2. PR 冷启动磁盘恢复、合格账号进入主界面即预加载、进入详情继续加载、后台暂停与账号切换隔离；联网限流要看实际日志。
3. 诊断跨重启/升级、Java 崩溃落盘、完整/筛选导出及清空。微信输入法与快速滚动头像也用真实设备回归。
4. 账号资格真实新设备或清空数据后先登录、同账号恢复、无资格认领、换账号及资格撤销；不能只做覆盖升级验收。测试清空独立包，不擅自清空日常 Alpha 数据。
5. Issue 管理写权限获批后再确定 UI/操作授权与回归，不在下一轮自行打开现有开关。

用于跨仓 PR 排查的用户例子：`https://cnb.cool/tdp/ecology/tdp-minecraft-live/-/pulls/2`。不要向这些真实 Issue/PR 发送测试评论，除非用户授权。

## 8. 合并与下一轮流程

1. 新会话先读 `agent.md` 和本文，检查工作区与远端。不直接在 main 改功能；保留用户已有改动，不 reset/rebase/强推。
2. 若用户开始新会话时已经完成合并，核对远端 main 的合并结果及源码，不再次合并旧分支；若 PR 仍开启且用户要求执行合并，先核对最终 HEAD 的所有 CI，失败先修复。
3. PR #17 当前标题/正文仍描述最初的 Issue 扩围和早期缺 SDK状态，合并前应按最终协作、账号资格与日志范围更新，并保留验证边界。
4. 合并方式遵循项目流程；不因 main 合并自行创建 Tag 或发布 Release。文档提交若只修改 docs，不触发 app 变更型 Alpha CD，但 PR 检查仍可能运行，需以最终 HEAD 核对。
5. 合并完成后同步 `origin/main`，在工作区可安全切换时更新本地 main，然后按用户新需求从更新后的 `origin/main` 创建 `feat/<简述>`。新需求未说明时先停在交接状态，不猜测下一模块。
6. 中文 Conventional Commits，body 写明变更/原因/约束；只暂存任务文件，不用 `git add .`。准确区分工作区、提交、推送、CI、设备安装/测试、main 合并和发布状态。

可供新会话复制的提示：

```text
继续开发 /Users/maimai06/Git/cnb-android-app，仅修改 Android 仓库。

先阅读 agent.md 和 docs/collaboration-handoff-2026-10-14.md，检查 git status --short 并保留已有改动，然后同步远端确认实际分支、HEAD、main 和 PR #17 状态。

协作代码基线是 feat/issue-management / 1117aa065702adc801636885b6e214023c12e63f，后续还有远端颜色资源清理 28ae067、交接文档及同步提交。1117aa0 的 Alpha 和 PR CI 已通过，交接时 PR #17 尚未合并。请重新核对最终 HEAD 的 CI；若尚未合并且检查通过，按项目流程完成合并。若已经合并，只确认结果，不重复合并。

合并后从更新后的 origin/main 按我随后提供的需求创建 feat/<简述> 分支。新模块需求未说明前不要自行开展新功能。不要创建 Tag，不修改 /Users/maimai06/Git/Auth-Service；后端共同协议仅只读参考。

保留账号会话与 CNB 凭据隔离、资格确认后预加载、账号代次防旧响应、PR/NPC 缓存和 429 冷却、APK 安全校验及诊断脱敏。Issue 管理仍为只读占位，未取得写权限不能开启。验证时区分 CI、fixture、真实账号联调与手机实测；最新 NPC 状态/构建跳转和日志导出仍有设备待验证项。
```
