# stdio MCP：专用工作区与 PRoot 子进程设计

> 状态：已落地（C111、C123、C126、C222、C223、C229）；末尾单独标注一处尚未落地的生命周期缺口。

## 目标与非目标

- **目标**：支持本地 stdio MCP Server 运行在专用本地工作区的 PRoot rootfs 中，与 SSE / Streamable HTTP MCP 共用 `McpSessionRegistry`、`McpManager`、工具审批与重连状态机。
- **非目标**：不自动创建工作区或下载 rootfs；不支持 SSH 工作区 stdio；不将 stdio 配置导出至官方 RikkaHub 兼容备份；不做跨客户端进程共享。

## 配置与持久化

- `McpServerConfig` 持久化的 `mcpServers` 仅保留 HTTP 子类；stdio 配置独立存放在 `Settings.stdioMcpServers`（独立 DataStore key，`SETTINGS_FIELDS` 登记），运行时经 `Settings.allMcpServers()` 转为非持久化的 `McpServerConfig.StdioServer`。
- 采用独立 key 是为了避免旧构建在解码 sealed class `McpServerConfig` 时因未知判别值整份设置失败；旧构建会忽略该 key 但会在归一化时清掉助手对 stdio 的引用（已知降级）。
- `StdioMcpServer.toString()` 对 `env` 做 key 级脱敏，不输出值；`SettingsNormalization` 与保存入口共同强制「同一工作区最多绑定一个 stdio Server」，重复项在归一化时保留第一条并同轮清理助手引用。
- 手动停止状态持久化在 `Settings.stoppedMcpServerIds`（C123），重启后仍保持停止，且不向模型暴露已停止 Server 的工具。

## 进程启动与终止（`platform/workspace`）

- 长期进程接口与一次性 `executeCommand` 分离：`WorkspaceProcessSpec`、`WorkspaceProcess`、`WorkspaceProcessLauncher`；本地实现为 `ProotShellRunner.launchProcess`（由 `WorkspaceManagerProcessLauncher` 桥接）。
- 启动流程：校验工作区具备 `capabilities().rootfs` 且 `shellStatus == READY` -> `patcher.patch(linuxDir)` -> 将 `env` 写成 rootfs 内 600 权限临时文件 `/tmp/rikkahub/mcp/<id>-<uuid>.env` -> 非登录 `sh -c` 执行 `PROCESS_WRAPPER`（`set -a; . "$1" || exit 1; set +a; echo "$$ $PPID" > "$2"; shift 2; exec "$@"`）。
- `stdin`/`stdout`/`stderr` 全走管道（非 PTY），`stderr` 经 `TeeInputStream` 旁路尾部到 `StdioLogBuffer` 供设置页查看（C126），不持久化。
- **优雅终止（C222）**：`PROCESS_WRAPPER` 通过 `exec "$@"` 用目标 MCP 进程替换启动 shell，pid 文件记录的 `shellPid` 即 MCP 主进程本身。`ProotShellRunner.launchProcess` 向 `terminateProot` 传入 `includeRootInGracefulTerm = true`，`selectGracefulSignalTargets` 在 `graceMillis > 0`（5 秒）时先向子进程再向仍在跟踪中的根进程发 `SIGTERM`，超时再多轮 `SIGKILL` 全部 tracees，最后 `--kill-on-exit` 兜底。
- **边界声明**：`env` 文件位于 rootfs `/tmp` 下，不进入备份/WebDAV/文件浏览器，但绑定同一工作区的 `workspace_*` 工具与 shell 仍可访问 `/tmp` 与 `/proc/<pid>/environ`，属于设计声明的非沙箱边界。

## 会话管理与取消安全（`McpSessionRegistry`）

- `McpSession` 统一管理 HTTP 与 stdio 运行态，stdio 侧持有 `process: AtomicReference<WorkspaceProcess?>`、`processExitJob` 与 `stableResetJob`（连接稳定 60 秒后重置重连计数，防止握手后闪退无限重启）。
- 连接阶段 `withTimeout(config.startupTimeoutMs)` 包裹 `sdkClient.connect(transport)`，`McpConnectionKey` 包含 `workspaceId`/`command`/`args`/`env`/`cwd` 以触发配置变更重连，`syncTools` 按类型写回 `stdioMcpServers`。
- **取消与关闭安全（C223、C229）**：`closeMcpResourcesNonCancellable` 在 `NonCancellable` 中先关 `stdin` 并终止 stdio 进程、再于 `finally` 中关闭 SDK client（避免 `StdioClientTransport.close()` 等待阻塞 stdout 读协程与进程关闭互锁）；`closeAttempt`（连接过期/超时/取消/异常/Throwable 分支）、`closeSessionResources`（旧连接替换、达最大重连次数）与 `closeSession`（`NonCancellable + Dispatchers.IO`）统一经此收尾，避免调用方取消打断关闭流程或残留孤儿进程。

## 工作区与启动生命周期保护

- **工作区删除与重装 Rootfs 联动（C229）**：`McpManager.withWorkspaceTeardown` / `McpSessionRegistry.withWorkspaceTeardown` 在整个删除工作区（`WorkspaceRepository.delete`）与重装 Rootfs（`WorkspaceRepository.installRootfs`）期间持有 `tearingDownWorkspaces` 门禁阻断新连接、取消进行中的连接并等待所有关联 stdio 进程（含 `reconcile` / `removeClient` 关闭任务以及已改绑或删除 Server 在旧工作区尚未退出的进程）彻底退出，同时为仍绑定的已启用项持久化 `stoppedMcpServerIds` 且不误清并发手动停服；`RepositoryModule` 通过惰性 lambda 接线避免与 `McpManager` 形成 Koin 循环依赖；`WorkspacePage` 删除确认弹窗在存在绑定 stdio Server 时给出提示。

## 已知未落地缺口

以下一项为原设计预期但当前代码尚未实现的生命周期保护，已同步登记在 [`../roadmap.md`](../roadmap.md)：

1. **启动时 `tmp` 清理与 `McpManager` 初始化并发竞态**：当前 `RikkaHubApp` 异步执行 `cleanupWorkspaceTempDirs()`（`WorkspaceManager.cleanupAllTempDirs()` 直接递归删除 `tmp` 与 `linux/tmp`），与 `McpManager.init` 的自动拉起并行执行，且未跳过存活 MCP 进程的临时目录。
