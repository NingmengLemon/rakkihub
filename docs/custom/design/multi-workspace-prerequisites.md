# 多工作区绑定前置基础设施

2026-12-29 调研上游 `ad431bc5b`（feat(workspace): 支持同时绑定多个工作区）后，决定先登记本地尚未移植的依赖，暂不实现；之后重新评估时从本文件出发。

## 上游提交本身做什么

- 助手与 `ConversationConfig` 增加 `extraWorkspaceIds`，带默认值，不新增 Room 列。
- 主工作区仍是 `workspaceId`，附加工作区为额外绑定的工作区；本地目前只有本地与 SSH 两种工作区。
- 多工作区时 `workspace_*` 工具增加必填的 `workspace` 参数，系统提示逐个介绍各工作区，审批按目标工作区判断，工具标签带工作区名，删除主工作区后由下一个已绑定的工作区接替。
- 选择面板改为本地单选、远程多选，助手设置页复用；Web 端配置增加对应字段。

## 尚未移植的前置基础设施

### 1. 后台 shell 子系统

本地完全没有后台 shell 的实现与入口，上游已有 `4ebfde221`（shell 支持后台运行）、`f99a6bb91`（空闲通知经会话收件箱反馈）、`c23492234`（后台任务面板）、`bc413447c`（重装 Rootfs、重新生成与压缩时的后台任务处理）、`9135903d1`（前台服务类型改为 `specialUse`）等提交。

- `BackgroundShellManager`、`BackgroundShellForegroundService` 及 manifest 服务声明与 `specialUse` 类型。
- `WorkspaceCapabilities.backgroundShell` 能力位，以及 `WorkspaceTools` 的 `run_in_background` 参数、`shell_output`、`shell_kill` 工具。
- `BackgroundTasksSheet`、工具 UI 的后台任务展示、`ChatService`/`ChatVM`/DI 接线、通知事件与收件箱消息。
- 本地现有 C65 的工具超时声明、C89 的前台命令超时清理，以及 C103/C165/C168 的工具标题与选择定制，都需要在移植后保留。

### 2. 共享存储挂载

本地没有上游 `fab0c077d` 的共享存储挂载功能。

- Room `workspaces.storage_mounts` 列及迁移：本地 Room 35 的 schema 与上游不同，不能直接套用上游的 `34.json`，需要为本分支写迁移，并把新列加入官方兼容导出的已知分叉与裁剪逻辑。
- `WorkspaceStorageMount`、路径规范化与访问校验、`WorkspaceRepository.setStorageMounts`/`extraBindMounts`。
- `WorkspaceManager`、`WorkspaceBackend`、`LocalWorkspaceBackend` 的 bind mount 与挂载失效处理；`WorkspaceTerminalSessionManager` 的挂载表。
- `WorkspaceStorageMountCard` 设置卡片、`WorkspaceDetailPage`/`WorkspaceDetailVM` 接线、github 渠道的 `MANAGE_EXTERNAL_STORAGE` 权限与 Android 11+ 文件访问引导。
- `WorkspaceReminderTransformer` 的共享存储提示段落、写入审批按最长匹配目录判断，以及对应的单元测试。

### 3. 工作区工具与提示词的上游基线

- 上游 `WorkspaceTools` 与 `ChatToolFactory` 已经是 `conversationId`、多工作区目标与 `backgroundShellManager` 的参数布局；本地仍是单工作区加 `AgentSetting` 超时参数。
- 上游 `WorkspaceReminderTransformer` 包含共享存储与后台 shell 约束；本地有 `/skills`、`/builtin_skills`、`/upload` 等定制段落，需要逐段合并。
- 本地 C102/C103/C165/C168/C176/C185/C193 对 `WorkspaceDetailPage`、`WorkspaceToolUIs`、`FilesPicker`、`AssistantBasicPage`、`WorkspaceSelectSheet` 的改造，都需要在绑定 UI 和多工作区工具标题迁移时保留。

### 4. 绑定数据本身的兼容面

- `Assistant.extraWorkspaceIds` 与 `ConversationConfig.extraWorkspaceIds` 是带默认值的 JSON 字段，不改 Room；旧构建保存时会丢掉这两个字段，需要先确定是否接受该降级。
- `ConversationConfig` 的读写、助手切换同步主工作区时保留附加区、删除助手/工作区时的引用清理都需要同步调整；`cleanupAssistantReferences` 目前只清理单个 `workspaceId`。
- `WorkspaceSelectSheet` 仍只有单选回调，`FilesPicker` 和 `AssistantBasicPage` 的调用需要一起改；`WorkspaceToolUIs` 的标题、审批与选择包裹不能丢。

## 重新评估顺序

1. 先决定是否要完整移植后台 shell 与共享存储挂载；两者都是独立可评估的功能，不应为多工作区绑定顺手带入。
2. 若两者都不做，仍可评估一个裁剪版多工作区绑定：只移植 `BoundWorkspace`/`WorkspaceTargets`、`extraWorkspaceIds` 与单/多工作区工具参数，并按本地工作区接口重写工具、提示和 UI；不要直接复制上游 `WorkspaceTools` 或 `WorkspaceReminderTransformer`。
3. 若先做共享存储或后台 shell，分别按独立批次完成并补迁移、官方兼容裁剪和单测，再重新打开多工作区绑定评估。

云沙箱工作区（`439e2fd5e`、`a8857476b`）不在此清单内，它还会引入 Room 36、新的第三方协议和额外的能力位，属于另一项独立工程。
