# 长期路线与待办

本文件记录本分支的独立更新策略、数据层核心约束与当前待办方向。具体已落地定制见 [`checklist.md`](checklist.md) 与 [`checklist/`](checklist/)，备份链路现状见 [`backup/README.md`](backup/README.md)，已完成的历史里程碑与审计归档见 [`history/milestones.md`](history/milestones.md)、[`history/upstream.md`](history/upstream.md) 与 [`history/dsh-audit.md`](history/dsh-audit.md)。

## 定位与独立更新

本仓库以 `main` 为唯一工作分支，`ref` 只作上游 `rikkahub/rikkahub` 镜像，不合并上游分支，改为按需阅读 diff 手工移植：

- **保命层**（provider 协议适配、API 破坏性变更、崩溃与安全修复）：读上游 diff 手工移植，不 cherry-pick。
- **能力层**（上游新功能）：按需评估后独立实现，在对应 checklist 明细中记录参考的上游提交。
- **地基层**（大范围架构或 UI 重写）：跳过，不跟随。

### 模块参考表

| 模块 | 性质 | 参考方式 |
| --- | --- | --- |
| `core/ai/` | provider SDK、流式解码、模型注册表与 `AgentLoop` | 重点参考，协议与模型变化手工移植；保留 C3/C96 删除与本地行为定制 |
| `integrations/search/`、`integrations/oauth/`、`core/document/`、`core/common/` | 工具与协议独立模块 | 看改动，保命层手工移植 |
| `platform/terminal/`、`platform/workspace/`、`platform/web/` | 终端、工作区与内嵌 Web 服务 | 看改动，保命层手工移植 |
| `core/material3/`、`core/ui/` | 主题与通用 Compose 组件 | 看改动，保命层手工移植 |
| `app/` | UI、ViewModel、Service 与主要定制落点 | 独立维护，上游功能只借鉴思路 |
| `integrations/speech/`、`integrations/mediagen/` | 已移除运行时，仅保留持久化兼容模型（C1/C5） | 不主动跟进，改动持久化类型时复核 |

### 参考上游的标准步骤

1. 快进 `ref` 并查看 `git log --oneline <上次查看点>..upstream/master`。
2. 按上表筛出保命层与高价值能力项，忽略地基层重写。
3. 手工移植并核对 [`checklist/`](checklist/) 对应领域明细，确保已有定制不被覆盖。
4. 运行单测与格式检查（判据见 [`build.md`](build.md)），在 [`history/upstream.md`](history/upstream.md) 更新查看点。

## 数据层与易迁移要求

备份链路设计围绕八条长期约束（具体实现见 [`backup/README.md`](backup/README.md) 与 [`backup/importer.md`](backup/importer.md)）：

1. **独立只读层**：导入器通过裸 SQL 与冻结快照读取官方库，不依赖本分支 `@Entity` 与迁移链；JSON 字段行级照抄，保留未知字段。
2. **冻结官方快照**：快照独立于本仓库 Room 演进，官方升版时追加新快照。
3. **来源分流与双向可回退**：导入侧通过 `user_version` 与 `room_master_table` 指纹区分官方库与自家历史库，判不出即拒绝。
4. **导入留底**：成功暂存后将原始备份 zip 归档到 `noBackupFilesDir/imported-backups/`，永不自动删除。
5. **`settings.json` 形状校验**：解码前由 `BackupSettingsShape` 检查关键结构与类型，拒绝非设置文件。
6. **守住自家迁移链**：Room 结构演进必须附带迁移并登记 `KNOWN_OUR_IDENTITIES`（支持跨包名恢复自家历史备份的外来附件路径重写，见 C228）。
7. **版本校验**：高于当前 Room 版本或未知版本的库明确拒绝，不猜测。
8. <a id="req-8"></a>**官方兼容导出**：与自家导出并列提供 `BackupTarget.OFFICIAL`，由 `OfficialSchemaTrimmer`、`OfficialDatabaseAdapter` 与 `OfficialSettings.forOfficialExport()` 分别处理已登记的数据库结构裁剪、附件路径与内容归一化、以及官方不认识的设置选项/多态子类过滤（完整范围见 [`backup/README.md`](backup/README.md)）；未登记的 schema 分叉保持显式失败。

## 构建、分发与合规

- **包名与并行安装**：`top.lemoneko.rakkihub`（debug 带 `.debug` 后缀），与官方 `me.rerere.rikkahub` 可共存，shortcut scheme 为 `rakkihub://shortcut`。
- **CI**：`checks.yml` 在 Linux 上运行 `web-ui` 检查、Spotless 与全部含单测模块的 JVM 测试；`daily-build.yml` 产出 `nightly` prerelease 与带 commit SHA 的 Artifacts（依赖 `KEY_BASE64` 与 `SIGNING_CONFIG`）。
- **AGPL-3.0**：项目包含可对外提供 Web UI 的 `platform/web`；仅自用不构成分发，若对外分发 APK 或公网部署 Web 服务，需按 AGPL-3.0 提供对应源码。

## 待办方向

### 计划中 / 未排期

- **Agent 工具调用上限设置**：将单步并行工具调用上限（默认不限，可按协议参数如 OpenAI `parallel_tool_calls`、Claude `tool_choice.disable_parallel_tool_use` 或单步执行上限控制）与单轮最大工具循环步数（`AgentRequest.maxSteps`，当前默认 256，改为默认不限且可在 `AgentSetting` 与设置页调整）开放为可配置项；`MemoryConsolidator` 保持独立步数上限。
- **stdio MCP 生命周期两处已知缺口**（见 [`design/stdio-mcp.md`](design/stdio-mcp.md)）：
  - 删除工作区或重装 Rootfs 时未先停止绑定该工作区的 stdio MCP Server（缺少 `stopServersForWorkspace` 接线及删除确认提示）。
  - `RikkaHubApp` 启动时异步清理工作区 `tmp` 目录与 `McpManager` 初始化并发执行，且未跳过存活 MCP 进程的临时目录。
- **跨协议思考签名重放门禁**（低优先级）：Claude 侧无签名 reasoning 跳过已落地（C217）；完整按协议门禁与 Gemini/OpenAI Responses 清理方案见 [`design/thinking-signature-replay.md`](design/thinking-signature-replay.md)。
- **上下文注入重构**（未排期草稿）：如需将动态上下文注入统一收口且不破坏前缀缓存，见 [`design/context-injection.md`](design/context-injection.md)。
- **C174 真机验证**：启用含 `additionalProperties` 的工具（如 GitHub `issue_write`/`push_files` 等）实测是否触发 Gemini `MALFORMED_FUNCTION_CALL`；异常时仅做按 schema 位置的窄投影。
- **U+FFFD 替换字符定位（C100，低优先级）**：已排除 SSE 分块解码问题；需在真实复现会话中抓原始响应字节定位，不做全局替换清洗。
- **工作区编辑与预览体验**：
  - 文本编辑器可选显示行号（需确定逻辑行/视觉行与 `scrollState` 同步，不引入重型编辑器依赖）。
  - 工作区 Markdown 预览代码块与聊天 `HighlightCodeBlock`（语法高亮、复制、折叠、换行、行号）对齐，以及 Markdown 预览相对图片 `![]()` 解析。
- **聊天文本长按选择缺口**：补齐剩余工具摘要与纯 `Text` 卡片、引用列表、图片替代文本、用户气泡点击取消选区、复制 sheet 非 Text part 与选择模式复制动作（纯 `Text` 用 AndroidX `SelectionContainer`，BetterText 叶子保持 `SelectableContent`）。
- **简易文件管理器**：评估将「设置 → 文件管理」与本地工作区 `files/` 做统一入口或只读聚合视图（注意 `AttachmentCleaner` 语义与大目录分页，不暴露远程工作区）。
- **默认提示词重写与文案打磨**：默认提示词重写草稿见 [`prompts.md`](prompts.md)；分叉以来新增/改写的 locale 文案可做一轮可读性与术语一致性打磨（走 `tools/i18n`）。
- **持续维护**：Dependabot PR 人工确认后分批移植；上游提交按保命层优先定期挑选移植；OpenAI 兼容入口 usage 解析可按需补 cached token 字段兜底。

### 明确暂缓

- **多工作区绑定**：评估见 [`design/multi-workspace.md`](design/multi-workspace.md)，恢复时优先裁剪版。
- **ChatGPT 与 Grok 登录精简**：不跟进上游 ChatGPT SIWC 迁移；未来调整凭据存储前需同步核对备份与官方兼容导出。
- **长附件按需读取**：恢复时需按 C32 标记清除、C36 相对路径、C87 OCR 派生与 C51/C72 压缩预算分阶段评估。
- **MCP 后续大改**：mcp4k 迁移、服务器元信息/头像与 MCP 技能暂缓；恢复时需同时覆盖 C111 stdio 与 C120/C123/C126。
- **上游依赖大版本同步 & `#2376` 自定义 body 合并策略**：按需另行评估，不整批照搬上游依赖清单。

### 明确不做（备忘）

- **Gemini explicit `cachedContents`**：默认 `generateContent` 的 implicit caching 已自动生效并解析 `cachedTokens`，explicit 缓存带最小 token 下限与按小时存储费且会关闭同请求的 implicit caching。
- **拆分 `Settings` JSON 扁平结构**：`settings.json` 扁平形状是旧备份与官方兼容导出的外部契约；后续整理只动源码文件组织与字段表，不改序列化形状。
- **自动上下文压缩与发送前隐式裁剪**：破坏前缀缓存且静默丢历史，保持手动管理上下文与 80% 水位建议条（C72/C74）。
- **模式注入与世界书**：已于 C157 移除（仅保留数据库兼容列）；若将来重做，走独立新轮次追加而非改写历史消息。
