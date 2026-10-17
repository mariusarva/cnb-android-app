# 首页同步 Android 接入

实现基于 Auth-Service 的 `home-preferences-v1`，后端同步提交为 `cb351de3ecb0d99f5b954831999006fdc6ac2f61`（PR #5）。正式契约由 Auth-Service 的 `docs/home-preferences-sync-contract.md` 维护。本模块完成客户端与本地自动测试，不代表服务已部署或两台真实设备已联调。

## 范围与界面

同一账号自动同步常用项目、钉住状态、顺序和首页布局。首页布局改为按账号保存，旧设备布局仅用于首次迁移；其他设置、CNB 凭据和项目摘要继续保存在原来的位置。设置增加“多设备同步”，展示状态、最后成功时间并可立即同步或重试。

服务未支持端点（404）、直连授权模式或无账号会话时，保留本机数据并显示暂不可用；不会把这些错误当成空首页。同步独立于 Alpha 资格，正式版也使用同一客户端。

## 组件与持久化

- `HomeSyncClient`：独立 Auth-Service HTTPS 客户端，GET/PATCH 和 SSE 仅发送账号会话及应用/安装标识，禁止重定向，不携带 CNB token，不记录同步正文。短请求与 SSE 分别设置超时。
- `HomePreferences`：沿用同一 Keystore 加密首选项，把界面内容、按账号的布局、确认快照、永久待提交队列、冻结请求和迁移备份一次提交。写盘失败不发布成功；存储无法解码时禁止覆盖原数据。
- `HomeSyncCoordinator`：账号串行调度器。登录、前台恢复、联网恢复、通知重连立即检查；本机修改约一秒后提交；SSE 健康每 300 秒检查，否则每 60 秒检查。进入后台、退出和切号取消任务及长连接，恢复后检查。网络重试使用退避及抖动，遵守 Retry-After。
- `WorkbenchViewModel`：首页、仓库和设置共用原偏好入口；切号校验代次，旧响应及旧撤销提示不能回写新账号。远端数据等待拖拽结束后应用，项目详情仍从 CNB 按原权限加载。

首次导入区分未初始化与有效空配置；已有云端顺序和布局优先，只追加本机独有且无解除记录的项目，超过 100 项时整批停止并保留原数据。迁移备份不会在后续登录时重新导入。

在途 mutation ID、base revision 和操作正文冻结；超时或进程重启先原样重试，再处理后续本机操作。响应只确认对应批次，随后重放后来产生的本机操作。仅明确未执行的冲突允许重新组批；旧 pin 的解除前提不随新快照提升。撤销在途解除需等待原解除确认，并使用原 applied_revision；后续其他设备的解除仍可否定这次撤销。排序不会创建已解除项目。

SSE 只提示 revision，成功 GET/PATCH 后才更新确认快照。远端应用不生成新的上传操作；通知和轮询共用调度器。重复、乱序、漏发、断线和服务正常结束长连接均由 GET 补齐。服务端目前只有单实例进程内广播，跨实例和真实代理 SSE 需要单独验证。

## 共享 fixture 与验证

`app/src/test/resources/home-preferences-v1.json` 从后端原样复制，SHA-256：

`6e21c9ebd4ca2e309cb4cdbbbf56b5e342e34cb6ae63e8b13c44964e244087ae`

HTTP 编解码测试使用同一 fixture 的状态、请求及响应，覆盖空状态、pin/unpin、解除因果、冲突、重放、幂等错误和轻量检查。另测会话续期后的原请求重试、HTTPS 与重定向边界、SSE 解析、按账号隔离、晚到响应、拖拽延后、首次迁移与项目上限、存储失败和后台取消。

本机命令（使用占位配置，不访问真实账号）：

```sh
JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home \
ANDROID_HOME=/private/tmp/cnb-sync-sdk \
CNB_APP_ID=cnb-android-app CNB_AUTH_SERVICE_BASE_URL=https://auth.example/ \
./gradlew testDebugUnitTest assembleDebug assembleRelease --offline --no-daemon
```

部署后仍需完成测试环境真实账号认证、代理 SSE/轮询降级、两台设备的并发/离线/切号验证。普通单元测试和本地 APK 构建不替代这些验收。

## 下一轮版本

Alpha 流水线基线改为 `0.1.15`，使用共享 `v0.1.15-alpha` Tag，安装包序号由版本服务分配。正式发布可选择更高版本（例如 `v0.2.0`），沿用原分配参数，不从版本名计算 versionCode。此能力要求部署含版本周期修复的 Auth-Service；源码合并不等于服务已更新。
