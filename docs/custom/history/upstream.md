# 上游查看记录

本文件记录上游镜像的查看点与每轮调研。同步流程见 [README.md](../README.md)，模块筛选见 [roadmap.md](../roadmap.md) 的「定位与独立更新」。

## 上次查看点

上游 `upstream/master` 到 `fa19282c3`（2026-12-29，3.4.1 之后的 39 个提交，本轮区间共 40 个提交）。2026-12-29 查看 `411cda2ca..fa19282c3`，同日随后移植优先项 C198-C205；本地 `ref` 镜像已快进到 `fa19282c3`，`origin/ref` 已同步。

### 2026-12-30 延后项复评与第一批次

- 用户决定第一批只选五项：`1792d746f` 记忆导出导入、`87a191901` 的 DeepSeek 置顶部分、`db68fa6d4` 提供商类别筛选、`dc85b8eeb` 与 `20de8ce43` MCP 标题改名、`9c2afcaa0` AnySearch；已分别落地为 C207 至 C211。
- 其余全部暂缓搁置：ChatGPT 与 Grok 登录精简、长附件按需读取、多工作区绑定以及后台 shell 与共享存储挂载、MCP 后续更新（mcp4k、服务器信息与头像、工具列表、工具图标标题、MCP 技能）、`244cbe0ab` 依赖升级与其他未选中的可选功能；快速模型自动审批继续不做。`87a191901` 中移除 RikkaHub 搜索添加入口的部分也暂缓。
- 复评修正：多工作区裁剪版不以本地后台 shell 或共享存储为功能前置，云沙箱也不是 `ad431bc5b` 的前置；完整评估与裁剪版边界见 [`design/multi-workspace.md`](../design/multi-workspace.md)。后台 shell 与共享存储若要恢复，应各自独立立项。

### 2026-12-29 3.4.1 之后

本轮 40 个提交（2026-12-21 至 2026-12-29，含 3.4.1 版本号）。

- 优先候选：`a676fe05c` WebView `onRenderProcessGone` 防闪退，默认开启 HTML/SVG 预览拆开评估；`ec23f9c38` 切换界面键盘残留；`b9d502933` 逗号小数点语言数值设置；`e9ced3b54` 与 `fa19282c3` 块级公式选中复制和 bettertext v0.1.8；`4768fe365` skill-creator 只写本地工作区；`7b028a40c` 请求体流式编码降低长对话 OOM 并改为 32 节点批量保存；`3a6ee1224` 只做窄移植 OpenRouter admission 429 重试，C61/C99 已覆盖流式错误主体；`0fd273067` 可先拆出地址变化清 OAuth、授权中止与清除锁等安全修复。
- 评估后决定：`52073b7f1`、`d02925f23`、`ee8079944` 一组把 ChatGPT 登录迁到官方 SIWC，改走 `api.openai.com/v1`，旧登录失效且移除 Codex 用量/计划展示，需保留 C160 与 C86 并处理凭据导出、分享和 C190 退场；`194e83f1b`、`f9b7ba02c` 长附件按需读取与按内容识别文本，需按 C32/C36/C87/C51/C72 改造并拆阶段；`4da52bd79` 快速模型自动审批，C60/C97/C65/C98 审批状态机和持久化兼容风险高，若实现应默认关闭；`62a77fa9c` MCP 迁 mcp4k，以及 `0fd273067` 头像与信息、`f9d2df555` 工具图标标题、`abf370ac8` MCP 技能、`90c6ba1a3` 详情页工具列表，依赖 C111 stdio 与 C120/C123/C126 双路径，需整组评估；`ad431bc5b` 多工作区绑定依赖本地尚未移植的共享存储与后台 shell，需拆数据模型和工具层；`dc85b8eeb`、`20de8ce43` MCP 标题改「连接器 (MCP)」是命名决定，本地只有四份 Android locale 与两份 Web locale；`9c2afcaa0` AnySearch 新搜索服务要补官方兼容出口裁剪，`87a191901` DeepSeek 置顶要同 C95 保留 RikkaHub 搜索的决定分开；`1792d746f` 记忆导出导入需绕开已删除的 ExportSerializer；`db68fa6d4` 提供商类别筛选与本地 C3 改造及已删提供商常量冲突；`244cbe0ab` 依赖批次按本地基线逐项评估，评估时跳过 Firebase 与 mcp4k。
- 不移植或已覆盖：`559c1dafc` 不适用，C173/C174 已让 Gemini/Vertex 使用 `parametersJsonSchema` 全量 schema，不要恢复黑名单、白名单或删 `removeElements`；`051cadede`、`a9295d9fa`、`95a26fa4b` 赞助商提供商与 README，C3/C39/C159 已移除；`179cf36be`、`26c320077` 压缩卡住与流式完整性，主体由 C51/C72/C43/C71/C59 覆盖，只有个别 decoder 小修正可另抽；`ded60289b` 长 diff 行崩溃由 C83 覆盖；`439e2fd5e`、`a8857476b` 云沙箱不适用，缺前置且需本地 Room 36 与官方兼容裁剪；`52656fa1f` Web 发送后置顶本地无功能；`3e70c0115` 版本号由 C48 自管；`920ad00cb`、`d13986710` 文档迁移与域名跳过。
- 后续注意：本批可能改变持久化形状的是 ChatGPT SIWC 的 `chatGPTRegistrations` 新 Settings 字段和 DataStore key，多工作区 `extraWorkspaceIds`，云沙箱 Room 36，快速模型自动审批新增 `enable_tool_auto_approval` DataStore key 与 `Settings.enableToolAutoApproval` 并改动 `ToolApprovalState` 序列化（`Pending` 带 `reason`、新增 `AutoApproved`），MCP 组 `0fd273067` 给 `McpCommonOptions` 加 `serverInfo`、给 `McpTool` 加 `title`，`abf370ac8` 给 `McpCommonOptions` 加 `skills`，这些随 `Settings.mcpServers` 持久化；决定前不改结构。`ref` 不承载本地提交。
- 处理结果：优先候选落地为 C198-C205。C198 只取 WebView 渲染进程崩溃修复，默认开启 HTML/SVG 预览不采用，代码块预览仍手动切换；C203 保留 C36/C50/C180/C96/C139/C59/C61 的本地结构并新增分批保存；C204 为窄移植，保留 C61 码表与 C75 默认关闭，只补 `limit_source` 识别、admission 退避和状态文案；C205 只取 OAuth 地址变化清理、授权中止与清除锁安全子集，未引入 mcp4k、服务器信息/头像或 OAuth 详情页 UI。
- 用户决定（2026-12-29）：ChatGPT SIWC 登录迁移不做，之后考虑把现有 ChatGPT 与 Grok 登录一起精简；长附件预计要做，放后续批次单独评估；快速模型自动审批确定不做；多工作区绑定先整理尚未移植的基础设施，之后重新评估；MCP 除 C205 外的全量迁移与后续增强放后续批次重新评估；其余可选功能留到之后重新展开评估。
- 评估产物：多工作区评估见 [`design/multi-workspace.md`](../design/multi-workspace.md)；DiffView 行号与自动换行已按 [`design/diff-wrap.md`](../design/diff-wrap.md) 落地为 C206。

### 2026-12-21 3.4.0 之后

本轮 41 个提交（2026-12-08 至 2026-12-21）。按用户选择只做优先移植项，并加上工作区文件页新建文件夹与多选导入。

- 已移植（C186-C195）：`a09e4dc54` 数据库损坏不删库与 FTS 只重建索引；`836d04014` 大段提示词 saved state 闪退；`1af0dbdb4` Custom JS 与 JSON body 改用 CodeTextField；`92a2ca626` 翻译目标语言用英文语言名；`526cc33d9` Codex 客户端 0.177.4（覆盖 `360b8ea7e` 的 0.174.0）；`7336c1857` 与 `5ba269024` proot 升级及 `/tmp` 粘滞位；`3fd69c842` 内 `TimeUtil` 月日格式单抽；`7a8a55164` 工作区文件页新建文件夹与多选导入；后续补移植 `82855e960` MIMO 默认余额查询（C194）与 `af8901eef` TalkBack 英文标签本地化（C195）。
- 评估后暂不移植：`52c54de5d` 导出图片使用聊天字体与字号、`6e59d1837` 思考链文本样式、`a257c2561` 强制 HTTP/1.1、`dd4325200` 与 `f635764d4` 悬浮窗替换及 RTL 拖动、`4e57c8303` 用量详情 Sheet、`29d9dd13c` Web 遵循关闭 LaTeX。`556a687fa` 依赖升级与 `619fe7c75` compileSdk 37.2 需另外与 Dependabot 联动评估，不能整体套用。
- 不移植或不适用：`3fd69c842` 的 IM 模式其余部分（含 Room 34→35 迁移，与本分支已自用的 Room 35 冲突；同时大量导航/会话热区已定制）；`da47c6296` 默认隐藏模型图标/名称；`077924ae2` 版本号；README、Rust Server 迁移 doc 与安全模式反馈文案；`83800635a`、`c900684ca`、`38da3b042`、`3e5c0f288` 预置提供商与已由 C3 覆盖的移除项；`b46848bed`、`be3c8ba21` 媒体模型与图标默认值（C1 无入口）；`8248807a0` S3 自定义路径（C9 已删）；`12d343db0` 安全模式提示；`ab5acac8e` 对话地图；`411cda2ca` Web 横滚与发送后置顶（Android 仍保留旧 `enableAutoScroll`，置顶行为不与 Android 对齐，横滚可另拆评估）。
- 后续注意：`3fd69c842` 是唯一触及 Room 的上游提交，本分支 Room 35 与其上游 35 schema 不同；将来若移植会话 preview，必须新写 35→36 迁移并同步官方兼容出口。`6e59d1837` 的 `chainOfThoughtStyle` 是带默认值的新序列化字段；`a257c2561` 是新的 SharedPreferences key。`ref` 不承载本地提交。

### 2026-12-06 3.3.4 之后

本轮 9 个提交：

- 已移植：`3f9d0d1a7` 日志脱敏 → C179；`716288868` 落单代理字符 → C180；`460ab5a9e` 音量键翻页 → C181；`c96450544` 助手选择手柄 → C182；`1faa51c3d` + `7704b3549` 图标 → C183；`8dd1d5824` Kimi 搜索 → C184。
- 扩展移植：`6a903da37` 上游只删 `battery_level`；C178 按同一原则再删 `cur_date`、`timezone`，实时时间/日期/时区交给 `get_time_info` 工具。
- 跳过：`b5a2b6f2d` 媒体提供商自定义请求头。C1 已删掉媒体创作/生图入口，但 `integrations/mediagen`、媒体设置页和服务是刻意保留的；该提交落在保留代码上，当前没有用户入口，等恢复媒体创作时再评估。
- `b5a2b6f2d` 的跳过不影响 `integrations/mediagen` 的编译；`6a903da37` 的 locale 删除已按本分支四个 locale 处理。

### 2026-12-02 3.3.4 查看

本轮 19 个提交（11-27 至 12-02）的核验结果：

- 已移植：`a45e43674`（图片长边上限降到 8000，避免 OpenAI 单边 8192px 限制）→ C169；`6e709e04a`（Gemini 3/4 的 XHIGH/MAX 映射到 xhigh）→ C170。
- 草稿持久化：本分支 C31（`c2b5a3fd6`）已实现按会话落盘、防抖、离开补写、启动清理和附件引用；上游 `463ac23c7` 不整体移植。其中分享/删除边界已由 C171 补上，编辑态落盘由 C172 补上。
- 滚动方式：`17739023e` 把自动滚动改成「置顶消息 / 跟随回复」，`27f123daf` 修长消息置顶，`dfcf07dcb` 默认改回跟随回复。本分支仍保留旧 `enableAutoScroll`，是否移植单独评估，不和其它批次混做。
- `562b9427d` conversation_search 按当前助手过滤已由 C154 覆盖，不重复跟。
- 不适用/不跟：`7f0a05043` ASR Realtime（C5 移除 ASR 运行时）、`702ee1c14` 泰语翻译（本分支四 locale）、`c08d72003` 快速入门卡片（本分支已无）、`b4d72df22` 开发技能移除、README 赞助商调整与版本号 bump。
- 3.3.2、3.3.3、3.3.4 已陆续发布 GitHub Release；`ref` 仍停在 3.3.1。

### 2026-11-27 3.3.1 之后查看

本轮 11 个提交（11-25 至 11-26）的核验结果：

- 直接移植候选，尚未落地：无。
- 已移植：`b2b4eca6a`（悬浮球变形阴影缓存 OOM，P0）→ C162；`f37f66b31`（图片 4MP 上限与 OOM 提示，P1）→ C163；`1fb091529`（连接测试使用模型 providerOverwrite，P1，对应 `#2356`）→ C164；`55a0631fe`（Shell 工具可选 description，P2）→ C165；`eb417de21`（通知页电池优化入口，P2，权限落在 github flavor manifest）→ C166。
- 先评估：`2afc907d2`（发送后用户消息置顶、回复不跟随），和本分支高度定制的 `ChatList` 耦合，单独一轮做。
- 已覆盖，不移植：`3aade2e59` 由 C50 的周期保存与 C67 的崩溃恢复覆盖，本分支还覆盖纯文本长回复；`7f11a5f15` 由 C51/C81 的可见压缩轮次覆盖。
- 不适用：`cc8735431`（C5 移除 ASR）、`22b3473db`、`e258d9de2`（C1 移除媒体创作入口；`MediaCreationService` 已无调用方）。
- `3aade2e59` 的深入核验：C50 生成期间按节点保存，C67 恢复只补未执行的工具并标 `INTERRUPTED`；已落库的执行结果不会丢，但工具完成到下次周期保存（最多 60 秒）之间崩溃仍可能丢这段结果。上游 `session.flush()` 的整会话定时写并不比它完整。这组 #2377 中 `b2b4eca6a` 的阴影缓存已由 C162 补齐。
- 补记：见 3.3.0 段的 `90ef90b76` 条目。

### 2026-11-22 3.3.1 查看

2026-11-22 查看 `358e2931..2435dbdf`，共 7 个提交。筛选结果：移植 `fbfb9926`（Google 模型列表 `displayName` 回退）、`48a68f87`（模型名两行）、`e4646a77`（Markdown 导出时间）为 C145，移植 `2d93676e`（安全模式导出与导入备份）为 C146。`2435dbdf` 只是版本号；`b7cf74dd` 的 Phone Use 无障碍修复不适用，本分支不做 Phone Use；`a2479770` 的 tag 发布工作流不适用，本分支没有 tag 驱动的 Play 上传与对应 CI 密钥，发布走 Daily Build。

### 2026-11-20 3.3.0 查看

2026-11-20 查看 `b10c1685..358e2931`，共 26 个提交。筛选结果：`2898c3de`（Gemini 独立 `thoughtSignature` part）的崩溃已由 C84 的 `GoogleThoughtSignatureQueue` 覆盖，不重复搬队列；同一提交里 unknown part 跳过与空文本保留的改动没有一并移植。`a8508e23`（DeepSeek 备份文件名含 `#`）不适用：本分支已移除第三方导入器，没有 `DeepSeekImporter`；提交还改了共享的 `RemoteFileStore` MIME 推断，本分支仍用 `URLConnection.guessContentTypeFromName`，唯一上传调用方属于 C1 已移除的媒体生成。`a75f3f9c`（测试连接弹窗键盘关闭）已移植为 C137；`8e2afbd3`（后台任务详情长命令滚动）对应组件在本分支不存在，跳过。其余多为新功能或本分支已移除的能力（语音、更新检查、快速入门、消息气泡拆分等），本批不移植。

补记：`90ef90b76`（Vertex 服务账号支持 Interactions API，11-15）在 3.3.0 查看时漏列，2026-11-27 补移植为 C161。

### 2026-11-13 3.2.0 查看

2026-11-13 查看 `5ad19405..b10c1685`。值得关注的上游变化：Phone Use 无障碍操作、按上下文比例/轮次中途自动压缩、Claude thinking 块签名修复、Mistral 多轮 422 修复、模型列表手动刷新、快捷消息短按追加、导出保存为文件、SSH 跳板机与后台 shell、信任用户 CA、推荐提供商/余额查询。自动压缩与本分支不做自动压缩的决定冲突，未移植；Phone Use 完全不做（不移植）。其余更新往后放；上游 issue 区该轮只做调研。

## 2026-11-13 issue 调研

上游 issue 区做了一轮只读调研（293 个 open）。优先候选：GoogleProvider 遇到独立 `thoughtSignature` 直接抛错（#2316）、Claude thinking 签名与 `redacted_thinking` 处理缺失（#2206/#1629，上游 3.2.0 的 `e1667163` 已移植，见 C85；上游标记 Fixes #2308）、OCR 默认 `reasoning_effort=none`（#1644，已修，见 C86）、Exa 正文没有长度上限（#1569，已修，见 C88）、历史图片每次请求重复 OCR（#1736/#1678，已修，见 C87）、workspace shell 超时后残留进程（#2225，已修前台命令，见 C89；后台命令未移植）。Phone Use 和自动压缩相关的一律不做；这批修复往后排。

## 2026-11-22 issue 调研

上游 open issue 309 条（上一轮 293），自 2026-11-13 以来新建 51 条、更新 67 条、关闭 34 条；3.3.1 之后没有新的上游提交。本轮只读调研约 22 条，重点是 11-01 之后的新建/活跃帖，以及工作区、MCP、step 与失败恢复直接相关的老帖。

建议跟进，按优先级：

- `#2372` `conversation_search` 未按当前助手过滤。核对时 `ConversationTools.kt` 的 `conversationSearchTool` 只调用 `searchMessagesForModel(query, RELEVANCE)`，没有传 `assistantId`，而仓库层早已有该参数；`recent_chats` 与记忆工具都按助手过滤了。属跨助手内容泄露，上游 3.3.1 未修；本分支已修（C154），`ConversationToolsTest` 在设备上钉住搜索只返回当前助手的会话。
- `#1573` 月之暗面 thinking 参数按 host 一刀切：K3 的档位失效，k2.7-code 在关闭推理时必 400。上游 PR #1585 已 closed 未合并；本分支按模型分派实现（C156），但 issue 里还有两个子项没做：老的 `kimi-k2-0905-preview` 等仍会收到 `thinking`（点 3），`thinking.keep` 没有客户端开关（点 5）。
- `#2376` 模型页自定义 body 的 `tools` 字段整段覆盖本地工具（`mergeCustomBody` 对数组是替换）。要先定合并策略或加显式开关，否则会改坏「用户想完全覆盖」的用法。
- `#2327` Gemini 原生搜索与 `memory_read` 混用偶发缺 `thought_signature`：C84 的队列可能没覆盖挂在 ServerTool 上的签名，缺 gemini-search 样本，未验证。
- `#2334` 工作区 `sandbox:` 文件链接点击无反应：`MaterialMarkdown` 的 `onLinkClick` 只有定义没有调用方，失败被 `runCatching` 吞掉（待复核）。
- `#1678` 纯文本模型收到历史图片：本分支只按模态过滤工具结果，用户消息里的图片没有过滤；会话级模型切换之后更容易踩到。
- 低成本两条：`#2356` 测试连接不认「添加提供商」的重写（改用 `model.findProvider()`）；`#2252` 旧 Android 上 HTML/SVG 预览返回卡死（C121/C132/C134 改过这条链路，需要设备回归）。

已经覆盖或不适用：`#1166`（C59 截断流）、`#1736`（C87 OCR 派生）、`#1663`/`#2214`/`#1140`（C50/C67/C131）、`#1715`（C31 草稿落盘）、`#1686`（会话级 `ConversationConfig`）、`#1669`（C47/C74）、`#2312`/`#2297`（C44/C46）、`#1644`（C86）、`#2206`/`#1629`（部分，C85/C97）。不适用类别：Phone Use 与无障碍自动化、TTS/STT、生图与媒体创作、Firebase、第三方导入、更新检查、未移植的对话地图与气泡拆分、插件架构与世界书。

另记：上游 3.3.0 的工作区共享存储挂载（`fab0c077`，含 Room 新字段与 `WorkspaceStorageMount*`）没有进本分支，对应 `#2153`/`#1924`；跟进属于移植能力，不是修 bug。
