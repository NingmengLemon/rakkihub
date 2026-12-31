# 多工作区绑定评估

2026-12-29 调研上游 `ad431bc5b`（feat(workspace): 支持同时绑定多个工作区），2026-12-30 复评并修正前置关系。用户已决定暂缓多工作区绑定以及后台 shell、共享存储挂载。

## 上游提交本身做什么

- 助手与 `ConversationConfig` 增加 `extraWorkspaceIds`，带默认值，不新增 Room 列。
- 主工作区仍是 `workspaceId`，附加工作区为额外绑定的工作区；本地目前只有本地与 SSH 两种工作区。
- 多工作区时 `workspace_*` 工具增加必填的 `workspace` 参数，系统提示逐个介绍各工作区，审批按目标工作区判断，工具标签带工作区名，删除主工作区后由下一个已绑定的工作区接替。
- 选择面板改为本地单选、远程多选，助手设置页复用；Web 端配置增加对应字段。

## 前置关系

- 后台 shell 与共享存储挂载不是多工作区的功能前置。只有原样复制上游 `WorkspaceTools`、`WorkspaceReminderTransformer` 时，它们的 API 才是编译前提；按本地接口重写这两个文件即可完全绕开。
- 云沙箱工作区（`439e2fd5e`、`a8857476b`）不是 `ad431bc5b` 的前置，属于另一项独立工程。
- 若将来恢复多工作区，推荐直接做裁剪版；完整版把后台 shell 与共享存储一起带入，规模和兼容风险都高得多。

## 裁剪版范围与兼容

- 定位为 1 个本地工作区加多个 SSH 工作区；不改 Room、不新增 DataStore key。
- `Assistant.extraWorkspaceIds` 与 `ConversationConfig.extraWorkspaceIds` 带 `emptySet()` 默认值；清理助手引用时按工作区集合处理，只有主工作区变化才清 `workspaceCwd`。
- 只在有多个可用工作区时给 `workspace_read_file`、`workspace_write_file`、`workspace_edit_file`、`workspace_shell` 增加必填的 `workspace` 参数；审批按目标工作区判断，解析失败不能回落到默认工作区；保留 C65 超时、C89 前台超时清理与 C212 路径规范化/免审批防穿越边界。
- 提示词按工作区生成；只有主工作区带 `cwd`，本地工作区保留 `/skills`、`/builtin_skills`、`/upload` 段落。保留 C103、C165、C168.2、C206 的工具 UI 定制。
- UI 需要把 `WorkspaceSelectSheet` 改为本地单选、SSH 多选，并共用 `AssistantBasicPage`、`FilesPicker` 的调用；C176/C185/C193 属于工作区详情页与编辑器，不是绑定 UI 的直接改动点。Web 类型补 `extraWorkspaceIds`。
- 旧构建和官方客户端能忽略 `extraWorkspaceIds`，但重新保存时会丢掉该字段；官方兼容导出可不裁掉它，也可显式清空后补样本验收。会话在 `bindConfig` 时快照助手的工作区集合，老会话不自动继承后来新增的附加区。
- 规模估计约 500 到 700 行含测试，无需数据库迁移。

## 完整版才涉及的两套独立功能

### 后台 shell

- 主线提交为 `4ebfde221`（squash 已包含 `f99a6bb91`、`c23492234`、`bc413447c` 的内容），另有 `8e2afbd3c` 与 `9135903d1`；`27ef05ede` 的前台超时清理已由 C89 移植。
- 会引入 `BackgroundShellManager`、前台服务与通知、`BackgroundTasksSheet`、`run_in_background`/`shell_output`/`shell_kill`、`WorkspaceCapabilities.backgroundShell`。
- `4ebfde221` 还把 `MessageQueue` 换成 `ConversationInbox`，并引入持久化 `UIMessagePart.Notice`；这与本地 C66/C70 排队消息恢复冲突，旧构建和官方客户端对 `Notice` 的兼容也需要单独处理。

### 共享存储挂载

- 上游 `fab0c077d` 引入 `WorkspaceStorageMount`、`workspaces.storage_mounts`、bind mount、设置卡片与 github 渠道 `MANAGE_EXTERNAL_STORAGE`。
- 本地 Room 35 与上游 35 schema 不同，需要新建 35 到 36 迁移，并同步 `OfficialDatabaseSchema`、identity 与 `KNOWN_EXTRA_COLUMNS`；升级后旧构建无法打开数据库。
- 本地 `WorkspaceManager`、`WorkspaceBackend`、`LocalWorkspaceBackend`、`WorkspaceRepository`、`WorkspaceTerminalSessionManager` 的挂载表是固定的，改为按工作区拼接时要保留 `/skills`、`/builtin_skills`、`/tool_outputs`、`/upload`。C111 stdio MCP 进程是否可见共享存储需要单独决定。

## 当前状态

2026-12-30 用户决定暂缓多工作区、后台 shell 与共享存储；如果恢复，优先按裁剪版评估，后台 shell 与共享存储各自独立立项。
