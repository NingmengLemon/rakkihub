package me.rerere.rikkahub.data.model

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.MessageStatus
import me.rerere.ai.ui.ModelSnapshot
import me.rerere.ai.ui.StepStatus
import me.rerere.ai.ui.ThoughtSignatureProtocol
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.finishPendingTools
import me.rerere.ai.ui.finishReasoning
import me.rerere.ai.ui.stripThoughtSignatures
import kotlin.time.Clock
import kotlin.uuid.Uuid

/**
 * 删除一条消息：节点里没有别的分支时整个节点一起删掉，否则选中的分支向前收拢。
 * 消息不存在时返回 null。
 */
internal fun Conversation.deleteMessage(messageId: Uuid): Conversation? {
    val targetNodeIndex = messageNodes.indexOfFirst { node -> node.messages.any { it.id == messageId } }
    if (targetNodeIndex == -1) return null

    val updatedNodes = messageNodes.mapIndexedNotNull { index, node ->
        if (index != targetNodeIndex) return@mapIndexedNotNull node
        val nextMessages = node.messages.filterNot { it.id == messageId }
        if (nextMessages.isEmpty()) return@mapIndexedNotNull null
        node.copy(messages = nextMessages, selectIndex = node.selectIndex.coerceAtMost(nextMessages.lastIndex))
    }
    return copy(messageNodes = updatedNodes)
}

/**
 * 删掉一个未完成的压缩对：带 [UIMessage.isCompressionPrompt] 标记的提示词节点，以及紧随其后的
 * assistant 回复节点。下一个节点不是 assistant 时只删提示词。提示词不存在时返回 null。
 */
internal fun Conversation.removeCompressionPair(promptMessageId: Uuid): Conversation? {
    val promptIndex = messageNodes.indexOfFirst { node ->
        node.messages.any { it.id == promptMessageId && it.isCompressionPrompt }
    }
    if (promptIndex == -1) return null
    val replyIndex = (promptIndex + 1).takeIf { index ->
        index < messageNodes.size && messageNodes[index].messages.any { it.role == MessageRole.ASSISTANT }
    }
    return copy(
        messageNodes = messageNodes.filterIndexed { index, _ ->
            index != promptIndex && index != replyIndex
        }
    )
}

/** 只清理崩溃留下的压缩对；失败/取消后保留的配对由状态标记保留，供用户重试或删除。 */
internal fun Conversation.removeCrashedCompressionPairs(): Conversation? {
    var conversation = this
    var result: Conversation? = null
    val promptIds = messageNodes.flatMap { node ->
        node.messages.filter { it.isCompressionPrompt }.map { it.id }
    }
    for (promptId in promptIds) {
        val promptIndex = conversation.messageNodes.indexOfFirst { node ->
            node.messages.any { it.id == promptId }
        }
        if (promptIndex == -1) continue
        val reply = conversation.messageNodes.getOrNull(promptIndex + 1)
            ?.messages
            ?.firstOrNull { it.role == MessageRole.ASSISTANT }
        if (reply != null && reply.status != MessageStatus.COMPLETE) continue
        conversation = conversation.removeCompressionPair(promptId) ?: continue
        result = conversation
    }
    return result
}

/** 清理所有未完成的压缩对；没有可清理的返回 null */
internal fun Conversation.removeCompressionPairs(): Conversation? {
    var result: Conversation? = null
    var conversation = this
    while (true) {
        val promptId = conversation.messageNodes
            .firstOrNull { node -> node.messages.any { it.isCompressionPrompt } }
            ?.messages
            ?.first { it.isCompressionPrompt }
            ?.id
            ?: break
        conversation = conversation.removeCompressionPair(promptId) ?: break
        result = conversation
    }
    return result
}

/**
 * 成功压缩：按锚点插检查点，再删掉提示词/回复对；锚点不存在返回 null。
 * 提示词已被删掉时仍返回插好检查点的结果，回复节点留给后续清理。
 */
internal fun Conversation.applyCompressionResult(
    anchorNodeId: Uuid,
    promptMessageId: Uuid,
    summary: String,
): Conversation? {
    val withCheckpoint = insertContextCheckpoint(afterNodeId = anchorNodeId, summary = summary) ?: return null
    return withCheckpoint.removeCompressionPair(promptMessageId) ?: withCheckpoint
}

/**
 * 用 [parts] 替换消息的内容，作为原节点的新分支；压缩检查点原地改写。消息不存在时原样返回。
 */
internal fun Conversation.editMessage(messageId: Uuid, parts: List<UIMessagePart>): Conversation {
    val node = getMessageNodeByMessageId(messageId) ?: return this
    val original = node.messages.first { it.id == messageId }
    val edited = if (original.isContextCheckpoint) {
        // 摘要原地改写：新建分支会丢掉检查点标记，删除摘要时还会露出旧版本。
        original.copy(parts = parts)
    } else {
        UIMessage(
            role = node.role,
            parts = parts,
            // 编辑的是原消息的内容，来源仍是生成它的模型
            modelId = original.modelId,
            modelSnapshot = original.modelSnapshot,
            // 失败压缩的提示词被编辑后仍要能被 scratch 清理认出来
            isCompressionPrompt = original.isCompressionPrompt,
        )
    }
    return upsertMessage(node.id, edited)
}

/** 设置消息的翻译，[translation] 为 null 时清除；消息不存在时原样返回 */
internal fun Conversation.withTranslation(messageId: Uuid, translation: String?): Conversation {
    val node = getMessageNodeByMessageId(messageId) ?: return this
    return upsertMessage(node.id, node.messages.first { it.id == messageId }.copy(translation = translation))
}

/** 切换节点选中的分支，调用方负责校验节点和下标 */
internal fun Conversation.selectBranch(nodeId: Uuid, selectIndex: Int): Conversation = copy(
    messageNodes = messageNodes.map { node ->
        if (node.id == nodeId) node.copy(selectIndex = selectIndex) else node
    }
)

internal fun Conversation.withNodeFavorite(nodeId: Uuid, favorite: Boolean): Conversation = copy(
    messageNodes = messageNodes.map { node ->
        if (node.id == nodeId) node.copy(isFavorite = favorite) else node
    }
)

/**
 * 记录用户对工具调用的审批结果。
 * 当前分支里没有这个还在等待审批的工具调用时返回 null，用来忽略重复点击和对已完成或非当前分支工具的过期审批。
 */
internal fun Conversation.withToolApproval(toolCallId: String, approvalState: ToolApprovalState): Conversation? {
    val lastAssistant = currentMessages.lastOrNull { it.role == MessageRole.ASSISTANT }
    val targetId = if (lastAssistant != null && lastAssistant.steps.isNotEmpty()) {
        lastAssistant.id
    } else {
        null
    }
    val target = targetId?.let { id -> currentMessages.firstOrNull { it.id == id } }
    val source = target ?: currentMessages.firstOrNull { message ->
        message.getTools().any { it.toolCallId == toolCallId && it.isPending }
    } ?: return null
    if (source.getTools().none { it.toolCallId == toolCallId && it.isPending }) return null
    val updatedSource = source.copy(
        parts = source.parts.map { part ->
            if (part is UIMessagePart.Tool && part.toolCallId == toolCallId) {
                part.copy(approvalState = approvalState)
            } else {
                part
            }
        }
    )
    return copy(
        messageNodes = messageNodes.map { node ->
            if (node.messages.none { it.id == source.id }) {
                node
            } else {
                node.copy(messages = node.messages.map { if (it.id == source.id) updatedSource else it })
            }
        }
    )
}

/** 压缩 scratch 对的消息 ID：提示词和紧随 assistant 回复，搜索等派生数据据此过滤。 */
internal fun Conversation.scratchMessageIds(): Set<String> {
    val ids = mutableSetOf<String>()
    messageNodes.forEachIndexed { index, node ->
        if (node.messages.none { it.isCompressionPrompt }) return@forEachIndexed
        node.messages.forEach { ids += it.id.toString() }
        messageNodes.getOrNull(index + 1)?.messages
            ?.filter { it.role == MessageRole.ASSISTANT }
            ?.forEach { ids += it.id.toString() }
    }
    return ids
}

/** 进程死亡后加载：扫描所有仍在生成的消息，补成 INTERRUPTED 并给未执行工具补恢复结果。 */
internal fun Conversation.recoverAbandonedGeneration(): Conversation? {
    var changed = false
    val nodes = messageNodes.map { node ->
        val messages = node.messages.map { message ->
            if (!message.isGenerating) {
                message
            } else {
                changed = true
                val closeStatus = message.stepCloseStatus()
                val settled = message
                    .finishPendingTools(::recoverStoppedTool)
                    .copy(
                        status = if (message.status ==
                            MessageStatus.FAILED) {
                            MessageStatus.FAILED
                        } else {
                            MessageStatus.INTERRUPTED
                        },
                        isGenerating = false,
                    )
                    .finishReasoning()
                settled.closeLastStep(closeStatus)
            }
        }
        if (messages == node.messages) node else node.copy(messages = messages)
    }
    return if (changed) copy(messageNodes = nodes) else null
}

/**
 * 生成被停止时，给目标消息里还没执行的完整工具补上恢复结果并关闭未终结 step，
 * 否则 tool call 没有结果、或 step 永久停在 RUNNING 导致后续请求投影静默丢弃整段回复。
 * 传入 [targetMessageId] 时按 id 定位（覆盖中间节点重生成与生成期间切分支）；不传时处理最后节点当前分支。
 * 已终结的失败/中断消息不再二次改写，原地更新目标消息且不强行切回已切走的分支。没有变更时返回 null。
 */
internal fun Conversation.cancelInterruptedTools(targetMessageId: Uuid? = null): Conversation? {
    val targetNode = if (targetMessageId != null) {
        messageNodes.lastOrNull { node -> node.messages.any { it.id == targetMessageId } }
    } else {
        messageNodes.lastOrNull()
    } ?: return null
    val before = if (targetMessageId != null) {
        targetNode.messages.firstOrNull { it.id == targetMessageId }
    } else {
        targetNode.currentMessage
    } ?: return null
    val closeStatus = before.stepCloseStatus()
    if (before.status != MessageStatus.COMPLETE && !before.isGenerating && closeStatus == null) {
        return null
    }
    // stop 后没有入口再执行这些工具，一律补恢复结果；startedAt 区分未开始和执行中
    val updatedMessage = before.finishPendingTools(::recoverStoppedTool)
    val closedMessage = updatedMessage.closeLastStep(closeStatus)
    if (closedMessage === before) return null
    return replaceMessageInPlace(targetNode.id, before.id, closedMessage)
}

/** 原地替换节点中的单条消息，不改变节点选中的分支下标。 */
internal fun Conversation.replaceMessageInPlace(
    nodeId: Uuid,
    messageId: Uuid,
    replacement: UIMessage,
): Conversation = copy(
    messageNodes = messageNodes.map { node ->
        if (node.id != nodeId) {
            node
        } else {
            node.copy(messages = node.messages.map { if (it.id == messageId) replacement else it })
        }
    }
)

/** 结算前先按真实执行状态决定 step 终态，避免补结果后把 CANCELLED 误判成 SUCCEEDED。 */
internal fun UIMessage.stepCloseStatus(): StepStatus? {
    val last = steps.lastOrNull() ?: return null
    if (last.status != StepStatus.RUNNING && last.status != StepStatus.TOOLS) return null
    return if (last.status == StepStatus.TOOLS && getTools().all { it.callComplete && it.isExecuted }) {
        StepStatus.SUCCEEDED
    } else {
        StepStatus.CANCELLED
    }
}

/**
 * 中间节点重新生成时不允许进入审批：本轮所有未执行工具补恢复结果，step 记为 SUCCEEDED，
 * 消息保持 COMPLETE，避免留下没有结果的 tool call。
 */
internal fun Conversation.settleUnavailableTools(messageId: Uuid? = null): Conversation? {
    val targetNode = if (messageId != null) {
        messageNodes.lastOrNull { node -> node.messages.any { it.id == messageId } }
    } else {
        messageNodes.lastOrNull()
    } ?: return null
    val message = if (messageId != null) {
        targetNode.messages.firstOrNull { it.id == messageId }
    } else {
        targetNode.currentMessage
    } ?: return null
    if (message.role != MessageRole.ASSISTANT) return null
    // 半截 ToolCall 没有完整参数，结算时直接丢弃，避免把半成品当已执行结果
    val cleanedParts = message.parts.filterNot { it is UIMessagePart.Tool && !it.callComplete }
    val cleaned = message.copy(parts = cleanedParts)
    val settled = cleaned
        .finishPendingTools(::recoverStoppedTool)
        .closeLastStep(StepStatus.SUCCEEDED)
        .copy(status = MessageStatus.COMPLETE, isGenerating = false)
    if (settled == message) return null
    return replaceMessageInPlace(targetNode.id, message.id, settled)
}

/** 手动重试的目标：截断到失败的 step，或保留所有已完成 step 从末尾继续。 */
internal sealed interface MessageRetryTarget {
    data class Step(val index: Int) : MessageRetryTarget

    data object Continue : MessageRetryTarget
}

/**
 * 这条消息的重试目标：最后还有一个失败或中断留下的 step 时截断它；
 * 如果没有失败 step（例如下一步请求在第一个流事件之前就失败），
 * 且所有 step 已完成、所有工具都已执行，则从消息末尾继续。
 */
internal fun UIMessage.retryTarget(): MessageRetryTarget? {
    if (role != MessageRole.ASSISTANT) return null
    if (status != MessageStatus.FAILED && status != MessageStatus.INTERRUPTED) return null
    val index = steps.indexOfLast {
        it.status == StepStatus.FAILED ||
            it.status == StepStatus.CANCELLED ||
            it.status == StepStatus.RUNNING ||
            it.status == StepStatus.TOOLS
    }
    if (index >= 0) {
        val step = steps[index]
        val start = step.startPartIndex.coerceIn(0, parts.size)
        val end = step.endPartIndex.coerceIn(start, parts.size)
        // 已经执行过的完整工具结果不能被截掉重放，否则模型看不到已发生的事实，可能有副作用；
        // 半截未闭合调用不会进入请求投影，也不应阻断用户重试。
        if (parts.subList(start, end).any { it is UIMessagePart.Tool && it.callComplete && it.isExecuted }) return null
        return MessageRetryTarget.Step(index)
    }
    if (steps.isEmpty() || parts.isEmpty()) return null
    if (steps.any { it.status != StepStatus.SUCCEEDED }) return null
    if (getTools().any { !it.isExecuted }) return null
    return MessageRetryTarget.Continue
}

/**
 * 手动重试最后一条 assistant 的失败消息。有失败 step 时截断到该 step 的起点；
 * 所有 step 都已完成时保留现有内容，只复位消息状态，随后由 runTurn 从消息末尾继续。
 * 目标不是最后一节点时不做。传入 [model] 时同步消息的模型标记，避免续写内容与气泡显示的模型不一致。
 */
internal fun Conversation.prepareStepRetry(
    messageId: Uuid,
    model: Model? = null,
): Conversation? {
    val node = messageNodes.lastOrNull() ?: return null
    val message = node.currentMessage
    if (message.id != messageId) return null
    val target = message.retryTarget() ?: return null
    var retried = message.copy(
        status = MessageStatus.COMPLETE,
        isGenerating = false,
        finishedAt = null,
        modelId = model?.id ?: message.modelId,
        modelSnapshot = model?.let { ModelSnapshot(it.modelId, it.displayName) } ?: message.modelSnapshot,
    )
    if (target is MessageRetryTarget.Step) {
        val step = message.steps[target.index]
        val start = step.startPartIndex.coerceIn(0, message.parts.size)
        retried = retried.copy(
            parts = message.parts.take(start),
            steps = message.steps.take(target.index),
        )
    }
    val messages = node.messages.map { if (it.id == message.id) retried else it }
    return copy(
        messageNodes = messageNodes.map { current ->
            if (current.id == node.id) current.copy(messages = messages) else current
        }
    )
}

/** 末节点当前选中的消息若恰好是 [messageId] 则返回它，否则返回 null。 */
internal fun Conversation.lastSelectedMessage(messageId: Uuid): UIMessage? =
    messageNodes.lastOrNull()?.currentMessage?.takeIf { it.id == messageId }

/**
 * 重试 step 0 把消息清空后，若在收到首包前就失败或被取消，还原回截断前的原失败消息，
 * 避免留下空白且无法再次触发 [retryTarget] 的 FAILED 气泡。消息已收到新内容时返回 null。
 */
internal fun Conversation.restoreMessageIfEmpty(fallback: UIMessage): Conversation? {
    val targetNode = messageNodes.lastOrNull { node -> node.messages.any { it.id == fallback.id } } ?: return null
    val current = targetNode.messages.firstOrNull { it.id == fallback.id } ?: return null
    if (current.parts.isNotEmpty()) return null
    return replaceMessageInPlace(targetNode.id, fallback.id, fallback.copy(isGenerating = false))
}

/**
 * 停止等待审批的轮次：只处理存在 Pending 工具的会话，关闭最后节点里未终结的 step，
 * 给未执行工具补结果，再把最后一条 assistant 标成 INTERRUPTED。没有 Pending 时返回 null。
 */
internal fun Conversation.settleStoppedApproval(): Conversation? {
    if (currentMessages.none { message -> message.getTools().any { it.isPending } }) return null
    val targetId = currentMessages.lastOrNull { it.role == MessageRole.ASSISTANT }?.id ?: return null
    val settled = cancelInterruptedTools() ?: this
    val interrupted = settled.updateMessageStatus(targetId, MessageStatus.INTERRUPTED) ?: settled
    return interrupted.takeIf { it !== this }
}

/**
 * 取消或进程死亡时关闭最后一个未终结 step。传入结算前算出的状态时以它为准；
 * 已经有终态的 step 不覆盖。
 */
internal fun UIMessage.closeLastStep(status: StepStatus? = null): UIMessage {
    if (steps.isEmpty()) return this
    val last = steps.last()
    if (last.status != StepStatus.RUNNING && last.status != StepStatus.TOOLS) return this
    val target = status ?: if (last.status == StepStatus.TOOLS && getTools().all { it.isExecuted }) {
        StepStatus.SUCCEEDED
    } else {
        StepStatus.CANCELLED
    }
    val closed = last.copy(
        status = target,
        endPartIndex = maxOf(last.startPartIndex, parts.size),
        finishedAt = Clock.System.now(),
    )
    return copy(steps = steps.dropLast(1) + closed)
}

/** 给被停止/无法继续的完整工具调用补一个模型能读的恢复结果；半截未闭合调用保持未执行。 */
internal fun recoverInterruptedTool(tool: UIMessagePart.Tool): UIMessagePart.Tool {
    if (!tool.callComplete) return tool
    val started = tool.startedAt != null
    val status = if (started) "outcome_unknown" else "not_started"
    val error = if (started) {
        "Generation stopped after the tool started; its outcome is unknown."
    } else {
        "Generation stopped before the tool started."
    }
    return tool.copy(
        output = listOf(
            UIMessagePart.Text("""{"status":"$status","error":"$error"}""")
        ),
        // 结果未知时不要把恢复时刻当结束时间，否则进程重启后 UI 会把停机时间算进工具耗时
        finishedAt = tool.finishedAt ?: tool.startedAt,
    )
}

/**
 * 停止或不可审批时结算工具：用户已经做出的拒绝和回答保留原输出形状，
 * 只有未决定或已批准但未执行的完整调用才补 not_started/outcome_unknown；半截未闭合调用保持原样。
 */
internal fun recoverStoppedTool(tool: UIMessagePart.Tool): UIMessagePart.Tool {
    if (!tool.callComplete) return tool
    return when (val state = tool.approvalState) {
        is ToolApprovalState.Denied -> tool.copy(
            output = listOf(
                UIMessagePart.Text(
                    buildJsonObject {
                        put(
                            "error",
                            "Tool execution denied by user. Reason: ${state.reason.ifBlank { "No reason provided" }}"
                        )
                    }.toString()
                )
            ),
            finishedAt = tool.finishedAt ?: tool.startedAt,
        )

        is ToolApprovalState.Answered -> tool.copy(
            output = listOf(UIMessagePart.Text(state.answer)),
            finishedAt = tool.finishedAt ?: tool.startedAt,
        )

        else -> recoverInterruptedTool(tool)
    }
}

/**
 * 去掉整段会话里所选协议的思考签名。
 *
 * 签名过期后服务端可能报 corrupted signature，用户可以选择清掉历史签名，
 * 让后续请求退化成不带签名重放。只改 metadata，正文与节点结构不动。
 */
fun Conversation.stripThoughtSignatures(
    protocols: Set<ThoughtSignatureProtocol>,
): Conversation = copy(
    messageNodes = messageNodes.map { node ->
        node.copy(messages = node.messages.map { it.stripThoughtSignatures(protocols) })
    }
)
