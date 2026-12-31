package me.rerere.rikkahub.data.model

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.MessageStatus
import me.rerere.ai.ui.MessageStep
import me.rerere.ai.ui.ModelSnapshot
import me.rerere.ai.ui.StepStatus
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid

class ConversationMessagesTest {
    @Test
    fun `deleting the only message of a node removes the node`() {
        val user = UIMessage.user("hi")
        val reply = UIMessage.assistant("hello")
        val conversation = conversationOf(user.toMessageNode(), reply.toMessageNode())

        val updated = conversation.deleteMessage(reply.id)!!

        assertEquals(listOf(user.id), updated.currentMessages.map { it.id })
    }

    @Test
    fun `deleting the selected last branch selects the previous one`() {
        val first = UIMessage.assistant("first")
        val second = UIMessage.assistant("second")
        val conversation = conversationOf(MessageNode(messages = listOf(first, second), selectIndex = 1))

        val updated = conversation.deleteMessage(second.id)!!

        assertEquals(listOf(first.id), updated.currentMessages.map { it.id })
    }

    @Test
    fun `deleting a missing message returns null`() {
        assertNull(conversationOf(UIMessage.user("hi").toMessageNode()).deleteMessage(Uuid.random()))
    }

    @Test
    fun `editing a message adds a branch that keeps its model`() {
        val modelId = Uuid.random()
        val reply = UIMessage.assistant("old").copy(modelId = modelId)
        val conversation = conversationOf(reply.toMessageNode())

        val node = conversation.editMessage(reply.id, listOf(UIMessagePart.Text("new"))).messageNodes.single()

        assertEquals(2, node.messages.size)
        assertEquals(1, node.selectIndex)
        assertNotEquals(reply.id, node.currentMessage.id)
        assertEquals("new", node.currentMessage.toText())
        assertEquals(MessageRole.ASSISTANT, node.currentMessage.role)
        assertEquals(modelId, node.currentMessage.modelId)
    }

    @Test
    fun `editing a checkpoint rewrites it in place`() {
        val checkpoint = UIMessage.user("summary").copy(isContextCheckpoint = true)
        val conversation = conversationOf(checkpoint.toMessageNode())

        val node = conversation.editMessage(checkpoint.id, listOf(UIMessagePart.Text("edited"))).messageNodes.single()

        assertEquals(listOf(checkpoint.id), node.messages.map { it.id })
        assertTrue(node.currentMessage.isContextCheckpoint)
        assertEquals("edited", node.currentMessage.toText())
    }

    @Test
    fun `translation is set on the matching message without switching branches`() {
        val first = UIMessage.assistant("first")
        val second = UIMessage.assistant("second")
        val conversation = conversationOf(MessageNode(messages = listOf(first, second), selectIndex = 1))

        val node = conversation.withTranslation(first.id, "翻译").messageNodes.single()

        assertEquals(1, node.selectIndex)
        assertEquals("翻译", node.messages[0].translation)
        assertNull(node.messages[1].translation)
    }

    @Test
    fun `approval is recorded on the pending tool`() {
        val reply = toolReply(ToolApprovalState.Pending)
        val toolCallId = reply.getTools().single().toolCallId
        val conversation = conversationOf(reply.toMessageNode())

        val updated = conversation.withToolApproval(toolCallId, ToolApprovalState.Approved)!!

        assertEquals(ToolApprovalState.Approved, updated.currentMessages.single().getTools().single().approvalState)
    }

    @Test
    fun `approval for a tool that is no longer pending is ignored`() {
        val reply = toolReply(ToolApprovalState.Approved)
        val toolCallId = reply.getTools().single().toolCallId
        val conversation = conversationOf(reply.toMessageNode())

        assertNull(conversation.withToolApproval(toolCallId, ToolApprovalState.Denied("no")))
    }

    @Test
    fun `approval for a tool on an unselected branch is ignored`() {
        val pending = toolReply(ToolApprovalState.Pending)
        val toolCallId = pending.getTools().single().toolCallId
        val conversation = conversationOf(
            MessageNode(messages = listOf(pending, UIMessage.assistant("other")), selectIndex = 1)
        )

        assertNull(conversation.withToolApproval(toolCallId, ToolApprovalState.Approved))
    }

    @Test
    fun `manual retry truncates to the failed step and resets the message`() {
        val reply = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("prefix"), UIMessagePart.Text("failed")),
            status = MessageStatus.FAILED,
            isGenerating = true,
            finishedAt = Clock.System.now().toLocalDateTime(TimeZone.UTC),
            steps = listOf(
                MessageStep(StepStatus.SUCCEEDED, 0, 1, Clock.System.now()),
                MessageStep(StepStatus.FAILED, 1, 2, Clock.System.now()),
            ),
        )
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            reply.toMessageNode(),
        )

        val retried = conversation.prepareStepRetry(reply.id)!!.currentMessages.last()

        assertEquals(listOf("prefix"), retried.parts.map { (it as UIMessagePart.Text).text })
        assertEquals(listOf(StepStatus.SUCCEEDED), retried.steps.map { it.status })
        assertEquals(MessageStatus.COMPLETE, retried.status)
        assertFalse(retried.isGenerating)
        assertNull(retried.finishedAt)
    }

    @Test
    fun `retrying step 0 restores original failed message if still empty before first chunk`() {
        val original = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("failed partial"),
                UIMessagePart.Tool(
                    toolCallId = "unexecuted",
                    toolName = "workspace_shell",
                    input = "{}",
                    callComplete = true,
                ),
            ),
            status = MessageStatus.FAILED,
            isGenerating = true,
            steps = listOf(MessageStep(StepStatus.FAILED, 0, 2, Clock.System.now())),
        )
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            original.toMessageNode(),
        )

        val cleared = conversation.prepareStepRetry(original.id)!!
        assertTrue(cleared.currentMessages.last().parts.isEmpty())

        val restoredConv = cleared.restoreMessageIfEmpty(original)!!
        val restored = restoredConv.currentMessages.last()
        assertEquals(MessageStatus.FAILED, restored.status)
        assertFalse(restored.isGenerating)
        assertEquals(listOf("failed partial"), restored.parts.filterIsInstance<UIMessagePart.Text>().map { it.text })
        assertFalse(restored.getTools().single().isExecuted)
        assertEquals(MessageRetryTarget.Step(0), restored.retryTarget())
        // 停止收尾不会把还原后的历史失败消息改写成不可重试
        assertNull(restoredConv.cancelInterruptedTools(restored.id))
        assertNull(restoredConv.cancelInterruptedTools())

        val receivedNewChunk = cleared.upsertMessage(
            cleared.messageNodes.last().id,
            cleared.currentMessages.last().copy(parts = listOf(UIMessagePart.Text("new chunk"))),
        )
        assertNull(receivedNewChunk.restoreMessageIfEmpty(original))
    }

    @Test
    fun `manual retry continues after all steps succeeded`() {
        val reply = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("done")),
            status = MessageStatus.FAILED,
            finishedAt = Clock.System.now().toLocalDateTime(TimeZone.UTC),
            steps = listOf(MessageStep(StepStatus.SUCCEEDED, 0, 1, Clock.System.now())),
        )
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            reply.toMessageNode(),
        )

        assertEquals(MessageRetryTarget.Continue, reply.retryTarget())

        val retried = conversation.prepareStepRetry(reply.id)!!.currentMessages.last()

        assertEquals(listOf("done"), retried.parts.map { (it as UIMessagePart.Text).text })
        assertEquals(listOf(StepStatus.SUCCEEDED), retried.steps.map { it.status })
        assertEquals(MessageStatus.COMPLETE, retried.status)
        assertFalse(retried.isGenerating)
        assertNull(retried.finishedAt)
    }

    @Test
    fun `manual retry continues an interrupted all-succeeded message and syncs the model`() {
        val oldModel = Model(modelId = "old-model", displayName = "Old Model")
        val newModel = Model(modelId = "new-model", displayName = "New Model")
        val step = MessageStep(StepStatus.SUCCEEDED, 0, 1, Clock.System.now())
        val reply = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("done")),
            status = MessageStatus.INTERRUPTED,
            modelId = oldModel.id,
            modelSnapshot = ModelSnapshot(oldModel.modelId, oldModel.displayName),
            steps = listOf(step),
        )
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            reply.toMessageNode(),
        )

        assertEquals(MessageRetryTarget.Continue, reply.retryTarget())

        val retried = conversation.prepareStepRetry(reply.id, newModel)!!.currentMessages.last()

        assertEquals(listOf("done"), retried.parts.map { (it as UIMessagePart.Text).text })
        assertEquals(listOf(step), retried.steps)
        assertEquals(newModel.id, retried.modelId)
        assertEquals(ModelSnapshot(newModel.modelId, newModel.displayName), retried.modelSnapshot)
        assertEquals(MessageStatus.COMPLETE, retried.status)
    }

    @Test
    fun `manual retry does not continue with an unexecuted tool`() {
        val reply = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Tool(
                    toolCallId = "pending",
                    toolName = "workspace_shell",
                    input = "{}",
                    approvalState = ToolApprovalState.Auto,
                )
            ),
            status = MessageStatus.FAILED,
            steps = listOf(MessageStep(StepStatus.SUCCEEDED, 0, 1, Clock.System.now())),
        )

        assertNull(reply.retryTarget())
        assertNull(conversationOf(reply.toMessageNode()).prepareStepRetry(reply.id))
    }

    @Test
    fun `manual retry ignores non-last nodes and completed messages`() {
        val reply = toolReply(ToolApprovalState.Approved).copy(
            status = MessageStatus.FAILED,
            steps = listOf(MessageStep(StepStatus.FAILED, 0, 1, Clock.System.now())),
        )
        val conversation = conversationOf(
            UIMessage.user("first").toMessageNode(),
            reply.toMessageNode(),
            UIMessage.user("after").toMessageNode(),
        )

        assertNull(conversation.prepareStepRetry(reply.id))
        assertNull(
            conversationOf(UIMessage.assistant("done").toMessageNode())
                .prepareStepRetry(conversation.currentMessages.first().id)
        )
    }

    @Test
    fun `manual retry is hidden when the failed step already executed a tool`() {
        val tool = UIMessagePart.Tool(
            toolCallId = "executed",
            toolName = "workspace_shell",
            input = "{}",
            output = listOf(UIMessagePart.Text("done")),
            approvalState = ToolApprovalState.Approved,
        )
        val reply = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(tool),
            status = MessageStatus.FAILED,
            steps = listOf(MessageStep(StepStatus.FAILED, 0, 1, Clock.System.now())),
        )
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            reply.toMessageNode(),
        )

        assertNull(reply.retryTarget())
        assertNull(conversation.prepareStepRetry(reply.id))
    }

    @Test
    fun `stopped approval settles tools and interrupts the message`() {
        val reply = toolReply(ToolApprovalState.Pending).copy(
            steps = listOf(MessageStep(StepStatus.TOOLS, 0, 1, Clock.System.now())),
        )
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            reply.toMessageNode(),
        )

        val settled = conversation.settleStoppedApproval()!!.currentMessages.last()

        assertEquals(MessageStatus.INTERRUPTED, settled.status)
        assertEquals(StepStatus.CANCELLED, settled.steps.single().status)
        assertTrue(settled.getTools().single().isExecuted)
        assertTrue(
            (settled.getTools().single().output.single() as UIMessagePart.Text)
                .text.contains("not_started")
        )
    }

    @Test
    fun `stopped approval with no pending tool is a no-op`() {
        val conversation = conversationOf(
            UIMessage.user("hi").toMessageNode(),
            UIMessage.assistant("done").toMessageNode(),
        )

        assertNull(conversation.settleStoppedApproval())
    }

    @Test
    fun `middle node settlement drops half calls and completes the message`() {
        val reply = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Tool(
                    toolCallId = "half",
                    toolName = "workspace_shell",
                    input = "{}",
                    output = listOf(UIMessagePart.Text("half output")),
                    callComplete = false,
                ),
                UIMessagePart.Tool(
                    toolCallId = "pending",
                    toolName = "workspace_shell",
                    input = "{}",
                    approvalState = ToolApprovalState.Auto,
                ),
            ),
            status = MessageStatus.INTERRUPTED,
            isGenerating = true,
            steps = listOf(MessageStep(StepStatus.TOOLS, 0, 2, Clock.System.now())),
        )
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            reply.toMessageNode(),
            UIMessage.user("after").toMessageNode(),
        )

        val settled = conversation.settleUnavailableTools(reply.id)!!.messageNodes[1].currentMessage

        assertEquals(MessageStatus.COMPLETE, settled.status)
        assertFalse(settled.isGenerating)
        assertTrue(settled.getTools().none { it.toolCallId == "half" })
        assertEquals(StepStatus.SUCCEEDED, settled.steps.single().status)
        assertTrue(
            (settled.getTools().single().output.single() as UIMessagePart.Text)
                .text.contains("not_started")
        )
    }

    @Test
    fun `middle node unavailable tools settle as succeeded`() {
        val reply = toolReply(ToolApprovalState.Auto).copy(
            steps = listOf(MessageStep(StepStatus.TOOLS, 0, 1, Clock.System.now())),
        )
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            reply.toMessageNode(),
        )

        val settled = conversation.settleUnavailableTools()!!.currentMessages.last()

        assertEquals(StepStatus.SUCCEEDED, settled.steps.single().status)
        assertTrue(settled.getTools().single().isExecuted)
        assertTrue(
            (settled.getTools().single().output.single() as UIMessagePart.Text)
                .text.contains("not_started")
        )
    }

    @Test
    fun `interrupted tools on the last message get a recovery result`() {
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            toolReply(ToolApprovalState.Approved).toMessageNode(),
        )

        val tool = conversation.cancelInterruptedTools()!!.currentMessages.last().getTools().single()

        assertTrue(tool.isExecuted)
        assertTrue((tool.output.single() as UIMessagePart.Text).text.contains("not_started"))
    }

    @Test
    fun `stopping closes the running step as cancelled`() {
        val reply = toolReply(ToolApprovalState.Approved).copy(
            steps = listOf(MessageStep(StepStatus.TOOLS, 0, 1, Clock.System.now())),
        )
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            reply.toMessageNode(),
        )

        val settled = conversation.cancelInterruptedTools()!!.currentMessages.last()

        assertEquals(StepStatus.CANCELLED, settled.steps.single().status)
        assertEquals(settled.parts.size, settled.steps.single().endPartIndex)
    }

    @Test
    fun `stopping a regenerated middle node closes its running step by message id`() {
        val original = UIMessage.assistant("old answer")
        val regenerated = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("partial"),
                UIMessagePart.Tool(
                    toolCallId = "call-1",
                    toolName = "workspace_shell",
                    input = "{}",
                    approvalState = ToolApprovalState.Approved,
                ),
            ),
            steps = listOf(MessageStep(StepStatus.RUNNING, 0, 0, Clock.System.now())),
        )
        val conversation = conversationOf(
            UIMessage.user("first").toMessageNode(),
            MessageNode(messages = listOf(original, regenerated), selectIndex = 1),
            UIMessage.user("follow up").toMessageNode(),
        )

        val updated = conversation.cancelInterruptedTools(regenerated.id)!!
        val middleNode = updated.messageNodes[1]
        val settled = middleNode.messages[1]

        assertEquals(1, middleNode.selectIndex)
        assertEquals(StepStatus.CANCELLED, settled.steps.single().status)
        assertEquals(2, settled.steps.single().endPartIndex)
        assertTrue(settled.getTools().single().isExecuted)
    }

    @Test
    fun `stopping after switching branch settles target branch without switching back`() {
        val selected = UIMessage.assistant("selected branch")
        val generating = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("partial")),
            steps = listOf(MessageStep(StepStatus.RUNNING, 0, 0, Clock.System.now())),
        )
        val conversation = conversationOf(
            UIMessage.user("first").toMessageNode(),
            MessageNode(messages = listOf(selected, generating), selectIndex = 0),
        )

        val updated = conversation.cancelInterruptedTools(generating.id)!!
        val lastNode = updated.messageNodes.last()
        val settled = lastNode.messages[1]

        assertEquals(0, lastNode.selectIndex)
        assertEquals(StepStatus.CANCELLED, settled.steps.single().status)
        assertEquals(1, settled.steps.single().endPartIndex)
    }

    @Test
    fun `incomplete tool call stays unexecuted on stop and does not block step retry`() {
        val halfTool = UIMessagePart.Tool(
            toolCallId = "half",
            toolName = "workspace_shell",
            input = "{\"cmd\":",
            callComplete = false,
        )
        val reply = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("partial"), halfTool),
            status = MessageStatus.INTERRUPTED,
            steps = listOf(MessageStep(StepStatus.RUNNING, 0, 0, Clock.System.now())),
        )
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            reply.toMessageNode(),
        )

        val settled = conversation.cancelInterruptedTools(reply.id)!!.currentMessages.last()

        assertEquals(StepStatus.CANCELLED, settled.steps.single().status)
        assertEquals(2, settled.steps.single().endPartIndex)
        assertFalse(settled.getTools().single().isExecuted)
        assertEquals(MessageRetryTarget.Step(0), settled.retryTarget())

        // 即使历史脏数据里半截调用带了 output，也不应阻断重试
        val legacyDirty = settled.copy(
            parts = listOf(
                UIMessagePart.Text("partial"),
                halfTool.copy(output = listOf(UIMessagePart.Text("stale"))),
            )
        )
        assertEquals(MessageRetryTarget.Step(0), legacyDirty.retryTarget())
    }

    @Test
    fun `cancelInterruptedTools does not rewrite an already settled failed message`() {
        val failedWithTool = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Tool(
                    toolCallId = "unexecuted",
                    toolName = "workspace_shell",
                    input = "{}",
                    callComplete = true,
                )
            ),
            status = MessageStatus.FAILED,
            isGenerating = false,
            steps = listOf(MessageStep(StepStatus.FAILED, 0, 1, Clock.System.now())),
        )
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            failedWithTool.toMessageNode(),
        )

        assertNull(conversation.cancelInterruptedTools(failedWithTool.id))
        assertNull(conversation.cancelInterruptedTools())
        assertEquals(MessageRetryTarget.Step(0), failedWithTool.retryTarget())
    }

    @Test
    fun `stopping keeps an already executed tool step succeeded`() {
        val reply = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Tool(
                    toolCallId = "done",
                    toolName = "read",
                    input = "{}",
                    output = listOf(UIMessagePart.Text("ok")),
                )
            ),
            steps = listOf(MessageStep(StepStatus.TOOLS, 0, 1, Clock.System.now())),
        )
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            reply.toMessageNode(),
        )

        val settled = conversation.cancelInterruptedTools()!!.currentMessages.last()

        assertEquals(StepStatus.SUCCEEDED, settled.steps.single().status)
    }

    @Test
    fun `abandoned generating reply becomes interrupted on load`() {
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            toolReply(ToolApprovalState.Approved, startedAt = Clock.System.now())
                .copy(
                    isGenerating = true,
                    steps = listOf(MessageStep(StepStatus.TOOLS, 0, 1, Clock.System.now())),
                )
                .toMessageNode(),
        )

        val recovered = conversation.recoverAbandonedGeneration()!!

        val message = recovered.currentMessages.last()
        assertEquals(MessageStatus.INTERRUPTED, message.status)
        assertFalse(message.isGenerating)
        assertTrue(message.getTools().single().isExecuted)
        assertEquals(StepStatus.CANCELLED, message.steps.single().status)
    }

    @Test
    fun `abandoned generating branch not at the tail is recovered`() {
        val abandoned = toolReply(ToolApprovalState.Approved, startedAt = Clock.System.now())
            .copy(isGenerating = true)
        val conversation = conversationOf(
            abandoned.toMessageNode(),
            UIMessage.user("after").toMessageNode(),
        )

        val recovered = conversation.recoverAbandonedGeneration()!!

        assertEquals(MessageStatus.INTERRUPTED, recovered.currentMessages.first().status)
        assertTrue(recovered.currentMessages.first().getTools().single().isExecuted)
        assertEquals("after", (recovered.currentMessages.last().parts.single() as UIMessagePart.Text).text)
    }

    @Test
    fun `failed generating reply keeps failed status`() {
        val failed = UIMessage.assistant("partial").copy(
            status = MessageStatus.FAILED,
            isGenerating = true,
        )
        val recovered = conversationOf(failed.toMessageNode()).recoverAbandonedGeneration()!!

        assertEquals(MessageStatus.FAILED, recovered.currentMessages.single().status)
        assertFalse(recovered.currentMessages.single().isGenerating)
    }

    @Test
    fun `scratch message ids include prompt and reply`() {
        val user = UIMessage.user("question")
        val prompt = UIMessage.user("compress").copy(isCompressionPrompt = true)
        val reply = UIMessage.assistant("half")
        val answer = UIMessage.assistant("answer")
        val conversation = conversationOf(
            user.toMessageNode(),
            prompt.toMessageNode(),
            reply.toMessageNode(),
            answer.toMessageNode(),
        )

        assertEquals(
            setOf(prompt.id.toString(), reply.id.toString()),
            conversation.scratchMessageIds(),
        )
    }

    @Test
    fun `scratch id helper handles missing reply and following user`() {
        val prompt = UIMessage.user("compress").copy(isCompressionPrompt = true)
        val user = UIMessage.user("next")
        val withUser = conversationOf(prompt.toMessageNode(), user.toMessageNode())
        val atTail = conversationOf(prompt.toMessageNode())

        assertEquals(setOf(prompt.id.toString()), withUser.scratchMessageIds())
        assertEquals(setOf(prompt.id.toString()), atTail.scratchMessageIds())
    }

    @Test
    fun `scratch id helper handles multiple prompts and no prompts`() {
        val firstPrompt = UIMessage.user("compress one").copy(isCompressionPrompt = true)
        val firstReply = UIMessage.assistant("one")
        val secondPrompt = UIMessage.user("compress two").copy(isCompressionPrompt = true)
        val secondReply = UIMessage.assistant("two")
        val conversation = conversationOf(
            firstPrompt.toMessageNode(),
            firstReply.toMessageNode(),
            secondPrompt.toMessageNode(),
            secondReply.toMessageNode(),
        )

        assertEquals(
            setOf(
                firstPrompt.id.toString(),
                firstReply.id.toString(),
                secondPrompt.id.toString(),
                secondReply.id.toString(),
            ),
            conversation.scratchMessageIds(),
        )
        assertTrue(conversationOf(UIMessage.user("plain").toMessageNode()).scratchMessageIds().isEmpty())
    }

    @Test
    fun `completed reply is not touched by abandoned recovery`() {
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            UIMessage.assistant("done").toMessageNode(),
        )

        assertNull(conversation.recoverAbandonedGeneration())
    }

    @Test
    fun `started interrupted tool is marked outcome unknown`() {
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            toolReply(ToolApprovalState.Approved, startedAt = Clock.System.now()).toMessageNode(),
        )

        val tool = conversation.cancelInterruptedTools()!!.currentMessages.last().getTools().single()

        assertTrue((tool.output.single() as UIMessagePart.Text).text.contains("outcome_unknown"))
    }

    @Test
    fun `stop recovers approved tools before they execute`() {
        val approved = UIMessagePart.Tool(
            toolCallId = "approved",
            toolName = "workspace_shell",
            input = "{}",
            approvalState = ToolApprovalState.Approved,
        )
        val pending = UIMessagePart.Tool(
            toolCallId = "pending",
            toolName = "workspace_shell",
            input = "{}",
            approvalState = ToolApprovalState.Pending,
        )
        val conversation = conversationOf(
            UIMessage.user("run it").toMessageNode(),
            UIMessage(role = MessageRole.ASSISTANT, parts = listOf(approved, pending)).toMessageNode(),
        )

        val tools = conversation.cancelInterruptedTools()!!.currentMessages.last().getTools()

        assertTrue(tools.all { it.isExecuted })
        assertTrue(tools.all { (it.output.single() as UIMessagePart.Text).text.contains("not_started") })
    }

    @Test
    fun `nothing to cancel returns null`() {
        val conversation =
            conversationOf(UIMessage.user("hi").toMessageNode(), UIMessage.assistant("done").toMessageNode())

        assertNull(conversation.cancelInterruptedTools())
        assertNull(Conversation.ofId(Uuid.random()).cancelInterruptedTools())
    }

    @Test
    fun `updating status changes only the matching message`() {
        val failed = UIMessage.assistant("partial")
        val other = UIMessage.assistant("other")
        val conversation = conversationOf(
            MessageNode(messages = listOf(failed, other), selectIndex = 0),
        )

        val updated = conversation.updateMessageStatus(failed.id, MessageStatus.FAILED)!!

        assertEquals(MessageStatus.FAILED, updated.messageNodes.single().messages[0].status)
        assertEquals(MessageStatus.COMPLETE, updated.messageNodes.single().messages[1].status)
    }

    @Test
    fun `updating status returns null when nothing changes`() {
        val message = UIMessage.assistant("done")
        val conversation = conversationOf(message.toMessageNode())

        assertNull(conversation.updateMessageStatus(Uuid.random(), MessageStatus.FAILED))
        assertNull(conversation.updateMessageStatus(message.id, MessageStatus.COMPLETE))
    }

    private fun conversationOf(vararg nodes: MessageNode) =
        Conversation.ofId(Uuid.random()).copy(messageNodes = nodes.toList())

    private fun toolReply(
        approvalState: ToolApprovalState,
        startedAt: Instant? = null,
    ) = UIMessage(
        role = MessageRole.ASSISTANT,
        parts = listOf(
            UIMessagePart.Tool(
                toolCallId = Uuid.random().toString(),
                toolName = "workspace_shell",
                input = "{}",
                approvalState = approvalState,
                startedAt = startedAt,
            )
        ),
    )
}
