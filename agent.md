# 开发规范

## 提交规范

使用 **Conventional Commits**，消息用**中文**，格式：

```
<type>: <subject>

<body>
```

常用 type：

| type | 场景 |
|------|------|
| `feat` | 新功能 |
| `fix` | Bug 修复 |
| `refactor` | 重构（不影响功能） |
| `chore` | 构建、依赖、配置 |
| `docs` | 文档 |
| `test` | 测试 |

**body 要写清楚**：改了什么、为什么改、有哪些约束或注意事项。

---

## 开发规范

### 模块化与复用

- **可复用的逻辑必须抽离为独立模块**，禁止在多处重复实现相同功能
- 通用工具函数、常量、类型定义放入全局共享目录（如 `utils/`、`constants/`、`types/`）
- 业务逻辑与 UI 组件分离，公共组件放入共享组件目录
- 新增功能前先检查是否已有可复用的模块，避免重复造轮子
- 如果发现多处存在相似代码，主动抽离并替换，而不是继续复制

### 代码风格

- 保持代码简洁、可读，避免过度设计
- 遵循项目已有的代码风格和命名约定
- 函数/方法保持单一职责，长度适中
- 变量和函数命名表意清晰，避免无意义缩写

### 注释与文档

- 公共接口和复杂逻辑必须添加注释
- 注释使用中文，与提交消息保持一致
- 避免无用的注释和被注释掉的代码

### 分支管理

- `main` 分支保持可发布状态
- 功能开发使用 `feat/<简述>` 分支，不要求额外的模块层级
- Bug 修复使用 `fix/<简述>` 分支，不要求额外的模块层级
- 合并前确保通过所有测试
- 独立分支开发，不直接在 `main` 上改动，不污染 `main`

### Git 操作安全

- **动手前先看 `git status --short`**，识别已有未提交改动，不要删除、回滚、覆盖用户已有变更
- **只暂存当前任务相关文件**，不要 `git add .` 一把梭；不要提交临时文件、缓存、构建产物、`.DS_Store`、原型/实验文件
- **小步提交**：一次原子改动一个 commit，每个相对完整的功能点单独提交
- 提交后再次查看 `git status --short`，向用户说明仍未提交的本地文件
- 🚫 **禁止** `git push --force` 覆盖远端（如需覆盖用 `--force-with-lease`）
- 🚫 不对用户未明确要求的历史提交做 rebase、reset、force push
- 🚫 不使用破坏性命令清理工作区，除非用户明确授权

### 敏感信息与安全

- 不提交真实 Token、密码、密钥、生产域名等私密配置
- 示例配置只能使用占位值，如 `changeme`、`your-secure-token`
- 不在日志中输出完整 Token，仅可输出掩码后的提示
- 新增环境变量需在 README 或配置文档中说明

### 代码审查

- 提交 PR 前自行审查变更
- 确保无调试代码、无硬编码密钥或凭证
- 新功能需附带必要测试
- 推送前确认暂存区内容，确保不含无关改动

### 测试

- 新功能必须编写对应测试
- Bug 修复应补充回归测试
- 本机测试环境可用时，提交前运行相关测试并修复失败项
- 如果本机缺少 Android SDK、其他必需 SDK 或依赖，导致相关测试无法运行，必须记录尝试的命令和具体阻塞原因，不得声称测试通过；运行 `git diff --check` 及其他可执行的检查后，可以提交并推送当前功能分支，由 CI/CD 执行完整验证
- CI/CD 测试和构建通过后方可合并或发布；CI/CD 失败时应先修复，再合并或发布

---

## 发布 Tag

- 版本号使用语义化格式 `vx.x.x`（如 `v0.1.0`）
- 使用 annotated tag（`git tag -a`）
- tag 描述使用 Markdown，详细列出本次发布的能力与变化
- 推送 tag 前确认工作区干净，并确认对应提交已推送到远端分支

---

## 语言相关补充

### Go

- 修改后必须运行 `gofmt`
- 依赖变化必须同步更新 `go.mod` 和 `go.sum`
- 错误必须处理，不要吞掉 error
- 并发注意数据竞争，共享状态用 channel / 锁保护
- 涉及资金/多步写操作的逻辑在同一事务内原子完成

### 验证要求

- 后端变更至少执行：格式化、`go test ./...`、`go build ./...`
- 前端变更至少执行：`npm install`、`npm run build`
- 如果依赖未安装或网络受限，说明未能验证的原因

## Android 发布规则

- 发布前先查看最近一个 Release Tag 与当前改动范围：
  `git tag --sort=-version:refname`、`git diff <last-tag>..HEAD`、`git log <last-tag>..HEAD`。
- 版本号使用语义化版本 `vMAJOR.MINOR.PATCH`，Tag 使用 annotated tag（`git tag -a`）。
- 有不兼容的公开行为、数据格式或 OAuth 配置变更时递增 `MAJOR`；新增用户可见能力且保持兼容时递增 `MINOR`；Bug 修复、安全修复、构建配置、文档或测试变更递增 `PATCH`。
- 无历史 Tag 时，以 `app/build.gradle.kts` 的当前 `versionName` 作为候选基线；本项目当前候选基线为 `1.0.0`。当前工作区包含 OAuth、Android 标识和 CI/CD 等多类改动，不能只按本次最后一项配置变更决定版本，必须在打 Tag 前按完整 diff 重新分类。
- 创建 Tag 前同步更新 `app/build.gradle.kts`：`versionName` 去掉 Tag 前缀 `v`，`versionCode` 必须比已发布版本单调递增；完成单元测试、Debug/Release 构建和 APK 校验后再创建 Tag。
- Tag 描述使用 Markdown，列出本次发布的功能、安全、兼容性和已知限制；Release 构建使用受控密钥仓库注入的固定签名，不得把 keystore 或密码提交到仓库。
- 推送 Tag 前确认工作区干净，目标提交已经推送到远端分支，再执行 `git push origin <tag>` 触发 CNB Release 流水线。

### 正式 Release 的 Tag 更新内容

- 正式 `vX.Y.Z` 必须使用附注 Tag，并写入完整的中文 Markdown 更新说明。流水线从 `CNB_TAG_MESSAGE` 读取消息，将其用于 Release 正文和 App 更新页；不能只写版本号、合并标题或“发布正式版”。
- 生成说明前，核对最近一个**正式 Release Tag**（排除 Alpha 等预发布标签）到待发布提交的完整差异，覆盖期间已合入的功能与修复，不只概括最后一次提交或当前 PR。
- 使用面向用户的简洁列表，说明新增能力、体验优化和修复结果；同一功能的多次打磨合并为一项，不直接粘贴 Git 提交记录。必要时补充兼容性变化、安全修复或已知限制，不将方案、未完成能力或 fixture 验证写成已交付功能。
- **Tag 消息只写更新内容**，不要重复添加 `CNB Android App vX.Y.Z`、非官方声明或 `## 更新内容`。`.cnb/prepare-release.sh` 会根据实际版本自动生成以下正文结构：

  ```markdown
  # CNB Android App v<实际版本号>

  本软件为第三方开发的非官方客户端，与 CNB 官方无关。

  ## 更新内容

  <Tag 消息中的完整 Markdown 更新说明>
  ```

- Tag 消息示例（条目必须按实际发布范围重新生成，不能照抄）：

  ```markdown
  - 新增常用项目首页，支持钉住、解除钉住、撤销和拖拽排序。
  - 支持项目卡片与紧凑列表两种首页布局，可在设置中切换。
  - 完善代码与提交浏览，支持分支筛选并直接显示实际分支名称。
  - 修复“我的”页无法滚动及解除钉住提示持续显示的问题。
  ```

- 先将正文写入临时 UTF-8 文件，再用 `git tag -a vX.Y.Z --cleanup=verbatim -F /path/to/release-notes.md` 创建附注 Tag；必须指定 `--cleanup=verbatim`，避免 Git 把 `#` 开头的 Markdown 标题当作注释删除，并保留真实换行和 Markdown 字符；不要通过可能展开反引号或 `$()` 的命令字符串拼接正文。推送前用 `git for-each-ref --format='%(contents)' refs/tags/vX.Y.Z` 核对消息，并按前述发布规则确认版本、目标提交及验证结果。
- 更新说明按 UTF-8 编码不超过 8192 字节，与 Auth-Service 的 `notes` 上限一致；内容较多时归纳重复改动，不能直接截断正文。推送前逐字比对 Tag 消息与说明文件，并核对编码后的字节数。
- 常规正式发布使用 Tag 消息，不依赖提交标题或旧 Release 描述兜底。若显式设置 `CNB_RELEASE_NOTES`，它会优先覆盖 Tag 消息，须核对该覆盖内容；不改变 Alpha 的提交标题来源与历史说明累积方式。

## App Service 对接兼容

- 后端产品名称使用 App Service。共享配置只使用 `APP_SERVICE_BASE_URL`，Gradle 和 BuildConfig 使用 `CNB_APP_SERVICE_BASE_URL`；登录、账号会话、首页同步、更新及 CI 发布共用该地址。新版不读取旧授权/更新地址变量，不提供旧域名默认值或回退；统一地址缺失、仍指向旧域名或 APK 残留旧地址时必须停止构建/发布。URL 校验由 `.cnb/resolve-app-service-url.sh` 供 CI 解析、发布及 APK 检查共用。旧域名仅服务于已安装旧版的过渡更新；既有 HTTP/JSON/SSE 协议保持兼容。
- 发布凭据主用 `APPSERVICE_RELEASE_PUBLISH_TOKEN`，兼容旧名 `AUTHSERVICE_RELEASE_PUBLISH_TOKEN`。版本分配与元数据发布共用 `.cnb/resolve-app-service-token.sh`，新旧有效值冲突时必须在发送请求前失败，错误只显示变量名。
- 发布凭据只供受控 CI 使用，不写入 BuildConfig、APK、源码或日志；改配置键名时沿用原值，真实密钥配置和轮换另行处理。
- 修改发布脚本、凭据或服务地址解析时运行 `.cnb/tests/prepare-release-test.sh`、`.cnb/tests/app-service-publish-test.sh` 和 `.cnb/tests/build-env-test.sh`。离线 fixture 验证不能写成真实服务发布或真机验证。
