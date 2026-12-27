package me.rerere.rikkahub.ui.pages.chat

import android.app.Application
import android.net.Uri
import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.ThoughtSignatureProtocol
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isEmptyInputMessage
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.ChatDraftStore
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.LiveAttachmentReferences
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.NodeFavoriteTarget
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.model.localFileUrls
import me.rerere.rikkahub.data.repository.FavoriteRepository
import me.rerere.rikkahub.data.model.isAwaitingToolApproval
import me.rerere.rikkahub.service.ChatError
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.service.MessageSaveWarning
import me.rerere.rikkahub.service.RecordedRetryAttempt
import me.rerere.rikkahub.ui.hooks.writeLastConversationId
import me.rerere.rikkahub.utils.base64Decode
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.web.ApiException
import java.util.Locale
import me.rerere.ai.core.ReasoningLevel
import kotlin.uuid.Uuid

private const val TAG = "ChatVM"

/** 输入停顿多久之后写草稿：太短会频繁写盘，太长会让刚打的字在退出时丢 */
private const val DRAFT_SAVE_DELAY = 500L

class ChatVM(
    id: String,
    private val context: Application,
    private val settingsStore: SettingsStore,
    private val chatService: ChatService,
    private val favoriteRepository: FavoriteRepository,
    private val draftStore: ChatDraftStore,
    private val liveReferences: LiveAttachmentReferences,
    private val filesManager: FilesManager,
    private val appScope: AppScope,
) : ViewModel() {
    private val _conversationId: Uuid = Uuid.parse(id)
    val conversation: StateFlow<Conversation> = chatService.getConversationFlow(_conversationId)
    var chatListInitialized by mutableStateOf(false) // 聊天列表是否已经滚动到底部

    // 聊天输入状态 - 保存在 ViewModel 中避免 TransactionTooLargeException
    val inputState = ChatInputState()

    /**
     * 草稿状态。
     *
     * [lastPersistedDraft] 是磁盘上那份，用来跳过「恢复之后又把同样的内容写一遍」；
     * [editDraft] 暂存编辑历史消息之前输入框里的内容，编辑结束后放回去。
     */
    private var lastPersistedDraft: ChatDraftStore.Draft? = null
    private val editDraft = ChatEditDraft()

    // 这个会话已经被删掉了，退出时不能把草稿写回一个不存在的会话
    private var conversationDeleted = false

    // 分享/路由内容只应用一次，并且要等草稿恢复完成；有草稿时草稿优先
    private val draftRestored = CompletableDeferred<Boolean>()
    private var incomingContentHandled = false
    private val draftWriteMutex = Mutex()

    // 异步任务 (从ChatService获取，响应式)
    val conversationJob: StateFlow<Job?> =
        chatService
            .getGenerationJobStateFlow(_conversationId)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val processingStatus: StateFlow<String?> =
        chatService
            .getProcessingStatusFlow(_conversationId)

    val retryAttempts: StateFlow<List<RecordedRetryAttempt>> =
        chatService.getRetryAttemptsFlow(_conversationId)

    val retryAttemptsCardDismissed: StateFlow<Boolean> =
        chatService.getRetryAttemptsCardDismissedFlow(_conversationId)

    val retrying: StateFlow<Boolean> =
        chatService.getRetryingFlow(_conversationId)

    val conversationJobs = chatService
        .getConversationJobs()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    init {
        // 添加对话引用
        chatService.addConversationReference(_conversationId)

        // 初始化对话
        viewModelScope.launch {
            chatService.initializeConversation(_conversationId)
        }

        // 记住对话ID, 方便下次启动恢复
        context.writeLastConversationId(_conversationId)

        // 输入框里的附件要让附件清理看得见：编辑期间也会写盘，防抖窗口内的附件仍靠这里兜住
        viewModelScope.launch {
            snapshotFlow { inputState.messageContent.localFileUrls() }
                .collect { urls -> liveReferences.put(this@ChatVM, urls) }
        }

        // 草稿：先把上次的恢复出来，再开始观察，否则恢复本身会被当成一次「清空」写回去。
        // 编辑历史消息期间也照常写盘（含编辑目标和 parked 原输入），编辑结束由下面那段观察把编辑前的内容放回输入框
        viewModelScope.launch {
            val restored = draftStore.load(_conversationId)
            if (conversationDeleted) {
                // 草稿还没读完会话就被删了，别再回填
                draftRestored.complete(false)
                return@launch
            }
            lastPersistedDraft = restored
            when {
                inputState.isEditing() ->
                    // 输入框被编辑占用：先存着，编辑结束后再放回；磁盘编辑态降级成普通草稿
                    restored?.let { editDraft.restoreAfterEditing(it.withoutEditing()) }

                // 输入框里已经有内容时不覆盖它；分享门控会等这里完成
                !inputState.isEmpty() -> Unit

                restored?.editingMessageId != null -> {
                    val conversation = runCatching { chatService.getConversation(_conversationId) }
                        .getOrNull()
                    if (conversationDeleted) {
                        draftRestored.complete(false)
                        return@launch
                    }
                    if (isEditingDraftStillValid(restored, conversation)) {
                        inputState.restoreEditing(restored)
                        restored.parked?.let { editDraft.restoreAfterEditing(it) }
                    } else {
                        // 原消息已删、原地被改或不再是选中分支：退出编辑，只保留文字与新附件
                        applyDraftToInput(restored.withoutEditing())
                    }
                }

                restored?.parked != null -> applyDraftToInput(restored.parked)

                else -> restored?.let(::applyDraftToInput)
            }
            draftRestored.complete(restored != null)
            // 恢复完成后再观察编辑结束，否则初始的 false 会把还没加载的草稿文件当成一次清空
            launch {
                // 编辑结束（发送、长按发送、取消）都要把输入框还给用户，不能等防抖
                snapshotFlow { inputState.isEditing() }
                    .distinctUntilChanged()
                    .collect { editing ->
                        if (!editing && !conversationDeleted) {
                            val draft = currentDraft()
                            editDraft.finishEditing(draft)?.let {
                                applyDraftToInput(it)
                                viewModelScope.launch { writeDraft(currentDraft()) }
                            } ?: viewModelScope.launch { writeDraft(draft) }
                        }
                    }
            }
            // 编辑期间也要正常写盘，这样进程被杀后能恢复编辑态
            snapshotFlow { currentDraft() }
                .debounce(DRAFT_SAVE_DELAY)
                .collectLatest { draft -> writeDraft(draft) }
        }
    }

    init {
        viewModelScope.launch {
            chatService.conversationDeletedFlow.collect { id ->
                if (id != _conversationId) return@collect
                // 先拦住新的写盘，等正在进行的 save 结束后再删一次，避免它把文件写回来
                conversationDeleted = true
                editDraft.clear()
                // 先清输入再等锁，避免退出恰好插在锁与清输入之间又把旧草稿补写回来
                inputState.clearInput()
                draftWriteMutex.withLock {
                    lastPersistedDraft = null
                    draftStore.delete(_conversationId)
                }
            }
        }
        viewModelScope.launch {
            chatService.conversationRestoredFlow.collect { id ->
                if (id != _conversationId) return@collect
                draftWriteMutex.withLock {
                    conversationDeleted = false
                    lastPersistedDraft = null
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        // 删除后页面继续使用同一个 id 新建会话时，用户新输入的内容要重新允许落盘
        if (conversationDeleted && !inputState.isEmpty()) {
            conversationDeleted = false
            lastPersistedDraft = null
        }
        // 防抖窗口里的最后一行还没落盘，这里补一次；交给 AppScope，别在主线程等 IO
        if (!conversationDeleted) {
            val draft = if (inputState.isEditing()) {
                // 编辑中被销毁：输入框里是编辑内容，草稿里还会带上 parked 的原输入
                currentDraft()
            } else {
                editDraft.draftToPersistOnExit(currentDraft())
            }
            draft.let {
                // onCleared 在主线程上，不能阻塞等 IO；交给进程级 scope 完成补写
                appScope.launch {
                    runCatching { writeDraft(it) }
                        .onFailure { error -> Log.w(TAG, "Failed to persist the chat draft", error) }
                }
            }
        }
        // 移除对话引用与输入框的附件登记
        liveReferences.remove(this)
        chatService.removeConversationReference(_conversationId)
    }

    /**
     * 开始编辑历史消息。
     *
     * 输入框要被编辑内容占用，编辑前的内容先交给 [editDraft]，编辑结束后放回去。
     * 这份内容同时另起一次写盘（不等防抖）：否则还在防抖窗口里的那几行会因为进了编辑而丢掉。
     */
    fun beginEditingMessage(messageId: Uuid, parts: List<UIMessagePart>) {
        if (!inputState.isEditing()) {
            editDraft.beginEditing(currentDraft())
        }
        inputState.editingMessage = messageId
        inputState.setContents(parts)
        // 编辑态和 parked 一起立即落盘，关掉进入编辑到首次防抖之间的进程死亡窗口
        viewModelScope.launch { writeDraft(currentDraft()) }
    }

    private suspend fun writeDraft(draft: ChatDraftStore.Draft) {
        draftWriteMutex.withLock {
            val toPersist = draft.copy(
                parked = editDraft.parkedDraft().takeIf { draft.editingMessageId != null },
            )
            if (conversationDeleted) {
                if (toPersist.isEmpty) return@withLock
                // 删除后用户又输入了内容：页面已经换成同 id 的新会话，可以重新落盘
                conversationDeleted = false
                lastPersistedDraft = null
            }
            if (toPersist == lastPersistedDraft) return@withLock
            try {
                draftStore.save(_conversationId, toPersist)
                lastPersistedDraft = toPersist
            } catch (e: CancellationException) {
                // 取消不是写失败，交给上层按取消处理
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to persist the chat draft", e)
            }
        }
    }

    /** 处理分享/路由带进来的内容；有草稿时整段丢弃，保证每个 VM 只应用一次 */
    fun applyIncomingContent(files: List<Uri>, text: String?) {
        if (incomingContentHandled) return
        incomingContentHandled = true
        if (files.isEmpty() && text.isNullOrEmpty()) return
        viewModelScope.launch {
            if (draftRestored.await()) return@launch
            // 等草稿期间用户已经开始输入时，整段丢弃分享内容
            if (!inputState.isEmpty()) return@launch
            if (files.isNotEmpty()) {
                val parts = withContext(Dispatchers.IO) { createIncomingParts(files) }
                // 拷贝大文件期间用户可能已经开始输入，这时整段丢弃分享内容，不覆盖用户输入
                if (!inputState.isEmpty()) return@launch
                if (parts.isNotEmpty()) inputState.messageContent = parts
            }
            // 分享可以同时带文件和文本，文本不能在设置附件后再判空
            text?.base64Decode()?.takeIf { it.isNotEmpty() }?.let(inputState::setMessageText)
        }
    }

    private suspend fun createIncomingParts(files: List<Uri>): List<UIMessagePart> {
        val localFiles = filesManager.createChatFilesByContents(files)
        val contentTypes = files.map { file -> filesManager.getFileMimeType(file) }
        return buildList {
            localFiles.forEachIndexed { index, file ->
                when {
                    contentTypes.getOrNull(index)?.startsWith("image/") == true ->
                        add(UIMessagePart.Image(url = file.toString()))

                    contentTypes.getOrNull(index)?.startsWith("video/") == true ->
                        add(UIMessagePart.Video(url = file.toString()))

                    contentTypes.getOrNull(index)?.startsWith("audio/") == true ->
                        add(UIMessagePart.Audio(url = file.toString()))
                }
            }
        }
    }

    private fun currentDraft() = inputState.toDraft()

    private fun applyDraftToInput(draft: ChatDraftStore.Draft) {
        inputState.messageContent = draft.parts
        inputState.setMessageText(draft.text)
    }

    // 用户设置
    val settings: StateFlow<Settings> =
        settingsStore.settingsFlow.stateIn(viewModelScope, SharingStarted.Eagerly, Settings.dummy())

    // 流式输出时会话每个 chunk 都在变，助手和模型只取决于下面这几个字段
    private val configuredConversation = conversation.distinctUntilChanged { old, new ->
        old.assistantId == new.assistantId && old.config == new.config
    }

    // 会话视角下的助手：会话开始后，模型、思考级别、搜索等以会话上固定的配置为准
    val assistant: StateFlow<Assistant> = combine(settings, configuredConversation) { settings, conversation ->
        settings.getAssistantOf(conversation)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, settings.value.getAssistantOf(conversation.value))

    // 当前模型
    val currentChatModel: StateFlow<Model?> = combine(settings, configuredConversation) { settings, conversation ->
        settings.getChatModelOf(conversation)
    }.stateIn(viewModelScope, SharingStarted.Lazily, settings.value.getChatModelOf(conversation.value))

    // 错误状态：只留当前会话的错误，别的会话的错误不在这页显示
    val errors: StateFlow<List<ChatError>> = chatService.errors
        .map { errors -> errors.filter { it.conversationId == _conversationId } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun dismissError(id: Uuid) = chatService.dismissError(id)

    fun clearErrors() = chatService.clearErrors(_conversationId)

    // 定期保存警告只关心当前会话；成功保存会在服务里清掉
    val saveWarning: StateFlow<MessageSaveWarning?> = chatService.saveWarnings
        .map { it[_conversationId] }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun dismissSaveWarning() = chatService.dismissSaveWarning(_conversationId)

    fun dismissRetryAttemptsCard() = chatService.dismissRetryAttemptsCard(_conversationId)

    /** 清掉指定会话历史消息里所选协议的思考签名。 */
    fun stripThoughtSignatures(
        conversationId: Uuid,
        protocols: Set<ThoughtSignatureProtocol>,
    ) {
        viewModelScope.launch {
            try {
                chatService.stripThoughtSignatures(conversationId, protocols)
            } catch (e: ApiException) {
                showStopGeneratingFirstError()
            }
        }
    }

    val messageQueue = chatService.getMessageQueueFlow(_conversationId)

    fun removeQueuedMessage(id: Uuid) = chatService.removeQueuedMessage(_conversationId, id)

    fun beginEditQueuedMessage(id: Uuid) = chatService.beginEditQueuedMessage(_conversationId, id)

    fun finishEditQueuedMessage(id: Uuid, parts: List<UIMessagePart>?) =
        chatService.finishEditQueuedMessage(_conversationId, id, parts)

    fun resumeMessageQueue() = chatService.resumeMessageQueue(_conversationId)

    // MCP管理器
    val mcpManager = chatService.mcpManager

    // 更新设置
    fun updateSettings(fn: (Settings) -> Settings): Job {
        return viewModelScope.launch {
            settingsStore.update(fn)
        }
    }

    // 聊天页对助手的修改：新会话直接改助手，会话开始后只改当前会话
    fun updateAssistant(assistant: Assistant) {
        viewModelScope.launch {
            chatService.updateChatAssistant(_conversationId) { assistant }
        }
    }

    // 新会话开始前归入抽屉里选中的文件夹
    suspend fun updateDraftFolder(folderId: Uuid?) {
        chatService.updateDraftConversationFolder(_conversationId, folderId)
    }

    // 设置聊天模型
    fun setChatModel(model: Model) {
        viewModelScope.launch {
            chatService.updateChatAssistant(_conversationId) { it.copy(chatModelId = model.id) }
        }
    }

    // 切换搜索方式
    fun updateSearch(enableWebSearch: Boolean, builtInSearch: Boolean) {
        viewModelScope.launch {
            chatService.updateChatSearch(_conversationId, enableWebSearch, builtInSearch)
        }
    }

    /**
     * 处理消息发送
     *
     * @param content 消息内容
     * @param answer 是否触发消息生成，如果为false，则仅添加消息到消息列表中
     */
    fun handleMessageSend(content: List<UIMessagePart>,answer: Boolean = true) {
        if (content.isEmptyInputMessage()) return

        chatService.sendMessage(_conversationId, content, answer)
    }

    fun handleMessageEdit(parts: List<UIMessagePart>, messageId: Uuid) {
        if (parts.isEmptyInputMessage()) return

        viewModelScope.launch {
            try {
                chatService.editMessage(_conversationId, messageId, parts)
            } catch (e: ApiException) {
                showStopGeneratingFirstError()
            }
        }
    }

    fun handleCompressContext(
        additionalPrompt: String,
        keepRecentMessages: Int,
        modelId: Uuid? = null,
        reasoningLevel: ReasoningLevel? = null,
    ) {
        chatService.startCompression(
            conversationId = _conversationId,
            additionalPrompt = additionalPrompt,
            keepRecentMessages = keepRecentMessages,
            modelId = modelId,
            reasoningLevel = reasoningLevel,
        )
            .onFailure {
                chatService.addError(
                    error = it,
                    conversationId = _conversationId,
                    title = context.getString(R.string.error_title_compress_conversation),
                    persistable = false,
                )
            }
    }

    fun deleteCompressionPair(promptMessageId: Uuid) {
        viewModelScope.launch {
            try {
                chatService.deleteCompressionPair(_conversationId, promptMessageId)
            } catch (e: ApiException) {
                chatService.addError(
                    error = e,
                    conversationId = _conversationId,
                    title = context.getString(R.string.error_title_operation),
                    persistable = false,
                )
            }
        }
    }

    fun handleTruncateHistory(keep: Int): Job {
        return viewModelScope.launch {
            chatService.truncateHistory(_conversationId, keep).onFailure {
                chatService.addError(
                    error = it,
                    conversationId = _conversationId,
                    title = context.getString(R.string.error_title_operation),
                    persistable = false,
                )
            }
        }
    }

    suspend fun forkMessage(message: UIMessage): Conversation? {
        return try {
            chatService.forkConversationAtMessage(_conversationId, message.id)
        } catch (e: ApiException) {
            showStopGeneratingFirstError()
            null
        }
    }

    fun deleteMessage(message: UIMessage) {
        viewModelScope.launch {
            try {
                chatService.deleteMessage(_conversationId, message)
            } catch (e: ApiException) {
                showStopGeneratingFirstError()
            }
        }
    }

    fun showStopGeneratingFirstError() {
        chatService.addError(
            error = IllegalStateException(context.getString(R.string.chat_page_stop_generation_first)),
            conversationId = _conversationId,
            title = context.getString(R.string.error_title_operation),
            persistable = false,
        )
    }

    fun regenerateAtMessage(message: UIMessage) {
        chatService.regenerateAtMessage(_conversationId, message.id)
    }

    fun retryMessageStep(message: UIMessage) {
        chatService.retryMessageStep(_conversationId, message.id)
    }

    fun handleToolApproval(
        toolCallId: String,
        approved: Boolean,
        reason: String = ""
    ) {
        chatService.handleToolApproval(_conversationId, toolCallId, approved, reason)
    }

    fun handleToolAnswer(
        toolCallId: String,
        answer: String,
    ) {
        chatService.handleToolApproval(_conversationId, toolCallId, approved = true, answer = answer)
    }

    fun stopGeneration(expectedJob: Job? = null) {
        viewModelScope.launch {
            chatService.stopGeneration(_conversationId, expectedJob)
        }
    }

    fun updateTitle(title: String) {
        viewModelScope.launch {
            chatService.updateTitle(_conversationId, title)
        }
    }

    fun deleteConversation(conversation: Conversation): Job =
        viewModelScope.launch {
            chatService.deleteConversation(conversation.id)
            // 删会话时 ChatService 已经顺手删了草稿，别在退出时又给它写回去
            if (conversation.id == _conversationId) conversationDeleted = true
        }

    fun updatePinnedStatus(conversation: Conversation) {
        viewModelScope.launch {
            chatService.toggleConversationPinned(conversation.id)
        }
    }

    fun moveConversationToAssistant(conversation: Conversation, targetAssistantId: Uuid) {
        viewModelScope.launch {
            chatService.moveConversationToAssistant(conversation.id, targetAssistantId)
            if (conversation.id == _conversationId) {
                settingsStore.selectAssistant(targetAssistantId)
            }
        }
    }

    fun translateMessage(message: UIMessage, targetLanguage: Locale) {
        chatService.translateMessage(_conversationId, message, targetLanguage)
    }

    fun generateTitle(conversation: Conversation, force: Boolean = false) {
        viewModelScope.launch {
            chatService.generateTitle(conversation.id, force)
        }
    }

    fun clearTranslationField(messageId: Uuid) {
        viewModelScope.launch {
            chatService.clearTranslationField(_conversationId, messageId)
        }
    }

    fun selectMessageNode(nodeId: Uuid, selectIndex: Int) {
        viewModelScope.launch {
            try {
                chatService.selectMessageNode(_conversationId, nodeId, selectIndex)
            } catch (e: ApiException) {
                // 界面上的分支已经过时（比如刚被清理掉），切换不了就算了
                Log.w(TAG, "selectMessageNode: ${e.message}")
            }
        }
    }

    fun updateConversationSystemPrompt(systemPrompt: String?) {
        viewModelScope.launch {
            chatService.updateConversationSystemPrompt(_conversationId, systemPrompt)
        }
    }

    fun updateWorkspaceCwd(workspaceCwd: String?) {
        viewModelScope.launch {
            chatService.updateWorkspaceCwd(_conversationId, workspaceCwd)
        }
    }

    fun toggleMessageFavorite(node: MessageNode) {
        viewModelScope.launch {
            val currentlyFavorited = favoriteRepository.isNodeFavorited(_conversationId, node.id)
            if (currentlyFavorited) {
                favoriteRepository.removeNodeFavorite(_conversationId, node.id)
            } else {
                favoriteRepository.addNodeFavorite(
                    NodeFavoriteTarget(
                        conversationId = _conversationId,
                        conversationTitle = conversation.value.title,
                        nodeId = node.id,
                        node = node
                    )
                )
            }

            chatService.setNodeFavorite(_conversationId, node.id, favorite = !currentlyFavorited)
        }
    }

}
