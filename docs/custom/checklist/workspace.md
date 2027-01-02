# 明细：工作区与 MCP

本文件是 [checklist.md](../checklist.md) 的明细，覆盖本地/SSH 工作区、终端、编辑器、预览安全与 MCP（含 stdio 与 OAuth）。

<a id="c89"></a>

## C89 workspace 前台命令超时后的孤儿进程清理

- 落点：新增 `platform/workspace/src/main/java/me/rerere/workspace/ProotTermination.kt`（`terminateProot`）；`platform/workspace/src/main/java/me/rerere/workspace/ProotShellRunner.kt` 在前台命令启动前把 shell 与 PRoot 的进程号写进 Rootfs 的 `/tmp/rikkahub/exec/<uuid>.pid`，超时或取消时按 pid 文件结束整组进程；`platform/workspace/src/main/java/me/rerere/workspace/WorkspaceShellRunner.kt` 的 `readResult` 增加 `terminate` 回调，默认仍是 `destroyForcibly`；新增 `platform/workspace/src/test/java/me/rerere/workspace/ProotShellRunnerCommandTest.kt`
- 理由：上游 #2225。前台命令超时或线程被中断时 `destroyForcibly()` 直接 SIGKILL PRoot，它跟踪的进程会脱离跟踪继续运行，命令本身和 `&` 启动的子进程都会残留。改成在 PRoot 还活着时扫 `/proc` 的 `TracerPid`，多轮 SIGKILL 它跟踪的所有进程，最后一个退出后 PRoot 自己退出；不能靠 PRoot 收到 SIGQUIT 清理，它从应用进程继承了屏蔽 SIGQUIT 的信号掩码
- 合并注意：只覆盖前台命令；上游的后台命令（`4ebfde22` 的 `workspace_shell` 后台运行、`workspace_shell_output`、`workspace_shell_kill`）没有移植，也没有对应的后台命令面板。`HostShellRunner` 仍用 `destroyForcibly`。pid 文件放在 Rootfs 的 `/tmp/rikkahub/exec` 下，结束时删除；刚启动时 shell 可能还没写入，`terminateProot` 最多等 1 秒再退回 `destroyForcibly`。workspace 模块有 25 条 Unix-only 测试在 Windows 上必然失败（`ExampleUnitTest` 4、`RootfsInstallerTest` 1、`SshWorkspaceBackendTest` 20；`/bin/sh` 不存在、路径要求绝对 Unix 路径），与本次改动无关
- 测试：新增 `ProotShellRunnerCommandTest` 2 条（启动脚本先写 `$$ $PPID`、命令文本作为位置参数传入）；workspace 模块测试在 Windows 上 25 条既有失败（新增 2 条通过）；app JVM 803 条、ai 345 条不受影响；assemble、spotless、markdownlint 通过。真机上「超时后进程确实不再残留」没有验证，判据是 pid 文件与 `/proc` 扫描逻辑和上游同款实现

<a id="c102"></a>

## C102 工作区编辑器返回时恢复滚动并收起 IME

- 落点：`WorkspaceFileEditorPage` 使用 `rememberScrollState()` 并把它传给 `TextField`；`ON_PAUSE` 保存 `ScrollState.value`、`clearFocus(force = true)` 并隐藏输入法；`ON_RESUME` 和加载完成后的 effect 恢复位置；`savedScroll` 用 `rememberSaveable`。
- 理由：从 Recents 切回时，焦点恢复会把页面滚回光标并自动弹出输入法，用户切出前的浏览位置丢失。
- 合并注意：恢复只在页面存活或重建时生效，不做草稿持久化；编辑器仍不能跨进程保存未提交文本，见 C106。不要无条件去掉 `ON_PAUSE` 的清焦点：C124 起只在切出时正在源码态编辑、且回来时仍是源码态的情况下恢复焦点和输入法，预览态不恢复。
- 测试：开发机 200 行文件，无键盘和键盘打开两种切出场景，返回后滚动位置一致且不自动弹键盘。

<a id="c103"></a>

## C103 工作区写/编辑文件显示运行状态

- 落点：`WorkspaceToolUIs` 的 `WriteFileToolUI` / `EditFileToolUI` 标题按 `loading && callComplete && !isPending` 选择 Writing/Editing 文案；四个 locale 增加运行中和无路径默认文案。
- 理由：工具执行期间仍显示完成态的 “Write/Edit”，用户会以为卡在思考末尾；有明确运行态后至少能看出正在写文件。
- 合并注意：`callComplete=false` 表示参数还在流式生成，此时不冒充执行中；等待审批也不显示 Writing/Editing。Gemini 的 `functionCall` 是整块到达，参数生成阶段没有可展示的 part，进入执行后才显示运行态。
- 测试：编译与全量 JVM 通过；按工具执行路径检查标题分支，未单独构造 Gemini 真机工具样本。

<a id="c104"></a>

## C104 工作区终端支持 IME 文本输入

- 落点：新增 `TerminalImeEditText`，用正常 `TYPE_CLASS_TEXT` 作为隐藏 IME 宿主；`commitText`、`finishComposingText` 把提交文本按 UTF-8 写给 `TerminalSession`，退格、Enter、Tab、控制键单独转发；`WorkspaceTerminalViewClient` 在 IME 模式下优先聚焦该宿主并 `restartInput`；`TerminalView` 保持可聚焦以支持长按选择/复制。C125 起默认走传统直连，只有打开 tab 的 IME 开关才创建并聚焦该宿主。
- 理由：`terminal-view` 0.118.0 的 `TerminalView` 把 inputType 设成无文本类，Gboard/Fcitx 的拼音组合没有正常 `InputConnection` 承接，候选提交会丢失。
- 合并注意：终端核心仍是上游 AAR，不要改 `terminal-view` 二进制；输入法宿主是 1dp 透明视图，设置 `importantForAccessibility=NO`。硬件键盘事件和 IME 的 `sendKeyEvent` 都要转发给终端，长按选择不能因为聚焦宿主而失效。C125 把宿主改为可选，默认直连时不再创建；升级 terminal-view 后要重测中文、日文、退格和 Enter。
- 测试：开发机装 Rootfs 后用 Fcitx5 提交“你好”、退格和执行；焦点恢复后重新点终端，拼音候选仍进入隐藏宿主，空格提交“你好”，组合中的退格没有误删终端字符；长按终端文本显示 Copy/More 选择工具栏。用户用 Gboard 中文/日文复核正常。

<a id="c105"></a>

## C105 工作区 Markdown 预览与源码切换

- 落点：`WorkspaceFileEditorPage` 对 `.md`/`.markdown` 默认显示 `MaterialMarkdown` 预览，顶栏在“预览/源码”间切换；超过 512,000 字符只显示过大提示并保留源码入口；HTML/SVG 继续走原 WebView 预览。
- 理由：Markdown 文件原来只有 raw 文本，工作区里查看说明文档不方便；静态 HTML/SVG 已有 WebView，不需要重复造。
- 合并注意：C234 已将预览切换为 `MarkdownBlock` 并接入相对图片解析，详见 [C234](#c234)。大文件必须有上限，否则一次组合整份文档会卡 UI。
- 测试：开发机用含标题、加粗、列表的 `.md` 验证默认渲染和源码切换；超限分支只做代码审查。

<a id="c106"></a>

## C106 工作区编辑器未保存退出保护

- 落点：`WorkspaceFileEditorPage` 记录加载基线 `loadedText` 和当前文本，`dirty` 只在可编辑且无加载错误时成立；`BackHandler` 和顶栏返回都调用 `requestExit()`；弹窗提供 Save/Discard/Cancel，Save 成功才 pop，Discard 直接 pop，Cancel 留在编辑页；`BackButton` 增加可选 `onClick`。
- 理由：编辑后直接返回会静默丢改动；至少要在离开前给一次保存机会。
- 合并注意：`textState` 故意不 `rememberSaveable`，旋转或进程死亡仍会丢未提交文本；这里只保护主动返回。保存失败时保持弹窗并显示错误 toast，不能 pop。新增文案在四份 locale。
- 测试：开发机验证未保存弹窗、Discard 返回；保存路径复用原有保存函数，未单独构造可写文件验证。全量 JVM、spotless、assemble 通过。

<a id="c111"></a>

## C111 stdio MCP 服务器

本项是一个功能，按 9 个阶段落地。设计见 [design/stdio-mcp.md](../design/stdio-mcp.md)；早期登记用了 C111 至 C119 九个顶层编号，依次对应 C111.1 至 C111.9；C112 至 C119 保留，不再用作顶层编号；新项编号以 [`checklist.md`](../checklist.md) 的索引为准。

### C111.1 配置与持久化

- 落点：`McpConfig.kt` 新增 `StdioMcpServer`（id、commonOptions、workspaceId、command、args、env、cwd、启动超时，`toString` 对 env 脱敏）；`Settings.stdioMcpServers` 默认空列表；`SettingsStore.STDIO_MCP_SERVERS` 新 DataStore key 和 `SETTINGS_FIELDS` 条目；`Settings.allMcpServerIds()` 统一 HTTP+stdio id，`SettingsNormalization`、`ConversationConfig.getAssistantOf`、`SettingsRoutes`、`ConversationRoutes` 都用它；`OfficialSettings.forOfficialExport` 清空 stdio 并过滤 assistant 引用。
- 理由：stdio 配置不能塞进 sealed `McpServerConfig` 的 `mcpServers` JSON，否则旧构建遇到未知 `"stdio"` 判别值会整份设置解码失败；独立 key 让旧构建忽略配置，新构建仍能识别 assistant 引用。
- 合并注意：旧构建能解码但无法运行 stdio，保存设置时不会删除新 key；旧构建的归一化只认 HTTP id，会清掉 assistant 的 stdio 引用，这是已知降级。官方导出不包含 stdio；自家备份保留。该阶段只落配置，进程启动和 registry 接线在后续阶段；workspace 唯一性、command/NUL/cwd 校验在保存入口和 launcher 阶段补齐。`ConversationConfig`、`SettingsRoutes`、`ConversationRoutes` 已改用 HTTP+stdio id 并集；`AssistantDetailVM` 的 MCP 列表和聊天附件面板的 MCP 入口在 C111.4 已切到 `allMcpServers()`。
- 测试：`SettingsStdioMcpTest` 覆盖序列化往返、旧 JSON 默认空、env `toString` 脱敏、归一化保留 stdio assistant 引用、官方导出清空 stdio 和引用；`ConversationConfigTest` 覆盖绑定会话保留 stdio 引用；`SettingsFieldsTest` 的字段清单和落盘 key 快照同步。

### C111.2 rootfs 进程 launcher

- 落点：`WorkspaceShellRunner` 增加 `launchProcess`；新增 `WorkspaceProcessSpec` / `WorkspaceProcessContext` / `WorkspaceProcess` / `WorkspaceProcessLauncher`；`WorkspaceManager.launchProcess` 负责 id/cwd 校验和上下文组装；`ProotShellRunner.launchProcess` 复用 `prootArgs`、`ROOTFS_ENV`、`--kill-on-exit` 和 pid 文件，使用非登录 `-c`，把 env 写成 rootfs `/tmp/rikkahub/mcp/<id>-<launch-token>.env`（每次 launch 唯一），wrapper 先 `set -a` 注入环境再 `exec`；`WorkspaceProcess.close(graceMillis)` 走 `terminateProot`，MCP 层不需要直接结束 PRoot；`WorkspaceManagerProcessLauncher` 给 MCP 层使用。
- 理由：stdio MCP 需要长期 stdin/stdout/stderr，不能走一次性 `executeCommand`；进程必须运行在 rootfs 里，并保留现有 PRoot 进程组终止和 rootfs 临时目录清理语义。
- 合并注意：cwd 按 rootfs 绝对路径处理，不复用 workspace 相对映射；env 文件不进入备份/WebDAV/文件浏览器，但同一工作区的 workspace 工具和 shell 仍可访问 rootfs `/tmp` 及运行中进程的 `/proc/<pid>/environ`，这是已声明的非沙箱边界；启动失败返回明确错误，HostShellRunner 不支持长期进程；registry 接线见 C111.3，配置 UI 见 C111.4。
- 测试：`ProotShellRunnerProcessCommandTest` 覆盖 proot 参数、rootfs cwd、唯一 env/pid 路径、env/pid 文件参数和 wrapper；`WorkspaceManagerProcessLauncherTest` 覆盖上下文转发、`close(graceMillis)` 转发、非法 id/cwd 拒绝和 HostShellRunner 不支持错误。Windows 上完整 `:workspace:test` 仍有既有的 `/bin/sh`/路径基线失败，新增定向测试通过。

### C111.3 registry 接线

- 落点：`McpServerConfig` 新增运行时子类 `StdioServer`（不写回 `mcpServers` 持久化列表）；`StdioMcpServer.toRuntimeConfig()`；`Settings.allMcpServers()` 合并 HTTP 与 stdio；`McpManager` 用合并列表 reconcile、过滤工具；`McpSessionRegistry` 对 stdio 启动 `WorkspaceProcessLauncher`，用 `StdioClientTransport` 接 stdin/stdout/stderr，`withTimeout(startupTimeoutMs)` 包住 connect（工具同步仍走 SDK 默认超时），独立协程观察进程退出并触发重连，关闭时先关 stdin 并终止进程再关 client（见 C229）；成功连接后 60 秒稳定期才清零重连预算，避免握手后崩溃无限重启；HTTP 仍保持连接成功即清零；`syncTools` 把发现结果写回 `stdioMcpServers`；`McpConnectionKey` 把 workspace/command/args/env/cwd 纳入重连判断；DI 注入 `WorkspaceManagerProcessLauncher` 和 `WorkspaceDAO`。
- 理由：stdio 和 HTTP 共用现有 session 状态机、重连预算和工具同步；不能让运行时子类进入旧构建的 `mcpServers` JSON，也不能把 stdio 工具写回 HTTP 列表。
- 合并注意：stdio 配置从 C111.4 起有添加/编辑入口；`AssistantDetailVM` 和聊天附件面板的 MCP 入口都使用 `allMcpServers()`。OAuth 对 stdio 不生效；启动 tempDir 清理和 `McpManager` 初始化的保序见 C230。进程退出把 exit code 写进状态；C126 起 registry 用 Tee 旁路保留 stderr 尾部，设置页可查看，仍不做结构化摘要。
- 测试：`McpConnectionKeyTest` 覆盖 stdio command/args/env/cwd/workspace 变化触发重连、工具元数据不触发；`SettingsStdioMcpTest` 覆盖 `allMcpServers()` 合并和 runtime 字段。真实 rootfs echo Server 的 initialize/listTools/callTool 已在设备上验收，见 C111.4。

### C111.4 配置 UI

- 落点：`SettingMcpPage` 列表合并 HTTP 与 stdio，Add 菜单分 HTTP/stdio，删除按类型写回对应列表；`SettingMcpDetailPage` 从 `allMcpServers()` 查找，stdio 走独立的 `StdioMcpConfigure`（启用/名称、专用工作区、命令、参数、env、cwd、启动超时），保存/删除/工具开关按类型写回 `mcpServers` 或 `stdioMcpServers`；`AssistantDetailVM.mcpServerConfigs` 也改用 `allMcpServers()`，助手 MCP 页才能选择和显示 stdio Server；工作区列表只显示 `capabilities().rootfs`、`READY` 且已有 rootfs 的本地工作区；保存按钮要求名称、工作区、命令、非相对 cwd 和不小于 1000ms 的启动超时；`AssistantDetailVM` 和聊天附件面板的 MCP 入口也改用 `allMcpServers()`。
- 理由：配置结构已经落地，但没有 UI 就无法创建或编辑 stdio Server；复用现有 MCP 详情页可以把工具开关和状态显示一起带过来。
- 合并注意：新增文案已走四份 locale；env 输入用密码视觉变换，多行参数/环境变量用本地文本状态，避免过滤空行后无法输入第二行；workspace 绑定唯一性由 C111.5 在保存入口补，C111.6 又在归一化层兜底；命令 NUL/换行和 rootfs 二次校验仍由启动阶段补。
- 测试：现有 C111 的 JVM 测试覆盖配置归一化和 runtime 合并；本阶段没有新增 Compose/JVM UI 测试，靠开发机手动验收添加、编辑、删除、助手 MCP 选择和聊天附件面板入口。本地 workspace rootfs 用 perl 写了一个最小 stdio MCP Server，验证 initialize、tools/list、工具写回和 Connected 状态；表单文案已走四份 locale。callTool 的真实 UI 路径用本地 OpenAI 兼容 mock 服务驱动 `mcp__Echo__echo`：模型发出工具调用，UI 显示 `Called tool`，Echo 返回 `ECHO: calltool-device`，工具结果回传后输出最终回复；在 `3.1.1-custom.3418+5235dce` 上复验。

### C111.5 UI 收尾

- 落点：`SettingMcpDetailPage` 的 stdio 基础页增加连接状态、重启/停止按钮、工作区冲突提示和 env 显示切换；保存按钮在 workspace 已被其它 stdio Server 占用时禁用；删除确认明确工作区不删除。基础页改成 CardGroup 分组（服务器、进程、运行时），开关行整行可点。停止/重启按钮经 `McpManager.stopClient`/`restartClient` 落到现有 session 生命周期；手动停止的保留语义见 C111.8 与 C123。`AssistantMcpPage` 顶栏增加设置入口，已有 Server 时也能进入全局 MCP 配置页。
- 理由：C111.4 已经能配置和连接，但详情页看不到状态、无法手动停止/重启，两个 Server 也能静默绑定同一个工作区；已有 Server 后助手 MCP 页没有入口回全局配置，也会把状态/停止功能藏在不可达位置。
- 合并注意：停止只结束当前 session，配置和工作区保留；重启先移除旧 session 再重新 addClient，避免旧 client 仍在时提前返回；C111.8 起手动停止会阻止后续 reconcile 自动拉起，直到点服务器重启或配置被禁用；C123 起停止 ID 持久化，app 重启后仍保持；未保存的草稿不会生效；没有可用工作区时下拉项直接跳工作区页（C111.9）；工作区 id 不在 eligible 列表中时显示本地化的不可用提示，不再显示原始 id。
- 测试：`:app:compileGithubDebugKotlin`、`:app:testGithubDebugUnitTest`；开发机手动验收停止/重启、管理入口和 `Connected` 状态；工作区冲突提示按代码路径核对；CardGroup 分组为服务器、进程、运行时三段。callTool 的设备验收见 C111.4。

### C111.6 workspace 唯一性与列表提示

- 落点：`SettingsNormalization` 在按 id 去重后再按 `workspaceId` 去重，空 workspace 用自身 id 作为键，保留第一条；`SettingMcpPage` 的删除确认对 stdio 明确“专用工作区和 rootfs 不会被删除”，与详情页一致。
- 理由：C111.5 的唯一性只在保存按钮上，恢复/导入的重复配置仍会启动两个 Server；列表页删除提示还沿用通用文案，和详情页不一致。
- 合并注意：归一化会静默丢弃后出现的重复 workspace 配置，只保留第一条；UI 保存入口的冲突提示仍在，防止用户新建重复配置。停止在 C111.5 时只是 session 级；C111.8 起手动停止由 `manuallyStopped` 保留，后续 `allMcpServers()` 写入不会再经 reconcile 自动拉起；C123 起标记写入 `Settings.stoppedMcpServerIds`，app 重启后仍保持停止。
- 测试：`SettingsStdioMcpTest` 新增同 workspace 去重、不同 workspace 保留；`:app:testGithubDebugUnitTest`。

### C111.7 归一化引用收口

- 落点：`SettingsNormalization` 先算出按 workspace 去重后的 `stdioMcpServers`，再用这份列表构造 `validMcpServerIds`，使被丢弃的重复项在同一个归一化轮次里也从 assistant 引用中移除；补 test 覆盖“丢弃项的 assistant 引用同轮清掉”和“空 workspace 按 id 保留”。
- 理由：C111.6 的 `validMcpServerIds` 在去重前计算，引用被丢弃项会残留一轮，虽然运行时解析不到、下次设置写入会自愈，但状态不一致。
- 合并注意：归一化仍然静默保留第一条；被丢弃项的 assistant 选择不会迁移到保留项，只会在同一轮被清掉，这是有意的。
- 测试：`SettingsStdioMcpTest` 覆盖同 workspace 去重、不同 workspace 保留、空 workspace 不同 id 保留、丢弃项引用同轮移除。

### C111.8 手动停止的运行时保留

- 落点：`McpSessionRegistry` 维护运行时 `manuallyStopped` 集合；`stopClient` 先标记再移除 session，`reconcile` 对已标记的配置不再自动拉起；`restartClient` 清除标记后 remove+add；配置被禁用/删除时集合自动清理。`McpManager.getAllAvailableTools` 经 `availableMcpTools` 过滤已标记停止的 Server，停止期间不再把工具提供给模型。C123 起标记同时写入 `Settings.stoppedMcpServerIds`，`reconcile` 启动时从设置恢复。
- 理由：C111.5 的停止只是移除当前 session，之后任何 `allMcpServers()` 写入（工具开关、另一个 Server 的 syncTools 回写）都会经 reconcile 重新启动，用户会看到“停止后自己又连上”；停止后仍把工具挂给模型，模型只会调用到一个运行时不可用的工具。
- 合并注意：`manuallyStopped` 在 C111.8 时只在内存里，app 重启后恢复启用；C123 起停止 ID 持久化到 `Settings.stoppedMcpServerIds`，app 重启后仍保持，点服务器重启或禁用/删除配置才清除；停止期间配置编辑仍保留；配置被禁用、删除或暂时无效（如名称为空）时归一化会清掉标记，重新有效后会再启动。工具过滤只剔除手动停止的 Server，不按临时断线状态剔除，避免重连期间工具列表抖动。
- 测试：`McpToolAvailabilityTest` 覆盖已绑定 Server、手动停止、未绑定、Server 禁用、工具禁用和全部停止时为空；设备上停止 Echo 后 mock 端只收到 1 个非 MCP 工具，点服务器重启后恢复为 2 个并完成 `mcp__Echo__echo` 调用。

### C111.9 无工作区导航

- 落点：`StdioMcpConfigure` 的工作区下拉在没有 eligible 项时，点击直达 `Screen.Workspaces`，提示文案改为“去工作区页安装 rootfs”。
- 理由：C111.4 的空状态下拉只关闭菜单，用户需要自己找到扩展页；这是配置流程的断点。
- 合并注意：仍然只列本地、READY 且有 rootfs 的工作区；到工作区页后用户需自行创建/安装，再回来选中。
- 测试：编译；设备上可在无 eligible 工作区时点击该项验证导航。

<a id="c120"></a>

## C120 MCP 工具失败重试元数据

- 落点：`McpTool` 增加带默认值的 `retryable` / `reentrant`；`McpManager.callTool` 用 `withMcpToolRetry` 做最多 2 次尝试（初次加 1 次重试，间隔 500ms），`shouldRetryMcpTool` 区分「未发出」与「已发出」失败；工具卡片增加「可重试」「可重入」两个开关，保存时复制 `enable`、`needsApproval`、`retryable`、`reentrant`，`description`/`inputSchema` 仍取最新存储值。设计见 [design/mcp-tool-retry.md](../design/mcp-tool-retry.md)。
- 理由：MCP 工具有瞬时失败，但自动重试对非幂等工具有副作用；逐工具标注让用户只对确认安全的工具开启，默认保持现状。
- 合并注意：`retryable` 默认 false；只开 `retryable` 时只重试 `McpClientUnavailableException` 这类确定未发出的失败，其他异常、超时和 `isError` 结果还要求 `reentrant`；取消不重试；最多 2 次尝试；不改变 LLM 请求的重试策略；`mergeTools` 按名字保留已有配置，保存工具开关时不能只复制 `enable`/`needsApproval`。
- 测试：`McpToolRetryTest` 覆盖未标记、未发出、已发出、reentrant、error result、未发出/已发出的次数上限、取消不重试、判定函数和字段序列化；`McpToolAvailabilityTest` 不受影响；工具卡片的两个开关由 `onToolChange` 复制并持久化。

<a id="c123"></a>

## C123 MCP 手动停止态跨进程

- 落点：`Settings` 增加带默认值的 `stoppedMcpServerIds`，DataStore key 为 `stopped_mcp_server_ids`；`SettingsNormalization` 只保留当前存在且启用的 MCP Server ID，禁用、删除或名称为空时清掉；`McpSessionRegistry.reconcile` 启动时把持久化 ID 合入 `manuallyStopped`，`stopClient`/`restartClient` 同步写入；官方导出口清空该字段；stdio 状态说明改为“重启 app 后仍停止”。
- 理由：手动停止原本只在内存，app 重启后会自动拉起，用户明确停掉的 Server 会自己回来；持久化让停止语义符合预期，同时保留配置和工作区。
- 合并注意：字段有默认值，旧设置和旧备份解码为空集合；旧构建忽略这个 key，但不会删除它。只持久化启用的有效 ID，禁用/删除即视为恢复默认；点服务器重启会清掉停止标记；官方导出不携带本地停止态。自家备份会带上该字段，恢复后按当前配置归一化。停止仍只影响 MCP session，不删除配置或工作区。
- 测试：`SettingsStoppedMcpTest` 覆盖默认空、序列化往返、归一化只留启用有效 ID、stdio、重复 workspace、空名称和官方导出清空；`McpToolAvailabilityTest` 覆盖持久化标记与运行时标记的合并；`SettingsFieldsTest` 覆盖新字段的 DataStore 映射；在 `3.1.1-custom.3436+be9bdb3` 上验收：停止 Echo 后 force-stop app，重开仍显示 `Not started`，mock 收到 `tools=1, mcp=[]`；点重启后 `Connected`，mock 收到 `tools=2, mcp=['mcp__Echo__echo']` 并完成调用。

<a id="c124"></a>

## C124 工作区 Markdown 编辑器的未保存标记与输入法恢复

- 落点：`WorkspaceFileEditorPage` 标题在 dirty 时显示 `* filename`，字号降到 `titleMedium`；源码态 Save 常驻但只有 dirty 可用，预览态 clean 隐藏 Save、dirty 时显示并可保存；`ON_PAUSE` 记录源码态是否正在编辑，`ON_RESUME` 恢复焦点和输入法；滚动位置继续保存。
- 理由：预览态本来是只读的，clean 时 Save 没有意义；但用户可能写完后切到预览看效果，此时 dirty 必须能直接保存。文件名前的星号和禁用态 Save 让未保存状态可见；切到 Recents 再回来输入法被收起，是因为原实现只恢复滚动、不恢复焦点。
- 合并注意：dirty 仍以当前文本和磁盘加载文本比较；预览 dirty 的 Save 保存的是内存文本，不是预览内容；返回时的未保存确认不变；输入法只在源码态恢复，预览态不弹键盘；进程死亡或 Activity 重建后正文仍从磁盘重载，未保存内容和光标不保证保留，这是大文件不做 saveable 的既有取舍。
- 测试：在 `3.1.1-custom.3444+20ca80a` 上验收：`* readme-test.md`、源码 clean 时 Save 禁用、预览 clean 时 Save 隐藏、预览 dirty 时 Save 可保存、保存后星号消失；切换源码/预览后源码滚动位置保持；源码态打开输入法后按 Home 再回前台，输入法恢复。

<a id="c125"></a>

## C125 终端传统输入与 IME 切换

- 落点：终端 tab 默认走传统直连，IME 开关按 tab 保存在 `WorkspaceTerminalTab`，切 tab 或离开页面再回来仍保持；`DisplaySetting.terminalImeToggleVisible` 控制功能键栏是否显示这个开关，默认 true，关闭后固定直连；隐藏的 `TerminalImeEditText` 只在 IME 模式创建；功能键栏新增 `PGUP`/`PGDN`；离开终端页时清焦点并收起输入法。`WorkspaceTerminalViewClient.onKeyDown` 只处理功能键栏的 sticky Ctrl/Alt：用事件自身的 unicode 字符保留大小写和布局，控制字符表覆盖字母和常见符号；硬件 Ctrl/Alt 不拦截，仍交给 `TerminalView.inputCodePoint`。
- 理由：传统直连不经过隐藏 EditText，长按选择和带修饰键的按键手感更接近终端；但需要组合输入的软键盘仍要一个可随时切回的 IME 通道。sticky Ctrl/Alt 原先只对 IME 提交文本生效，直连时按 O 仍是普通 o；硬件 Ctrl/Alt 则由 TerminalView 正确处理，应用层不应重写。
- 合并注意：设置只控制开关是否显示，关闭时强制直连；per-tab 状态不持久化，进程结束或 tab 关闭后回到默认直连；传统模式仍能通过 `TerminalView` 的 `BaseInputConnection` 接收普通 `commitText`，只有需要候选组合的输入法才必须打开 IME；应用层只接管 sticky 修饰，`e.isCtrlPressed`/`e.isAltPressed` 和右 Alt 留给 TerminalView；没有新增 DataStore key，字段嵌在 `displaySetting` 的 JSON 里，旧设置解码为默认 true。
- 测试：`WorkspaceTerminalInputTest` 覆盖普通文本、Ctrl 字母、Ctrl 符号、Alt 大小写、key code 回退和 CJK；在 `3.1.1-custom.3444+20ca80a` 上验收：默认直连下 `cat` 后按 CTRL+O 显示 `^O`、CTRL+[ 显示 `^[`，IME 开关可正常输入，设置关闭后功能键栏不再显示 IME，离开终端页键盘收起，长按终端文本出现 Copy/More 工具栏。

<a id="c126"></a>

## C126 stdio MCP stderr 日志

- 落点：`StdioLogBuffer` 保留每个 stdio Server 最近 16K 字符的 stderr 尾部，`TeeInputStream` 在 SDK 消费 stderr 的同时旁路写入；`McpSessionRegistry` 按 Server id 持有缓冲区，`McpManager.getStdioLog`/`clearStdioLog` 暴露给设置页；`StdioMcpConfigure` 新增可展开的 Logs 项，错误状态下自动展开，支持复制和清空，连接重新开始时清空上一次输出；配置删除时同时移除缓冲区。
- 理由：stderr 原来只交给 MCP SDK transport，设置页只显示 `McpStatus.Error.message`，像 `Internal server error` 这种摘要无法定位服务端真实报错；保留尾部日志能让用户直接看到 Python/Node 的 traceback 或脚本错误。
- 合并注意：只旁路 stderr，不记录 stdout 的 JSON-RPC 正文，避免协议内容和潜在敏感数据进入 UI；缓冲区只保留尾部，不持久化，app 重启或重新连接会清空；Tee 只有在 SDK 读取 stderr 时才捕获，若 transport 完全不读则日志为空；日志可能包含路径或 token，复制由用户主动触发，不写 Logcat。
- 测试：`McpStdioLogTest` 覆盖尾部截断、UTF-8 的完整与分块序列、emoji 截断、清空、单字节和数组读取、close/available 转发；在 `3.1.1-custom.3452+f4ae323` 上验收：临时移走 `echo-mcp.pl` 后重启 Echo，状态变为 `Error: Connection closed`，日志自动展开并显示 `Can't open perl script ... No such file or directory`；恢复脚本并重启后状态回到 `Connected`，日志清空。

<a id="c132"></a>

## C132 workspace SVG 预览的相对资源引用

- 落点：`WorkspaceRepository.resolveAreaDirectory` 用 `WorkspaceLayout.absolutePath` 把存储区内的相对路径补成环境内绝对路径（FILES 区拼 `workspaceDir`，LINUX 区补前导 `/`），取父目录后经 `localAbsoluteFile` 解析成本地目录；`WorkspaceFileEditorPage` 在 SVG 预览时把该目录的 `file://` URI 作为 WebView 的 `baseUrl`，并只在拿到本地目录时打开 `allowFileAccess`；`WebView` 外层加 `key(previewBaseUrl)`，目录解析完成后重建，让 settings 真正生效；远程工作区或拿不到目录时回退原来的假 base。
- 理由：预览原来固定用 `https://workspace-preview.invalid/` 做 base 并关闭文件访问，SVG 里同目录的 `<image href="pic.png">` 解析不到，只能显示空白。存储区的相对路径必须按所在区换算，LINUX 区传进来的是 `root/demo.svg` 这类相对路径，直接当绝对路径用会解析失败。
- 合并注意：C213 已改为虚拟域名拦截方案，不再开启 `allowFileAccess`，详见 [C213](#c213)。Markdown 预览相对 `![]()` 解析已于 [C234](#c234) 接入。
- 测试：路径换算复用 `WorkspaceLayout.absolutePath`，已有 `LocalWorkspaceBackendTest` 覆盖两个存储区（含 LINUX 的相对路径补 `/`）；`:app:compileGithubDebugKotlin` 通过。2026-11-21 在测试机上验过渲染：往 FILES 区放 `rel-pic.svg` 与同目录的 `pic.png`，预览里相对引用的图片正常显示。

<a id="c148"></a>

## C148 终端功能键双排布局

- 落点：`DisplaySetting` 增加 `terminalTwoRowKeys`，默认 `true`；设置 → 通用加「两行终端按键」开关，两条字符串在 values、values-zh、values-zh-rTW、values-ja 同步。`WorkspaceTerminalPage` 把开关传进终端内容；`TerminalExtraKeysBar` 改成两种布局：开启时第一行 IME/ESC/TAB/CTRL/ALT/`-`/`/`/`|`、第二行方向键与 HOME/END/PGUP/PGDN，两行都用 `weight(1f)` 等宽、`labelSmall` 与单行省略；关闭时回到原来的单行横向滚动，键序不变。`TerminalExtraKey` 增加 `modifier`、`compact` 参数。
- 理由：单行栏在窄屏上要横向滚动，最右边的 PGUP/PGDN 经常要点两下才能看到；Termux 式双排把常用控制键与导航键分成两行，等宽后每个键都有固定的触控面积。默认开启是因为双排不需要滚动；开关保留原来的横向布局。
- 合并注意：两行的键位是固定分组，不要按数量简单对半分；IME 开关隐藏时第一行是 7 个键加 1 个空槽，两行仍按 8 列对齐。横向分支保留原先的键序（IME 在最前、导航键在最后），不要为了复用把两行顺序直接拼过去。`TerminalExtraKey` 的 `compact` 只用于双排，横向布局仍是原来的内边距与字号。终端的 IME 高度处理没有改动，双排只是多占一行高度。`terminalTwoRowKeys` 是新增的 DisplaySetting 字段，旧构建会忽略它，写回 displaySetting 时按默认值 true 重新编码；关掉开关后降级再回退，会回到开启状态。
- 测试：`DisplaySettingTest` 增加 2 条，覆盖旧 JSON 默认 `true` 与关闭值的往返；`:app:testGithubDebugUnitTest` 910 条、`spotlessCheck` 通过。测试机上打开测试工作区的终端并弹出键盘：两行按键等宽、没有横向滚动，终端区域与键盘之间没有遮挡；设置页关闭后的单行横向布局没有在设备上单独切回验证。

<a id="c167"></a>

## C167 终端功能键长按连发

- 来源：本分支交互缺口，不是上游提交。
- 落点：`WorkspaceTerminalPage.kt` 的 `TerminalExtraKeySpec` 增加 `repeatable`；方向键、PgUp/PgDn、Home/End 标为可重复，Ctrl/Alt/IME 和 ESC/TAB/符号键保持单次。`TerminalExtraKey` 对可重复键改用 `pointerInput` 的按下/抬起手势：按下立即记 Press，350ms 后每 70ms 调用一次，抬手同步取消连发并只在不重复时补一次 click；滑出或触摸取消不补 click。保留 `LocalIndication` ripple，并补 `Role.Button` 语义。
- 理由：Termux 式功能键栏的预期是按住方向/翻页键连续移动或翻页，之前只有短按，长按没有反馈；不能把连发加在系统 IME 或终端模拟器核心上，否则范围不可控。
- 合并注意：只改额外功能键栏，不改 `TerminalView`、SoftKeyboard 或终端会话；短按仍是按下后抬起触发一次，Ctrl/Alt/IME 仍只切换状态。单排、双排共用同一按下手势，350ms 首发延迟一致；横向滚动仍由父级滚动处理，取消时连发 goroutine 会停止。没有新增字符串、持久化字段或公开 API；`repeatable` 是私有 UI 元数据，连发间隔和延迟集中在常量，避免输入洪水。
- 测试：`:app:compileGithubDebugKotlin`、`:app:testGithubDebugUnitTest`、`spotlessCheck`、markdownlint 通过；没有 Compose UI 自动化测试。设备上在测试工作区终端长按左方向键，观察到光标多步移动（命令从 `echo abc` 到错误行 `echoX`），连发基本生效；短按、滑出取消、单排/双排、Ctrl/Alt/IME 和 TalkBack 未逐项验。

<a id="c176"></a>

## C176 工作区文件浏览恢复滚动位置

- 来源：本分支交互缺口，不是上游提交。
- 落点：`WorkspaceDetailVM` 增加按「存储区 + 目录」保存滚动位置的 map、`fileScrollPosition`/`saveFileScrollPosition`；`selectArea`/`open`/`goUp` 同步把 `loading` 置 true。`WorkspaceFilesPage` 用 `rememberLazyListState`，在目录加载完成后用 `requestScrollToItem` 把位置交给下一次 remeasure；打开目录前保存父目录位置，`open` 清掉目标目录的旧位置，路径栏/系统返回/切换存储区/打开文件前保存当前位置。路径返回的 `BackHandler` 从页面外层移到 `WorkspaceFilesPage`，和已有的多选 `BackHandler` 按选择态互斥。
- 理由：`LazyColumn` 没有 state，目录切换后列表会从顶部重新开始；返回上级或从文件编辑器回来时看不到之前的位置。把位置按目录放进 VM，可以在同一详情页的生命周期内恢复返回上级和从编辑器回到同一目录的位置；重新进入目录时主动清掉旧位置，从顶部开始，避免把“上次浏览进度”当成新目录的初始状态。
- 合并注意：目录位置映射只在 VM 内存里，进程死亡或 VM 重建后丢失，不做持久化；当前列表位置另由 saveable UI 状态保存，进程恢复且路径未变时可能保留，但路径重置后不保证。同一详情页内，FILES/BASIC 切换、终端页往返、uiMode/字号/locale 等配置重建由 saveable 的 `restoredPath`/`lastPathKey` 与 `rememberLazyListState` 保持，首次进入或路径切换后才恢复。文件增删后旧索引可能偏移，`requestScrollToItem` 只保证请求到下一次 remeasure，不保证精确到同一项。只在 FILES tab 生效；系统返回在无选择且路径非空时返回上级，路径为空才退出页面，选择态仍优先退出选择。`open`/`goUp`/`selectArea` 的 `loading=true` 是防御性同步，避免路径已变但 loading 尚未置位的瞬间被恢复逻辑当成已加载；`refresh` 的 `viewModelScope` 是 Main.immediate，单独依赖它大多数时候也是同步的。没有新字符串、Room 或 DataStore 变更。
- 测试：`:app:compileGithubDebugKotlin`、`:app:testGithubDebugUnitTest` 894、`:app:assembleGithubDebug`、`spotlessCheck`、markdownlint 通过；没有 Compose UI 自动化测试。设备复验待做：父目录滚动后进子目录再返回、返回时不应先闪顶部再定位、重新进入同一子目录从顶部开始、打开文件再返回恢复、系统返回、慢加载时在子目录返回父目录、切换存储区、FILES/BASIC tab 切换、从终端页返回、uiMode/字号/locale 配置重建、多选态系统返回先退出选择。

<a id="c185"></a>

## C185 工作区文件元数据不被长路径挤掉

- 来源：本分支使用反馈，2026-12-12；不是上游提交。
- 落点：`WorkspaceFileItem` 的第二行从单个 `Text("path · size")` 拆成 `Row`：路径 `Text` 用 `Modifier.weight(1f)` 和 `Ellipsis`，文件大小作为独立 `Text` 放在右侧，加 4dp 起始间距且 `softWrap = false`；目录仍只显示路径。
- 理由：路径和文件大小共用一个 `maxLines = 1` 的 `Text` 时，长路径先把整行占满，末尾的 `· 12.3 MB` 会被省略号吞掉；拆开后路径先让位，大小始终可见。
- 合并注意：只改文件行的第二行布局，不影响第一行文件名、选择态、菜单和复制路径；目录没有大小，保持单 Text。`fileSizeToString()` 的格式不变，没有新字符串或状态。
- 测试：`:app:compileGithubDebugKotlin`、`:app:testGithubDebugUnitTest` 904、`:app:assembleGithubDebug`、`spotlessCheck`、markdownlint 通过；测试机上用长文件名确认路径按省略号收缩，右侧 `· 2.00 KB` 仍完整显示。

<a id="c191"></a>

## C191 升级 proot 并修复 /tmp 粘滞位

- 来源：上游 `7336c1857` 与 `5ba269024`（#2468，成对处理）。
- 落点：`platform/workspace/src/main/jniLibs` 下替换上游新构建的 `arm64-v8a/libproot_exec.so`、`arm64-v8a/libproot_loader.so` 与 `x86_64/libproot_exec.so`；`RootfsPatcher.ensureTempDirs` 把 `/tmp` 与 `/var/tmp` 从 `setReadable/setWritable/setExecutable` 改为 `Files.setAttribute(dir.toPath(), "unix:mode", 0b001_111_111_111)`，对宿主机无法解析的软链接用 `runCatching` 跳过；`ExampleUnitTest` 补粘滞位与悬空软链接两条测试。
- 理由：新 proot 修复 `/proc/self/uid_map` 读取为空、共享存储建硬链接失败丢失原文件与信号退出码误报，并支持跨实例 socket 身份；`/tmp` 重建后是 0777，缺少粘滞位会被 Claude Code 等工具拒绝建 socket，每次开终端或执行命令前由 `RootfsPatcher` 重设，已有工作区无需重装。
- 合并注意：上游 `7336c1857` 对 `WorkspaceReminderTransformer` 的共享存储提示语改动不移植，本地没有共享存储挂载段；`RootfsPatcher` 保留本地 `RakkiHub` 品牌行。三个二进制以上游提交 blob 直接替换，x86_64 的 loader 无变化；新 proot 的跨实例修复与硬链接行为需真机运行验证，单元测试只覆盖 `/tmp` 权限。
- 测试：本项新增后 `:workspace:testDebugUnitTest` 58 条、26 条失败（原有 25 条 Windows 固定失败加粘滞位测试因 `unix:mode` 不可用失败，悬空软链接测试通过）；C193 再补两条后当前为 60 条、27 条失败，见 `build.md`。Linux CI 与真机尚未复跑。

<a id="c193"></a>

## C193 工作区文件页新建文件夹与多选导入

- 来源：上游 `7a8a55164`（#2471）。
- 落点：
  - `platform/workspace`：`WorkspaceBackend` 新增 `createDirectory`，`WorkspaceFileSystem.createDirectory` 经 `resolvePath` 校验后拒绝已存在路径并抛 `WorkspacePathExistsException`；`WorkspaceManager` 暴露 `createDirectory` 并定义该异常；`LocalWorkspaceBackend` 与 `SshWorkspaceBackend` 都实现，SSH 侧用原始路径 `sftp.mkdir` 并先 `statOrNull` 判重。`WorkspaceRepository` 增加对应入口。
  - `WorkspaceDetailVM`：新增 `createDirectory`、`dismissImportResult`、`importFiles` 与 `ContentResolver.queryDisplayName`；选文件时固定目标存储区和目录，逐文件在 IO 块内查询显示名、打开流并用 `use` 导入，单文件失败汇总进 `WorkspaceTransferResult`，最后刷新列表。错误状态从 `String?` 换成结构化 `WorkspaceError`（`messageRes` + `detail`），批量导出和导入结果换成 `WorkspaceTransferResult`，文件浏览、导入导出与安装错误路径的硬编码文案改为资源引用（终端命令的 `命令执行失败` 兜底仍是原字符串）；`toWorkspaceError` 把 `WorkspacePathExistsException` 映射为同名提示。保留 C176 的按目录滚动位置 map 与全部 `loading` 同步逻辑。
  - `WorkspaceDetailPage`：文件选择器改为 `OpenMultipleDocuments` 并调用 `vm.importFiles`；路径栏右侧新增新建文件夹按钮与 `CreateFolderDialog`（拒绝 `.`、`..`、`/`、`\` 与空名）；新增导入/导出进度卡、结果弹窗与页面顶部错误卡；多选工具栏、选择提示与长按标签改用资源。删除旧的 `rememberCoroutineScope` 包装，IO 统一归 VM 的 `importFiles`。保留 C176 列表滚动恢复、`BackHandler` 和 C185 的路径/大小两列布局。
  - 四份 locale 新增 17 条 `workspace_detail_*` 文案，并补上游更早提交已有而本地缺失的 `chat_page_deselect_all`。`LocalWorkspaceBackendTest` 与 `SshWorkspaceBackendTest` 各补新建目录用例，重名断言具体异常类型。
- 理由：用户需要在文件页直接建目录、多选导入并知道进度与失败原因，不能只依赖系统文件管理器或逐文件导入；写死的中文提示也导致非中文界面混入中文。
- 合并注意：本地没有上游的共享存储挂载/`extraMounts`，`WorkspaceFileSystem` 与 `WorkspaceManager` 只加所需接口，不恢复 `WorkspaceMountUnavailableException` 等旧结构。`WorkspaceError.detail` 优先于本地化 fallback，SSH/系统异常仍可能显示英文 detail；重名提示依赖后端抛 `WorkspacePathExistsException`，不能改成普通 `IllegalArgumentException`。导入目标以选文件那一刻的存储区与目录为准，导入期间切换目录不会改变目标，导入结束的 `refresh()` 刷新的是当前所在目录；导入时仅禁用顶栏导入按钮，新建文件夹与导出仍可操作。重建 `CreateFolderDialog` 以外的列表滚动由 C176 处理，进度卡改变头部高度后首次恢复仍依赖 `requestScrollToItem`。无 Room、`Settings`、DataStore 或备份变化。
- 测试：`:app:compileGithubDebugKotlin`、`:app:assembleGithubDebug`、`:app:testGithubDebugUnitTest` 907、`:ai:testDebugUnitTest` 460、`spotlessCheck`、markdownlint 通过；`:workspace:testDebugUnitTest` 60 条中 27 条 Windows 环境失败（含新增 SSH `createDirectory` 用例），`LocalWorkspaceBackendTest` 6/6 通过，记录见 `build.md`。设备上的新建文件夹、多选导入、进度/失败结果与 C176/C185 回归尚未做。

<a id="c205"></a>

## C205 MCP OAuth 地址变化清理与授权中止

- 来源：上游 `0fd273067` 的安全修复子集，不移植 mcp4k 迁移、服务器信息/头像和 OAuth 详情页 UI。
- 落点：`McpStatus.NeedsAuthorization` 由 data object 改成带 `Error?` 的 data class；`McpOAuthCoordinator` 授权失败时保留 `NeedsAuthorization(error)`，新增 `abortAuthorization`，`cancelAuthorization` 改走中止并置无错误状态，`clearAuthorization` 先取消并等待授权任务、再在刷新互斥锁内清除令牌，`persistOAuthState` 只在 `serverUrl` 未变时写入；`McpSessionRegistry.reconcile` 在地址变化时中止授权，所有状态更新改为 `NeedsAuthorization()`；新增 `McpServerConfig.withBasicSettings`，`SettingMcpDetailPage` 保存 HTTP 基础设置时用它合并并在地址变化时丢弃 OAuth；`SettingMcpPage`、`McpPicker` 与 `SettingMcpDetailPage` 适配新状态并显示授权错误原因；新增 `McpBasicSettingsTest`。
- 理由：修改 MCP 地址时旧 OAuth 令牌会被发给新地址，授权/刷新期间地址变化还可能把旧令牌写回新配置；原有失败改为 `Error` 后列表不再出现重新授权入口。
- 合并注意：保留本地 C111 stdio 配置、所有 `allMcpServers()` 路径、C120 的 `retryable`/`reentrant` 字段、C123 手动停止、C126 stdio 日志、C150/C153 文案；`SettingMcpDetailPage` 的 stdio 分支不改，仅 HTTP 分支使用 `withBasicSettings`。不改变 `McpOAuthState`/Settings 持久化形状，不新增文案；`McpManager.clearAuthorization` 仍是 suspend，等以后接入注销入口时再决定是否改用 appScope。
- 测试：`:app:compileGithubDebugKotlin`、`:app:testGithubDebugUnitTest --tests "me.rerere.rikkahub.data.ai.mcp.*"`、`:app:assembleGithubDebug`、spotless、markdownlint 通过；未验证真实 OAuth 失败与地址变化后的连接行为。

<a id="c212"></a>

## C212 工作区路径规范化与免审批边界修复

- 来源：本分支安全审计，不是上游提交。
- 落点：`WorkspaceLayout` 新增 `normalizeAbsolutePath`（统一 `\` 为 `/`、合并重复斜杠、折叠 `.` 与 `..`、拒绝非绝对路径与 NUL 字节），`WorkspaceLayout.isWritable` 对输入路径与 `writableRoots` 均先规范化再做前缀判定；`WorkspaceTools.kt` 的 `absolutePath` 同步规范化传给后端的路径，保证审批检查路径与实际写入路径一致。
- 理由：原 `isWritable` 与 `absolutePath` 未折叠 `..`，模型传入 `/workspace/../etc/profile` 或 `/tmp/../root/.bashrc` 可绕过免审批检查并直接在 PRoot 内改写 Rootfs 系统文件。
- 合并注意：移植上游对 `WorkspaceBackend.kt` 或 `WorkspaceTools.kt` 的改动时保留 `normalizeAbsolutePath` 调用；不要回退到仅做 `startsWith` 字符串前缀匹配。不涉及 Room、Settings 或文案变更。
- 测试：`LocalWorkspaceBackendTest` 新增路径穿越与规范化断言，新增 `WorkspaceToolsPathTest`（2 条）；`:workspace:testDebugUnitTest --tests me.rerere.workspace.LocalWorkspaceBackendTest`、`:app:testGithubDebugUnitTest`（931 条，仅既有 Windows DataStore rename 失败）、`spotlessCheck`、markdownlint 通过。

<a id="c213"></a>

## C213 工作区预览 WebView 虚拟域名拦截与文件访问收敛

- 来源：本分支安全审计，收紧 C132，不是上游提交。
- 落点：`core/ui/.../WebView.kt` 默认显式设置 `settings.allowFileAccess = false`（修复 API 26–29 默认开启），并为 `WebViewState` / `rememberWebViewState` 增加可选的 `onInterceptRequest` 与 `onShouldOverrideUrlLoading` 回调（经 `rememberUpdatedState` 持有最新闭包）；`WorkspaceRepository` 将 `resolveAreaDirectory` 替换为 `resolveAreaRootDirectory`；新增 `WorkspacePreviewGuard.kt`，`WorkspaceFileEditorPage` 的 SVG 预览改用 `https://workspace-preview.invalid/<dir>/` 虚拟 `baseUrl` 且保持 `allowFileAccess = false`、`allowContentAccess = false`、`domStorageEnabled = false`、`javaScriptEnabled = false`，通过 `shouldInterceptRequest` 仅放行当前工作区存储区根目录内（经 `canonicalFile` 校验防越界与软链接逃逸）的图片/字体/CSS 静态资源与 `data:` URI，拒绝其余所有 `file://`、外网请求及导航跳转；`PreviewRootState.Ready` 绑定 `(workspaceId, area)` 避免切换预览或工作区时首帧使用旧目录；HTML 预览同样关闭 `allowFileAccess`、`allowContentAccess`、`domStorageEnabled` 并拦截 `file://` 与 `content://` 请求。
- 理由：C132 开启 `allowFileAccess = true` 后，模型写入工作区的 SVG 可通过 `file://` 或 `../../../../` 读取工作区外的 App 私有文件或向外网发起请求；通用 `WebView` 在 Android 8–10 默认允许 `file://` 访问。
- 合并注意：移植上游对 `WebView.kt` 或 `WorkspaceFileEditorPage.kt` 的改动时保留 `allowFileAccess = false` 与 `WorkspacePreviewGuard` 拦截器；SVG 的相对 `<image href>` 继续由虚拟域名按目录映射解析，远程工作区（根目录为 null）全部子资源返回 403。不涉及 Room、Settings 或文案变更。
- 测试：新增 `WorkspacePreviewGuardTest`（3 条，覆盖虚拟 baseUrl 编码、存储区内静态资源放行、外部域名/`file://`/路径穿越/非允许类型拦截、HTML 协议拦截）；`:ui:testDebugUnitTest`、`:app:testGithubDebugUnitTest`、`spotlessCheck`、markdownlint 通过；测试机实测 SVG 相对 `<image href>` 正常渲染，`file://` 与 `../../../../` 越界引用被拦截，源码/预览切换正常。

<a id="c222"></a>

## C222 PRoot 长期进程优雅终止向根进程发 SIGTERM

- 来源：本分支审计，修复 C111.2 长期进程在 C89 `terminateProot` 下的优雅退出边界，不是上游提交。
- 落点：`platform/workspace/.../ProotTermination.kt` 抽出 `selectGracefulSignalTargets` 并为 `terminateProot` 增加 `includeRootInGracefulTerm: Boolean = false` 参数；`ProotShellRunner.launchProcess` 传入 `includeRootInGracefulTerm = true`，在 `graceMillis > 0` 时先向子进程再向仍在跟踪中的根进程发送 `SIGTERM`。新增 `ProotTerminationTest`（6 条）。
- 理由：`launchProcess` 的 `PROCESS_WRAPPER` 通过 `exec "$@"` 用目标 stdio MCP 进程替换了启动 shell，pid 文件记录的 `shellPid` 就是 MCP 主进程本身。原 `terminateProot` 总是按 `(tracees - shellPid)` 排除根进程，导致 MCP 进程只要派生了任何子进程（如 `npx`/`uvx`/worker）就收不到 `SIGTERM`，每次关闭都必须等满 5 秒宽限期才被 `SIGKILL`。
- 合并注意：`ProotShellRunner.execute` 的前台脚本仍保持 `includeRootInGracefulTerm = false` 与 `graceMillis = 0`；移植上游对 `ProotTermination.kt` 或 `ProotShellRunner.kt` 的改动时保留 `includeRootInGracefulTerm` 区分。不涉及 Room、Settings 或文案变更。
- 测试：`ProotTerminationTest`（6 条）、`ProotShellRunnerCommandTest`、`ProotShellRunnerProcessCommandTest` 通过；真机多进程 stdio MCP 优雅退出未单独实测。

<a id="c223"></a>

## C223 MCP 取消与关闭清理切入 NonCancellable

- 来源：本分支审计，修复 MCP 连接取消与会话摘除时的资源清理边界，不是上游提交。
- 落点：`app/.../data/ai/mcp/McpSessionRegistry.kt` 新增 `closeMcpResourcesNonCancellable`（在 `NonCancellable` 下关闭 SDK client 并在 `finally` 中释放 stdio 进程），经 `closeAttempt` 与 `closeSessionResources` 覆盖 `connectSession` 旧连接替换及过期/超时/取消/异常分支、`requestReconnect` 达上限清理以及 `closeSession`；`closeSession` 改在 `withContext(NonCancellable + Dispatchers.IO)` 中执行，防止 `removeClient` 摘除 session 后因调用方取消而跳过关闭。新增 `McpSessionCleanupTest`（2 条）。
- 理由：原 `connectSession` 的 `CancellationException` 分支直接调用挂起函数 `closeClient(sdkClient)`，且 `closeClient` 内的 `runCatching` 吞掉了取消异常，导致已取消协程中的 `sdkClient.close()` 立即中止并残留 transport/连接；`removeClient` 在 `sessions.remove` 之后若被取消也会让已摘除的 session 和 stdio 进程失去引用而无法关闭。
- 合并注意：移植上游对 `McpSessionRegistry.kt` 的改动时，保留取消路径和 `closeSession` 的 `NonCancellable` 包装；不改变 `McpStatus` 状态机、重连退避或 Settings/Room 结构。
- 测试：`McpSessionCleanupTest`（2 条，覆盖已取消协程完成挂起 client/process 关闭、client 关闭抛错仍释放 process）通过。

<a id="c224"></a>

## C224 OAuth 回环回调服务器回滚与关闭切入 NonCancellable

- 来源：本分支审计，修复 `integrations/oauth` 回环服务取消路径上的端口与状态泄漏，不是上游提交。
- 落点：`integrations/oauth/.../OAuthLoopbackCallbackServer.kt` 将 `openSession` 的异常/取消回滚、`closeSession` 的锁内清理与 `stopServerIfIdle` 的停服流程切入 `withContext(NonCancellable)`，并在 `stopServerIfIdle` 的 `finally` 中重置 `server`、`redirectUri` 与 `localizedContext`。`OAuthLoopbackCallbackServerTest` 新增已取消协程关闭会话后立即复用同一固定端口及同 state 重开会话的用例。
- 理由：`openSession` 在启动后若遇取消，`catch` 中未切 `NonCancellable` 直接调用 `stopSuspend` 会立刻中断，跳过 `server = null` 与停服；`closeSession` 若由未包 `NonCancellable` 的调用方在取消路径调用也会提前中止，导致固定回环端口（如 MCP OAuth 的 `52134`）持续被占用而无法再次授权。
- 合并注意：移植上游对 `OAuthLoopbackCallbackServer.kt` 的改动时保留三处 `NonCancellable` 包装与 `finally` 字段重置；不改变回调协议、端口或文案。
- 测试：`:oauth:testDebugUnitTest`（含 `OAuthLoopbackCallbackServerTest` 新增已取消关闭释放端口用例）通过。

<a id="c225"></a>

## C225 MCP OAuth 重授权预存元数据不触发重连覆写 Authorizing

- 来源：本分支审计，修复 OAuth 重授权预写配置与 `McpSessionRegistry.reconcile` 之间的状态竞态，不是上游提交。
- 落点：`McpOAuthCoordinator.kt` 新增 `preAuthorizationOAuthState`（在打开浏览器前预存发现/注册元数据时清空旧 `accessToken`/`refreshToken`/`expiresAt`）以及按 token 身份维护的 `isAuthorizing(configId)` 标记（在最终令牌落盘前释放，取消/中止/遗忘/异常时立即清除）；`McpSessionRegistry.kt` 新增 `shouldReconnectOnReconcile`，在 `isAuthorizing` 为真时不触发 `addClient`。新增 `McpOAuthAuthorizationStateTest`（3 条）。
- 理由：原 `authorize()` 在打开浏览器前把 `(existing ?: McpOAuthState()).copy(enabled = true, ...)` 写入设置，若旧配置带有禁用或过期令牌，配置流触发 `reconcile()` 后连接参数变化会立刻启动 `addClient` 用旧令牌重连，将正在授权的 `McpStatus.Authorizing` 覆写为 `Connecting` 乃至 `NeedsAuthorization`/`Error`；即便仅清空旧令牌，若原先 `enabled = true`，连接头变化同样会触发一次无令牌重连覆写 `Authorizing`。
- 合并注意：保持最终令牌写入前先清除 `awaitingAuthorizationTokens`，确保令牌落盘后 `reconcile` 仍自动拉起新连接；地址变化时先 `abortAuthorization` 再判定重连的顺序不能反转。不改变 `McpOAuthState` 持久化结构或文案。
- 测试：`McpOAuthAuthorizationStateTest`（3 条，覆盖预存清空旧令牌、授权期间抑制重连、令牌落盘后触发重连）通过；未连真实 OAuth 服务器做端到端复验。

<a id="c229"></a>

## C229 删除工作区或重装 Rootfs 前先停止绑定 stdio MCP Server 并补删除提示

- 来源：补齐 `docs/custom/design/stdio-mcp.md` 登记的生命周期保护缺口，不是上游提交。
- 落点：`app/.../data/ai/mcp/McpSessionRegistry.kt` 新增 `withWorkspaceTeardown(workspaceId, block)` 与 `stopServersForWorkspace(workspaceId)`，结合受 `sessionTableLock` 保护的 `ClosingEntry` 关闭追踪、`TrackedStdioProcess` 存活进程追踪、`userManuallyStopped` 并发手动停服区分与 `tearingDownWorkspaces` 全程工作区拆解门禁（覆盖 `reconcile`、`removeClient`、`stopClient`、`restartClient`、改绑/删除残留旧进程与拆解期间并发新连接，并在关闭时取消进行中的 `connectJob`），调整 `closeMcpResourcesNonCancellable` 为先关 `stdin` 并终止 stdio 进程再关 SDK client（避免 `StdioClientTransport.close()` 与阻塞 stdout 读协程互锁），并补全 `connectSession` 的 `Throwable` 进程清理兜底；`McpManager.kt` 暴露 `withWorkspaceTeardown` / `stopServersForWorkspace`；`WorkspaceRepository.kt` 增加默认直通的 `withRootfsTeardown` 作用域回调，在 `delete`（整个停服与 `NonCancellable` 删库/删盘/清助手引用期间持有门禁，避免停服失败留下半删除状态或中途重新拉起）与 `installRootfs`（置 `INSTALLING` 后全程包裹下载解压）调用；`RepositoryModule.kt` 通过惰性 `get<McpManager>()` 接线避免 Koin 循环依赖和启动期提前实例化；`WorkspaceVM.kt` / `WorkspacePage.kt` 与四份 `values*/strings.xml`（`workspace_page_delete_confirm_stdio_mcp`）补齐删除确认提示。新增 `McpWorkspaceTeardownTest` 并补充 `McpSessionCleanupTest` 关闭顺序用例。
- 理由：原删除工作区与重装 Rootfs 仅关闭终端会话，绑定该工作区的 stdio MCP PRoot 进程仍在占用 `linux/`，直接删除或覆盖 rootfs 会导致文件占用、残留进程或后续 reconcile 反复报错；删除确认弹窗也未提示将停止绑定的 MCP Server。
- 合并注意：`WorkspaceRepository` 增删构造参数或调整 `delete` / `installRootfs` 时保持先等待 stdio MCP 彻底退出再删改磁盘，并维持 `McpManager` 惰性解析避免循环依赖；`McpSessionRegistry` 摘除会话与登记 `ClosingEntry` 保持在同一把锁内完成。
- 测试：`McpWorkspaceTeardownTest`（覆盖真实 `McpSessionRegistry.stopServersForWorkspace` 等待进行中的 `removeClient`/`reconcile` 关闭与取消进行中连接、持久化 `stoppedMcpServerIds`，以及 `WorkspaceRepository.delete`/`installRootfs` 调用顺序）通过。

<a id="c230"></a>

## C230 工作区启动 tmp 清理与 MCP 初始化保序，并跳过活跃进程工作区

- 来源：补齐 `docs/custom/design/stdio-mcp.md` 登记的启动竞态保护缺口，不是上游提交。
- 落点：`platform/workspace/.../WorkspaceManager.kt` 按工作区 `root` 维护 `RootRuntimeState`（锁、进行中命令/启动计数 `activeWorkCount` 与存活进程集合 `activeProcesses`），`executeCommand` / `launchProcess` 经 `withActiveWork` 标记繁忙并在进程 `terminate` 的 `finally` 中摘除，`cleanupAllTempDirs()` 逐工作区加锁跳过繁忙工作区；新增 `app/.../data/repository/WorkspaceTempCleanupGate.kt` 单例屏障，`RikkaHubApp.cleanupWorkspaceTempDirs()` 在 `finally` 中标记完成，`DataSourceModule.kt` 注入 `McpManager.awaitStartupReady`，`McpManager.init` 等待屏障完成后再订阅 `settingsFlow`。新增 `WorkspaceManagerTempCleanupTest` 与 `WorkspaceTempCleanupGateTest`。
- 理由：冷启动时 `RikkaHubApp.cleanupWorkspaceTempDirs()` 异步清空各工作区 `tmp` 与 `linux/tmp`，与 `McpManager.init` 自动拉起 stdio MCP 并发执行，可能误删刚写入的 `.env` / `.pid` 与 `PROOT_TMP_DIR`。
- 合并注意：调整 `RikkaHubApp.onCreate` 启动顺序或 `McpManager` 初始化时保持先清理临时目录再拉起 stdio MCP；`WorkspaceManager.executeCommand` / `launchProcess` 保持与 `cleanupAllTempDirs` 按工作区互斥。不涉及 Room、Settings 或文案变更。
- 测试：`WorkspaceManagerTempCleanupTest`（4 条，覆盖活跃进程跳过/关闭后清理、自然退出自动修剪、启动写入 `.env` 窗口保护与 `executeCommand` 运行期保护）与 `WorkspaceTempCleanupGateTest`（1 条）通过。

<a id="c232"></a>

## C232 会话与工作区路径快速导航

- 来源：本分支体验改进，减少会话与工作区文件页之间反复往返的跳转层级，不是上游提交。
- 落点：
  - 新增 `app/.../ui/pages/extensions/workspace/WorkspaceNavigation.kt`：集中处理环境路径与 `WorkspaceStorageArea`（本地 `/workspace` / Rootfs 与 SSH 远程工作目录 / 根目录）之间的映射、路径规范化、父目录解析、光栅图片判断（排除 SVG 与文本文件）以及初始目录不存在时回退文件区根目录的 `loadWorkspaceEntriesWithFallback`。
  - 路由与详情页：`RouteActivity.kt` 扩展 `Screen.WorkspaceDetail(id, initialTab, initialArea, initialPath)`（新增参数均有默认值）；`WorkspaceDetailPage.kt` 将 `WorkspaceDetailTab` 设为 `internal` 并按 `initialTab` 初始化 `pagerState`，向 `WorkspaceDetailVM` 透传 `WorkspaceInitialLocation`；`ViewModelModule.kt` 使用 `it.getOrNull()` 注入 `WorkspaceInitialLocation`（保持 `WorkspaceTerminalPage` 仅传 `id` 兼容）；`WorkspaceDetailVM.kt` 在加载 `WorkspaceLayout` 后解析初始目录并加载，不存在时自动回退文件区根目录。
  - 会话顶栏入口：`ChatPage.kt` 在绑定工作区的会话非预览模式下，于 `TopBar` 右侧新增工作区快捷按钮（`HugeIcons.FolderCode`），直达 `Screen.WorkspaceDetail(id, initialTab = FILES, initialPath = conversation.workspaceCwd)`，按返回直接回到原会话。
  - 工具卡片与编辑文件列表入口：`ToolUI.kt` / `ChatMessageTools.kt` 为 `ToolUIRenderer` 增加 `FallbackHeaderActions` 并在 `outputUnparsable` 走 `DefaultToolPreview` 兜底时透传；`WorkspaceToolUIs.kt` 为 `EditFileToolUI`、`ReadFileToolUI`、`WriteFileToolUI` 详情弹窗（含兜底路径）增加「打开文件」（打开 `WorkspaceFileEditor`，光栅图片与未执行的写入工具除外）与「打开目录」（直达父目录），为指定 `cwd` 的 `ShellToolUI` 详情（含待审批/兜底）增加「打开目录」；`ChatMessageEditedFiles.kt` 复用了 `rememberWorkspaceFileTargets` 并改用 `CardGroup` 重排底部弹窗，补充完整路径展示以及「打开文件」「打开目录」入口。
  - 四份 `app/src/main/res/values*/strings.xml` 同步新增 `chat_page_open_workspace`、`tool_ui_open_file`、`tool_ui_open_folder`。新增 `WorkspaceNavigationTest`。
- 理由：在带工作区的长对话里频繁查看或修改会话绑定目录及工具刚读写的文件时，原流程必须退回主菜单进入工作区再逐层点目录，切换成本高。
- 合并注意：`Screen.WorkspaceDetail` 的新增字段保持默认 `null` 以兼容旧调用与序列化路由；`WorkspaceTerminalPage` 仍只传 `parametersOf(id)`，`WorkspaceDetailVM` 的 `WorkspaceInitialLocation` 需保持通过独立类型 `getOrNull()` 注入，避免与 `id: String` 冲突；不涉及 Room、Settings 或备份结构变化。
- 测试：`WorkspaceNavigationTest`（8 条，覆盖本地/SSH 路径映射、`..` 规范化、兄弟目录前缀防误判、相对目录解析、光栅图片判断、缺失初始目录回退根目录与取消透传）通过。

<a id="c234"></a>

## C234 工作区 Markdown 预览对齐聊天渲染并支持相对图片解析

- 来源：本分支体验改进，对齐工作区 Markdown 预览与聊天页渲染能力，不是上游提交。
- 落点：
  - `app/.../ui/components/richtext/Markdown.kt`：`MarkdownBlock` 新增可选 `imageModelResolver: (@Composable (String) -> String?)? = null` 参数（未传时保持原有 `rememberWorkspaceImageUrl` 行为）。
  - `app/.../ui/pages/extensions/workspace/WorkspacePreviewGuard.kt`：抽出共用 `resolveBoundedFile` 边界校验，新增 `WorkspaceMarkdownImageTarget`、`resolveMarkdownImageTarget`、`resolveBoundedImageFile` 与 `BoundedOutputStream`，按 Markdown 文件所在目录解析当前存储区内相对路径与同存储区绝对路径（严格 UTF-8 百分号解码且不误伤 `+`），放行 `http`/`https`/`//`/`data:image/`，拦截 `file://`/`content://`/其他未知协议、含 `..` 的绝对路径、跨存储区访问、越出存储区根的相对 `..`、软链接逃逸与非图片扩展名。
  - `app/.../data/repository/WorkspaceRepository.kt`：暴露 `fileSize(id, area, path)` 供远程工作区图片大小校验。
  - `app/.../ui/pages/extensions/workspace/WorkspaceFileEditorPage.kt`：Markdown 预览由裸 `MaterialMarkdown` 切换为 `MarkdownBlock`（直接复用 `HighlightCodeBlock` 语法高亮/复制/折叠/换行/行号、`TableCard`、LaTeX 公式与 `ZoomableAsyncImage`），并接入 `rememberWorkspaceMarkdownImageModel`：本地工作区走 `resolveBoundedImageFile` 边界校验，远程 SSH 工作区经 `fileSize` 预检 + `BoundedOutputStream` 流式 8MB 硬上限写入独立临时文件并通过 `Files.move(..., REPLACE_EXISTING)` 原子落盘到 `cacheDir/workspace_md_images/` 后交给 Coil 展示。
  - `WorkspacePreviewGuardTest` 补充 Markdown 图片路径解析、越界/跨区/非法 UTF-8 拦截与 `BoundedOutputStream` 上限用例，并同步更新 C105/C132 交叉引用。
- 理由：原工作区 Markdown 预览使用裸 `MaterialMarkdown`，代码块无语法高亮/复制/折叠/行号，表格与公式简陋，且相对路径图片 `![]()` 仅显示占位文本。
- 合并注意：`MarkdownBlock` 的 `imageModelResolver` 默认为 `null`，不影响聊天消息等现有调用方；工作区预览必须保持 `file://` 与 `content://` 拦截、同存储区约束与 `canonicalFile` 边界检查，不得直接把原始 Markdown 图片 URL 透传给 Coil。不涉及 Room、Settings 或文案变更。
- 测试：`WorkspacePreviewGuardTest`（新增 3 条用例，覆盖相对/绝对/SSH/百分号编码/远程与 `data:image` 放行，`file://`/`content://`/`data:text/html`/越界穿越/跨存储区/非法 UTF-8/非图片扩展名拦截，以及 `BoundedOutputStream` 字节上限）与 `spotlessCheck`、`markdownlint-cli2` 通过。

<a id="c235"></a>

## C235 工作区文本编辑器可选行号栏

- 来源：本分支体验改进，在不引入重型第三方编辑器的前提下为工作区文本编辑器补齐行号，不是上游提交。
- 落点：
  - `app/.../data/datastore/Settings.kt`：`DisplaySetting` 新增带默认值的 `workspaceEditorLineNumbers: Boolean = true`（旧设置反序列化默认开启）。
  - `app/.../ui/pages/setting/SettingPreferencesUIPage.kt`：在「代码显示设置」分组新增「工作区编辑器行号」统一开关；四份 `app/src/main/res/values*/strings.xml` 同步新增 `setting_display_page_workspace_editor_line_numbers_title` 与 `setting_display_page_workspace_editor_line_numbers_desc`。
  - 新增 `app/.../ui/pages/extensions/workspace/WorkspaceEditorLineNumbers.kt`：提供逻辑行起点计算 `computeLogicalLineStarts`、视口二分定位 `findVisibleLogicalLineRange`、宽度位数计算 `gutterDigitCount` 及 `EditorLineNumberGutter` 组件；基于 `BasicTextField` 的 `TextLayoutResult` 为每个逻辑行首视觉行绘制右对齐行号，软换行时不错位，且在 `Canvas` 绘制阶段读取 `scrollState.value` 避免滚动重组。
  - `app/.../ui/pages/extensions/workspace/WorkspaceFileEditorPage.kt`：源码编辑视图由 `TextField` 切为共享垂直边距与 `scrollState` 的 `Row(EditorLineNumberGutter + BasicTextField)`，保留原有焦点/输入法恢复、`savedScroll` 与只读模式。
  - 新增 `WorkspaceEditorLineNumbersTest` 并补充 `DisplaySettingTest` 默认值与序列化往返用例。
- 理由：在手机上排查工作区代码或日志时缺少行号定位困难；直接借助 `TextLayoutResult` 与绘制期按需绘制可见行，即可在保持自动换行的同时对齐逻辑行与视觉行，不引入额外大体积编辑器依赖。
- 合并注意：`DisplaySetting.workspaceEditorLineNumbers` 必须保持 `= true` 默认值以兼容历史设置文件与官方备份；`BasicTextField` 不自动继承 `LocalContentColor`，必须显式指定 `editorTextStyle.color` 与 `cursorBrush`；编辑器与行号栏的 `EDITOR_VERTICAL_PADDING` 需保持一致以确保首行像素对齐。不涉及 Room 变更。
- 测试：`WorkspaceEditorLineNumbersTest`（3 条）、`DisplaySettingTest`（新增 2 条）、`data.sync.*` 备份验收测试、`i18n list --missing`（0 缺翻）、`spotlessCheck` 与 `markdownlint-cli2` 通过；未在真机核对长行软换行与大文件滚动手感。
