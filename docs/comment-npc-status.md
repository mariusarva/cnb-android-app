# 评论中的 NPC 状态

Issue 与 PR 共用评论卡片，读取对应评论的 `statuses.npc`，在正文下展示 NPC、角色头像及各执行状态的数量。点击状态区域查看流水线说明和构建链接。

## 数据依据

- [api.IssueComment](https://api.cnb.cool/#/schemas/api.IssueComment)
- [api.PullRequestComment](https://api.cnb.cool/#/schemas/api.PullRequestComment)
- [api.StatusGroup](https://api.cnb.cool/#/schemas/api.StatusGroup)：`key.name`、`key.slug`、`statuses`。
- [api.StatusItem](https://api.cnb.cool/#/schemas/api.StatusItem)：`state`、`context`、`description`、`target_url`。

状态语义：`pending` 为进行中，`success` 为成功，`failure` 为失败，`error` 为错误，`skipped` 为已跳过。`pending` 不能区分排队与执行中；未知状态不映射为成功。没有状态字段时不凭评论正文或 NPC 回复猜测触发结果。

头像复用已缓存的 NPC 仓库与角色配置，CodeBuddy 使用 `npc/CodeBuddy`。不为状态行重新下载配置，不引入另一套头像缓存。配置未覆盖的角色使用占位头像。

“查看构建”解析 `cnb.cool` 的 HTTPS 构建详情链接，提取链接中的实际仓库路径和构建号，通过 `Routes.buildDetail` 打开 App 内构建详情，复用详情/日志缓存及账号访问门禁。使用链接的仓库，避免把跨仓 NPC 的构建误定位到评论所在仓库。关闭状态弹窗后导航，返回回到原来的 Issue/PR 评论页；非法链接不提供构建入口。

不使用需要 `repo-cnb-history:r` 和 Reporter 权限的 NPC observability 接口，也不使用网页的内部 `auth_context` 字段。评论读取仍使用现有 `repo-notes:r` 权限，没有扩大授权范围。展示模型仅解析必要字段，不保存执行上下文或凭据。

## 刷新与限流

Issue 详情处于前台时、PR 的评论标签处于前台时，每 15 秒随评论刷新状态；页面暂停或退出时取消读取。首次与手动刷新完整分页，自动刷新首尾页及包含 `pending` NPC 的中间页，终态的中间页不再单独轮询。

Issue 与 PR 共享分页逻辑，每页最多请求 100 条、页请求间隔至少 500ms；自动刷新最短间隔 3 秒。失败使用 30 秒起的指数退避，429 遵守完整 `Retry-After`；401/403/404 停止自动重试，保留手动恢复入口。请求失败保留已有评论，不重复发送。发送成功后保留本地已确认评论，直到服务端列表回显。

## 当前验证范围

已核对官方评论协议及用户提供的 CNB Issue 页面，网页在发起 NPC 调用的评论下展示执行状态及构建链接。网页内部响应与公开 API 的状态组格式不同，实现以公开 API 的 `key` 和 `statuses` 为准。

本轮未新增或运行本地单元测试，未向 Issue/PR 发送测试评论，也未进行设备安装验证。需要后续用真实 Android 授权确认公开 API 的状态回显、运行到完成的刷新、多页评论及头像展示。

2026-10-14 使用 SDK `/private/tmp/cnb-account-sdk` 和占位 Broker 配置完成 Debug/Alpha Kotlin 编译、`assembleDebug assembleRelease lintDebug`，lint 为 0 错误、24 条现有警告；`git diff --check` 通过。本地 APK 未使用受控发行签名，发行包以对应提交的 Alpha CI 结果为准。
