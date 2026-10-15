# App 诊断记录与排查

Debug 与启用 `CNB_ALPHA_API_DIAGNOSTICS=true` 的 Alpha 构建记录本应用的脱敏诊断事件。普通 Release 不记录，诊断 Activity 禁用，页面入口隐藏。

## 复现后导出

1. 安装包含本功能的 Alpha，复现问题。出现 Java 崩溃时重新打开 App。
2. 打开“我的 → 设置 → 诊断日志”。未登录或卡在资格确认时，从登录页或 Alpha 资格页的“诊断日志”进入。
3. 点“导出完整日志”，在系统文件选择器中保存到 Download。完整导出忽略界面筛选，读取全部保留期内的轮转文件。
4. 记录复现时间、操作步骤、App 版本及提交号。文件头同时包含版本和提交号，方便匹配 CI APK 与混淆映射。
5. 需要在电脑上分析时，用实际保存的文件名取回：

```sh
adb pull /sdcard/Download/cnbapp-full-实际时间.log .
```

“导出筛选日志”对全部保留的历史事件应用筛选；界面和剪贴板只使用最近 1000 条。复制最多 65536 个字符，超过时保留最近的完整事件并提示使用导出，避免剪贴板大小限制。

保存位置由用户选择，不申请额外存储权限，不自动上传。Alpha 诊断 Activity 为 `exported=false`，不能通过 ADB 或其他 App 直接打开；Debug 保留原来的 ADB 控制台入口。

## ADB 实时记录

电脑需要 Android platform-tools，无需安装 `rg`。以下命令只读取 `CNBDebug` 标签，不清空 logcat：

```sh
# 当前系统缓冲区快照
bash .cnb/collect-app-logs.sh --output cnbapp.log
# 持续记录；多设备时指定序列号，Ctrl+C 停止
bash .cnb/collect-app-logs.sh --device your-device-serial --follow --output cnbapp-live.log
# 直接使用 adb 也可以
adb logcat -d -v threadtime -s 'CNBDebug:*' > cnbapp.log
```

脚本拒绝覆盖已有输出文件。logcat 缓冲可能被系统覆盖，跨重启历史应使用 App 内导出。

```sh
# 成功读取的头像，包括来源
grep -E 'category=avatar .*result=success' cnbapp.log
# 网络/API 故障
grep -E 'category=cnb-api .*result=failure' cnbapp.log
# PR 查询、缓存与限流
grep -E 'category=(pr-list|pr-rate-limit|pr-cache)' cnbapp.log
# 账号恢复、更新与崩溃
grep -E 'category=(oauth|account|update|crash)' cnbapp.log
# 所有警告、错误
grep -E 'level=(WARN|ERROR)' cnbapp.log
```

logcat 的栈按行分片，每行带相同 `session/seq/category/level/result` 和 `line`，筛选时保留对应栈。App 导出的文件按事件写入，多行栈紧随事件首行；用 App 的筛选导出可保留整个事件，简单 `grep` 文件只会保留匹配行。

## App 内筛选参数

```text
category=avatar result=success
category=cnb-api level=warn,error
category=pr-list,pr-rate-limit,pr-cache
category=oauth,account,update
category=crash
result=cancelled
query="HTTP 429"
query=cache_source=disk
query=session=某个进程标识
```

字段之间按 AND 匹配；`category/level/result` 逗号多值按 OR 匹配，忽略大小写。多个 `query` 和普通关键词按 AND 匹配；带空格的值使用双引号。筛选输入不写入日志。

## 记录内容与关联字段

| 分类 | 用途 |
| --- | --- |
| `app/lifecycle/navigation` | 启动版本、Activity 生命周期、路由模板、主 Tab 和协作页签 |
| `network/process-exit/crash` | 网络能力、Android 11+ 历史退出原因、Java 未捕获异常 |
| `oauth/oauth-http/oauth-ui/account/profile` | 登录保存、授权、刷新复用/轮换、会话交付、账号代次、资格状态和资料读取 |
| `update/update-download/update-api` | 登记、认领、资格恢复、冷却、更新检查、APK 下载与校验 |
| `cnb-api` | CNB API 的开始/结果、HTTP 状态、耗时、安全请求标识、异常类型和栈 |
| `pr-list/pr-detail/pr-rate-limit/pr-cache` | PR 扫描、分页、范围、缓存、详情失败和 429 等待 |
| `avatar/npc-preload` | 头像来源/加载结果、NPC 预加载开始/停止及目录结果 |
| `main-data/repository/issue/code/build` | 首页、仓库、Issue、文件与构建的业务层异常 |
| `diagnostics` | 诊断初始化、保存和复制故障 |

每条包含 `category/level/result/session/seq/thread`。时间使用完整 UTC 日期，文件头注明导出时的设备时区。`session` 是随机的进程标识，与登录账号会话无关；`seq` 是该进程内的事件序号。`result` 包括 `event/start/success/failure/cancelled`。

网络事件增加 `call_id`（本地请求编号）、`endpoint`（优先使用 Retrofit 方法名）、`resource_ref`（CNB 路径指纹）、安全格式的服务端 `request_id`、耗时和归一化 `retry_after_ms`。API 的 4xx 为 WARN、5xx 为 ERROR；请求取消为 INFO/CANCELLED。`redirects` 统计 OkHttp 的 prior response，可能也包含鉴权重试。

账号记录只包含登录布尔值、账号代次、稳定的资格状态和会话交付分类，不含账号凭据。头像的 `cache_source` 为 `memory_cache/disk/network`，不含图片内容。

## 崩溃栈还原

CI 将混淆后的 Alpha/Release APK 保存到 Release，同名 `-mapping.txt` 单独保存到该提交的构建附件，下载入口为对应构建记录的“附件”或提交的附件页（`/-/commit/<完整提交号>?tab=attachments`）。附件按提交归档，同一提交再次构建时仍用不同版本号的文件名区分。

mapping 归档步骤放在创建 Release 之前，归档失败会阻止后续发布。Alpha 和正式版都显式指定 `commit: $CNB_COMMIT`，避免 Tag 构建默认上传到 Release；设置 `ttl: 0` 永久保留，不随临时工作目录清理而丢失。配置遵循[官方附件插件说明](https://cnb.cool/cnb/plugins/cnbcool/attachments)。历史 Release 已上传的映射保留原位置，新构建不再向 Release 上传 mapping。

必须使用与故障 APK **同版本、同提交**的映射，旧映射不能还原新 APK。

从 `category=crash` 事件提取 `exception/caused_by/suppressed` 与 `at ...` 栈行，使用 Android SDK 的 R8 retrace 工具：

```sh
retrace matching-mapping.txt stacktrace.txt
```

`SourceFile/LineNumberTable` 保留，映射会将混淆类/方法还原到源码位置。公开提交号从 `CNB_COMMIT` 或 `CNB_COMMIT_SHA` 注入；本地可通过 `-PCNB_BUILD_COMMIT=<公开 SHA>` 指定，未指定时为 `local`。这不改变版本分配、更新或签名协议。

## 持久化范围和限制

- 私有 `noBackupFilesDir/diagnostics` 使用 JSONL 逐条保存，5 个文件各约 2 MiB，轮转上限约 10 MiB。恢复和导出仅包含最近 7 天；容量先耗尽时更早的数据会被淘汰。
- 覆盖升级、进程重启后保留；卸载、清除 App 数据会删除，系统备份不迁移这些日志。
- 内存保留最近 1000 条，异步写入队列最多 1024 条。文件头报告本进程 `dropped_this_process` 和 `storage_failures_this_process`；强制结束进程、磁盘写入失败可能留下缺口，计数不会跨进程累计。
- Java 崩溃尽力保存排队的前文，再同步落盘异常。每个原因最多 48 帧、8 层原因链、4 个 suppressed 异常，总事件限 16000 字符；超过会裁剪。
- Android 11+ 记录最近 5 次系统进程退出的时间、reason、status、importance。没有读取 ANR/native 原始 trace、系统 bugreport 或其他应用日志；启动诊断初始化前的故障可能只有系统 logcat。
- 不记录请求/响应正文、query 原文、Authorization、token、邀请码、授权码、评论/文件正文、SSID/IP。异常不复制原始 message 或 Throwable.toString，仅保留类型和调用栈。
- 清空等待本地文件删除完成；若删除失败，页面显示失败。已经导出的文件不随清空操作删除。导出是某个时点的快照，导出期间新事件继续收集，需要时再次导出。

## 本轮构建记录

2026-10-14 使用本机 SDK `/private/tmp/cnb-account-sdk`，占位 OAuth 配置进行构建。以下命令完成 Debug、Alpha Kotlin 编译、APK 构建和 lint：

```sh
ANDROID_HOME=/private/tmp/cnb-account-sdk \
CNB_APP_ID=cnb-android-app CNB_AUTH_SERVICE_BASE_URL=https://auth.example/ \
./gradlew clean assembleDebug assembleRelease lintDebug \
  -PCNB_VERSION_NAME=0.1.14-alpha.1 -PCNB_ALPHA_API_DIAGNOSTICS=true \
  --no-build-cache --no-daemon --console=plain
```

本轮没有新增或运行本地单元测试、设备测试，没有覆盖安装日常测试手机。持久化跨重启、崩溃落盘、文件导出/筛选/清空需要后续在设备实测；CI 的现有测试与签名 APK 校验以对应提交的流水线结果为准。本地未注入受控签名，Release 构建产物不能视为已签名的发行包。

普通 Release 另用 `clean assembleRelease -PCNB_VERSION_NAME=0.1.14 -PCNB_ALPHA_API_DIAGNOSTICS=false` 构建成功。生成的 Manifest 和 BuildConfig 中诊断 Activity 与开关均为 false；Alpha 中 Activity 开启且不对外导出。脚本 `bash -n .cnb/collect-app-logs.sh` 与 `git diff --check` 通过。
