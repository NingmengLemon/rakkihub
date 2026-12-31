# 消息生成链路参考

本文档概述从用户发送消息到 AI 回复落盘的核心数据流与组件职责，细节以源码为准。

## 核心类

| 类 | 位置 | 职责 |
| --- | --- | --- |
| `ChatService` | `app/.../service/ChatService.kt` | 会话入口与编排层，驱动 `runTurn()`、审批恢复、停止结算与持久化 |
| `ConversationSession` | `app/.../service/ConversationSession.kt` | 已加载会话的唯一内存真源（引用计数、生成 Job、审批冻结上下文与定期保存） |
| `ChatRequestFactory` | `app/.../data/ai/ChatRequestFactory.kt` | 组装 `ChatTurnContext`、系统提示词、历史投影/裁剪与输入输出变换管道 |
| `ChatToolFactory` | `app/.../data/ai/tools/ChatToolFactory.kt` | 构建单轮工具集合、校验 MCP 服务名并包装长输出截断 |
| `AgentLoop` | `core/ai/.../agent/AgentLoop.kt` | 驱动多步（step）流式生成、流空闲 watchdog、重试策略与工具执行循环 |

## 生成主链路

```text
用户发送消息
    │
    ▼
ChatService.sendMessage()
    ├── 恢复暂停的消息队列并将消息入队（session.messageQueue.resume + enqueue）
    ├── dispatchNextQueuedMessage()：若当前仍有生成 Job 或待决审批则排队等待；空闲时出队进入 sendQueuedMessage()
    ├── sendQueuedMessage()：
    │       ├── ensureInitialized() & finishInterruptedPendingTools()  // 结算上次被中断的 pending 工具
    │       ├── queued.parts.replaceUserRegexes(assistant)             // 按助手 USER 作用域 regex 预处理用户输入
    │       ├── 清理遗留压缩孤儿对，追加 USER 消息节点并落库（失败未落库则回插队首）
    │       └── 调用 ChatService.runTurn()
    │
    ▼
ChatRequestFactory.createContext() -> ChatTurnContext
    ├── 按会话 ConversationConfig 解析助手、模型、Provider、记忆与工作区
    └── ChatToolFactory.createTools() 构建本轮工具集
    │
    ▼
AgentLoop.run()（step 级循环，见 docs/custom/design/step-commits.md）
    ├── 每步开始前由 ChatRequestFactory 构建请求：
    │       ├── 过滤压缩孤儿对、按 projectForRequest() 投影历史步骤与已执行工具事实
    │       ├── limitContext() 按上下文消息数上限裁剪窗口
    │       ├── 组装 System Prompt（助手提示词 + 记忆 + 工具提示词）
    │       └── 依次执行 InputMessageTransformer 管道
    ├── 调用 Provider（streamText / generateText），受 streamIdleTimeout 看门狗保护
    ├── 流式 chunk 经 OutputMessageTransformer（transforms / visualTransforms）实时更新会话
    ├── step 结束触发 onGenerationFinish()；若模型返回未执行工具：
    │       ├── 需审批 -> 冻结 pendingApprovalTurn，置 Pending 等待用户决策
    │       └── 免审批/已批准 -> 执行工具并写回结果，继续下一步
    └── 异常/超时按 RetryPolicy 重试或落盘为 FAILED / INTERRUPTED step 状态
    │
    ▼
收尾（finally）
    ├── 取消 Live Update 通知；未完结的推理与中断工具按目标 messageId 结算
    ├── 持久化会话与用量记录（UsageRecorder）
    ├── 若 App 在后台 -> 发送生成完成通知
    └── 首次对话异步生成标题（titleModel）
```

## 输入与输出变换管道

### InputMessageTransformer（发送前按顺序执行）

定义见 `ChatRequestFactory.inputTransformers`：

1. `TimeReminderTransformer`：注入时间/日期提示
2. `PlaceholderTransformer`：替换 `{{placeholder}}` 占位符
3. `DocumentAsPromptTransformer`：将文档附件展开为文本
4. `OcrTransformer`：为图片附件附加 OCR 识别文本（结果按 `file_derivations` 持久化缓存）
5. `TemplateTransformer`：通过 Pebble 模板渲染用户消息
6. `WorkspaceReminderTransformer`：关联工作区时注入工作区路径说明

### OutputMessageTransformer（生成期与收尾执行）

- `ThinkTagTransformer`：流式视觉变换及结束时提取 `<think>` 块为 `Reasoning` part
- `Base64ImageToLocalFileTransformer`：结束时将 base64 图片落盘为本地附件引用
- `RegexOutputTransformer`：按助手 `OUTPUT` 作用域正则替换输出文本

## 工具系统

### 工具注册顺序（`ChatToolFactory.createTools`）

1. **Memory Tools**（`buildMemoryTools`）：开启记忆时注册
2. **Search Tools**（`createSearchTools`）：开启外部搜索且模型未启用内置搜索时注册
3. **Local Tools**（`LocalTools.getTools`）：按助手开关注册 `JavascriptEngine`、`TimeInfo`、`Clipboard`、`AskUser`、`ScreenTime`、`Calendar`（查询/创建）、`ChartDisplay`
4. **Conversation Tools**（`createConversationTools`）：开启历史对话引用时注册（按当前助手隔离）
5. **Workspace Tools**（`createWorkspaceToolsIfReady`）：工作区就绪时注入文件与 shell 工具
6. **Skill Tools**（`createSkillTools`）：助手启用的技能工具
7. **MCP Tools**（`McpManager.getAllAvailableTools`）：已启用且未手动停止的 HTTP / stdio MCP 工具，命名 `mcp__{serverName}__{toolName}`

### 审批与长输出截断

- **审批恢复**：需要审批的工具进入 `Pending`，`ConversationSession.pendingApprovalTurn` 冻结当前 `ChatTurnContext`；`ChatService.handleToolApproval()` 写入 `Approved` / `Denied` / `Answered` 后复用同一上下文恢复执行。
- **长输出截断**：仅当本轮注入了工作区工具且绑定的是带本地 Rootfs 的工作区（挂载 `/tool_outputs`）时启用；超过 `32 * 1024`（32,768）字符的文本输出截断为前 `4 * 1024`（4,096）字符预览，完整内容写入 `filesDir/tool_outputs/{Uuid}.txt` 供模型通过 shell 读取。`search_web` 豁免截断。

## 会话生命周期与并发约束

- `ConversationSession` 通过引用计数管理内存生命周期，修改会话与删除会话统一经 `ChatService`（生成期或压缩/审批期间通过 `mutateWhenIdle` 拦截结构性编辑/删除，见 [step-commits.md](../custom/design/step-commits.md)）。
- 后台运行时按状态展示 ongoing Live Update 通知（工具执行 / 推理 / 回复片段），生成结束后若不在前台则发送完成通知。
