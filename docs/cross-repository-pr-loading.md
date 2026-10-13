# 跨仓 PR 列表回归记录

## 问题与实现

用户报告 [tdp/ecology/tdp-minecraft-live#2](https://cnb.cool/tdp/ecology/tdp-minecraft-live/-/pulls/2) 未出现在协作页。该 PR 从用户持有的 fork 提交到上游仓库；原列表只遍历“我的仓库”，缺少上游目标仓库。

CNB OpenAPI 的 `/user/repos` 和仓库详情响应声明 `forked_from_repo.path`。Android 在两套仓库结果中解析该来源摘要，从已有账号仓库缓存中补入上游候选，并对路径去重。合并两套仓库摘要时，允许个人主页的来源字段补齐可见仓库摘要的空字段；原仓库可见性保持优先。Secret 仓库及已知 Secret 上游仍从候选中排除。

每个候选仍调用 `/{repo}/-/pulls`，分别携带当前用户名的 `authors` 或 `assignees`，并使用 `state=all` 供界面组合开启/关闭筛选。请求继续经过原并发上限、间隔、429 冷却、分页和失败重试，不额外逐仓库读取详情。

条目、去重键和详情导航使用响应的 `repo.path`，缺失时使用 `base.repo.path`，再缺失才使用查询仓库。`head.repo` 表示源 fork，不能替代目标仓库。

范围基于账号当前可访问仓库及返回的 fork 来源。已删除 fork 或接口未提供来源的其他跨仓 PR 仍需可用的账号级 PR 查询接口，不能凭 PR 编号或公开仓库搜索推断完整列表。

2026-10-14 恢复每仓库两组 `state=all` 个人查询，避免按状态拆成四组。旧 fork 来源持续 404 时暂停该仓库其他请求、合并失败提示并允许重新读取目录后重试；其他仓库不受阻。客户端没有经过验证的旧/新路径映射，不能把相似仓库名当成改名证明。缓存兼容和实现边界见 [PR 缓存与重复打开优化](pr-cache-and-loading.md)。

## 验证

- 新增 4 项 JVM 回归，覆盖 fork 来源解析、补齐/去重、已知 Secret 排除、缓存复用、作者/处理人请求字段与目标仓库回退。
- Alpha 全量 211 项单测通过，lint 0 错误/16 项警告；Kotlin 编译、Debug 和 unsigned Alpha Release 构建通过。独立设备包构建也通过。
- LG 手机清空独立 `.eligibilitytest` 包数据，运行 `AccountEligibilityStartupTest,ApkValidationTest`，12 项全部通过（20.676 秒）。新增场景实际点击协作页、PR 和“我创建的”，确认跨仓 PR 显示且详情请求发往上游；账号切换和 APK 校验回归也通过。
- 设备使用 test-only CNB/资格服务夹具，未读取或发送真实账号凭据，不能代替用户真实 PR 的线上回读。匿名读取公开仓库的官方 API 返回 401；未取用浏览器或手机凭据绕过鉴权。
- `git diff --check` 通过。修复继续在用户指定的 `feat/issue-management` 分支提交，CI 结果及产物版本在交付消息中核对。
