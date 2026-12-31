# 上下文注入：只读追加的 system reminder（设计稿）

- 状态：草稿，待评审，未登记编号，未排期
- 日期：2026-12-21
- 范围：请求装配阶段的只读上下文注入；不改会话存储和用户编辑、删除、分支语义，不恢复已移除的 C157 注入与世界书
- 对齐参考：DSH `dsh-v0.3.0-rc.3`（tag 指向 commit `181d6850adc0aee018af2e4d66def7f42f23e3be`，2026-12-16）的 `packages/context/time-context`、`packages/context/agent-instructions`、`packages/context/latest-reminder`、`packages/context/working-directory-context`、`packages/core/agent` 与 `packages/core/session`
- 前置：C157 已移除模式注入与世界书，C178 已移除时间、时区、电量占位符，精确时间由 `get_time_info` 工具提供；`roadmap.md` 已记录方向「系统触发的提示作为新轮次追加到消息列表末尾，而不是修改已有消息」

## 1. 现状

### 1.1 会话历史

- `Conversation.messageNodes` 是消息树；每个 `MessageNode` 保存候选 `messages` 与 `selectIndex`，整份以 JSON 落库。
- 用户可以直接修改消息内容（`ChatService.editMessage`）、删除消息（`deleteMessage`）、重新生成、分叉与切换分支。`UIMessage.isSynthetic` 是 `@Transient`，只在内存请求中使用，不参与序列化。
- 检查点以普通消息节点落库并标 `isContextCheckpoint`；压缩提示词与半截回复是 `isCompressionPrompt` 或 scratch 对，有专门的投影和清理规则。
- 会话历史同时是 UI、FTS 搜索、收藏、压缩摘要、Web DTO 和官方兼容导出的数据来源。任何新增的「特殊消息」只要进入节点，就会自动进入这些消费方。

### 1.2 请求装配

- `ChatRequestFactory.createAgent` 的 `prepareStep` 在每个 agent step 前调用 `buildStep`，普通聊天与工具循环的每一步都会重新装配请求：
  1. 投影：`projectForRequest` / `projectForSummary`，去掉压缩 scratch，按助手设置 `limitContext`。
  2. 系统提示词：助手提示词（或会话固定提示词）、记忆、各工具的系统提示词，合成一条 `SYSTEM` 消息。
  3. 输入转换器依次执行：`TimeReminderTransformer`、`PlaceholderTransformer`、`DocumentAsPromptTransformer`、`OcrTransformer`、`TemplateTransformer`、`WorkspaceReminderTransformer`。
- 已有两类请求期合成内容：
  - `TimeReminderTransformer` 在助手显式开启 `enableTimeReminder`（默认关）时，按用户消息间距在用户消息前插入合成 `USER` 消息，如 `<time_reminder>...</time_reminder>`。它按消息自己的 `createdAt` 计算间距，首条用户消息总会注入；展示用的时区、星期语言取当前系统设置，因此同一份历史换时区或语言时结果会改变，不是与环境完全无关的确定性派生。
  - `WorkspaceReminderTransformer` 把工作区环境与 `AGENTS.md` 说明追加到第一条 `SYSTEM` 消息；远程工作区环境读取有缓存，读不到时降级为一段不可达说明。
- `TemplateTransformer.skipsInputTemplate` 只跳过合成消息和空截断标记；`PlaceholderTransformer` 不跳过合成消息；`WorkspaceReminderTransformer` 在管线最后追加系统提示。
- 协议层会按需合并相邻同角色消息：OpenAI Chat/Responses、Claude、Google 与 Google Interactions 有各自的合并函数，ChatGPT 账号的 Codex 端点显式关闭相邻 user 合并。

## 2. DSH 的参考与差异

### 2.1 借的语义

- 注入内容只读，不修改已有消息、系统提示词或历史前缀。
- 注入作为新的 `USER` 消息追加，来源和内容分开，模型看到的内容不受用户模板或占位符二次改写。
- 包装与转义由框架统一负责：DSH 的 `agent-instructions` 用 `<system-reminder>...</system-reminder>` 包裹，并把内容中的闭合标签转义。`time-context` 与新增的 `latest-reminder` 也把带来源的用户消息包在 `<system-reminder>` 里，明确标为注入上下文而不是用户输入；`working-directory-context` 仍属于系统提示词装配，说明不同类型的内容要分开选承载位置。
- 有预算、有上限、失败可降级；时间类取值要能解释清楚采样时点，避免每次请求用当前时钟生成不同文本。
- 模型切换提示、重复工具提醒这类事件提示是单独的追加消息，不靠改写系统提示词或历史消息完成。

### 2.2 不借的结构

- DSH 的 session 是仅追加事件日志，注入写入日志后成为持久历史，可被 replay、compaction 与 resume 原样还原；用户没有编辑或删除历史消息的操作。
- RikkaHub 的历史是可编辑、可删除的树。若把提醒写成普通节点或消息，用户就能删改它，也会让它进入搜索、收藏、分支、压缩和导出；若把它写成不可编辑的节点，就要在 UI、编辑、删除、分支、FTS、导出和迁移里逐处加例外，成本与风险都不合算。
- 因此本设计不引入事件日志，不持久化注入内容，也不恢复用户自建注入与世界书。注入只存在于本次请求的投影里，由当前历史和配置在请求装配时派生。

## 3. 目标与非目标

目标：

1. 提供一个通用的请求期上下文注入层，支持多个只读来源，输出追加到请求消息末尾的合成 `USER` 消息。
2. 注入永不进入消息树、数据库、FTS、收藏、备份与官方兼容导出；用户编辑、删除、分叉、重新生成历史时不留下孤儿记录，也不会因删改报错。
3. 同一轮工具循环内，轮级注入在不同 step 和自动重试之间保持位置与文本稳定，尽量不破坏提示词前缀缓存。
4. 注入内容按来源隔离，单个来源失败或超时只丢弃该来源，不影响聊天；总长度有预算。
5. 普通对话请求按开关接入；压缩摘要、标题、翻译和其他后台请求默认不注入。

非目标：

- 不恢复 C157 的模式注入、世界书、正则注入、SillyTavern 世界书导入或用户自建注入编辑器。
- 不把动态值重新写进系统提示词或占位符，不改变 `get_time_info` 的职责。
- 不增加事件日志或 durable 注入记录，不做 DSH 的 surface projection 与事件溯源。
- 不做上下文检索、RAG、长期记忆改写或新的存储表；v1 不新增 Room 列和消息 JSON 字段。
- 不要求所有来源都默认开启；没有来源配置时该层是空操作。

## 4. 总体方案

### 4.1 管线位置

在 `ChatRequestFactory.buildStep` 完成系统提示词、`limitContext` 与现有全部输入转换器之后、构造 `StepRequest` 之前，调用新的 `ContextInjectionCompiler`。它只在普通聊天请求（`forSummary = false`）运行。

放在转换器之后有两个原因：

- 注入内容原样到达模型，不被 `PlaceholderTransformer` 的 `{{...}}`、Pebble 模板或用户模板改写，也不触发 OCR、文档转换这类输入处理。
- 注入不参与 `limitContext` 的消息计数、压缩边界或摘要投影；它只是请求末尾的附件。

编译器拿到的是已投影、已裁剪、已转换的消息列表，以及 `ChatTurnContext`（助手、模型、设置、会话 id、工作目录）。编译器不写会话、不调用工具、不发网络请求。需要环境信息的来源只能读取已有缓存或稳定快照。

### 4.2 注入生命周期

注入分两个作用域，都不落库：

| 作用域 | 计算时机 | 在请求中的位置 | 适用 |
| --- | --- | --- | --- |
| `TURN` | 本轮第一次 `prepareStep` 计算一次，缓存在 `ChatTurnContext` | 最后一条 `USER` 消息之后、当前生成中的 `ASSISTANT` 消息之前 | 整轮稳定的环境、时间、模型切换等提示 |
| `STEP` | 每次 `prepareStep` 重新计算 | 请求的最末尾，当前 `ASSISTANT` 消息（含工具结果）之后 | 只对这一次模型调用有意义的提醒 |

`TURN` 注入为何放在当前 `ASSISTANT` 之前：工具循环第 2 个 step 时 `prepareStep` 收到的是 `history + current`，`current` 是包含前序 step 与本轮工具结果的同一条助手消息。若把轮级提醒放到 `current` 之后，它会在每个 step 改变位置，导致提醒自身的 token 以及其后内容的缓存前缀都失效；固定在「最后的用户消息之后、当前助手消息之前」，从第 1 个 step 到最后一个 step 都是同一前缀，自动重试也复用同一份请求前缀。新的用户轮次会重新计算并只带本轮注入，不会累积上一轮的提醒。

`STEP` 注入只影响单次调用；下一步不再出现时，只损失这条短提醒自身的缓存命中，不改动已有历史。v1 不提供跨轮持久化提醒；若以后需要可回放的长生命周期注入，必须单独讨论锚点、过期与清理，不能直接塞进消息树。

`forSummary = true` 的压缩摘要请求默认不运行编译器，避免临时提醒写进长期摘要。个别来源若明确需要参与摘要，可在来源声明里显式开启。

### 4.3 类型与渲染

```kotlin
enum class InjectionScope { TURN, STEP }

data class ContextInjection(
    /** 来源标识，例如 "time-context"，用于排序、去重与调试 */
    val type: String,
    val scope: InjectionScope,
    val priority: Int = 0,
    /** 未经包装的纯文本内容 */
    val text: String,
)

interface ContextInjectionSource {
    val type: String

    /**
     * 只读收集。不得修改会话、调用工具或等待无界 IO。
     * 普通异常由编译器记录并丢弃该来源；CancellationException 正常向上抛出。
     */
    suspend fun collect(ctx: ContextInjectionContext): List<ContextInjection>
}
```

编译器为每个注入项生成一条 `UIMessage.user(rendered).copy(isSynthetic = true)`，不合并成一个超级提示。渲染格式统一为：

```text
<system-reminder>
{content}
</system-reminder>
```

渲染器负责把内容里的 `</system-reminder>` 转义成 `<\/system-reminder>`，来源不得自己再套外层标签。`<system-reminder>` 沿用 DSH 与常见模型已熟悉的框架；注入内容一律视为不可信上下文，不把来源提供的文字当系统指令。若来源包含用户输入、文件内容、工具输出或远端环境文本，来源自己也要负责转义、预算与截断。

只在模型请求中使用 `USER` 角色：`SYSTEM` 只能在开头出现，临时插入尾部 `SYSTEM` 在多个 provider 上支持不一致；`TOOL` 与工具调用配对冲突。相邻 `USER` 消息由现有协议层合并处理，渲染器保证每个 reminder 的边界标签完整，合并后仍能区分；需要为每个协议补 provider-mock 用例确认。

### 4.4 开关、排序与预算

- 每个来源有稳定的 `type` 与优先级；同一请求内按优先级降序、`type` 字典序稳定排列，保证同样输入得到同样输出。同一来源同一作用域最多保留一条，重复项由编译器丢弃并保留先出现的高优先级项。
- 来源开关尽量复用已有助手配置；v1 不新增消息字段。需要新开关时，遵循设置字段的既有约束（带默认值），并在实施时单独登记存储形状变化；没有开关的来源默认不启用，除明确决定默认开启的通用提示外。
- 预算先按来源限制并设整个请求的上限（初版可先定单来源 8 KiB、总计 16 KiB 的 UTF-8 字节数，实际值在实现前确认）。超限时按优先级从低到高丢弃整个来源项，最后一个可保留部分前缀并在末尾注明截断。截断按 Unicode 码点边界进行，不能切开 UTF-16 代理对（与 C180 的代理对处理一致）。
- 来源异常、超时或返回空文本时静默跳过该来源，调试日志只记 `type` 与错误类别，不记注入正文；遵循 C179 的发布版日志约束。

### 4.5 位置与协议层

- 编译器在 `buildStep` 返回前定位插入点：`TURN` 注入插在最后一条用户消息之后、当前正在生成的助手消息之前；没有用户消息或锚点已被 `limitContext` 裁掉时不注入。`STEP` 注入追加到列表末尾。
- 角色为 `USER` 的合成消息在 `projectForRequest`、`limitContext` 与输入转换器之后才加入，不再经过 `TemplateTransformer`、`PlaceholderTransformer`，也不会被 `withoutCompressionScratch` 或检查点逻辑误删。
- provider 层现有相邻同角色合并逻辑保持不动。要验证合并前每个 reminder 是独立消息，合并后文字块顺序不变、边界完整。Claude 的缓存断点、Google 的 role 合并、OpenAI Chat/Responses 的 `mergeAdjacentUserTurns` 与 ChatGPT Codex 端点的 `mergeAdjacentUserMessages = false` 各有一条线格式断言。
- 思考签名、思考标签、工具调用与结果配对不涉及本层；注入里不允许出现工具调用或结果 part。

### 4.6 与历史操作的关系

| 操作 | 行为 |
| --- | --- |
| 编辑消息内容 | 生成、压缩或存在待决审批期间由 `mutateWhenIdle` 原子拒绝编辑（C218）；编辑后的历史在下一次请求按新内容重新派生，不遗留旧注入 |
| 删除消息 | 生成、压缩或存在待决审批期间由 `mutateWhenIdle` 原子拒绝删除（C218）；旧注入只属于正在进行的请求，下一轮按当前历史派生 |
| 重新生成 / 分支切换 | 注入不属于节点候选，不参与分支；切换后只按当前分支派生 |
| 分叉会话 | 只复制已存节点，不复制注入；新会话按自身历史重新派生 |
| 压缩 / 历史截断 | 注入不进入检查点、不进摘要；锚点被截断窗口丢出后，本轮相应注入自然不再出现 |
| 搜索 / 收藏 / 导出 / Web DTO | 完全不感知注入 |
| 自动重试 | AgentLoop 复用同一个 `StepRequest.messages`，同一 step 重试不会产生不同文本或重复条目 |
| 审批恢复 | 恢复沿用冻结的 `ChatTurnContext` 时 `TURN` 注入保持不变；跨进程重建时按当前历史重新派生，不会生成重复节点 |

### 4.7 只读的可见性

模型能看到注入，用户编辑与删除操作碰不到它，这就是本设计里的「只读」。默认不把注入显示为聊天气泡，也不提供删除按钮；否则它看起来像普通消息，用户会把它当作可编辑历史。调试时可在仅 debug 的诊断页或日志中按 `type` 查看本次请求的注入，但不写回消息树；是否需要面向用户的只读查看页留待实施前确认。

## 5. 首批来源候选

先做通用层，来源按需登记，不在本设计中一次性承诺全部实现。

| 来源 | 作用域 | 内容与锚点 | 评估 |
| --- | --- | --- | --- |
| 时间与基础信息上下文 | `TURN` | 取当前用户消息的 `createdAt`、用户时区与距上一条可见消息的间隔，生成与 DSH `time-context` 类似的提醒；日期、星期、平台、语言可对照 0.3.0-rc.3 的 `latest-reminder` 合并评估 | 与 C178 一致：不在系统提示词写易变值，精确当前时间仍用 `get_time_info`；可复用现有时间提醒设置，但迁移时要移除旧 `TimeReminderTransformer` 以免重复 |
| 模型/提供方切换提示 | `TURN` | 与本轮之前的助手消息比较模型及提供方，变化时提示此前由谁生成 | 与 DSH 的 model-switch notice 对齐；锚定本轮用户消息，切换不频繁，缓存影响小 |
| 单步工具重复提醒 | `STEP` | 同一工具完全相同的调用连续出现时，在本步末尾提示改变做法 | 只影响当前 step，天然适合 `STEP` 作用域；工具循环需要保留重复链状态，属于后续来源 |
| 工作区说明与 `AGENTS.md` | 暂不迁移 | 现在放在系统提示词，环境读取有缓存 | 系统级说明对模型权重更高，迁移改变行为，且不是每轮变化；先保持现状 |
| 记忆与工具系统提示词 | 暂不迁移 | 助手配置的一部分 | 属于长期指令，不属于事件提醒 |

明确排除：模式注入、世界书、用户自建的正则/关键词触发注入、SillyTavern 兼容导入。这些已在 C157 清掉，不再沿旧结构恢复。

## 6. 待确认问题

1. 首批要落地哪些来源：只做通用层和测试来源，还是同时迁移时间提醒并新增时间上下文？建议先落通用层与时间来源，模型切换与重复工具提醒后续再接。
2. 轮级注入是否接受「一轮结束即消失、不在下一轮重复」？本设计推荐接受，避免旧提醒累积和过期，代价是新的一轮要重新计算并只损失上一轮提醒自身的缓存命中。若要跨轮回放，另立设计。
3. 助手级总开关还是每个来源独立开关？建议 v1 只做来源白名单与已有设置复用，避免在 `Assistant` 上加一串布尔字段。
4. 是否需要在 App 内提供只读的「本次请求上下文」查看页？建议 v1 不提供，只保留 debug 诊断能力。
5. 预算初值与是否计入上下文用量显示？建议先按第 4.4 节的草案固定上限，暂不计入上下文用量，避免改动现有 token 估算链路。
6. 来源范围是否只限代码内的系统来源？本稿按 `roadmap.md` 的「系统触发」口径排除用户自建注入编辑器；若要做用户可配置来源，应作为另一个入口设计，不能退回 C157 的注入结构。

## 7. 验收草案

- JVM 单测：渲染与闭合标签转义、排序稳定、重复 `type` 去重、预算降级与代理对安全截断、来源异常/取消语义、`TURN` 跨 step 与重试缓存、`STEP` 尾部追加、`forSummary` 默认跳过、最后用户消息或锚点被截断时不注入。
- provider-mock：OpenAI Chat、OpenAI Responses、Claude、Google、Google Interactions 的线格式断言，确认 reminder 位于预期位置、相邻同角色合并后内容完整；ChatGPT Codex 端点单独覆盖。
- 服务层：消息编辑、删除、分支、分叉、重新生成与自动重试后，数据库与消息 JSON 中没有任何注入痕迹，导出样本与改造前一致。
- 不新增 Room 表、列或 `Settings` 字段；若实施时决定增加来源开关，单独登记并保留旧配置默认行为。
- 设备验收（实施时）：开启一个时间类来源，普通对话与工具循环各跑一轮；确认聊天界面没有额外消息、用户可正常编辑删除、调试日志显示多步请求中轮级 reminder 文本与位置不变；在支持缓存计数的提供方上对比 `cachedTokens` 无额外前缀失效。
