# 评论中的 NPC 调用

## 系统 CodeBuddy 与仓库 NPC

Issue/PR 评论输入框中选择系统 `CodeBuddy` 时直接插入 `@CodeBuddy`。加载 `npc/CodeBuddy` 的角色与模型配置后，系统入口仍保持系统提及，不进入仓库模型列表。系统头像继续复用现有目录与缓存。

仓库入口 `npc/CodeBuddy` 保留独立模型选择，生成 `@npc/CodeBuddy(模型名)`；其他仓库角色继续生成 `@仓库路径(角色名)`。不改写手动输入的完整提及或历史评论。

依据：2026-10-19 核对的 [CNB NPC 官方文档](https://docs.cnb.cool/zh/build/npc.html) 及 [CodeBuddy README](https://cnb.cool/npc/CodeBuddy/-/blob/main/README.md)。官方将 `@CodeBuddy` 系统入口与 `@仓库路径(角色名)` 自定义 NPC 分开定义。
