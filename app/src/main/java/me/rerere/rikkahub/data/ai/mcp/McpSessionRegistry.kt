package me.rerere.rikkahub.data.ai.mcp

import android.util.Log
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.util.StringValues
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.SseClientTransport
import io.modelcontextprotocol.kotlin.sdk.client.StdioClientTransport
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpClientTransport
import io.modelcontextprotocol.kotlin.sdk.shared.AbstractTransport
import io.modelcontextprotocol.kotlin.sdk.shared.RequestOptions
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.Tool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import kotlinx.serialization.json.JsonObject
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.allMcpServers
import me.rerere.rikkahub.data.db.dao.WorkspaceDAO
import me.rerere.workspace.WorkspaceProcess
import me.rerere.workspace.WorkspaceProcessLauncher
import me.rerere.workspace.WorkspaceProcessSpec
import me.rerere.workspace.WorkspaceShellStatus
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

private const val TAG = "McpSessionRegistry"
private const val MAX_RECONNECT_ATTEMPTS = 5
private const val BASE_RECONNECT_DELAY_MS = 1000L
private const val MAX_RECONNECT_DELAY_MS = 30000L
private const val STABLE_CONNECTION_MS = 60_000L

/** 单个 MCP Server 的全部运行时状态。 */
private class McpSession(initialConfig: McpServerConfig) {
    @Volatile
    var config: McpServerConfig = initialConfig

    @Volatile
    var client: Client? = null

    @Volatile
    var connectedConfig: McpServerConfig? = null

    val lifecycleMutex = Mutex()

    @Volatile
    var connectJob: Job? = null

    var reconnectJob: Job? = null
    var reconnectAttempt: Int = 0
    val process = AtomicReference<WorkspaceProcess?>(null)
    var processExitJob: Job? = null
    var stableResetJob: Job? = null

    fun boundWorkspaceIds(): Set<String> = buildSet {
        (config as? McpServerConfig.StdioServer)?.workspaceId?.takeIf { it.isNotBlank() }?.let(::add)
        (connectedConfig as? McpServerConfig.StdioServer)?.workspaceId?.takeIf { it.isNotBlank() }?.let(::add)
    }
}

private class ClosingEntry(
    val serverId: Uuid,
    val workspaceIds: Set<String>,
    val job: Job,
)

private class TrackedStdioProcess(
    val workspaceId: String,
    val serverId: Uuid,
    val connectJob: Job?,
    val closed: CompletableDeferred<Unit> = CompletableDeferred(),
) {
    @Volatile
    var process: WorkspaceProcess? = null

    @Volatile
    var aborted: Boolean = false
}

private sealed interface ConnectResult {
    data object Success : ConnectResult
    data object Stale : ConnectResult
    data object NeedsAuthorization : ConnectResult
    data object Failed : ConnectResult
}

internal class McpClientUnavailableException(message: String) : IllegalStateException(message)

internal class McpStatusStore {
    private val _status = MutableStateFlow<Map<Uuid, McpStatus>>(emptyMap())
    val status: StateFlow<Map<Uuid, McpStatus>> = _status.asStateFlow()

    fun get(configId: Uuid): Flow<McpStatus> =
        status.map { it[configId] ?: McpStatus.Idle }.distinctUntilChanged()

    fun update(configId: Uuid, status: McpStatus) {
        _status.update { current -> current + (configId to status) }
    }

    fun remove(configId: Uuid) {
        _status.update { current -> current - configId }
    }
}

/**
 * MCP 连接运行时注册表。
 *
 * 每个 serverId 对应一个 [McpSession]，该 Session 的连接、同步、关闭和重连通过同一把 Mutex 串行执行。
 * Client 只有在 connect 与首次工具同步都成功后才对外可见。
 */
internal class McpSessionRegistry(
    private val settingsStore: SettingsStore,
    private val appScope: CoroutineScope,
    private val httpClient: HttpClient,
    private val oauthCoordinator: McpOAuthCoordinator,
    private val statusStore: McpStatusStore,
    private val processLauncher: WorkspaceProcessLauncher,
    private val workspaceDao: WorkspaceDAO,
    private val log: (level: Int, message: String, error: Throwable?) -> Unit = defaultMcpRegistryLog,
    private val connectOverride: (suspend (McpServerConfig, WorkspaceProcess?) -> McpServerConfig)? = null,
) {
    private val sessionTableLock = Any()
    private val sessions = ConcurrentHashMap<Uuid, McpSession>()
    private val closingEntries = ConcurrentHashMap.newKeySet<ClosingEntry>()
    private val liveStdioProcesses = ConcurrentHashMap.newKeySet<TrackedStdioProcess>()
    private val tearingDownWorkspaces = mutableMapOf<String, Int>()
    private val stdioLogs = ConcurrentHashMap<Uuid, StdioLogBuffer>()

    // 用户手动停止或工作区拆解停止的 Server，后续 reconcile 不自动拉起
    private val manuallyStopped = ConcurrentHashMap.newKeySet<Uuid>()

    // 明确由用户主动停止（stopClient / stoppedMcpServerIds）的 Server，避免拆解改绑恢复误清并发 stopClient
    private val userManuallyStopped = ConcurrentHashMap.newKeySet<Uuid>()

    fun getClient(configId: Uuid): Client? = sessions[configId]?.client

    fun getStatus(configId: Uuid): Flow<McpStatus> = statusStore.get(configId)

    fun getStdioLog(configId: Uuid): StateFlow<String> = stdioLogBuffer(configId).text

    fun clearStdioLog(configId: Uuid) {
        stdioLogs[configId]?.clear()
    }

    private fun stdioLogBuffer(configId: Uuid): StdioLogBuffer =
        stdioLogs.getOrPut(configId) { StdioLogBuffer() }

    fun isManuallyStopped(configId: Uuid): Boolean = configId in manuallyStopped

    fun reconcile(configs: List<McpServerConfig>) {
        val enabledConfigs = configs.filter { it.isEligibleForConnection() }
        val enabledIds = enabledConfigs.mapTo(HashSet()) { it.id }
        stdioLogs.keys.removeIf { id -> configs.none { it.id == id } }
        val activeConfigs = synchronized(sessionTableLock) {
            val persistedStopped = settingsStore.settingsFlow.value.stoppedMcpServerIds.intersect(enabledIds)
            manuallyStopped.retainAll(enabledIds)
            manuallyStopped.addAll(persistedStopped)
            userManuallyStopped.retainAll(enabledIds)
            userManuallyStopped.addAll(persistedStopped)
            enabledConfigs
                .filter { it.id !in manuallyStopped }
                .associateBy { it.id }
        }

        (sessions.keys - activeConfigs.keys).forEach { configId ->
            if (detachAndScheduleClose(configId) == null) return@forEach
            oauthCoordinator.forget(configId)
            statusStore.remove(configId)
        }

        activeConfigs.values.forEach { newConfig ->
            val createdAndShouldConnect = synchronized(sessionTableLock) {
                if (isBlockedFromStartingLocked(newConfig)) return@synchronized null
                val existing = sessions[newConfig.id]
                if (existing == null) {
                    val session = McpSession(newConfig)
                    sessions[newConfig.id] = session
                    true
                } else {
                    false
                }
            }
            if (createdAndShouldConnect == null) return@forEach
            if (createdAndShouldConnect) {
                if (shouldReconnectOnReconcile(
                        existingConfig = null,
                        newConfig = newConfig,
                        isAuthorizing = oauthCoordinator.isAuthorizing(newConfig.id),
                    )
                ) {
                    appScope.launch { addClient(newConfig) }
                }
                return@forEach
            }

            val existing = sessions[newConfig.id] ?: return@forEach
            // 地址变了，针对旧地址的授权流程不再有意义
            if (existing.config.serverUrl != newConfig.serverUrl) {
                oauthCoordinator.abortAuthorization(newConfig.id)
            }
            val mustReconnect = shouldReconnectOnReconcile(
                existingConfig = existing.config,
                newConfig = newConfig,
                isAuthorizing = oauthCoordinator.isAuthorizing(newConfig.id),
            )
            existing.config = newConfig
            if (mustReconnect) {
                appScope.launch { addClient(newConfig) }
            }
        }
    }

    suspend fun callTool(serverId: Uuid, toolName: String, args: JsonObject): CallToolResult {
        val session = sessions[serverId]
            ?: throw McpClientUnavailableException("No MCP session for server $serverId")
        val freshConfig = oauthCoordinator.ensureFreshToken(session.config)
        if (!hasSameConnectionParameters(session.connectedConfig, freshConfig)) {
            session.config = freshConfig
            addClient(freshConfig)
        }

        val sdkClient = session.client
            ?: throw McpClientUnavailableException("MCP client $serverId is not connected")
        val config = session.connectedConfig ?: session.config
        log(Log.INFO, "Calling tool $toolName on $serverId (${config.commonOptions.name})", null)
        return try {
            sdkClient.callTool(
                request = CallToolRequest(
                    params = CallToolRequestParams(name = toolName, arguments = args),
                ),
                options = RequestOptions(timeout = 120.seconds),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (oauthCoordinator.needsAuthorization(config, e)) {
                statusStore.update(config.id, McpStatus.NeedsAuthorization())
            }
            throw e
        }
    }

    suspend fun addClient(configInput: McpServerConfig) {
        // SettingsStore 是配置真源。旧任务排队后可能晚于新配置执行，不能再写回旧快照。
        val desiredConfig = settingsStore.settingsFlow.value.allMcpServers().find { it.id == configInput.id }
        if (desiredConfig == null) {
            removeClient(configInput)
            return
        }
        if (!desiredConfig.isEligibleForConnection()) {
            removeClient(desiredConfig)
            return
        }
        val session = synchronized(sessionTableLock) {
            // 手动停止、持久化已停或目标工作区正在停服拆解时，晚到的 addClient / restart 不能再拉起
            if (isBlockedFromStartingLocked(desiredConfig)) {
                null
            } else {
                sessions.computeIfAbsent(desiredConfig.id) { McpSession(desiredConfig) }.also {
                    it.config = desiredConfig
                }
            }
        }
        if (session == null) {
            removeClient(desiredConfig)
            return
        }
        connectSession(
            session = session,
            requestedConfig = desiredConfig,
            cancelPendingReconnect = true,
            forceReconnect = false,
        )
    }

    suspend fun stopClient(config: McpServerConfig) {
        synchronized(sessionTableLock) {
            manuallyStopped += config.id
            userManuallyStopped += config.id
        }
        settingsStore.update { it.copy(stoppedMcpServerIds = it.stoppedMcpServerIds + config.id) }
        removeClient(config)
    }

    suspend fun restartClient(config: McpServerConfig) {
        synchronized(sessionTableLock) {
            manuallyStopped -= config.id
            userManuallyStopped -= config.id
        }
        settingsStore.update { it.copy(stoppedMcpServerIds = it.stoppedMcpServerIds - config.id) }
        removeClient(config)
        addClient(config)
    }

    suspend fun removeClient(config: McpServerConfig) {
        val entry = detachAndScheduleClose(config.id)
        val jobsToAwait = synchronized(sessionTableLock) {
            closingEntries.filter { it.serverId == config.id }.map { it.job }
        }
        oauthCoordinator.forget(config.id)
        withContext(NonCancellable) {
            entry?.job?.join()
            jobsToAwait.forEach { it.join() }
        }
        statusStore.remove(config.id)
    }

    /**
     * 停止绑定到指定工作区的全部 stdio MCP Server，并等待关联进程（含改绑/删除后仍在关闭中的旧进程）
     * 彻底退出后返回。
     */
    suspend fun stopServersForWorkspace(workspaceId: String) {
        withWorkspaceTeardown(workspaceId) {}
    }

    /**
     * 在整个工作区拆解操作 [block]（删除工作区或重装 Rootfs）期间持有 `tearingDownWorkspaces` 门禁：
     * 先停止并等待绑定到 [workspaceId] 的全部 stdio 进程退出，再执行 [block]，直到 [block] 结束才解除门禁。
     */
    suspend fun <T> withWorkspaceTeardown(
        workspaceId: String,
        block: suspend () -> T,
    ): T {
        val newEntries: List<ClosingEntry>
        val jobsToAwait: List<Job>
        val trackedToAwait: List<TrackedStdioProcess>
        val idsToStop: Set<Uuid>
        val newlyMarkedStopped: Set<Uuid>

        synchronized(sessionTableLock) {
            tearingDownWorkspaces[workspaceId] = (tearingDownWorkspaces[workspaceId] ?: 0) + 1
            // 在锁内读取当前配置快照，与 sessions / closingEntries / liveStdioProcesses 保持一致
            val latestSettings = settingsStore.settingsFlow.value
            val configured = latestSettings.stdioMcpServers
            // 仅把当前仍绑定到 workspaceId 的配置与会话标为停止；已改绑到其他工作区的 Server 不误标停止
            idsToStop = findStdioServerIdsForWorkspace(
                workspaceId = workspaceId,
                configured = configured,
                sessionConfigs = sessions.entries.map { (id, session) -> id to session.config },
            )
            newlyMarkedStopped = idsToStop.filterTo(HashSet()) { id ->
                id !in manuallyStopped &&
                    id !in userManuallyStopped &&
                    id !in latestSettings.stoppedMcpServerIds
            }
            if (idsToStop.isNotEmpty()) {
                manuallyStopped += idsToStop
            }
            newEntries = idsToStop.mapNotNull { id ->
                val session = sessions.remove(id) ?: return@mapNotNull null
                registerClosingEntryLocked(id, session)
            }
            jobsToAwait = closingEntries
                .filter { it.serverId in idsToStop || workspaceId in it.workspaceIds }
                .map { it.job }
            trackedToAwait = liveStdioProcesses.filter { it.workspaceId == workspaceId }
            trackedToAwait.forEach { it.aborted = true }
        }

        try {
            if (idsToStop.isNotEmpty() || jobsToAwait.isNotEmpty() || trackedToAwait.isNotEmpty()) {
                newEntries.forEach { it.job.start() }

                withContext(NonCancellable) {
                    val closingServerIds = newEntries.mapTo(HashSet()) { it.serverId }
                    // 对没有对应关闭任务的旧工作区进程（改绑/删除残留等），立即取消握手并触发关闭
                    trackedToAwait.forEach { tracked ->
                        if (tracked.serverId !in closingServerIds) {
                            cancelAndCloseTracked(tracked)
                        }
                    }
                    jobsToAwait.forEach { it.join() }
                    // 兜底：若某个进程仍未退出，主动关闭避免 await 无限挂起
                    trackedToAwait.forEach { tracked ->
                        if (!tracked.closed.isCompleted) {
                            cancelAndCloseTracked(tracked)
                        }
                        tracked.closed.await()
                    }
                    idsToStop.forEach { id ->
                        oauthCoordinator.forget(id)
                        statusStore.remove(id)
                    }
                    if (idsToStop.isNotEmpty()) {
                        settingsStore.update { settings ->
                            val toStop = computeStoppedIdsForWorkspace(
                                workspaceId = workspaceId,
                                matchingIds = idsToStop,
                                allServers = settings.allMcpServers(),
                            )
                            if (toStop.isEmpty()) {
                                settings
                            } else {
                                settings.copy(stoppedMcpServerIds = settings.stoppedMcpServerIds + toStop)
                            }
                        }
                        // 仅恢复“本次停服新标记、在拆解期间改绑至其他工作区、且用户未手动停止”的 Server
                        val reboundConfigs = synchronized(sessionTableLock) {
                            val latestSettings = settingsStore.settingsFlow.value
                            val reboundIds = newlyMarkedStopped.filterTo(HashSet()) { id ->
                                id !in userManuallyStopped &&
                                    id !in latestSettings.stoppedMcpServerIds &&
                                    latestSettings.stdioMcpServers.any { it.id == id && it.workspaceId != workspaceId }
                            }
                            if (reboundIds.isEmpty()) {
                                emptyList()
                            } else {
                                manuallyStopped -= reboundIds
                                val latestById = latestSettings.allMcpServers().associateBy { it.id }
                                reboundIds.mapNotNull { latestById[it] }
                            }
                        }
                        reboundConfigs.forEach { config ->
                            appScope.launch { addClient(config) }
                        }
                    }
                }
            }
            return block()
        } finally {
            synchronized(sessionTableLock) {
                val remaining = (tearingDownWorkspaces[workspaceId] ?: 1) - 1
                if (remaining <= 0) {
                    tearingDownWorkspaces.remove(workspaceId)
                } else {
                    tearingDownWorkspaces[workspaceId] = remaining
                }
            }
        }
    }

    private fun isBlockedFromStartingLocked(config: McpServerConfig): Boolean =
        config.id in manuallyStopped ||
            config.id in settingsStore.settingsFlow.value.stoppedMcpServerIds ||
            isWorkspaceTearingDownLocked(config)

    private fun isWorkspaceTearingDownLocked(config: McpServerConfig): Boolean =
        config is McpServerConfig.StdioServer && (tearingDownWorkspaces[config.workspaceId] ?: 0) > 0

    private fun detachAndScheduleClose(configId: Uuid): ClosingEntry? {
        val entry = synchronized(sessionTableLock) {
            val session = sessions.remove(configId) ?: return null
            registerClosingEntryLocked(configId, session)
        }
        entry.job.start()
        return entry
    }

    private fun registerClosingEntryLocked(configId: Uuid, session: McpSession): ClosingEntry {
        val workspaceIds = session.boundWorkspaceIds()
        lateinit var entry: ClosingEntry
        val job = appScope.launch(start = CoroutineStart.LAZY) {
            session.connectJob?.cancel()
            closeSession(session)
        }
        entry = ClosingEntry(serverId = configId, workspaceIds = workspaceIds, job = job)
        closingEntries.add(entry)
        job.invokeOnCompletion { closingEntries.remove(entry) }
        return entry
    }

    suspend fun syncAll() {
        sessions.values.toList().forEach { session -> syncSession(session) }
    }

    private suspend fun connectSession(
        session: McpSession,
        requestedConfig: McpServerConfig,
        cancelPendingReconnect: Boolean,
        forceReconnect: Boolean,
    ): ConnectResult = withContext(Dispatchers.IO) {
        val currentJob = currentCoroutineContext().job
        session.lifecycleMutex.withLock {
            session.connectJob = currentJob
            try {
                if (sessions[requestedConfig.id] !== session) return@withLock ConnectResult.Stale
                if (synchronized(sessionTableLock) { isBlockedFromStartingLocked(requestedConfig) }) {
                    closeSessionResources(session, session.config.commonOptions.name)
                    return@withLock ConnectResult.Stale
                }
                if (!hasSameConnectionParameters(session.config, requestedConfig)) {
                    return@withLock ConnectResult.Stale
                }

                if (cancelPendingReconnect) {
                    session.reconnectJob?.cancel()
                    session.reconnectJob = null
                    session.stableResetJob?.cancel()
                    session.stableResetJob = null
                    session.reconnectAttempt = 0
                }

                val config = oauthCoordinator.ensureFreshToken(session.config)
                session.config = config
                if (!forceReconnect &&
                    session.client != null &&
                    hasSameConnectionParameters(session.connectedConfig, config)
                ) {
                    return@withLock ConnectResult.Success
                }

                statusStore.update(config.id, McpStatus.Connecting)
                closeSessionResources(session, config.commonOptions.name)

                var sdkClient: Client? = null
                var stdioProcess: WorkspaceProcess? = null

                try {
                    if (config is McpServerConfig.StdioServer) {
                        stdioLogBuffer(config.id).clear()
                        stdioProcess = startStdioProcess(config, currentJob)
                    }
                    val syncedConfig = if (connectOverride != null) {
                        connectOverride.invoke(config, stdioProcess)
                    } else {
                        val client = createSdkClient(config)
                        sdkClient = client
                        val transport = if (config is McpServerConfig.StdioServer) {
                            val started = checkNotNull(stdioProcess)
                            StdioClientTransport(
                                input = started.stdout.asSource().buffered(),
                                output = started.stdin.asSink().buffered(),
                                error = TeeInputStream(started.stderr, stdioLogBuffer(config.id)).asSource().buffered(),
                            )
                        } else {
                            createTransport(config)
                        }
                        installTransportCallbacks(config, client, transport)

                        if (config is McpServerConfig.StdioServer) {
                            withTimeout(config.startupTimeoutMs) { client.connect(transport) }
                        } else {
                            client.connect(transport)
                        }
                        syncTools(session, client, config)
                    }
                    if (sessions[config.id] !== session ||
                        !hasSameConnectionParameters(config, syncedConfig)
                    ) {
                        closeAttempt(sdkClient, stdioProcess, config.commonOptions.name)
                        return@withLock ConnectResult.Stale
                    }

                    session.config = syncedConfig
                    session.connectedConfig = syncedConfig
                    session.client = sdkClient
                    session.process.set(stdioProcess)
                    stdioProcess?.let { watchStdioProcess(session, it, sdkClient, syncedConfig) }
                    if (config is McpServerConfig.StdioServer) {
                        scheduleStableReset(session, sdkClient, syncedConfig.id)
                    } else {
                        session.reconnectAttempt = 0
                    }
                    statusStore.update(config.id, McpStatus.Connected)
                    log(Log.INFO, "Connected MCP server ${config.id} (${config.commonOptions.name})", null)
                    ConnectResult.Success
                } catch (e: TimeoutCancellationException) {
                    closeAttempt(sdkClient, stdioProcess, config.commonOptions.name)
                    log(Log.ERROR, "stdio startup timed out for ${config.id}", e)
                    statusStore.update(
                        config.id,
                        McpStatus.Error(
                            "stdio startup timed out after " +
                                "${(config as? McpServerConfig.StdioServer)?.startupTimeoutMs ?: 0}ms"
                        ),
                    )
                    ConnectResult.Failed
                } catch (e: CancellationException) {
                    closeAttempt(sdkClient, stdioProcess, config.commonOptions.name)
                    throw e
                } catch (e: Exception) {
                    closeAttempt(sdkClient, stdioProcess, config.commonOptions.name)
                    log(Log.ERROR, "Failed to connect MCP server ${config.id}", e)
                    if (oauthCoordinator.needsAuthorization(config, e)) {
                        statusStore.update(config.id, McpStatus.NeedsAuthorization())
                        ConnectResult.NeedsAuthorization
                    } else {
                        statusStore.update(config.id, McpStatus.Error.from(e))
                        ConnectResult.Failed
                    }
                } catch (e: Throwable) {
                    closeAttempt(sdkClient, stdioProcess, config.commonOptions.name)
                    throw e
                }
            } finally {
                if (session.connectJob === currentJob) {
                    session.connectJob = null
                }
            }
        }
    }

    private suspend fun startStdioProcess(
        config: McpServerConfig.StdioServer,
        connectJob: Job,
    ): WorkspaceProcess {
        val tracked = TrackedStdioProcess(
            workspaceId = config.workspaceId,
            serverId = config.id,
            connectJob = connectJob,
        )
        // 在查询工作区与调用阻塞 launch 前就登记到 liveStdioProcesses，关闭全段改绑/拆解竞态窗口
        synchronized(sessionTableLock) {
            if (isBlockedFromStartingLocked(config)) {
                throw CancellationException("Workspace ${config.workspaceId} is tearing down")
            }
            liveStdioProcesses.add(tracked)
        }
        val launched = try {
            val workspace = workspaceDao.getById(config.workspaceId)
                ?: throw IllegalStateException("Workspace not found: ${config.workspaceId}")
            check(workspace.capabilities().rootfs) {
                "Workspace ${workspace.name} does not provide a rootfs"
            }
            check(workspace.shellStatus == WorkspaceShellStatus.READY.name) {
                "Workspace ${workspace.name} is not ready"
            }
            log(Log.INFO, "Starting stdio MCP ${config.id} command=${File(config.command).name}", null)
            processLauncher.launch(
                WorkspaceProcessSpec(
                    root = workspace.root,
                    id = config.id.toString(),
                    command = config.command,
                    args = config.args,
                    env = config.env,
                    cwd = config.cwd,
                    shellCompatibilityMode = workspace.shellCompatibilityMode,
                )
            )
        } catch (e: Throwable) {
            markTrackedStdioClosed(tracked)
            throw e
        }
        val abortedByTeardown = synchronized(sessionTableLock) {
            tracked.process = launched
            tracked.aborted || isBlockedFromStartingLocked(config)
        }
        if (abortedByTeardown) {
            closeStdioProcess(launched)
            throw CancellationException("Workspace ${config.workspaceId} is tearing down")
        }
        return launched
    }

    private fun watchStdioProcess(
        session: McpSession,
        process: WorkspaceProcess,
        client: Client?,
        config: McpServerConfig,
    ) {
        session.processExitJob = appScope.launch(Dispatchers.IO) {
            val exitCode = process.process.waitFor()
            markStdioProcessClosed(process)
            var shouldReconnect = false
            session.lifecycleMutex.withLock {
                if (sessions[config.id] === session &&
                    session.process.compareAndSet(process, null)
                ) {
                    statusStore.update(config.id, McpStatus.Error("stdio process exited: $exitCode"))
                    shouldReconnect = true
                }
            }
            if (shouldReconnect) {
                requestReconnect(config.id, client, retryAfterFailure = true)
            }
        }
    }

    private fun scheduleStableReset(session: McpSession, client: Client?, configId: Uuid) {
        session.stableResetJob?.cancel()
        session.stableResetJob = appScope.launch {
            delay(STABLE_CONNECTION_MS)
            session.lifecycleMutex.withLock {
                if (sessions[configId] === session &&
                    session.client === client &&
                    session.process.get() != null &&
                    statusStore.status.value[configId] == McpStatus.Connected
                ) {
                    session.reconnectAttempt = 0
                }
            }
        }
    }

    private suspend fun closeSessionProcess(session: McpSession) {
        session.processExitJob?.cancel()
        session.processExitJob = null
        closeStdioProcess(session.process.getAndSet(null))
    }

    private suspend fun cancelAndCloseTracked(tracked: TrackedStdioProcess) {
        tracked.connectJob?.cancel()
        tracked.process?.let { proc ->
            withContext(Dispatchers.IO) { closeStdioProcess(proc) }
        }
    }

    private fun closeStdioProcess(process: WorkspaceProcess?) {
        if (process == null) return
        try {
            try {
                process.stdin.close()
            } catch (_: Exception) {
                // 进程可能已先退出导致管道关闭
            }
            process.close(5_000)
        } finally {
            markStdioProcessClosed(process)
        }
    }

    private fun markStdioProcessClosed(process: WorkspaceProcess) {
        synchronized(sessionTableLock) {
            liveStdioProcesses.removeIf { tracked ->
                if (tracked.process === process) {
                    tracked.closed.complete(Unit)
                    true
                } else {
                    false
                }
            }
        }
    }

    private fun markTrackedStdioClosed(tracked: TrackedStdioProcess) {
        synchronized(sessionTableLock) {
            liveStdioProcesses.remove(tracked)
            tracked.closed.complete(Unit)
        }
    }

    private suspend fun syncSession(session: McpSession) {
        val config = session.config
        if (session.client == null) {
            addClient(config)
            return
        }

        var reconnectConfig: McpServerConfig? = null
        withContext(Dispatchers.IO) {
            session.lifecycleMutex.withLock {
                val sdkClient = session.client ?: return@withLock
                val connectedConfig = session.connectedConfig ?: return@withLock
                statusStore.update(config.id, McpStatus.Connecting)
                try {
                    val syncedConfig = syncTools(session, sdkClient, session.config)
                    session.config = syncedConfig
                    if (hasSameConnectionParameters(connectedConfig, syncedConfig)) {
                        session.connectedConfig = syncedConfig
                        statusStore.update(config.id, McpStatus.Connected)
                    } else {
                        reconnectConfig = syncedConfig
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (oauthCoordinator.needsAuthorization(config, e)) {
                        statusStore.update(config.id, McpStatus.NeedsAuthorization())
                    } else {
                        statusStore.update(config.id, McpStatus.Error.from(e))
                    }
                }
            }
        }
        reconnectConfig?.let { addClient(it) }
    }

    private suspend fun syncTools(
        session: McpSession,
        sdkClient: Client,
        connectionConfig: McpServerConfig,
    ): McpServerConfig {
        val serverTools = sdkClient.listTools().tools
        log(Log.INFO, "Synced ${serverTools.size} tools from ${connectionConfig.id}", null)
        var updatedConfig = connectionConfig
        settingsStore.update { old ->
            if (connectionConfig is McpServerConfig.StdioServer) {
                old.copy(
                    stdioMcpServers = old.stdioMcpServers.map { storedConfig ->
                        if (storedConfig.id != connectionConfig.id) return@map storedConfig
                        val tools = mergeTools(storedConfig.commonOptions.tools, serverTools)
                        val updated = storedConfig.copy(
                            commonOptions = storedConfig.commonOptions.copy(tools = tools),
                        )
                        updatedConfig = updated.toRuntimeConfig()
                        updated
                    }
                )
            } else {
                old.copy(
                    mcpServers = old.mcpServers.map { storedConfig ->
                        if (storedConfig.id != connectionConfig.id) return@map storedConfig
                        val tools = mergeTools(storedConfig.commonOptions.tools, serverTools)
                        storedConfig.clone(commonOptions = storedConfig.commonOptions.copy(tools = tools))
                            .also { updatedConfig = it }
                    }
                )
            }
        }
        session.config = updatedConfig
        return updatedConfig
    }

    private fun installTransportCallbacks(
        config: McpServerConfig,
        sdkClient: Client,
        transport: AbstractTransport,
    ) {
        transport.onClose {
            log(Log.INFO, "Transport closed for ${config.id} (${config.commonOptions.name})", null)
            requestReconnect(config.id, sdkClient)
        }
        transport.onError { error ->
            log(Log.ERROR, "Transport error for ${config.id}: ${error.message}", null)
            if (!isSseStreamGiveUpError(error)) requestReconnect(config.id, sdkClient)
        }
    }

    /** 合并重复的 onError/onClose 通知，并保证每个 Session 最多只有一个重连任务。 */
    private fun requestReconnect(
        configId: Uuid,
        sourceClient: Client?,
        retryAfterFailure: Boolean = false,
    ) {
        appScope.launch {
            val session = sessions[configId] ?: return@launch
            session.lifecycleMutex.withLock {
                if (sessions[configId] !== session) return@withLock
                if (sourceClient != null && session.client !== sourceClient) return@withLock
                session.stableResetJob?.cancel()
                session.stableResetJob = null
                if (!retryAfterFailure && statusStore.status.value[configId] != McpStatus.Connected) {
                    return@withLock
                }
                if (session.reconnectJob?.isActive == true) return@withLock

                val attempt = session.reconnectAttempt + 1
                if (attempt > MAX_RECONNECT_ATTEMPTS) {
                    closeSessionResources(session, session.config.commonOptions.name)
                    statusStore.update(configId, McpStatus.Error("连接断开，已达最大重连次数"))
                    return@withLock
                }

                session.reconnectAttempt = attempt
                statusStore.update(configId, McpStatus.Reconnecting(attempt, MAX_RECONNECT_ATTEMPTS))
                session.reconnectJob = appScope.launch {
                    reconnectAfterDelay(session, calculateBackoffDelay(attempt))
                }
            }
        }
    }

    private suspend fun reconnectAfterDelay(session: McpSession, delayMs: Long) {
        val runningJob = currentCoroutineContext().job
        var retry = false
        try {
            delay(delayMs)
            val latestConfig = settingsStore.settingsFlow.value.allMcpServers().find {
                it.id == session.config.id &&
                    it.commonOptions.enable &&
                    it.commonOptions.name.isNotBlank()
            } ?: return
            session.config = latestConfig
            retry = connectSession(
                session = session,
                requestedConfig = latestConfig,
                cancelPendingReconnect = false,
                forceReconnect = true,
            ) == ConnectResult.Failed
        } catch (e: CancellationException) {
            throw e
        } finally {
            withContext(NonCancellable) {
                session.lifecycleMutex.withLock {
                    if (session.reconnectJob === runningJob) session.reconnectJob = null
                }
            }
        }

        if (retry) requestReconnect(session.config.id, sourceClient = null, retryAfterFailure = true)
    }

    private suspend fun closeSession(session: McpSession) = withContext(NonCancellable + Dispatchers.IO) {
        session.lifecycleMutex.withLock {
            session.reconnectJob?.cancel()
            session.reconnectJob = null
            session.stableResetJob?.cancel()
            session.stableResetJob = null
            session.reconnectAttempt = 0
            closeSessionResources(session, session.config.commonOptions.name)
        }
    }

    private suspend fun closeSessionResources(session: McpSession, serverName: String) {
        val sdkClient = session.client
        session.client = null
        session.connectedConfig = null
        closeMcpResourcesNonCancellable(
            closeClient = { sdkClient?.close() },
            onClientCloseFailure = { log(Log.WARN, "Failed to close MCP client $serverName", it) },
            closeProcess = { closeSessionProcess(session) },
        )
    }

    private suspend fun closeAttempt(
        sdkClient: Client?,
        stdioProcess: WorkspaceProcess?,
        serverName: String,
    ) {
        closeMcpResourcesNonCancellable(
            closeClient = { sdkClient?.close() },
            onClientCloseFailure = { log(Log.WARN, "Failed to close MCP client $serverName", it) },
            closeProcess = { closeStdioProcess(stdioProcess) },
        )
    }

    private fun createSdkClient(config: McpServerConfig): Client = Client(
        clientInfo = Implementation(name = config.commonOptions.name, version = "1.0")
    )

    private fun createTransport(config: McpServerConfig): AbstractTransport = when (config) {
        is McpServerConfig.SseTransportServer -> SseClientTransport(
            urlString = config.url,
            client = httpClient,
            requestBuilder = { appendResolvedHeaders(config) },
        )

        is McpServerConfig.StreamableHTTPServer -> StreamableHttpClientTransport(
            url = config.url,
            client = httpClient,
            requestBuilder = { appendResolvedHeaders(config) },
        )

        is McpServerConfig.StdioServer -> error("Stdio transport requires a launched process")
    }

    private fun HttpRequestBuilder.appendResolvedHeaders(config: McpServerConfig) {
        headers.appendAll(StringValues.build {
            config.resolvedHeaders().forEach { (name, value) -> append(name, value) }
        })
    }

    private fun calculateBackoffDelay(attempt: Int): Long {
        val exponentialDelay = BASE_RECONNECT_DELAY_MS * (1L shl (attempt - 1).coerceAtMost(10))
        return exponentialDelay.coerceAtMost(MAX_RECONNECT_DELAY_MS)
    }

    private fun isSseStreamGiveUpError(error: Throwable): Boolean {
        val message = generateSequence(error) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
        return message.contains("Maximum reconnection attempts exceeded", ignoreCase = true)
    }
}

/** 只包含会影响实际连接的字段；工具开关和 Schema 变化不会触发重连。 */
internal data class McpConnectionKey(
    val transportType: String,
    val serverUrl: String,
    val clientName: String,
    val headers: List<Pair<String, String>>,
    val workspaceId: String = "",
    val command: String = "",
    val args: List<String> = emptyList(),
    val env: List<Pair<String, String>> = emptyList(),
    val cwd: String = "",
) {
    override fun toString(): String =
        "McpConnectionKey(transportType=$transportType, clientName=$clientName, " +
            "workspaceId=$workspaceId, command=$command, args=${args.size}, " +
            "envKeys=${env.map { it.first }}, cwd=$cwd)"
}

internal fun McpServerConfig.connectionKey(): McpConnectionKey = McpConnectionKey(
    transportType = when (this) {
        is McpServerConfig.SseTransportServer -> "sse"
        is McpServerConfig.StreamableHTTPServer -> "streamable_http"
        is McpServerConfig.StdioServer -> "stdio"
    },
    serverUrl = serverUrl,
    clientName = commonOptions.name,
    headers = resolvedHeaders(),
    workspaceId = (this as? McpServerConfig.StdioServer)?.workspaceId.orEmpty(),
    command = (this as? McpServerConfig.StdioServer)?.command.orEmpty(),
    args = (this as? McpServerConfig.StdioServer)?.args.orEmpty(),
    env = (this as? McpServerConfig.StdioServer)?.env.orEmpty(),
    cwd = (this as? McpServerConfig.StdioServer)?.cwd.orEmpty(),
)

private fun hasSameConnectionParameters(
    left: McpServerConfig?,
    right: McpServerConfig?,
): Boolean = left != null && right != null && left.connectionKey() == right.connectionKey()

/**
 * reconcile 时决定是否拉起新连接。
 * 授权等待回调期间不触发重连，避免预存 OAuth 元数据时立即重连并覆写 [McpStatus.Authorizing]。
 */
internal fun shouldReconnectOnReconcile(
    existingConfig: McpServerConfig?,
    newConfig: McpServerConfig,
    isAuthorizing: Boolean,
): Boolean {
    if (isAuthorizing) return false
    return existingConfig == null || !hasSameConnectionParameters(existingConfig, newConfig)
}

private fun McpServerConfig.resolvedHeaders(): List<Pair<String, String>> {
    // 设置页“添加请求头”后未填写会留下空名称，OkHttp 会直接抛出 "name is empty"
    val base = commonOptions.headers.filter { it.first.isNotBlank() }
    val token = commonOptions.oauth?.takeIf { it.enabled }?.accessToken
    val hasAuthorization = base.any { it.first.equals("Authorization", ignoreCase = true) }
    return if (!token.isNullOrBlank() && !hasAuthorization) {
        base + ("Authorization" to "Bearer $token")
    } else {
        base
    }
}

private fun mergeTools(storedTools: List<McpTool>, serverTools: List<Tool>): List<McpTool> {
    val toolsByName = storedTools.associateBy { it.name }
    return serverTools.map { serverTool ->
        toolsByName[serverTool.name]?.copy(
            description = serverTool.description,
            inputSchema = serverTool.inputSchema.toSchema(),
        ) ?: McpTool(
            name = serverTool.name,
            description = serverTool.description,
            enable = true,
            inputSchema = serverTool.inputSchema.toSchema(),
        )
    }
}

private val defaultMcpRegistryLog: (Int, String, Throwable?) -> Unit = { level, message, error ->
    when (level) {
        Log.ERROR -> if (error != null) Log.e(TAG, message, error) else Log.e(TAG, message)
        Log.WARN -> if (error != null) Log.w(TAG, message, error) else Log.w(TAG, message)
        else -> Log.i(TAG, message)
    }
}

/**
 * 汇总当前仍绑定到 [workspaceId] 的 stdio MCP Server ID。
 * 若配置中该 Server 已改绑至其他工作区（即便运行态会话尚未 reconcile 切换），不再将其归入停服集合。
 */
internal fun findStdioServerIdsForWorkspace(
    workspaceId: String,
    configured: List<StdioMcpServer>,
    sessionConfigs: List<Pair<Uuid, McpServerConfig>>,
): Set<Uuid> {
    val configuredWorkspaceById = configured.associate { it.id to it.workspaceId }
    return buildSet {
        configured.forEach { server ->
            if (server.workspaceId == workspaceId) add(server.id)
        }
        sessionConfigs.forEach { (id, config) ->
            val configuredWorkspace = configuredWorkspaceById[id]
            if ((configuredWorkspace == null || configuredWorkspace == workspaceId) &&
                config is McpServerConfig.StdioServer &&
                config.workspaceId == workspaceId
            ) {
                add(id)
            }
        }
    }
}

/** 仅对当前仍绑定到 [workspaceId] 且已启用非空的匹配 Server 写入持久化停止标记。 */
internal fun computeStoppedIdsForWorkspace(
    workspaceId: String,
    matchingIds: Set<Uuid>,
    allServers: List<McpServerConfig>,
): Set<Uuid> {
    val enabledBoundIds = allServers
        .filter {
            it is McpServerConfig.StdioServer &&
                it.workspaceId == workspaceId &&
                it.isEligibleForConnection()
        }
        .mapTo(HashSet()) { it.id }
    return matchingIds.intersect(enabledBoundIds)
}

private fun McpServerConfig.isEligibleForConnection(): Boolean =
    commonOptions.enable && commonOptions.name.isNotBlank()

/**
 * 在 [NonCancellable] 中先释放 stdio 进程再关闭 MCP SDK 客户端，避免取消路径上的挂起关闭被提前打断：
 * `StdioClientTransport.close()` 会等待读取 stdout 的阻塞协程退出，若先关客户端再杀进程会相互等待；
 * 同时保证任一方关闭抛错时另一方仍继续执行。
 */
internal suspend fun closeMcpResourcesNonCancellable(
    closeClient: suspend () -> Unit,
    onClientCloseFailure: (Exception) -> Unit = {},
    closeProcess: suspend () -> Unit = {},
) {
    withContext(NonCancellable) {
        try {
            closeProcess()
        } finally {
            try {
                closeClient()
            } catch (e: Exception) {
                onClientCloseFailure(e)
            }
        }
    }
}
