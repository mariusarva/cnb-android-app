# 评论中的 NPC 调用

## 系统 CodeBuddy 与仓库 NPC

Issue/PR 评论输入框中选择系统 `CodeBuddy` 时直接插入 `@CodeBuddy`。加载 `npc/CodeBuddy` 的角色与模型配置后，系统入口仍保持系统提及，不进入仓库模型列表。系统头像继续复用现有目录与缓存。

仓库入口 `npc/CodeBuddy` 保留独立模型选择，生成 `@npc/CodeBuddy(模型名)`；其他仓库角色继续生成 `@仓库路径(角色名)`。不改写手动输入的完整提及或历史评论。

依据：2026-10-19 核对的 [CNB NPC 官方文档](https://docs.cnb.cool/zh/build/npc.html) 及 [CodeBuddy README](https://cnb.cool/npc/CodeBuddy/-/blob/main/README.md)。官方将 `@CodeBuddy` 系统入口与 `@仓库路径(角色名)` 自定义 NPC 分开定义。

## NPC 替我上班

Issue/PR 评论输入框提供默认关闭的「NPC 替我上班」开关。开启后，本条评论中的 NPC 可写代码、推送并创建 PR；服务端要求当前用户具备仓库开发者及以上权限。开关不自动添加或改写提及，仍需在正文中使用 `@CodeBuddy` 或仓库角色。

开关与当前仓库、编号的草稿一起保存，切换 PR 标签、Activity 重建及从附件选择器返回时保留。发送期间禁止修改，失败保留草稿和选项，成功仅清空本次正文；当前详情页继续保留用户的工作模式选择，刷新也不改变，直到手动关闭。离开详情后进入新的详情页，工作模式默认关闭。

账号内业务 ViewModel 由 Activity 的 ViewModel 持有，重建页面时保留正在执行的请求，切换账号或结束 Activity 时销毁。评论成功结果由 ViewModel 保留，页面按发送编号确认草稿清理，避免只清空旧页面，也避免旧结果清空后来输入的相同草稿。

2026-10-19 核对的 [CNB OpenAPI](https://api.cnb.cool/swagger.json)：`POST /{repo}/-/issues/{number}/comments` 的 `api.PostIssueCommentForm` 与 `POST /{repo}/-/pulls/{number}/comments` 的 `api.PullCommentCreationForm` 均支持布尔字段 `work_mode`，沿用 `repo-notes:rw` 授权。启用时发送 `work_mode: true`，关闭时省略该字段，保持普通评论协议。工作模式权限校验失败时提示检查仓库角色和授权，不通过标签或流水线绕过服务端校验。
