# 明细：模型、协议、提供商与搜索

本文件是 [checklist.md](../checklist.md) 的明细，覆盖 AI 提供商与模型列表、协议适配、缓存断点、思考签名、搜索服务与请求日志。

<a id="c35"></a>

## C35 模型选择支持多关键词搜索

- 来源：上游 `5ad19405`（`feat(model): 模型选择面板支持多关键词搜索`），代码与该提交一致；`ModelFilterTest` 六条用例与 `ref` 里的那份相同，本分支相对它的差异只有 KDoc 与一个空行。
- 落点：`core/ai/src/main/java/me/rerere/ai/provider/Model.kt` 加 `List<Model>.filterByKeywords`（按空格拆关键词、忽略大小写、每个关键词命中 `modelId` 或 `displayName` 的一部分、不要求顺序，空查询返回原列表）；`ModelList.kt` 的聊天模型面板与 `SettingProviderDetailPage.kt` 的可用模型面板共用这一条规则；`ModelFilterTest` 六条 JVM 用例（与上游该提交一致）。
- 理由：聊天面板原来整串匹配且只看 `displayName`，多词或按模型 ID 搜不到；提供商详情的面板已经按空格拆词并同时匹配 `modelId` 与 `displayName`。这次抽成共用函数，两边用同一条规则，聊天面板也因此能按模型 ID 搜。
- 移植注意：`filterByKeywords` 在 `core/ai/`，该模块仍尽量跟随上游；以后跟随上游对 `Model.kt` 的改动时保留这个函数，两个 UI 调用点在 `app/`，合并成本让步已不适用。上游后续如果再改这块，按本行核对。

<a id="c52"></a>

## C52 Claude 缓存断点按官方标准收敛

- 上游引入：`6098e1d3`（2026-02-24）先在请求顶层加 `cache_control`；`aede7f45`（2026-02-26，#877/#880）改成 system、最后一个 tool、倒数第二条真实 user 三处手动断点；`d2e52106`（2026-05-27）又在手动断点上加顶层自动缓存，一共 4 个，顶满 Anthropic 的上限，没有余量。长思考或中转再补一个就报 `A maximum of 4 blocks with cache_control may be provided. Found 5.`，这是断点顶满上限的来源。
- 落点：`ClaudeProvider` 只保留顶层自动缓存和 system 最后一个文本块的断点；没有 system 时保留最后一个工具定义的断点；删掉 `insertMessagesCacheControl` 和倒数第二条 user 的断点（这两条描述的是 STANDARD；C53 起默认 AGGRESSIVE，激进模式会恢复它们，见 C53）；回放 server tool 的 raw call/result 时剥掉 `cache_control`；构造完请求统计断点，超过 4 去掉 messages 里的断点并记日志；更新 `ClaudePromptCacheRequestTest` 断言（正常 2 个断点），修 `ClaudeRequestMessageTest`/`ClaudeServerToolTest` 里 `buildMessages` 的反射签名。
- 理由：官方 prompt caching 文档的 agent loop 推荐组合是「system 显式断点 + 顶层自动缓存」；工具在 system 之前渲染，system 断点已经覆盖 tools + system，工具断点是冗余的；倒数第二条 user 的断点也被顶层自动断点覆盖。线性对话的增量缓存仍然成立，STANDARD 下缓存写入点从 4 个减到 2 个；分支/编辑历史时中段复用会略少，静态前缀不受影响。顶层自动缓存依赖平台支持，官方当前模型支持；代理或旧平台不支持时会直接报错，这是上游原来就有的前提。
- 合并注意：这是 `ai` 模块的自定义行为改动，上游改 `ClaudeProvider` 时按这个标准合；provider 的单元测试要跑 `:ai:testDebugUnitTest`，app 的测试任务不会覆盖它们。自定义 body 如果自带 `cache_control`，护栏只保证 messages 里的断点被去掉，其它位置需要用户自己控制。设备上用长思考场景复现，400 消失；该次测试中转后台显示 cache_read=0，缓存命中是否稳定待观察。C53 把请求构造改成按 provider 切换，默认 AGGRESSIVE；C52 的两断点是 STANDARD 选项。
- 测试：`ClaudePromptCacheRequestTest` 的标准策略 7 条（自动 + system、无 system 时用 tools、无 system 且无 tools 时只有自动断点、只有一条 user 时没有 messages 断点、1h TTL 在两处、messages 永远没有断点、promptCaching=false 没有断点；C53 补激进策略 6 条后共 13 条）；`ClaudeRequestMessageTest` 7 条、`ClaudeServerToolTest` 10 条全过；`ai` 模块的测试任务通过。

<a id="c53"></a>

## C53 Claude 缓存断点按提供商切换

- 落点：`ProviderSetting.Claude.promptCacheStrategy`（`ClaudePromptCacheStrategy.STANDARD`/`AGGRESSIVE`，默认 `AGGRESSIVE`）；`ClaudeProvider.buildMessageRequest` 在 STANDARD 下是顶层自动缓存加 system（无 system 时 tools），在 AGGRESSIVE 下是顶层加 system 加 tools 加倒数第二条真实 user，回到上游 `d2e52106` 的 4 个断点；`ProviderConfigure` 在提示词缓存开关下加策略选择，选项只显示标准/激进，策略标题行右侧的 (i) 打开说明弹窗，关闭复用 `common_confirm`；四份 locale 的选项改成标准/激进，并补说明和 info 文案；C52 的 `limitCacheControl` 与 server tool raw 剥离继续生效。
- 理由：上游原来的激进策略用了很久，只在个别中转补断点时遇到一次 Found 5；默认保留激进能继续拿到更多缓存断点，遇到 400 的 provider 手动切标准即可。标准是官方推荐的两断点组合，给中转补断点留余量。策略是 provider 级，不是助手级，切换后同一 provider 的所有 Claude 请求生效。
- 合并注意：新字段带默认值，旧设置反序列化为 AGGRESSIVE，升级后与 C52 之前的行为一致；STANDARD 是 C52 的结果，AGGRESSIVE 是上游 `d2e52106` 的原始组合；两个模式都保留顶层自动缓存，STANDARD 只有在没有 system 时才给 tools 断点；改上游 ClaudeProvider 时按这个分叉合。
- 测试：`ClaudePromptCacheRequestTest` 标准策略 7 条加激进策略 6 条（默认激进 4 断点、三条 user 时只标中间一条、无 system 时 3 断点、无 system 且无 tools 时 2 断点、只有一条 user 时 3 断点、1h TTL 在四个断点），共 13 条；`ClaudeRequestMessageTest` 7 条、`ClaudeServerToolTest` 10 条仍过。

<a id="c57"></a>

## C57 请求日志开关持久化

- 落点：新增 `RequestLoggingPreference`（SharedPreferences），`RikkaHubApp.onCreate` 读取并设置 `Logging`，`LogPage` 切换时写回。
- 理由：请求日志开关原来只在 `Logging` 的内存里，重启回到关闭，容易忘记打开；日志本身仍是内存环形缓冲，重启清空。
- 合并注意：用 SharedPreferences 而不是 Settings/DataStore，这是调试开关，不进应用内备份（Android 12+ 的 Auto Backup 可能带上这个布尔值）；不要把日志内容一起持久化，体积和隐私都不合适。日志开关在 `common` 的 `Logging` 对象里，持久化留在 app 侧。
- 测试：编译通过；手动验收：开关打开后重启仍为开启，日志列表清空。

<a id="c84"></a>

## C84 Gemini 独立 thoughtSignature 兼容

- 落点：`core/ai/src/main/java/me/rerere/ai/ui/MessageMetadata.kt` 新增 `standaloneGoogleThoughtSignature()` 与 `attachGoogleThoughtSignature()`（已有签名不覆盖）；`UIMessagePart.metadata` 从 `abstract val` 改成 `abstract var`，让基类扩展能直接挂签名；新增 `provider/providers/google/GoogleThoughtSignature.kt`，用 `GoogleThoughtSignatureQueue` + `parseGoogleParts` 统一处理相邻挂载，`GoogleProvider.parseMessageParts` 与 `GoogleStreamDecoder.parseMessage` 都改走它，后者把队列放在解码器实例上以跨 SSE 事件保留签名；新增 `GoogleThoughtSignatureTest` 六条与 `GoogleThoughtSignatureQueueTest` 五条
- 理由：上游 issue #2316。Gemini 思考模型和多轮工具调用会返回只含 `thoughtSignature` 的独立 part，两个解析器的 `when` 都落到 `else -> error("unknown message part type")`，整个聊天请求直接失败。签名要留着，回传历史时 Gemini 会校验
- 合并注意：挂到相邻 part 是启发式：优先挂前一个 part，前面还没有内容时排队给下一个；流式解码的队列挂在解码器实例上，签名可以跨事件保留，最终挂到事件里第一个出现的 part。part 已有签名时不覆盖。`metadata` 改成 `var` 只影响赋值能力，序列化形状不变。上游若重写 Google parts 解析，要保留这段判断，否则会退回崩溃
- 测试：`:ai:testDebugUnitTest` 335 条全过（新增 11 条：helper 6 条覆盖识别、带内容、空对象、合并、新建、不覆盖；队列 5 条覆盖签名在前/在后、纯签名不产内容、跨事件保留、非字符串签名）；app JVM 798 条，7 条既有 Windows 失败未变；assemble、spotless、markdownlint 通过。没有真实 Gemini 响应样本，判据是 issue 里的 JSON 形状和解析路径

<a id="c85"></a>

## C85 Claude 思考块签名与 redacted_thinking 回放

- 落点：`core/ai/src/main/java/me/rerere/ai/ui/MessageMetadata.kt` 的 `ClaudeReasoningMetadata` 增加 `redactedData`（序列化 key 为 `claude_redacted_data`）；`ClaudeProvider` 非流式解析把 `redacted_thinking` 存成带 `redactedData` 的 `Reasoning`（原来是 `println` 后丢弃），回传时遇到 `redactedData` 输出 `redacted_thinking` + `data`；`ClaudeStreamDecoder` 的 `content_block_start` 从 `data` 取 redacted 数据，`signature_delta` 接在同一块已收到的签名后面累加；`StreamChunkHandler.appendMessage` 不再把相邻推理块拼成一块；新增 `ClaudeThinkingReplayTest` 五条
- 理由：上游 #2206/#1629（提交 `e1667163` 标记 Fixes #2308）。思考块必须连同签名原样回传，之前有三处会改动它：非流式把相邻思考块拼成一块、只留下后一块的签名；流式 `signature_delta` 分片到达时只保留最后一片；`redacted_thinking` 非流式直接丢弃、流式存成没有签名的空思考块。签名校验失败会让续轮请求直接报错
- 合并注意：不再合并相邻推理块是有意的，每块的签名只对自己有效，代价是某些 provider 的非流式多步推理会分成多块显示。`claude_redacted_data` 是新 key，旧会话没有这个字段会反序列化成 null。流式签名累加依赖同一 `ClaudeStreamBlock` 的 metadata 更新，如果以后上游改成按 id 合并推理块，要保留累加逻辑
- 测试：`:ai:testDebugUnitTest` 340 条全过（新增 5 条：非流式相邻块各自保留签名、pause_turn 续轮不合并不同响应的思考块、非流式与流式 redacted_thinking 回放、流式签名分片累加）；app JVM 798 条，7 条既有 Windows 失败未变；assemble、spotless、markdownlint 通过。没有真实 Claude 响应样本，判据是上游同款用例和构造的 SSE 事件
- 追加（C97 / C217）：中转层按原生思考缓存校验时，历史 assistant 的 thinking 与当前 step 的 tool_use 拼在一条消息里会报 `native_thinking_replay_mismatch`。有 step 范围的消息现在按 step 拆分回放，thinking 只和同一 step 的 tool_use 配对；旧消息没有 step 范围时，自定义中转不再回放 thinking，官方域名保持原行为；C217 进一步跳过无签名或空白签名的 `Reasoning` 块并先过滤空 step 再判 `lastIndex`。测试见 C97 与 C217

<a id="c86"></a>

## C86 思考强度 NOTSET 与 OFF 分离

- 落点：`ReasoningLevel` 增加 `NOTSET`（序列名 `notset`），表示请求里不发档位/强度参数（`include`、`thinking_summaries` 这类配套字段不在此列）；`OFF` 保留为明确关闭。`TextGenerationParams.reasoningLevel` 默认改为 `NOTSET`，OCR 和 Qwen MT 翻译这类不指定档位的内部调用不再带上 `OFF`。ChatCompletions、ResponseAPI、Claude、Google、Interactions、Grok 都先处理 `NOTSET` 为省略，ResponseAPI 的 reasoning summary 也一并省略；OFF 在支持显式关闭的 provider 上继续发 disabled/none，通用 OpenAI 兼容网关（含 `opencode.ai`）仍按 C86 原结论省略，避免 MIMO 只接受 low/medium/high 时 400。`ReasoningPicker` 与 Web reasoning picker 都增加默认档位与对应文案；`NOTSET` 的 budget 哨兵是 `-2`，`fromBudgetTokens` 先识别哨兵再排除它，翻译设置仍能选中默认档；标题/记忆直接存枚举，不受影响。
- 理由：上游 #1644。OCR 原来走默认 `OFF`，请求体带 `reasoning_effort: "none"`，OpenCodeGo 网关（MIMO2.5）直接 400。把“不设置”和“明确关闭”拆开后，内部调用不再猜 provider 的默认值，用户仍能显式关闭思考。
- 合并注意：`NOTSET` 是 `Settings` 和会话 config 都会遇到的枚举值，官方客户端不认识；官方兼容出口用 `Settings.forOfficialExport()` 把 assistant、fast、memory 三处归一化成 `OFF`，`OfficialDatabaseAdapter` 同时把 `conversationentity.config` 里的 `"reasoningLevel":"notset"` 替换成 `"off"`。自家备份不经过归一化。通用网关对 `OFF` 仍是省略，这是 C86 的既有取舍；要真正关闭默认开启思考的模型，仍需按 provider 在模型能力表里声明。`ResponseAPI` 的自定义 `reasoningEffort` 回调也排除 `NOTSET`。上游 `6188593c` 只处理了 else 分支，移植时保留本分支的六处 provider 判断和官方归一化。官方 DB 侧的 `conversationentity.config` 用紧凑 JSON 的 REPLACE 匹配，带空白/pretty JSON 不在现有写入路径上，尚无 androidTest。
- 测试：`ChatCompletionsReasoningEffortTest` 七条（opencode/generic 的 OFF 与 NOTSET 省略、MEDIUM/HIGH 保留、AUTO 不发、openrouter 的 NOTSET 无 reasoning 块且 OFF 发 none）；`ReasoningLevelTest` 覆盖 `-2` 哨兵、AUTO 与 OFF 的 budget 映射；`ChatGPTProviderTest` 覆盖 NOTSET 省略 reasoning 块；`OfficialSettingsCompatibilityTest` 增加 NOTSET 归一化成 OFF 的用例；`:ai:testDebugUnitTest`、`:app:testGithubDebugUnitTest`、assemble、spotless、markdownlint、`pnpm run typecheck` 通过。官方客户端对归一化后 JSON 的真实恢复仍按 `backup/acceptance.md` 的样本待验。

<a id="c99"></a>

## C99 失败请求记录完整 provider 响应体

- 落点：`core/ai/util/ErrorParser.kt` 新增 `Response.logFailureBody(body)`，只记录请求方法、`encodedPath` 和 HTTP 状态码，不记录 query、header 或 URL 中的 key；响应体按 1000 个 code point 分块写 logcat，标记 `ProviderError`，避免单条日志被截断和拆坏代理对。
- 接线：`fetchBody()` 的非 2xx 路径记录后抛错；Claude、Google generateContent、OpenAI Chat Completions、OpenAI Responses、Google Interactions 的非流式非 2xx 在抛错前记录，流式 `onFailure` 在解析错误体前各记录一次；`toHttpException()` 不再隐式记录，避免同一条响应出现重复或空 body。成功响应不记录。
- 理由：provider 的 400/401/429 等错误经常只在响应体里给出具体原因，例如 OpenCode Go 的 `Requests ending with a model turn are not supported`；只把解析后的 message 放进错误卡片会丢掉其余字段。logcat 长行有上限，分块才能保留完整正文。
- 注意：响应体可能包含用户内容或回显的请求片段，日志只留在本机 logcat；不要把日志片段贴到外部。请求 URL 只取 path，防止 query 里的 key 落盘。
- 测试：编译通过；用 `adb logcat -s ProviderError` 或 logcat Extreme 抓取，验证一次非 2xx 请求出现完整分块。暂无 JVM 单测，日志辅助路径留设备验证。

<a id="c100"></a>

## C100 U+FFFD 替换字符与官方 Claude 行为对齐

- 现状：待调研，低优先级，尚未排期（2026-11-16 重新登记）。经中转使用 Claude 时，回复偶尔出现 U+FFFD 替换字符；用户侧对照显示同一中转下官方 Claude Code 正常，中转方称不是服务端问题。目前没有确认问题落在 SSE 分块、UTF-8 边界、流式文本合并、客户端解码还是中转改写，不能先按“中转坏了”或“客户端坏了”下结论。
- 计划：等 B2 的剩余消费方和 C87 之后再排。用同一 prompt 对照官方 Claude Code、官方 API 与中转，保留原始 SSE 字节和客户端解码结果，确认第一个 U+FFFD 出现在哪一层，再决定改 `ai` 的 Claude decoder/UTF-8 处理，还是只记录兼容性说明。官方 Claude Code 只作为行为参照，不直接移植其实现。
- 合并注意：这是独立的行为对齐项，不阻塞 C75/C76；不要为它引入全局的替换字符清洗，避免掩盖真正的编码错误。C97 的长工具链设备验证已把 U+FFFD 单独分开，本次只是重新登记。
- 测试：暂无；需要可复现样本、原始 SSE 字节和官方 Claude Code 的对照结果。

<a id="c133"></a>

## C133 按协议清除历史思考签名

- 落点：`ThoughtSignatureProtocol` 只收录可以安全清除的两种 Google 协议，并各自列出 metadata key 与嵌套 key（generateContent 的 `thoughtSignature`；Interactions 的 `interactions_signature` 与原始块里的 `signature`）；`UIMessagePart.stripThoughtSignatures(protocols)` 返回新 part，删除顶层 metadata key，并对 `server_tool_call`/`server_tool_result` 里的原始 JSON 递归清理；`UIMessage`/`Conversation` 同样返回新对象；`ChatService.stripThoughtSignatures(conversationId, protocols)` 生成中拒绝并整会话落库，`ChatVM` 捕获 `ApiException` 后提示先停止生成；会话列表长按菜单新增「清除思考签名」，弹窗按协议勾选（默认 Google generateContent），四份 locale 加标题、说明、确认和两个协议标签。
- 理由：Gemini 的思考签名会过期，openrouter 上的 Gemini 隔几天再用同一会话会直接报 400 corrupted thought signature。只提供 Google 两种协议，是因为 Claude、OpenAI Responses、OpenRouter 的签名块在重放时必须原样带回，单删签名字段会造出非法块，换一种 400；那几个协议要等 provider 侧重放能跳过无签名块后再开放。
- 合并注意：必须返回新 part，不能原地改 `metadata`；原地改会让新旧 `Conversation` 相等，`StateFlow` 的相等性判断会跳过更新，`flush` 不会写库，重启后签名又回来；`server_tool_*` 里保存的是 provider 原始块，签名可能嵌在里面，只删顶层 key 对服务端工具会话无效；只删 metadata，推理正文与节点结构不动，因此不可恢复，必须弹窗确认；生成中或等待审批时 `ensureNotGenerating` 抛 `ConflictException`，`ChatVM` 捕获后提示，不能裸 `launch`；协议 key 与嵌套 key 必须和 `MessageMetadata.kt`、GoogleProvider/InteractionsAPI 的原始块结构保持一致，上游改字段时同步。菜单图标用 `HugeIcons.BrushCleaning`：HugeIcons 没有扫帚图标，原来的 `Brush` 是画笔，容易被读成“绘制”；`BrushCleaning` 是清洁刷，语义更接近清理签名。
- 测试：`ThoughtSignatureStripTest` 5 条覆盖只删所选协议、原 part 不被修改、server tool 嵌套签名清理、空选择返回同一实例、消息整体变成不同的值；`ThoughtSignaturePersistenceTest` 1 条用 `ConversationSession` + `FakeConversationStore` 确认剥离后快照确实不同、`flush` 真的写库、落库后的 part 已无签名且原快照未被改；`:ai:testDebugUnitTest --tests "me.rerere.ai.ui.ThoughtSignatureStripTest"`、`:app:testGithubDebugUnitTest --tests "me.rerere.rikkahub.service.ThoughtSignaturePersistenceTest"` 与 `:app:compileGithubDebugKotlin` 通过。设备上从会话列表长按菜单打开弹窗，确认两个协议选项、默认只勾 Google（generateContent）、文案与 Cancel/Clear 按钮正常；为避免改动真实历史，没有实际执行清除。

<a id="c137"></a>

## C137 测试连接弹窗不再被键盘关闭

- 落点：`ProviderConnectionTester` 拆成 `ProviderConnectionTestDialog`，只保留弹窗内容与 `onDismissRequest`；`showTestDialog` 状态移到 `SettingProviderConfigPage`，工具栏里的按钮只负责置位，`AlertDialog` 放在工具栏和外层 `Box` 之外。来源是上游 `a75f3f9c`。
- 理由：测试连接入口在悬浮工具栏里，键盘弹出时工具栏会移出 composition；弹窗如果挂在这个按钮下，点模型搜索框弹键盘会连同弹窗一起销毁，看起来像自动关闭。
- 合并注意：开关必须由调用方持有，不要在工具栏内部 `remember`；`ProviderConnectionTestDialog` 不要再包一层入口按钮。后续上游如果重排这个页面，保持「弹窗在工具栏外」这个结构。
- 测试：`:app:compileGithubDebugKotlin`、`spotlessCheck` 通过；设备上打开 OpenAI 提供商的测试连接弹窗，点模型选择器再点搜索框（弹出键盘），关掉选择层后弹窗仍在，未被销毁。

<a id="c145"></a>

## C145 上游 3.3.1 的模型名与导出修正

- 落点：`GoogleProvider` 的模型列表把 `displayName` 改成可缺省，缺失或空白时回退到 `modelId`（上游 `fbfb9926`）；`ModelList` 的模型名 `maxLines` 从 1 改为 2（`48a68f87`）；Markdown 导出在角色后写消息时间，`kotlinx.datetime.LocalDateTime` 先转成 java time 再走 `toLocalString()`（`e4646a77`）。同一个 3.3.1 的安全模式备份见 C146。
- 理由：兼容 Gemini 格式的接口不一定返回 `displayName`，原来的 `!!` 会让整张模型列表解析失败；模型名只显示一行时，长前缀会把真正可区分的后缀截掉；导出时间方便回顾对话。
- 合并注意：`displayName` 空串也回退，别只判 null；`jsonPrimitiveOrNull` 在 `me.rerere.common.http` 已有；ModelList 只改选择列表的标题，其它 `maxLines = 1` 不要跟着改；导出的时间格式跟随系统 locale，和聊天页的时间展示共用 `toLocalString()`，不是固定 `yyyy-MM-dd`。
- 测试：`:ai:testDebugUnitTest` 420 条、`:app:testGithubDebugUnitTest` 906 条、`spotlessCheck` 通过；Google 兼容接口缺 `displayName`、两行模型名与导出时间都没有在设备上单独验。

<a id="c156"></a>

## C156 月之暗面思考参数按模型分派

- 落点：`ChatCompletionsAPI` 的月之暗面分支从只认 `api.moonshot.cn` 扩到 `api.moonshot.cn`、`api.moonshot.ai` 与 `api.kimi.com`（Kimi Code 网关），并按模型分派：K3 系列（`KIMI_K3_FAMILY`，含 `kimi-k3*`、裸 `k3`、`k3-256k`）不发 `thinking`，改发顶层 `reasoning_effort`，OFF/LOW 映射 low、MEDIUM/HIGH 映射 high、XHIGH/MAX 映射 max，NOTSET 与 AUTO 不发；K2.7 与网关 coding 系列（`KIMI_ALWAYS_THINKING`，含 `kimi-k2.7*` 与 `kimi-for-coding*`）始终推理、不发任何思考参数；其余 Kimi（K2.5、K2.6 等）沿用 `thinking` 开关，K2.6 开启时仍带 `keep: "all"`。`ModelRegistry` 新增 `KIMI_ALWAYS_THINKING`、`KIMI_K3_FAMILY`、`KIMI_FOR_CODING`、`KIMI_K3_256K`，后两个进 `ALL_MODELS` 以解析能力（fallback 下 `kimi-for-coding` 按 vision 处理，与随包 models.dev 数据一致）。
- 理由：上游 `#1573`。原来对 `api.moonshot.cn` 的所有模型一刀切发 K2.x 的 `thinking`：K3 的档位因此失效，关闭推理时还会发 `disabled`；`kimi-k2.7-code` 传 `disabled` 必 400；国际站与 Kimi Code 网关整条不命中，会落到 OpenAI 的 `reasoning_effort`（含 K3 不接受的 medium/xhigh）。映射参考上游 PR `#1585`（closed 未合并）。
- 合并注意：C86 的 NOTSET 语义是「不发参数」；AUTO 只在 K3 与 `KIMI_ALWAYS_THINKING` 分支不发，K2.x 沿用旧行为（AUTO 视为开启，K2.6 会带 `keep: "all"`）。K3 无法真正关闭推理，OFF 映射成 low，`KIMI_ALWAYS_THINKING` 的 OFF 表现为始终推理。K2.6 的 `keep: "all"`（#1586）保留。不要动其它 host 分支；月之暗面 K2.5+ 的 temperature/top_p 限制（上游 `#1574`）不在本项，`k3-256k`、`kimi-for-coding` 与 `kimi-k2.7-code` 目前仍会带 `temperature`/`top_p`，等 `#1574` 一并按新 matcher 收口。
- 测试：`ChatCompletionsMoonshotRequestTest` 覆盖 K3 六档映射、NOTSET/AUTO 语义（K3 与 K2.6 分别断言）、裸 `k3` 与 `k3-256k`、K2.7 与网关 coding 的四个 id、国际站 host、非月之暗面 host 的负向用例，以及 K2.6 的 keep；`ModelRegistryTest` 覆盖新 matcher、`kimi-k2.7-code` 的能力来源与 `kimi-for-coding` 的模态。`:ai:testDebugUnitTest` 428 条全绿、`spotlessCheck` 通过；改动是请求体构造，另有两个网关 id 的能力/模态解析，未上真机。

<a id="c160"></a>

## C160 相邻 user 合并下沉到协议转换层

- 落点：`ProviderSetting.mergesAdjacentUserMessages` 成为计算能力位：Claude 恒为 true；`ProviderSetting.OpenAI` 只有 host 不是 `api.openai.com`/`api.x.ai` 时才为 true，URL 非法时按未知端点保守取 true；Google 的两条转换层各自无条件合并，ChatGPT/Grok 走 Responses 能力位关闭。Claude 在 `buildMessageRequest` 里先插缓存断点、再把相邻 `user` 的 JSON content 合并（`tool_result` 保持在开头）；Google 保留 `mergeAdjacentGoogleRoles()`，Interactions 的 `buildInput` 新增相邻 `user_input` 合并；OpenAI Chat Completions 与 Responses 在过滤空消息后按能力位合并且把该位传进 wire builder；`ChatRequestFactory` 与 `core/ai/ui/Message.kt` 的全局合并、`MessageMergeTest` 一并删除，scratch 用例迁到 `MessageScratchTest`，`filterModelVisible` 的过滤用例补在 `MessageScratchTest`；OpenAI 的合并工具改为 `ProviderMessageUtils.mergeAdjacentUserTurns()` 的 JSON 版本。
- 理由：C58 的全量合并看不到 Claude 在转换 assistant 工具时生成的 `assistant(tool_use)` + `user(tool_result)` 相邻 user，严格中转仍会报角色交替错误；Gemini 的 generateContent 和 Interactions 是两条不同的转换路径；压缩 prompt 在 `buildStep` 之后追加，全局合并覆盖不到。全量合并还会把官方 OpenAI、ChatGPT、Grok 本可保留的轮次边界改掉。合并应当属于协议转换，而不是请求组装。
- 合并注意：能力位是计算属性，不改 Settings/DataStore，也不加 UI；Claude 恒合并，Google 的两条转换层各自无条件合并；OpenAI 兼容端点默认对未知/自定义 host 合并，官方 OpenAI、`api.x.ai` 关闭，ChatGPT/Grok 走 Responses 能力位关闭。Claude 的合并在缓存断点之后执行，保证 aggressive 策略仍是 4 个断点；tool_result 必须在合并后的 content 开头；有内容的检查点摘要会在 Claude/Gemini 合并进下一条 user，OpenAI 官方保留为独立 user；空截断标记先被 provider 的 `isValidToUpload()` 过滤，不会发到 wire。压缩 prompt 在 Claude/Gemini 会与最后一条 user 合并，官方 Claude 本来也会服务端合并连续同角色，严格中转由报错变成可用；OpenAI 官方与 ChatGPT/Grok 保持 user+user，未知/自定义 OpenAI 兼容端点按能力位合并。`core/ai` 分叉列表与 b1/b2 设计稿的 buildStep 顺序已同步。
- 测试：`:ai:testDebugUnitTest` 445、`:app:testGithubDebugUnitTest` 885、`:tools:provider-mock:test` 28、`spotlessCheck` 通过。新增 `ProviderSettingCapabilityTest`、Claude 相邻 user/tool_result/压缩/检查点/缓存断点用例、OpenAI Chat Completions 与 Responses 的合并/保留与官方 host 负向用例、Interactions 的 `user_input` 合并用例；`MessageScratchTest` 覆盖原有 scratch 过滤和 `filterModelVisible` 过滤。provider-mock 增加 `strict-alternation` 场景，`ProviderMockIntegrationTest` 让 Claude、OpenAI、Gemini 三条真实 HTTP 路径各发一次连续 user，验证需要合并的路径能通过；官方 host 的保留边界另有 builder 负向用例；设备上没有单独复验这一项。

<a id="c161"></a>

## C161 Vertex 服务账号支持 Interactions API

- 来源：上游 `90ef90b76`（2026-11-15）；3.3.0 查看时漏记，本次补移植。
- 落点：`InteractionsAPI` 新增 `VERTEX_INTERACTIONS_LOCATIONS`、`ProviderSetting.Google.canUseInteractionsApi()` 与 `interactionsUrl()`；`buildRequest` 改为 suspend，鉴权由构造参数 `authorize` 注入，默认 identity 仅供测试，生产由 `GoogleProvider` 传 `::transformRequest`。`canUseInteractionsApi()` 为 `useInteractionsApi && (!vertexAI || (useServiceAccount && location in VERTEX_INTERACTIONS_LOCATIONS))`，builder 和 `interactionsUrl()` 只在条件成立时使用；Vertex 走 `/v1/projects/{project}/locations/{location}/interactions`，`global` 用 `aiplatform.googleapis.com`，`us`/`eu` 用对应 rep 域名。`ProviderSetting.Google.useInteractionsApi` 注释更新；`ProviderConfigureGoogle` 在服务账号开启时也显示 Interactions 开关并显示区域限制说明；新增 `setting_provider_page_interactions_api`、`setting_provider_page_vertex_interactions_supporting` 两条文案 ×4 locale。
- 理由：上游已支持 Vertex 服务账号使用 Interactions，本分支之前一直是 `useInteractionsApi && !vertexAI`，开了 Vertex 就只能走 generateContent，设置页也看不到开关。
- 合并注意：C160 的 `buildInput()` 相邻 `user_input` 合并保留；C96 已删掉 `configureReferHeaders`，移植时不要从上游旧版本带回；只有 `global`/`us`/`eu` 走 Interactions，其它 location 仍回退 generateContent；`interactionsUrl()` 对不支持的 location 直接 `require` 抛错，不会产出 `aiplatform.us-central1.rep...` 之类伪域名。没有 Room/Settings 结构变化，`useInteractionsApi` 是已有持久化字段。`InteractionsAPI` 的 `authorize` 默认 identity 让现有测试与 Gemini API key 路径不受影响；服务账号 token 由现有 `ServiceAccountTokenProvider` 提供。
- 测试：`InteractionsApiTest` 覆盖 Gemini 默认 URL、Vertex `global`/`us`/`eu` URL、服务账号/区域谓词正负例，以及不支持 location 抛错；`:ai:testDebugUnitTest` 448、`:app:testGithubDebugUnitTest` 885、`spotlessCheck`、markdownlint 通过；设备上验了开启 Vertex AI + 使用服务账号后 Interactions 开关和区域说明会出现，未点 Save，没有改持久化配置；没有真实 Vertex 服务账号，真实 Interactions 调用未验。

<a id="c163"></a>

## C163 发送图片像素上限与 OOM 提示

- 来源：上游 `f37f66b31`（2026-11-25），Fixes #2365。
- 落点：`FileEncoder.kt` 的图片总像素上限从 16MP 降到 4MP，长边上限 8,000（C163 初始为 10,000，C169 按上游 #2391 下调）；新增 `calculateImageTargetSize()`，先按 2 的幂次采样解码、再用 `Bitmap.createScaledBitmap` 精确缩放到目标尺寸，`calculateImageInSampleSize()` 改成不采到目标以下。`ChatService.runTurn()` 在 `Exception` 之前新增 `OutOfMemoryError` 分支，暂停 `messageQueue`、记日志、显示 `error_generation_out_of_memory` 错误，并补四 locale 文案。
- 理由：多张原图一起发送时 base64 JSON 可达上百 MB，序列化 OOM；`OutOfMemoryError` 不是 `Exception`，旧代码只落到 AppScope 日志，界面没有错误，历史图片每轮重发还会让该会话之后的请求继续失败。降低像素上限从源头缩小请求体，精确缩放避免 2 的幂次采样把长截图缩得过小。
- 合并注意：保留 8,000 长边上限；4MP 预算内且长边不超过 8,000 的长截图保持原尺寸，超出预算或长边限制按比例缩小；GIF 仍原样发送；EXIF 归一化在缩放之后执行。OOM 分支只暂停队列并报错，不自动删用户图片；`messageQueue` 是本分支的命名，不是上游的 `inbox`。新增字符串走 `tools/i18n`。
- 测试：`FileEncoderExifTransformTest` 覆盖 4MP 预算、预算内长截图保持原尺寸、超长图按长边缩放、采样不低于目标与 4MP 边界；`:ai:testDebugUnitTest` 450、`:app:testGithubDebugUnitTest` 885 条本轮全过、`:app:compileGithubDebugKotlin`、`spotlessCheck`、markdownlint 通过；OOM 分支没有自动化构造，设备上多图发送未单独验；图片解码、缩放、压缩阶段的 `OutOfMemoryError` 已改为重新抛出，不再被外层 `runCatching` 吞掉；EXIF 读取/旋转内部的异常仍回退原图。OCR 与 Markdown 导出也走同一编码器，会同步降到 4MP；导出的点击回调没有专门接住 OOM，`data:`/`http` 图片仍绕过压缩，这些路径未单独验。

<a id="c164"></a>

## C164 连接测试使用模型提供商重写

- 来源：上游 `1fb091529`（2026-11-25），Fixes #2356。
- 落点：`ProviderConnectionTester.kt` 的 `ProviderConnectionTestDialog` 先用 `testModel.findProvider(listOf(internalProvider))` 解析实际 providerSetting，再用 `providerManager.getProviderByType(providerSetting)` 发请求；非流式、流式、工具三个测试都改用 `testModel` 和解析后的设置。
- 理由：连接测试以前直接拿父提供商配置发请求，忽略模型上的 `providerOverwrite`，重写里的 API Key、Base URL 等不生效；聊天路径已经用 `findProvider`，测试和聊天行为不一致。
- 合并注意：`findProvider` 已存在于 `data/datastore`，不要再写一套覆盖解析；`model` 为空时仍直接返回；`customHeaders`/`customBody` 继续取模型自己的字段。没有数据/设置结构变化。
- 测试：既有 `FindProviderTest` 覆盖有/无 `providerOverwrite` 的解析；`:app:testGithubDebugUnitTest` 885 条本轮全过、`:app:compileGithubDebugKotlin`、`spotlessCheck`、markdownlint 通过；连接测试弹窗的三条路径没有自动化 UI 测试，未做设备点验。

<a id="c169"></a>

## C169 图片长边上限对齐 8000

- 来源：上游 `a45e43674`（2026-11-30），Fixes #2391。
- 落点：`FileEncoder.kt` 的 `MAX_IMAGE_DIMENSION` 从 10,000 降到 8,000，`MAX_IMAGE_PIXELS` 仍是 4MP；两个常量改成 internal 供测试使用。`FileEncoderExifTransformTest` 改用常量，新增“400x9000 只有 3.6M 像素但长边超过 8192”用例，期望 `355x8000`；超长图用例期望改成 `40x8000`。
- 理由：OpenAI 等接口有单边 8192px 上限。只按 4MP 限制时，400x9000 这类长截图不会超像素预算，但长边仍然超限，历史里只要有一张就会让该会话每轮请求都 400；`data:`/`http` 图片仍绕过压缩，见 C163。
- 合并注意：长截图的像素预算没有变，变的只是长边上限；预算内且长边不超过 8,000 的图片保持原尺寸，超长图按长边缩放。OCR 与 Markdown 导出继续共用这个编码器，会同步受影响；GIF 仍原样发送。没有新字符串或数据结构。
- 测试：`:ai:testDebugUnitTest` 451、`:app:testGithubDebugUnitTest` 885 条（JBR 21）全过、`:app:compileGithubDebugKotlin`、`spotlessCheck`、markdownlint 通过；没有设备点验，超长截图的实际接口请求未验。

<a id="c170"></a>

## C170 Gemini XHIGH/MAX 映射

- 来源：上游 `6e709e04a`（2026-12-01）。
- 落点：`GoogleProvider.kt` 的 `thinkingLevel` 映射补 `HIGH -> high`、`XHIGH`/`MAX -> xhigh`；`InteractionsAPI.kt` 的 `thinkingLevel()` 同步，`XHIGH`/`MAX` 不再落到 `high`。旧的 Gemini 2.5 仍走 `thinkingBudget`，XHIGH/MAX 的 budget 不变；C86 的 `NOTSET`/`AUTO` 省略和 `OFF` 分支保留。
- 理由：Gemini 3/4 的 thinkingLevel 新增 xhigh 档；把所有非 LOW/MEDIUM 都映射成 high 会丢掉用户选择的最高档。
- 合并注意：只改 thinkingLevel 的映射，不重排整个 `when`；保留 NOTSET/AUTO/OFF 的既有语义和 `includeThoughts` 行为。模型能力表/注册表没有变化。C177 起 `XHIGH`/`MAX` 是否发送 `xhigh` 改由 modelId 官方默认或 `supportsXHighOverride` 决定。
- 测试：新增 `GoogleThinkingConfigTest`（覆盖 NOTSET/AUTO/OFF/LOW/MEDIUM/HIGH/XHIGH/MAX 与 legacy thinkingBudget），`InteractionsApiTest` 补 gemini-4 的 LOW/MEDIUM/HIGH/XHIGH/MAX 断言（移除 2.5-pro 的 XHIGH 断言）；`:ai:testDebugUnitTest` 453、`:app:testGithubDebugUnitTest` 885 条（JBR 21）全过、`spotlessCheck`、markdownlint 通过；不需要设备点验。

<a id="c173"></a>

## C173 Gemini 原生工具 schema 改用 parametersJsonSchema

- 来源：本分支 Google/Vertex 与 GitHub MCP 的兼容缺口；2026-12-04 用户提供的 HAR 证据（未入库），不是上游提交。
- 落点：`GoogleProvider.buildCompletionRequestBody` 的 `functionDeclarations` 从 `parameters` 改为 `parametersJsonSchema`；`tool.parameters()` 为 null 时两个字段都省略，不再写 `parameters: null`。本批保留 `removeElements` 黑名单，C174 已移除；`McpToolSchema`、`Request.kt`、`InteractionsAPI` 不改。
- 理由：GitHub MCP 的 `owner`/`repo` 带 SEP-2243 的 `x-mcp-header` 注解，Gemini 的 legacy `parameters` 是 OpenAPI 3.03 Schema proto，未知字段直接 400，整次请求在生成前被拒。`parametersJsonSchema` 是完整 JSON Schema 的 `Value`，与 `parameters` 互斥，官方 [FunctionDeclaration](https://ai.google.dev/api/generate-content#FunctionDeclaration) 在 `v1`/`v1beta`/Vertex 都有该字段；pi-ai/DSH、Gemini CLI、OpenCode、Vercel 也走这条。本批保留 `removeElements` 是为了不改变 `enum`、`format`、`additionalProperties` 等既有行为；Phase 2（C174）已审计真实 schema 并移除该过滤。
- 合并注意：upstream 的 `GoogleProvider` 仍是 legacy `parameters` 加 `removeElements`，移植时保留本项。`Request.kt` 的 `removeElements` 本批仍被调用（C3/C96 已分叉文件），不要删函数或改成白名单；它按 key 名递归删除，会误删名为 `enum`、`format`、`const`、`additionalProperties` 等的合法参数和字面量键，这是既有行为，C174 已移除该调用并保留函数。`InteractionsAPI` 的 `parameters` 本来就是普通 JSON Schema，不要改成 `parametersJsonSchema`。第三方代理可能不认新字段，本批不为官方端点做自动回退；Vertex 与第三方代理的兼容也未单独验证。应用堆栈里的 `ResponseAPI` 与 HAR 的 native 请求不一致，原因未解释，不写进行为结论。没有新字符串、Room 或 DataStore 变更。
- 测试：`GoogleToolCombinationTest` 新增 `parametersJsonSchema` 与 `x-mcp-header`、null 工具省略两个字段、空 `InputSchema.Obj` 保留空 `properties` 三条；Phase 1 的黑名单用例在 C174 中改为全量保留用例。`McpToolSchemaTest` 新增 `x-mcp-header` 经过 `toSchema()` 仍存在的用例。`:ai:testDebugUnitTest` 457、`:app:testGithubDebugUnitTest` 894 条（JBR 21）全过；`:app:assembleGithubDebug`、`spotlessCheck`、markdownlint 通过。临时 key 实测同一份含 `x-mcp-header` 的 schema：`parametersJsonSchema` 返回 200，legacy `parameters` 返回 400 且错误与 HAR 一致。2026-12-04 03:11 的 HAR 进一步验证 app 内 15 次 Gemini 请求全部 200，67 个 declarations 全部带 `parametersJsonSchema`、0 个 legacy `parameters`、38 处 `x-mcp-header`；10 次 GitHub MCP `tools/call` 全部带 `mcp-param-owner`/`mcp-param-repo`，8 次成功，2 次工具级失败不含 header/auth 错误。Vertex 真实请求和第三方代理仍未验。

<a id="c174"></a>

## C174 Gemini 工具 schema 全量恢复

- 来源：C173 Phase 2；2026-12-04 只读审计 fork 的 `mcp_servers`，不是上游提交。
- 落点：`GoogleProvider.buildCompletionRequestBody` 删除 `removeElements` 调用和 import，原生 Gemini 的 `parametersJsonSchema` 直接使用工具原始 schema。原生 Gemini 与 Vertex 共用同一 builder，两边的请求体都受影响；Vertex 未验。`Request.kt` 的 `removeElements` 函数保留但不再被调用，并补了防误用 KDoc；`McpToolSchema`、`InteractionsAPI` 不改。
- 理由：审计方法是从 fork 的 DataStore 只读解出 `mcp_servers[].commonOptions.tools[].inputSchema`，按 schema 位置递归统计；原始 settings 含活凭据，未入库，临时副本已删。4 个 server、91 个工具的结果：GitHubAPI 34 个工具 `enum` 34 处、`additionalProperties` 2 处；MoncakTvLink 6 个工具 `enum` 11 处、名为 `format` 的属性 2 个；MT2 49 个工具 `enum` 32 处、`additionalProperties` 6 处；Context7 2 个工具均为 0；合计 `enum` 77 处、`additionalProperties` 8 处（8 处均位于 `properties.*.items` 的 `additionalProperties` 下），`const`、`format` 关键字、`propertyNames`、`exclusiveMinimum`/`exclusiveMaximum` 为 0。Phase 1 的按键名递归过滤会剥掉 77 个 `enum`、8 个 `additionalProperties`，并把 MoncakTvLink 的 `tavily_extract`/`tavily_crawl` 两个 `format` 参数整条删掉；现在 wire 字段已支持完整 JSON Schema，恢复原 schema。`enum` 是安全且有用的约束；`additionalProperties` 需要在真机上再确认不会触发 `MALFORMED_FUNCTION_CALL`。审计只覆盖 HTTP `mcp_servers`，本机没有 stdio MCP；内置工具（如 `chart_display`、Tavily/Exa search）的 `enum` 和名为 `format` 的属性也会随完整 schema 进入，内置工具没有 `additionalProperties`。
- 合并注意：upstream 的 `GoogleProvider` 仍用 `removeElements`，移植时保留 C174；不要重新引入全局按键名过滤。`Request.kt` 的函数保留（C3/C96 已分叉文件），即使暂时没有调用；KDoc 已标注不要用于 Gemini schema。`InteractionsAPI` 的 `parameters` 是普通 JSON Schema，不要动。若真实请求出现 `additionalProperties` 导致 `MALFORMED_FUNCTION_CALL`，只加按 schema 位置的窄投影，不删同名属性或字面量键。Vertex 与第三方代理沿用 C173 的未验结论。没有新字符串、Room 或 DataStore 变更。
- 测试：`GoogleToolCombinationTest` 把 Phase 1 的黑名单用例改成 `schema keywords and colliding property names are preserved`，覆盖 `enum`、`format` 关键字、`const`、`exclusiveMinimum`/`exclusiveMaximum`、`propertyNames`、嵌套 `additionalProperties`、属性名 `format`/`enum` 和 `x-mcp-header`；`:ai:testDebugUnitTest` 457、`:app:testGithubDebugUnitTest` 894 条（JBR 21）全过；`:app:assembleGithubDebug`、`spotlessCheck`、markdownlint 通过。2026-12-04 04:25 的 HAR 验证：13 次 Gemini 请求全部 200，67 个 declarations 全部带 `parametersJsonSchema`，恢复的 `enum` 520 处、属性名 `format` 39 处被接受；1 个 `/v1beta/credits` 404 是配额查询，不是模型请求。3 次 GitHub MCP `tools/call` 中 1 次成功，2 次是路径不存在；协议 2025-11-25 不要求 `Mcp-Param-*` 头。8 个含 `additionalProperties` 的工具本轮未启用，仍未实际调用；该风险保留在 roadmap follow-up。

<a id="c175"></a>

## C175 Google 模型列表对缺字段的容错

- 来源：上游 `496c6311d`（2026-12-03），不是本分支原创。
- 落点：`GoogleProvider.listModels` 的 `supportedGenerationMethods` 改为安全读取，缺字段或非数组时直接跳过该模型；`name` 也改为安全读取，缺字段或空白时跳过。`tools/provider-mock` 的 Google 模型列表增加一条缺 methods、一条空 name；`ProviderMockIntegrationTest` 增加 `google listModels skips malformed model metadata`。
- 理由：部分兼容接口的模型条目不返回 `supportedGenerationMethods`，原先的 `!!` 会抛 NPE，导致整次模型列表获取失败；空 `name` 也会生成无有效 id 的模型。
- 合并注意：上游路径 `ai/...` 对应本分支 `core/ai/...`；只跳过无法判断类型的模型，带 `supportedGenerationMethods` 的正常 chat/embedding 模型不受影响，缺字段一律跳过；`displayName` 缺省回退到 `modelId` 的既有行为保留；mock 的两条畸形数据只用于测试。
- 测试：`ProviderMockIntegrationTest` 新增用例，`:tools:provider-mock:test`、`:ai:testDebugUnitTest` 458、`:app:testGithubDebugUnitTest` 894 全过；`:app:assembleGithubDebug`、`spotlessCheck`、markdownlint 通过。没有用真实接口验证缺字段模型，测试由 mock 覆盖。

<a id="c177"></a>

## C177 Gemini XHIGH 默认跟随模型能力，可手动覆盖

- 来源：本分支使用反馈，2026-12-06；官方能力表见 [Gemini thinking](https://ai.google.dev/gemini-api/docs/thinking)。不是上游提交。
- 落点：`Model` 增加 `supportsXHighOverride: Boolean? = null`，null 表示按 modelId 跟随官方默认，true/false 表示手动覆盖。`ModelRegistry.MODEL_SUPPORTS_XHIGH` 按官方表命中 `gemini-4-neon` 和 `gemini-4-hydrogen` 的 token 子序列（含后缀变体）。`Model.resolvedSupportsXHigh()` 统一解析覆盖值或 modelId 默认。Google 模型编辑页在 CHAT + 推理能力打开时显示“支持 XHIGH”开关和说明，开关显示解析后的默认值并写回覆盖值，考虑 `providerOverwrite` 后的实际 provider。`GoogleProvider` 的 `thinkingLevel` 路径和 `InteractionsAPI` 的 `thinking_level` 路径共用该解析结果，再决定 `XHIGH`/`MAX` 发 `xhigh` 还是 `high`。推理选择器仍显示 XHIGH/MAX。
- 理由：Google 官方能力表列出 `gemini-4-carbon`/`gemini-4-argon` 只有 low/medium/high，`gemini-4-neon`/`gemini-4-hydrogen` 才支持 xhigh，Gemini 3 系列也不支持。按 modelId 默认可以避免对不支持模型无条件发送 xhigh，同时保留手动覆盖；xhigh 可能耗尽 `max_output_tokens` 导致思考截断，官方也建议不要在小输出上限下使用，用户可在模型页关闭。
- 合并注意：`supportsXHighOverride` 是带默认值的新序列化字段，旧设置和旧备份缺少该字段时解码为 null，随后按 modelId 解析；C177 未推送前的测试构建写入的旧 `supportsXHigh` 布尔键会被忽略，不做迁移。官方兼容导出会带上新字段，官方读取端按现有未知字段忽略约定应能读取，未单独实测。开关只在有效 provider 为 Google、`model.type == CHAT` 且模型有 REASONING 能力时显示；`XHIGH` 和 `MAX` 都受解析结果约束。选择器保留两个档位是本次产品选择，解析为 false 时选中它们只会得到 `high`，不会发出 `xhigh`。在 generateContent 路径上，Gemini 2.5 的 legacy `thinkingBudget` 以及 `gemini-flash-latest`/`gemini-pro-latest` 这类 latest 别名不走 thinkingLevel；InteractionsAPI 路径本身不按模型判断是否使用 `thinking_level`。新增 `setting_provider_page_xhigh_support`/`..._desc` 两个字符串，已用 i18n CLI 生成各语言译文；没有 Room schema 迁移或 DataStore key 变更。
- 测试：`ModelSerializationTest` 覆盖旧 JSON 覆盖值为 null、旧 `supportsXHigh` 键被忽略、true/false 回环、`MODEL_SUPPORTS_XHIGH` 对 neon/hydrogen/carbon/argon/3.8 的默认；`GoogleThinkingConfigTest` 覆盖 neon/hydrogen 默认 xhigh、carbon/argon 默认 high、手动覆盖两个方向，以及 legacy budget 在覆盖打开时仍走 `thinkingBudget`；`InteractionsApiTest` 同步覆盖。`:ai:testDebugUnitTest` 460、`:app:testGithubDebugUnitTest` 894 条（JBR 21）、`:app:compileGithubDebugKotlin`、`assembleGithubDebug`、`spotlessCheck`、markdownlint 通过。没有 Compose UI 自动化；设备上需要验证模型页开关文案/默认状态（Neon/Hydrogen 开、Carbon/Argon 关）、手动覆盖保存和实际请求体。

<a id="c179"></a>

## C179 发布版不再输出对话内容日志

- 来源：上游 `3f9d0d1a7`，修复 #2415；本分支按 `core/ai` 路径手工移植。
- 落点：`RequestLog` 新增 `logResponseContent`，只在 `BuildConfig.DEBUG` 执行；Google、Interactions、Claude、OpenAI Chat/Responses 的流式事件、完整响应、错误响应体改用该函数，流解析失败不再附带原始 data；删除 `ResponseAPI.parseResponseOutput` 的 `println`；OCR 只记录结果字数。本分支已有的 `Response.logFailureBody` 也补上 `BuildConfig.DEBUG` 门禁，否则错误响应原文仍会在发布版输出。
- 理由：这些日志包含模型回复、推理过程、工具参数和 OCR 文本，发布版写入 logcat 会泄露隐私，并逐帧刷屏挤掉其他日志。
- 合并注意：上游只改直接 `Log`/`println`；本地 `logFailureBody` 是额外入口，必须保持 debug 门禁，不要为了排查方便解掉。`logRequestBody` 的语义不变，仍只记录请求体；错误响应体解析失败的四条日志（Claude、Interactions、OpenAI Chat/Responses）也走 debug-only，发布版只保留失败事实。provider 的 `onFailure` 摘要行只含异常类型/消息，不含响应正文，保留。`Log.e("Failed to parse stream event", e)` 不再带原始 data。
- 测试：`:ai:testDebugUnitTest` 460、`:app:testGithubDebugUnitTest` 895、`:app:compileGithubDebugKotlin`、`assembleGithubDebug`、`spotlessCheck`、markdownlint 通过。日志行为没有 JVM 自动化测试；需要在 release 构建人工确认 logcat 不再出现响应正文（可搜索 `onEvent`/`ProviderError body=`）。

<a id="c183"></a>

## C183 修复百灵误匹配并新增 Thinking Machines 图标

- 来源：上游 `1faa51c3d`（Fixes #2421）与 `7704b3549`。
- 落点：`PATTERN_LING` 从子串匹配改为 `\\b(ling|ring)(?![a-z])|百灵`；新增 `PATTERN_THINKING_MACHINES = Regex("thinking.?machines|inkling")` 和 `thinkingmachines.svg` 资源，匹配顺序放在百灵之前；补 `AIIconMatcherTest` 的 Thinking Machines、ling/ring 正反例，保留本地 RikkaHub/auto 无图标的测试。
- 理由：Inkling、spring、scoring 等名字原先会命中百灵的 `ling`/`ring` 子串；Thinking Machines 和 Inkling 系列需要独立图标。
- 合并注意：图标资源是单行 SVG，`fill="currentColor"` 必须在根节点，保持主题着色；匹配顺序不能放到 `PATTERN_LING` 后面，否则 Inkling 会先命中百灵。本地 `AIIconMatcherTest` 已有 RikkaHub 下线相关的断言，新增用例要与它们共存。没有数据或序列化变化。
- 测试：`AIIconMatcherTest` 5 条，`:app:testGithubDebugUnitTest` 903、`:ai:testDebugUnitTest` 460、compile、assemble、spotless、markdownlint 通过；没有 Compose 图标渲染测试，设备上需确认 Inkling/Thinking Machines 图标和主题色。

<a id="c184"></a>

## C184 新增 Kimi 搜索服务

- 来源：上游 `8dd1d5824`，Closes #2385。
- 落点：`KimiSearchService` 接入 Kimi 开放平台 `/tools/search_pro` 和 `/tools/fetch`，支持 `sites`、`start_date`/`end_date`、自定义 `baseUrl`（默认 `api.moonshot.cn`，可切 `api.moonshot.ai`）；`SearchServiceOptions` 新增 `@SerialName("kimi")` 的 `KimiOptions`，注册到 service 映射、类型名和工厂；搜索设置页新增 Kimi API key/base URL 表单和获取 key 链接。补 `KimiSearchServiceTest`。
- 理由：给搜索工具增加 Kimi 的联网搜索 Pro 与网页抓取能力；chunks 按相关性排序，无 snippet 时用最高分片段作为正文。
- 合并注意：上游模块路径是 `search/`，本分支是 `integrations/search/`，按文件搬运；本地 `SearchServiceOptions` 比上游多 RikkaHub 等类型，三个注册表都要加 Kimi，不能只加 service 分支。`kimi` 是新序列化 subtype，旧构建读到带 Kimi 的搜索配置会不认识；官方兼容导出已由 [C215](data.md#c215) 过滤 `KimiOptions`，自家备份仍原样保留。配置字段都带默认值，没有 Room/DataStore key 变更。
- 测试：`:search:test` 通过；`:app:testGithubDebugUnitTest` 903、`:ai:testDebugUnitTest` 460、compile、assemble、spotless、markdownlint 通过；设备上未实际调用 Kimi API。

<a id="c188"></a>

## C188 大段 Custom JS 与 JSON body 编辑修复

- 来源：上游 `1af0dbdb4`（#2436）。
- 落点：新增 `ui/components/richtext/CodeTextField.kt`，以 `TextFieldState` 与 `OutputTransformation` 实现高亮，文本超过 `MAX_HIGHLIGHTED_LENGTH` 时跳过；删除 `HighlightCodeVisualTransformation`。`PropertyEditor.CustomBodies` 的 JSON 输入与 `SettingSearchDetailPage.CustomJsOptions` 的两个脚本输入改用 `CodeTextField`；JSON 文本改为只在外部 `body.value` 变化且与本地解析结果不同时替换，避免每次输入合法 JSON 都重新格式化并移动光标。
- 理由：原 `VisualTransformation` 每次输入都在主线程重新高亮并生成大量 span，大段 Custom JS 或 JSON body 会卡死甚至 ANR；`CodeTextField` 改走状态输入与输出变换，超长文本直接显示纯文本。JSON 行按位置复用，上方删除一行时需更新实际值，但用户已输入且解析等于目标值时不重排。
- 合并注意：本地 C184 的 Kimi 搜索配置位于 `SettingSearchDetailPage` 其它区块，本次只替换 Custom JS 两处输入；`PropertyEditor` 的请求头与正文表单保持本地行为。不新增依赖，沿用当前 bettertext、Compose 与 Material3 版本。与 C187 同理，`CodeTextField` 使用 `remember { TextFieldState(...) }`，旋转或进程重建后光标与撤销历史不保留；外部 value 替换使用 `setTextAndPlaceCursorAtEnd` 将光标移到末尾。没有存储字段或 schema 变化。
- 测试：`:app:compileGithubDebugKotlin`、spotless、markdownlint 通过；没有 Compose UI 自动化，超长脚本、JSON 重排与切后台恢复待设备验证。

<a id="c189"></a>

## C189 翻译目标语言改用英文语言名

- 来源：上游 `92a2ca626`（#2423）。
- 落点：`TranslationHandler` 非 `qwen-mt` 分支把 `target_lang` 占位符的值从 `targetLanguage.toString()` 改成 `targetLanguage.getDisplayName(Locale.ENGLISH)`。`qwen-mt` 分支走自定义 `translation_options` 的 `getDisplayLanguage(Locale.ENGLISH)`，两者都取英文语言名，但 API 不同。
- 理由：语言代码如意大利语 `it` 被模型当作英文代词，译文可能不是目标语言或夹带多余说明；英文语言名如 `Italian` 更明确。
- 合并注意：只改非 `qwen-mt` 的普通翻译提示词路径，`qwen-mt` 分支仍使用 `getDisplayLanguage(Locale.ENGLISH)`；本地用量记录包装与流式收集不变，不需要改 `Translation.kt` 默认提示词或设置结构。
- 测试：compile、spotless 通过；没有对应 JVM 单测，未调用真实翻译模型。

<a id="c190"></a>

## C190 Codex 客户端版本升到 0.177.4

- 来源：上游 `526cc33d9`（#2452），覆盖了 `360b8ea7e` 的 0.174.0 升级。
- 落点：`ChatGPTProvider` 的 `CODEX_CLIENT_VERSION` 从本地 0.163.0 直接升到 0.177.4，模型列表请求的 `client_version` 查询参数随之上送。
- 理由：Codex 后端按客户端版本过滤模型列表，版本过旧会拿不到新上线的模型。
- 合并注意：保留本地 C160 在 `CODEX_CAPABILITIES` 上的 `mergeAdjacentUserMessages = false`；只改版本常量，不改登录、用量查询或请求体格式。历史会话与设置没有变化。
- 测试：`:app:compileGithubDebugKotlin` 通过；没有真实 ChatGPT 账号的模型列表请求样本。

<a id="c194"></a>

## C194 MIMO 默认余额查询

- 来源：上游 `82855e960`（Closes #2430）。
- 落点：`DefaultProviders` 的 MIMO `ProviderSetting.OpenAI` 增加 `quotaQuery`：`url = "{{baseUrl}}/platform/balance"`、`resultPath = "balance_infos[0].total_available"`、`enabled = true`。`DefaultProvidersTest` 新增一条断言。
- 理由：内置 MIMO 提供商可默认展示余额查询入口，不必手工填写接口路径；`QuotaQuery` 沿现有余额查询 runner。
- 合并注意：只补默认预设，不影响已保存提供商；MIMO 仍 `enabled = false`、`builtIn = true`。其他已删/预置提供商维持 C3/C159 现状，不新增依赖或存储字段。
- 测试：`:app:testGithubDebugUnitTest` 908（含新增用例）、`:app:compileGithubDebugKotlin`、`:app:assembleGithubDebug`、spotless、markdownlint 通过；未连真实 MIMO API。

<a id="c200"></a>

## C200 逗号小数点语言的数值设置

- 来源：上游 `b9d502933`（#2486）。
- 落点：`AssistantBasicPage` 的 Temperature、Top P 输入改用 `parseDecimalOrNull()`，在解析前把逗号替换为句点；背景不透明度直接用 `(it * 100).roundToInt() / 100f`，不再经过 `toFixed(2)` 字符串；删除未使用的 `toFixed` 导入。
- 理由：芬兰语、德语等语言的数字键盘会输出逗号小数点，`toFloatOrNull()` 解析失败后总是回退到默认值（背景不透明度回退到 100%）。
- 合并注意：只影响三位设置的输入解析，不改 `Assistant` 存储字段和默认值，也不改模型参数序列化；保留 `roundToInt()` 导入。
- 测试：`:app:compileGithubDebugKotlin`、`:app:assembleGithubDebug`、spotless、markdownlint 通过；未在逗号小数点系统语言下实机输入验证。

<a id="c204"></a>

## C204 OpenRouter 余额核实 429 窄重试

- 来源：上游 `3a6ee1224`（#2477），只移植 admission timeout 识别、退避与状态文案，不替换本地错误分类和流式错误处理结构。
- 落点：`HttpException` 增加 `limitSource`，`ErrorParser` 从 `error.metadata.limit_source` 解析并在 `withResponse`、`Response.toHttpException` 中保留；`Retry` 增加 `isAdmissionTimeout()`，仅对 429 且 `limitSource == "openrouter_admission_control"` 的失败允许重试，优先按 `Retry-After` 等待且上限 60 秒，否则使用 5/15/30 秒；`ChatService.retryStatus` 使用新增的 `chat_generation_provider_busy` 文案，四份 locale 同步。
- 理由：OpenRouter 核实余额超时会直接返回 429 且请求未发给模型，长任务不应整轮中断；其它 429 限速仍按 C61 的既有分类和退避处理。
- 合并注意：保留 C61 的 `LlmFailureCode`、`retryAfterMs`、码表重试、jitter、`maxDelay` 与 `Retry-After` 规则，以及 C75 默认关闭自动重试；不照搬上游 `RetryPolicy` 结构，不改变 `shouldRetry` 对普通 429 的处理；不引入 SSE/Provider diff，因为本地 C59/C99 的 `parseErrorDetail().withResponse()` 与 `toHttpException` 路径已经保留状态码，本项只补 `limit_source`。新增文案只落四份 locale，没有持久化变化。
- 测试：`:ai:testDebugUnitTest`（`RetryTest`、`ErrorParserTest`、`JsonRequestBodyTest`）、`:app:compileGithubDebugKotlin`、`:app:assembleGithubDebug`、spotless、markdownlint 通过；未用真实 OpenRouter 429 样本验证。

<a id="c208"></a>

## C208 DeepSeek 置顶

- 来源：上游 `87a191901` 的排序部分，不移植同提交中移除 RikkaHub 搜索添加项的部分。
- 落点：`integrations/search/src/main/java/me/rerere/search/SearchService.kt` 的 `SearchServiceOptions.TYPES` 与 `FACTORIES` 把 `DeepSeekOptions` 移到首位；新增 `SearchServiceOptionsTest` 锁定两个表的首项都是 DeepSeek；`RikkaHubOptions`、`RikkaHubSearchService` 与对应分支保持原样。
- 理由：添加搜索服务弹窗默认选中列表第一项，DeepSeek 置顶后成为默认选项；C95 决定保留 RikkaHub 搜索，本次不改变该决定，已有配置和添加入口继续保留。
- 合并注意：`TYPES` 的顺序就是添加列表顺序，`FACTORIES` 保持对应；不要顺手删 `RikkaHubOptions` 或套用上游移除项，否则旧设置无法解码。不改变持久化结构和网络请求。
- 测试：`SearchServiceOptionsTest` 1 条；`:search:testDebugUnitTest` 28 条、全量 app/ai/ui 测试及构建同批次通过；未连真实搜索服务。

<a id="c209"></a>

## C209 提供商列表按类别筛选

- 来源：上游 `db68fa6d4`，按本地 C3 的现状裁剪分类表。
- 落点：新增 `ProviderCategory` 枚举（`OFFICIAL`、`AGGREGATOR`、`THIRD_PARTY`、`CUSTOM`）与 `ProviderSetting.category` 扩展属性，按 id 登记本地 16 个 `DEFAULT_PROVIDERS`（10 个官方、6 个聚合），不引用已删除的赞助商或推荐提供商常量；`SettingProviderPage` 增加可横向滚动的 `FilterChip` 筛选行，类别列表按当前提供商实际存在的类别生成，筛选和搜索同时生效，列表被筛选时禁用拖动排序，添加提供商时清空搜索词和类别筛选；四份 locale 增加全部、官方、聚合、第三方、自定义五条文案。
- 理由：本地内置提供商从官方厂商到聚合网关混排，用户难以区分；类别由 id 派生，不写入设置，调整分类不需要迁移，已删除的赞助商不会因为分类表重新出现。
- 合并注意：本地没有内置第三方提供商，`THIRD_PARTY` 的筛选 chip 通常不会出现，但保留枚举和文案；用户手动添加的提供商始终是 `CUSTOM`，即使名字与内置相同。保留 C3 的“可删除全部提供商、无推荐入口”；不带回 `RECOMMENDED_PROVIDERS` 或任何赞助商条目。不改变 `Settings`、Room、备份或提供商排序载荷。
- 测试：`ProviderCategoryTest` 2 条（所有内置提供商都有类别、用户添加的同类名称仍是自定义）；`:app:testGithubDebugUnitTest` 924、assemble、spotless、markdownlint、i18n 检查通过；未在设备上点验筛选与拖动手势。

<a id="c211"></a>

## C211 新增 AnySearch 搜索服务

- 来源：上游 `9c2afcaa0`，补充本地官方兼容导出的裁剪。
- 落点：`integrations/search/src/main/java/me/rerere/search/AnySearchService.kt` 实现 `/v1/search` 与 `/v1/extract`，API Key 可留空，留空时不带 `Authorization` 并使用匿名额度，搜索 `max_results` 限制在 1 到 10，错误信息优先取 API 的 `message`；`AnySearchOptions`（序列名 `anysearch`）注册到 `SearchService.getService`、`SearchServiceOptions.TYPES` 与 `FACTORIES`；`SettingSearchDetailPage` 增加 AnySearch 配置项与四份 locale 的 `search_detail_anysearch_api_key_hint`；新增 `anysearch-color.svg`，`AIIconMatcher` 匹配该图标；`OfficialSettings.kt` 中的 `Settings.forOfficialExport()` 过滤 `AnySearchOptions`（C215 另补过滤 `KimiOptions`）并重映射 `searchServiceSelected`，过滤后为空时回退 `SearchServiceOptions.DEFAULT`。
- 理由：AnySearch 提供通用搜索与网页抓取，可作为现有搜索服务的补充；官方 3.1.1 / v32 兼容基线不认识新的多态子类（本地 `ref` 已包含 AnySearch），`ignoreUnknownKeys` 无法容忍未知类型，因此官方兼容导出必须移除它并同步选择下标。
- 合并注意：保留 C208 中 DeepSeek 置顶的顺序，AnySearch 只追加在 Kimi 之后；官方出口中如果当前选中的是 AnySearch，会改用过滤后的第一项，全部都是 AnySearch 时回退默认 BingLocal；本地旧构建无法解码新构建写出的含 `anysearch` 的设置或备份，旧备份本身不含该类型，这是新增多态子类的预期降级边界。图标映射只加 `anysearch`，不改变 C95 的 RikkaHub 搜索保留；官方兼容测试覆盖裁剪、下标重映射与全部过滤三种情况。
- 测试：`AnySearchServiceTest` 5 条（匿名地址与结果数上限、Bearer 头、缺省字段、错误信息、抓取映射），`AIIconMatcherTest` 新增 1 条，`OfficialSettingsCompatibilityTest` 新增 2 条；`:search:testDebugUnitTest` 28、`:app:testGithubDebugUnitTest` 924、assemble、spotless、markdownlint、i18n 检查通过；测试机上运行 `data.sync` 的 10 个测试类共 60 条全部通过，包含 v32/v31 官方样本、整份归档恢复、applied outcome 与 schema 裁剪，覆盖范围见 [backup/acceptance.md](../backup/acceptance.md)。未调用真实 AnySearch API，也未在设备上逐项点验新增设置界面；官方 3.1.1 客户端手动导入本轮新导出的归档没有重跑，当前设备官方客户端设置入口无法通过自动化进入。

<a id="c217"></a>

## C217 Claude 跳过无签名 thinking 块与空尾 step 投影修复

- 来源：本分支代码审计，结合 [`design/thinking-signature-replay.md`](../design/thinking-signature-replay.md) 对 Anthropic 约束的结论，不是上游提交。
- 落点：`core/ai/.../provider/providers/claude/ClaudeProvider.kt` 两处修复：`UIMessagePart.Reasoning.toContentBlock()` 仅在存在 `redactedData` 或非空 `signature` 时输出 `redacted_thinking`/`thinking` 块，无签名或空白签名推理直接返回 `null` 跳过（保留存储与 UI）；`addSteppedAssistantMessage` 先过滤出投影后非空的 `projectedSteps`（并改用 `contentParts.toContentBlocks()` 保持 server tool 顺序），再以 `projectedSteps.lastIndex` 判断中间无工具 step 是否丢弃。同步更新 `ClaudeRequestMessageTest` 中 thinking 测试样本补齐合法 `signature`，以及 `AGENTS.md`、`docs/custom/design/thinking-signature-replay.md` 与 `docs/custom/roadmap.md` 中关于 Claude 无签名 reasoning 行为的现状描述。
- 理由：Anthropic Messages API 严格拒绝缺 `signature` 的 `thinking` 块（400），跨协议切模型或清除签名后会稳定报错；原 `addSteppedAssistantMessage` 用未过滤的 `message.steps.lastIndex` 判断，末尾存在投影后为空的 `FAILED` step 时会误丢弃前一个有效的无工具正文 step。
- 合并注意：`core/ai/` 仍参考上游，移植上游对 `ClaudeProvider.kt` 的改动时保留本项两处行为；本项仅收口 Claude 目标侧的无签名跳过，完整的跨协议签名重放门禁（含 OpenAI Responses / OpenRouter 与工具轮）仍见 `design/thinking-signature-replay.md`。不涉及 Room、Settings 或文案变更。
- 测试：`ClaudeThinkingReplayTest` 新增 2 条用例（无签名与空白签名推理跳过、末尾空 `FAILED` step 时保留前一个正文 step），`ClaudeRequestMessageTest` 同步通过；`:ai:testDebugUnitTest` 全量与 `spotlessCheck`、markdownlint 通过。
