# PR 概览统计纠正

## 原因与接口依据

旧 `PullRequest` 模型照搬了 `additions`、`deletions`、`changed_files`、`commits` 四个字段，并全部默认成 0。CNB `GetPull` 的公开响应定义没有这些统计字段，界面却直接渲染默认值，因此出现非空 PR 显示“+0 / -0、0 文件、0 提交”。旧提交读取还没有传分页参数，默认只得到 10 条，不能用于总数。

官方 `ListPullFiles` 一次返回所有变更文件，文件行数由 `additions`/`deletions` 给出；`ListPullCommits` 明确要求按 `page`/`page_size` 读取完整提交列表。本次没有使用其他平台的字段、猜测统计 API 或从正文/patch 估算行数。

匿名读取公开仓库 PR17 的这三个 API 返回 HTTP 401，未读取或复制用户 Token；实际修复依据公开 API 合同与受控回归，不声称已从匿名调用验证 PR17 的线上总数。

## 最终行为

- 移除概览模型中不存在的统计字段，统计独立建模；未知值保持 null，不能把失败或未完成当作零。
- 点开 PR 即从缓存计算并展示已有统计，同时启动文件、完整提交与概览读取，不等待概览响应成功；缺少的数据在各自响应完成后补齐。文件和提交页及统计共用现有缓存、并发去重和限流 gate，重复打开不重新拉取有效缓存。
- 文件数量来自完整文件响应；增删行数按文件统计相加，使用 Long 防止总数溢出。任一文件缺失行数时对应总数未知，界面显示“行改动未提供”；只有已确认的空列表或明确零值才显示 0。
- 提交以 100 条/页读取至空页，按 SHA 去重跨页重叠；分页失败、重复页、缺少 SHA 或超过上限作为失败，不缓存不完整结果或当作总数。
- 统计尚未取得时显示 —，加载时说明正在更新；失败保留已有成功部分，提供“重试统计”。概览手动刷新重新读取统计，切页继续复用已经取得的内容。
- 文件页和差异页同样区分缺失行数与真实零；更换 PR 时清空统计，旧任务按版本隔离。

## 验证

新增单测覆盖未知与空列表、完整总数、缺失文件行数、Long 求和、提交分页及重叠、后续页失败和重复页不缓存。设备回归覆盖不切页得到完整统计、统计失败不出现伪零并可恢复、缓存重开与内容页不重复请求，保留既有跨仓 PR、文件差异、账号资格和 APK 校验场景。

本地 Alpha 与 Release 分别以 `clean --no-build-cache` 执行 `testDebugUnitTest lintDebug compileDebugKotlin assembleDebug assembleRelease`，Alpha 额外执行 `assembleDebugAndroidTest`，均成功。每个通道的 JVM 单测均为 234 条、0 失败；lint 无错误，16 条既有警告、3 条信息。SDK 使用 `/private/tmp/cnb-account-sdk`，Gradle 使用本机已缓存的 8.7；Alpha 通过临时 init 脚本将 debug applicationId 后缀设为 `.eligibilitytest`，与日常安装隔离。本地 Release APK 未使用生产签名，线上签名仍由 CI 校验。

Mi MIX 2S（lineage_polaris）上清空隔离测试包数据后，AndroidJUnitRunner 全组 29 条通过，包含统计及分页、失败重试、缓存、跨仓 PR、文件差异、账号资格和 APK 校验。首次尝试因设备熄屏导致 Activity 页面测试无法找到 Compose 层级；确认电源状态为 Dozing、唤醒后重新执行通过，不按源代码失败处理。测试不清除日常 App 数据，结束后卸载隔离包。

推送后以同一提交的 PR 检查和 Alpha CI/CD 为准。本轮继续 `feat/issue-management`，只修改 Android，不合并 main，不创建 Tag。

2026-10-13 后续调整将统计启动移到概览请求前，概览失败或缓慢不再阻止统计读取；并未增加独立统计接口或额外重复请求。本次 `compileDebugKotlin lintDebug` 与 `git diff --check` 通过，未重跑手机测试，上述 234 条单测和 29 条设备回归是首次统计修复的记录；本次提交的服务端检查由 CI 执行。
