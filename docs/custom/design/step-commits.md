# Step 级提交、失败投影与重试机制

> 状态：已落地架构参考（覆盖 C58、C75–C76、C97–C98、C107、C122、C196、C216–C220）。

## 核心目标

- 一轮多步工具调用（`AgentLoop` step 循环）按 step 记录边界、状态、失败码与重试摘要，而不是把整条失败回复整体丢弃或混为一体。
- 发送后续请求时保留失败前**已经执行完成**的工具调用事实，避免模型重复执行有副作用的工具；失败 step 的半截正文与推理不进入模型上下文。
- 审批、取消、进程死亡恢复、手动重试某步与结构性编辑/删除共享清晰的状态边界与并发隔离。

## 数据模型（`core/ai/.../ui/Message.kt`）

- `UIMessage` 新增带默认值的字段：`status`（`COMPLETE` / `FAILED` / `INTERRUPTED`）、`isGenerating`（进程死亡恢复标记，C67）与 `steps: List<MessageStep>`（旧消息默认空列表）。
- `MessageStep` 记录每步的稳定 `id`、在 `parts` 中的切片范围 `[startPartIndex, endPartIndex)`、`status`（`RUNNING` / `TOOLS` / `SUCCEEDED` / `FAILED` / `CANCELLED`）、`failureCode`、`attempts`（C76 重试摘要）等。
- `UIMessagePart.Tool` 新增 `callComplete: Boolean = true`（流式参数未收齐前为 `false`）。
- 官方兼容导出依赖官方 `JsonInstant` 的 `ignoreUnknownKeys`，`steps` 与 `callComplete` 作为未知字段被忽略，不破坏官方客户端解码。

## 投影语义（`Message.kt` & `ClaudeProvider.kt`）

### 1. 聊天请求投影（`List<UIMessage>.projectForRequest()`）

- **带 `steps` 的消息（`projectStepsForRequest`）**：按 step 范围逐段筛选并**保留 `steps`（同步收窄 `startPartIndex`/`endPartIndex`）**：
  - `SUCCEEDED`：保留正文、推理、工具与已完成 `ServerTool`（丢弃 `IN_PROGRESS` 的 `ServerTool`）。
  - `TOOLS` / `CANCELLED` / `RUNNING`：保留正文/推理（`Text` / `Reasoning`）以及已执行完成的工具事实（`Tool.isExecuted && callComplete` 或已完成 `ServerTool`）。
  - `FAILED`：仅保留已执行完成的工具事实，丢弃该步半截正文与推理。
  - 若投影后 `parts` 为空则整条消息丢弃；`projectForRequest` 不主动清空 `annotations`。
- **无 `steps` 的旧 `FAILED` 消息（`projectLegacyForRequest`）**：兼容旧数据，仅保留已执行完成的工具事实（`steps = emptyList()`），若无工具事实则整条丢弃。
- **其余无 `steps` 消息**：通过 `withoutUnfinishedServerTools()` 剔除未完成的 `ServerTool`。
- **Claude step 级回放（`ClaudeProvider.addSteppedAssistantMessage`）**：按投影后的 `steps` 拆分多个 assistant/user tool_result 轮次；C217 保证在判断 `projectedSteps.lastIndex` 前先过滤空 step，并跳过无签名或空白签名的 `Reasoning` 块，避免 Anthropic API 报 400。

### 2. 标题与摘要投影（`List<UIMessage>.projectForSummary()`）

- 用于标题生成与上下文压缩摘要（C122）：
  - `FAILED` 消息：无 `steps` 时整条丢弃；有 `steps` 时按 step 保留 `SUCCEEDED`/`TOOLS` 的正文与工具摘要、`FAILED`/`CANCELLED` 的已执行工具摘要，跳过 `RUNNING`，清空 `annotations` 与 `steps`。
  - 非 `FAILED` 且带 `steps` 的消息：保留非 `FAILED`/`CANCELLED`/`RUNNING` 的正文与各步已执行工具摘要，清空 `annotations` 并收窄 `steps`。
- 记忆整理与 `conversation_read` 继续通过 `filterModelVisible()` 整条隔离 `FAILED` 消息。

## 工具中断结算与恢复（`ConversationMessages.kt` & `ChatService.kt`）

- 结算入口集中在 `app/.../data/model/ConversationMessages.kt`：`cancelInterruptedTools`、`settleUnavailableTools`、`settleStoppedApproval`、`recoverAbandonedGeneration`、`recoverInterruptedTool`、`recoverStoppedTool`、`stepCloseStatus`、`closeLastStep`。
- **按消息 ID 精确结算（C216）**：`cancelInterruptedTools(targetMessageId)` 通过 `replaceMessageInPlace` 在全部节点与分支中定位目标消息，不修改 `selectIndex`，并跳过已结算为终态（`FAILED` / `INTERRUPTED`）的历史消息。
- **半截工具边界（C216）**：`settleUnavailableTools` 清理未收齐参数的 `!callComplete` 工具；`recoverInterruptedTool` / `recoverStoppedTool` 不篡改 `!callComplete` 占位，`stepCloseStatus` 与 `retryTarget` 只认 `callComplete && isExecuted` 的真实工具调用。
- **停止生成释放未加载会话（C219）**：`ChatService.stopGeneration` 经 `sessionManager.withSession(conversationId)` 执行，避免对未在前端打开的会话产生悬挂引用计数。

## 自动重试、手动 step 重试与并发约束

- **自动重试与 UI 卡片**：默认关闭（C75，网络设置可开启并配置次数上限）；重试单位为单步 `step`，历史重试摘要随 `MessageStep.attempts` 持久化，支持进程内手动关闭重试记录卡片（C196）；错误卡片本身不提供直接重试按钮（C77 已永久取消）。
- **手动重试失败 step（C98 / C220）**：`ChatService.retryMessageStep` 在 `session.tryUpdate` 内原子捕获原失败消息并校验非生成态；重试 step 0 时不在首包到达前把空占位气泡写进数据库，若首包前失败或取消则由 `restoreMessageIfEmpty` 回滚原失败消息并清空 `replyMessageId`。
- **结构性编辑与审批并发门禁（C60 / C218）**：`editMessage`、`deleteMessage`、`stripThoughtSignatures` 统一通过 `ChatService.mutateWhenIdle` 在 `synchronized(session)` 内原子校验非生成、非压缩且无待决审批后执行；分支切换在存在待决审批时抛 `ConflictException`。
