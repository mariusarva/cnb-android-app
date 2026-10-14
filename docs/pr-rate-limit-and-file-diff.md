# PR 限流调查与文件差异回归

## 429 的证据与边界

读取用户复现后手机上的脱敏 `CNBDebug` 日志，按 `HTTP 429` 响应字段统计共 17 次：列表 `-/pulls` 14 次、评论 `-/pulls/2/comments` 2 次、详情 `-/pulls/17` 1 次。不能只搜索字符串 `429` 计数，成功响应的 request ID 也可能包含这些字符。

首次限流发生在 2026-10-12 23:52:42.056，之前一分钟记录了 24 次 CNB API 请求，未出现构建列表请求。PR 列表请求曾按约 300ms 间隔连续发送，随后详情也限流，列表在限流后约每 5 秒继续请求。

代码存在以下相互叠加的请求来源：每个仓库分别查询作者和负责人，fork 还查询上游；进入详情后列表扫描继续；列表、详情和评论的冷却未共享。列表在缺少 `Retry-After` 时只等待 5 秒，且把服务端等待时间截短到最多两分钟。

旧日志未记录 `Retry-After`，不能据此确定 CNB 的限流阈值，也不能确定配额按账号、Token 或 IP 划分。本次调整减少重复和竞争请求，不承诺完全消除服务端 429；构建请求不是此次首次限流的已证实来源。

## 请求协调

- 同一个 `CNBApiRepository` 的 PR 列表、详情、提交、文件及评论读写共用 `PullRequestRequestGate`，串行执行，正常请求启动间隔至少 500ms。
- 429 后改为至少 1 秒间隔；没有有效 header 时从 30 秒退避，连续限流递增至最多 5 分钟；服务端 `Retry-After` 更长时完整等待，不截短。
- 等待和请求可以取消。gate 不自动重放操作，尤其不重放评论写入；列表保留最多一次自动重试，后续失败仍通过已有失败详情和重试入口呈现。
- PR 列表仅在当前页面处于 RESUMED 且选中 PR 时扫描。进入详情、切到 Issue 或后台会取消扫描；返回只续载未完成页，保留已成功结果。
- 查询在 ViewModel 当前上下文中按目录顺序排队，仓库层负责 IO 调度，避免多个 IO 线程抢排队把上游推到后面。设备压力场景曾因此等待上游超时，调整后通过。
- 脱敏诊断的 429 摘要增加 `retry_after_ms=<数值>` 或 `unspecified`，不复制原始 header、query、凭据或响应 body。

## 文件修改展示

依据 [CNB ListPullFiles](https://api.cnb.cool/#/operations/ListPullFiles) 的 `patch` 字段，点击文件打开差异页：旧/新行号、增删高亮、等宽文字、文本选择及长行换行。展开、滚动和返回均复用已有文件响应，不新增网络请求。

接口缺少文本 patch 时显示明确提示，适用于二进制文件或差异受限的情况。同名和空文件名保留独立记录及各自 patch，不以文件名去重或作为唯一列表键。

## 最终验证（2026-10-13）

临时 SDK `/private/tmp/cnb-account-sdk` 已可用。使用现有 App ID、Auth-Service 配置及本地 Alpha 版本参数执行 `testDebugUnitTest lintDebug compileDebugKotlin assembleDebug assembleRelease --no-daemon --continue --console=plain`，最终全部通过：221 项 JVM 单测，lint 0 错误、16 项警告，Debug 与本地未签名 Alpha Release 构建通过。另行构建独立 Debug/androidTest 包。

连接的小米 MIX 2S 上，清空独立 `.eligibilitytest` 包数据后运行全部设备测试：21 项全部通过，53.624 秒。覆盖：

- 20 个额外仓库的渐进扫描，进入上游详情后超过三个请求间隔不再发送列表请求，返回后续载，成功的作者第一页没有重扫。
- 两条同名文件分别展示各自 patch，返回列表仍保留两条；二进制 null patch 显示提示；点击差异页不增加文件请求计数。
- 原有跨仓 PR 路由、账号资格/切换/撤销、APK 包名/版本/签名校验和构建布局/时区场景。

单测补充共享节奏、连续限流、600 秒服务端等待、不重放写入、取消等待、日志脱敏、diff 行号及接口解析。设备使用 test-only API fixture 和真实 MainActivity/导航/加密存储，没有对真实 CNB 服务施加限流压力，也没有将夹具结果表述为线上 429 已消失。测试后已卸载两个独立测试包，未清理或覆盖用户日常 Alpha 包。

`git diff --check` 通过。提交推送后以新 HEAD 的 Alpha CI 和 PR 检查为准，本轮不合并 main、不创建 Tag。
