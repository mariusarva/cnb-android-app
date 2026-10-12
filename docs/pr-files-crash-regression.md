# PR 文件页闪退回归记录

## 原因与修复

用户在 `0.1.14-alpha.65` 中点击上游 PR 的“文件”页后闪退。连接的小米 MIX 2S 的 crash buffer 留有两次同样的主线程异常：

```text
java.lang.IllegalArgumentException: Key "README.md" was already used.
If you are using LazyColumn/Row please make sure you provide a unique key for each item.
```

`PullRequestDetailScreen.PRFiles` 直接将 `ChangedFile.filename` 用作 LazyColumn 唯一键；同名或多个空文件名会产生键冲突。已核对 [CNB ListPullFiles](https://api.cnb.cool/#/operations/ListPullFiles)：响应包含 `filename`，接口不分页，一次性返回所有变更文件；本次不属于字段名称解析错误。

文件页改用 Compose 默认位置键，使每条记录都有独立标识，保留全部文件和各自的变更统计。没有通过文件名去重丢弃记录，也没有调整 PR 请求路径或鉴权。

## 设备回归

复用独立 `.eligibilitytest` 包及 test-only CNB/账号资格夹具，从真实 MainActivity 的协作列表打开跨仓 PR，再点击文件页：

- 同时返回两个 `README.md`，分别显示不同变更统计，滚动到第 22 条后切到概览再打开文件页。
- 同时返回两个空文件名以及没有 patch 的二进制文件，确认全部变更仍能显示。
- 保留跨仓列表、上游详情路由、账号门禁/切换/撤销和 APK 校验场景。

修复前新增同名文件测试以相同的 `Key "README.md" was already used` 失败；修复后清空独立测试包数据，14 项设备测试全部通过（26.209 秒）。第一次运行时手机处于 Dozing，未找到 Compose 层级；唤醒后完成了上述复现和验证。测试结束已卸载两个独立测试包，未清理或覆盖用户日常 Alpha 包。

设备测试使用夹具，未读取或发送真实账号凭据；真实 Alpha 的崩溃日志和夹具的前后对照共同用于定位。本次没有抓取真实 PR 文件接口的完整响应，也不将夹具结果表述为修复后真实服务联调。

## 本地验证

使用临时 SDK `/private/tmp/cnb-account-sdk`，以下任务均通过：

```sh
ANDROID_HOME=/private/tmp/cnb-account-sdk ./gradlew clean \
  testDebugUnitTest lintDebug compileDebugKotlin assembleDebug assembleRelease \
  -PCNB_APP_ID=cnb-android-app \
  -PCNB_AUTH_SERVICE_BASE_URL=https://auth.maimaioo.top/ \
  -PCNB_VERSION_NAME=0.1.14-alpha.1 -PCNB_VERSION_CODE=14 \
  --no-daemon --continue --console=plain
```

211 项 JVM 单测全部通过，lint 0 错误、16 项警告；Debug 和本地未签名的 Alpha Release 构建通过。独立设备包和 androidTest 构建通过，`git diff --check` 通过。继续在用户指定的 `feat/issue-management` 分支提交；对应提交的 CI 与产物版本在交付消息中核对，不创建 Tag。
