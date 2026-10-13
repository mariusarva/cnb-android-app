# 协作页默认开启与加载优先级

Issue 和 PR 默认选中“开启”，不选中“关闭”。仍支持切换到关闭、同时选中两种状态；取消两种状态筛选时一起显示，并将开启条目排在前面。PR 的已合并条目属于关闭筛选。

## 请求顺序

Issue 先请求“分配给我”和“我创建的”开启列表，立即发布开启结果；随后请求两类关闭列表。刷新期间沿用原有关闭数据，关闭请求失败不会丢失已经取得的开启结果。

PR 自 2026-10-14 改为每个仓库按当前账号作者/负责人分别查询 `state=all`，状态在本地筛选，首轮由四组查询减为两组。所有仓库第一页优先，随后逐轮读取后续页；暂停后续载未完成页。开启仍默认可见并排序在前，但混合响应无法保证网络请求中的开启页先于关闭页。旧 fork 路径的 404 只暂停对应仓库，其他仓库继续加载。

PR 自进入主界面起后台扫描，进入 PR 详情和切换主界面 Tab 仍继续；应用退到后台或离开账号主界面时暂停。读取继续遵守共享请求节奏及服务端冷却。此前按开启/关闭分别请求的验证记录保留在下方，属于当时实现；当前缓存和扫描行为见 [PR 缓存与重复打开优化](pr-cache-and-loading.md)。

## 验证（2026-10-13）

使用临时 SDK `/private/tmp/cnb-account-sdk` 及现有 App ID、Auth-Service 和本地 Alpha 版本参数执行：

```text
testDebugUnitTest lintDebug compileDebugKotlin assembleDebug assembleRelease assembleDebugAndroidTest
--no-daemon --continue --console=plain
```

Debug 通过临时 init script 使用独立 `.eligibilitytest` 包名。224 项 JVM 单测全部通过；lint 0 错误、16 项警告；Kotlin 编译、独立 Debug/androidTest 和本地未签名 Alpha Release 构建全部通过。`git diff --check` 通过。

清空独立测试包数据后，在小米 MIX 2S 上运行全部 22 项设备测试，59.305 秒，全部通过。新增场景验证 Issue/PR 默认只选择开启、手动切换关闭，以及 PR 的开启第二页先于任何关闭请求；保留同名文件 diff、无 patch 提示、暂停续载、跨仓 PR、账号门禁及 APK 校验回归。

Issue loader 单测还验证：开启结果先发布、关闭加载期间缓存保留、关闭失败保留开启结果，以及取消开启加载时不再发送关闭请求。设备使用 test-only fixture，不能据此断言真实 CNB 的 429 已消失；限流证据与实现边界见 [PR 限流调查与文件差异回归](pr-rate-limit-and-file-diff.md)。

测试结束卸载两个独立测试包，未清理或覆盖日常 Alpha。推送后核对新 HEAD 的 Alpha CI 与 PR 检查，不合并 main、不创建 Tag。
