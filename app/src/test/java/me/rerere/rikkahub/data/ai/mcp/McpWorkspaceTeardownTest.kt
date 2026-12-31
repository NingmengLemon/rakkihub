package me.rerere.rikkahub.data.ai.mcp

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import me.rerere.oauth.OAuthAuthorizationLauncher
import me.rerere.oauth.OAuthHttpClient
import me.rerere.oauth.OAuthLoopbackCallbackServer
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.dao.WorkspaceDAO
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.workspace.RootfsInstaller
import me.rerere.workspace.WorkspaceManager
import me.rerere.workspace.WorkspaceProcess
import me.rerere.workspace.WorkspaceProcessLauncher
import me.rerere.workspace.WorkspaceProcessSpec
import me.rerere.workspace.WorkspaceShellStatus
import me.rerere.workspace.ssh.SshConnectionPool
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.uuid.Uuid

class McpWorkspaceTeardownTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `findStdioServerIdsForWorkspace collects configured and active session bindings and skips rebound servers`() {
        val configuredId = Uuid.parse("00000000-0000-0000-0000-000000000229")
        val sessionOnlyId = Uuid.parse("00000000-0000-0000-0000-000000000230")
        val otherWorkspaceId = Uuid.parse("00000000-0000-0000-0000-000000000231")
        val httpId = Uuid.parse("00000000-0000-0000-0000-000000000232")
        val reboundPreReconcileId = Uuid.parse("00000000-0000-0000-0000-000000000233")

        val found = findStdioServerIdsForWorkspace(
            workspaceId = "ws-target",
            configured = listOf(
                StdioMcpServer(
                    id = configuredId,
                    commonOptions = McpCommonOptions(enable = true, name = "Configured"),
                    workspaceId = "ws-target",
                    command = "node",
                ),
                StdioMcpServer(
                    id = otherWorkspaceId,
                    commonOptions = McpCommonOptions(enable = true, name = "Other"),
                    workspaceId = "ws-other",
                    command = "node",
                ),
                StdioMcpServer(
                    id = reboundPreReconcileId,
                    commonOptions = McpCommonOptions(enable = true, name = "Rebound"),
                    workspaceId = "ws-other",
                    command = "node",
                ),
            ),
            sessionConfigs = listOf(
                sessionOnlyId to McpServerConfig.StdioServer(
                    id = sessionOnlyId,
                    commonOptions = McpCommonOptions(enable = true, name = "Active"),
                    workspaceId = "ws-target",
                    command = "python",
                ),
                reboundPreReconcileId to McpServerConfig.StdioServer(
                    id = reboundPreReconcileId,
                    commonOptions = McpCommonOptions(enable = true, name = "Rebound"),
                    workspaceId = "ws-target",
                    command = "node",
                ),
                httpId to McpServerConfig.StreamableHTTPServer(
                    id = httpId,
                    commonOptions = McpCommonOptions(enable = true, name = "Http"),
                    url = "https://mcp.example/http",
                ),
            ),
        )

        assertEquals(setOf(configuredId, sessionOnlyId), found)
    }

    @Test
    fun `computeStoppedIdsForWorkspace only persists enabled named servers bound to target workspace`() {
        val enabledId = Uuid.parse("00000000-0000-0000-0000-000000000240")
        val disabledId = Uuid.parse("00000000-0000-0000-0000-000000000241")
        val blankNameId = Uuid.parse("00000000-0000-0000-0000-000000000242")
        val reboundId = Uuid.parse("00000000-0000-0000-0000-000000000243")

        val toStop = computeStoppedIdsForWorkspace(
            workspaceId = "ws-1",
            matchingIds = setOf(enabledId, disabledId, blankNameId, reboundId),
            allServers = listOf(
                McpServerConfig.StdioServer(
                    id = enabledId,
                    commonOptions = McpCommonOptions(enable = true, name = "Enabled"),
                    workspaceId = "ws-1",
                    command = "node",
                ),
                McpServerConfig.StdioServer(
                    id = disabledId,
                    commonOptions = McpCommonOptions(enable = false, name = "Disabled"),
                    workspaceId = "ws-1",
                    command = "node",
                ),
                McpServerConfig.StdioServer(
                    id = blankNameId,
                    commonOptions = McpCommonOptions(enable = true, name = "   "),
                    workspaceId = "ws-1",
                    command = "node",
                ),
                McpServerConfig.StdioServer(
                    id = reboundId,
                    commonOptions = McpCommonOptions(enable = true, name = "Rebound"),
                    workspaceId = "ws-2",
                    command = "node",
                ),
            ),
        )

        assertEquals(setOf(enabledId), toStop)
    }

    @Test
    fun `stopServersForWorkspace cancels in-flight connect, awaits termination, and blocks addClient`() = runBlocking {
        val workspaceId = "ws-active"
        val serverId = Uuid.parse("00000000-0000-0000-0000-000000000260")
        val server = StdioMcpServer(
            id = serverId,
            commonOptions = McpCommonOptions(enable = true, name = "LocalTool"),
            workspaceId = workspaceId,
            command = "node",
            startupTimeoutMs = 30_000L,
        )
        val harness = createRegistryHarness(
            workspaceId = workspaceId,
            servers = listOf(server),
            suspendHandshake = true,
        )
        try {
            val connectJob = launch(Dispatchers.IO) {
                harness.registry.addClient(server.toRuntimeConfig())
            }
            assertTrue("Process should have launched", harness.processLaunched.await(5, TimeUnit.SECONDS))

            val stopCompleted = CompletableDeferred<Unit>()
            val stopJob = launch(Dispatchers.IO) {
                harness.registry.stopServersForWorkspace(workspaceId)
                stopCompleted.complete(Unit)
            }

            assertTrue(
                "Termination should start promptly after cancel",
                harness.terminateStarted.await(5, TimeUnit.SECONDS),
            )
            assertFalse("stopServersForWorkspace must wait for terminate to finish", stopCompleted.isCompleted)

            harness.allowTerminateFinish.countDown()
            withTimeout(5_000) {
                stopJob.join()
                connectJob.join()
            }

            assertTrue(harness.terminated.get())
            assertTrue(harness.registry.isManuallyStopped(serverId))
            assertTrue(serverId in harness.settingsStore.settingsFlow.value.stoppedMcpServerIds)

            // 停止后晚到的 addClient 不能再拉起进程
            harness.registry.addClient(server.toRuntimeConfig())
            assertEquals(1, harness.launchCount.get())
        } finally {
            harness.close()
        }
    }

    @Test
    fun `stopServersForWorkspace awaits in-flight removeClient close before returning`() = runBlocking {
        val workspaceId = "ws-removing"
        val serverId = Uuid.parse("00000000-0000-0000-0000-000000000261")
        val server = StdioMcpServer(
            id = serverId,
            commonOptions = McpCommonOptions(enable = true, name = "RemovingTool"),
            workspaceId = workspaceId,
            command = "node",
            startupTimeoutMs = 30_000L,
        )
        val harness = createRegistryHarness(
            workspaceId = workspaceId,
            servers = listOf(server),
            suspendHandshake = false,
        )
        try {
            harness.registry.addClient(server.toRuntimeConfig())
            assertTrue(harness.processLaunched.await(5, TimeUnit.SECONDS))

            // 模拟用户先点停止（走 removeClient），进程还在优雅退出宽限期内
            val removeJob = launch(Dispatchers.IO) {
                harness.registry.removeClient(server.toRuntimeConfig())
            }
            assertTrue(harness.terminateStarted.await(5, TimeUnit.SECONDS))

            val stopCompleted = CompletableDeferred<Unit>()
            val stopJob = launch(Dispatchers.IO) {
                harness.registry.stopServersForWorkspace(workspaceId)
                stopCompleted.complete(Unit)
            }

            // 给协程调度机会，确认 stopServersForWorkspace 仍被阻塞在 removeClient 的关闭上
            Thread.sleep(100)
            assertFalse(
                "stopServersForWorkspace must not return while removeClient is still terminating PRoot",
                stopCompleted.isCompleted,
            )

            harness.allowTerminateFinish.countDown()
            withTimeout(5_000) {
                stopJob.join()
                removeJob.join()
            }
            assertTrue(harness.terminated.get())
        } finally {
            harness.close()
        }
    }

    @Test
    fun `stopServersForWorkspace awaits in-flight reconcile close even after server is deleted from settings`() =
        runBlocking {
            val workspaceId = "ws-deleted-server"
            val serverId = Uuid.parse("00000000-0000-0000-0000-000000000262")
            val server = StdioMcpServer(
                id = serverId,
                commonOptions = McpCommonOptions(enable = true, name = "DeletedTool"),
                workspaceId = workspaceId,
                command = "node",
                startupTimeoutMs = 30_000L,
            )
            val harness = createRegistryHarness(
                workspaceId = workspaceId,
                servers = listOf(server),
                suspendHandshake = false,
            )
            try {
                harness.registry.addClient(server.toRuntimeConfig())
                assertTrue(harness.processLaunched.await(5, TimeUnit.SECONDS))

                // 从设置里删除该 Server 并触发 reconcile 后台关闭
                harness.settingsStore.update { it.copy(stdioMcpServers = emptyList()) }
                harness.registry.reconcile(emptyList())
                assertTrue(harness.terminateStarted.await(5, TimeUnit.SECONDS))

                val stopCompleted = CompletableDeferred<Unit>()
                val stopJob = launch(Dispatchers.IO) {
                    harness.registry.stopServersForWorkspace(workspaceId)
                    stopCompleted.complete(Unit)
                }

                Thread.sleep(100)
                assertFalse(
                    "stopServersForWorkspace must still await reconcile close for deleted server",
                    stopCompleted.isCompleted,
                )

                harness.allowTerminateFinish.countDown()
                withTimeout(5_000) {
                    stopJob.join()
                }
                assertTrue(harness.terminated.get())
            } finally {
                harness.close()
            }
        }

    @Test
    fun `stopServersForWorkspace awaits old workspace process when server is rebound to another workspace`() =
        runBlocking {
            val oldWorkspaceId = "ws-old"
            val newWorkspaceId = "ws-new"
            val serverId = Uuid.parse("00000000-0000-0000-0000-000000000263")
            val oldServer = StdioMcpServer(
                id = serverId,
                commonOptions = McpCommonOptions(enable = true, name = "ReboundTool"),
                workspaceId = oldWorkspaceId,
                command = "node",
                startupTimeoutMs = 30_000L,
            )
            val newServer = oldServer.copy(workspaceId = newWorkspaceId)
            val harness = createRegistryHarness(
                workspaceId = oldWorkspaceId,
                servers = listOf(oldServer),
                suspendHandshake = false,
                extraWorkspaceIds = listOf(newWorkspaceId),
            )
            try {
                harness.registry.addClient(oldServer.toRuntimeConfig())
                assertTrue(harness.processLaunched.await(5, TimeUnit.SECONDS))

                // 改绑到新工作区并触发 reconcile；此时旧工作区的 PRoot 正在 closeSessionResources 内关闭
                harness.settingsStore.update { it.copy(stdioMcpServers = listOf(newServer)) }
                harness.registry.reconcile(listOf(newServer.toRuntimeConfig()))
                assertTrue(harness.terminateStarted.await(5, TimeUnit.SECONDS))

                val stopCompleted = CompletableDeferred<Unit>()
                val stopJob = launch(Dispatchers.IO) {
                    harness.registry.stopServersForWorkspace(oldWorkspaceId)
                    stopCompleted.complete(Unit)
                }

                Thread.sleep(100)
                assertFalse(
                    "stopServersForWorkspace must wait for rebound server's old workspace process",
                    stopCompleted.isCompleted,
                )

                harness.allowTerminateFinish.countDown()
                withTimeout(5_000) {
                    stopJob.join()
                }
                assertTrue(harness.terminated.get())
                // 已改绑到新工作区的 Server 不应被误标为停止
                assertFalse(harness.registry.isManuallyStopped(serverId))
                assertFalse(serverId in harness.settingsStore.settingsFlow.value.stoppedMcpServerIds)
            } finally {
                harness.close()
            }
        }

    @Test
    fun `stopServersForWorkspace catches pre-launch rebound server before launch returns`() = runBlocking {
        val oldWorkspaceId = "ws-prelaunch-old"
        val newWorkspaceId = "ws-prelaunch-new"
        val serverId = Uuid.parse("00000000-0000-0000-0000-000000000264")
        val oldServer = StdioMcpServer(
            id = serverId,
            commonOptions = McpCommonOptions(enable = true, name = "PreLaunchTool"),
            workspaceId = oldWorkspaceId,
            command = "node",
            startupTimeoutMs = 30_000L,
        )
        val newServer = oldServer.copy(workspaceId = newWorkspaceId)
        val launchEntered = CountDownLatch(1)
        val allowLaunchReturn = CountDownLatch(1)
        val harness = createRegistryHarness(
            workspaceId = oldWorkspaceId,
            servers = listOf(oldServer),
            suspendHandshake = false,
            extraWorkspaceIds = listOf(newWorkspaceId),
            onLaunchEnter = { spec ->
                if (spec.root == oldWorkspaceId) {
                    launchEntered.countDown()
                    allowLaunchReturn.await(5, TimeUnit.SECONDS)
                }
            },
        )
        try {
            val connectJob = launch(Dispatchers.IO) {
                harness.registry.addClient(oldServer.toRuntimeConfig())
            }
            assertTrue(launchEntered.await(5, TimeUnit.SECONDS))

            // launch 阻塞期间，reconcile 把 session.config 改绑到新工作区
            harness.settingsStore.update { it.copy(stdioMcpServers = listOf(newServer)) }
            harness.registry.reconcile(listOf(newServer.toRuntimeConfig()))

            val stopCompleted = CompletableDeferred<Unit>()
            val stopJob = launch(Dispatchers.IO) {
                harness.registry.stopServersForWorkspace(oldWorkspaceId)
                stopCompleted.complete(Unit)
            }

            Thread.sleep(100)
            assertFalse(
                "stopServersForWorkspace must wait for in-flight launch on old workspace",
                stopCompleted.isCompleted,
            )

            // 放行 launch 返回后，startStdioProcess 必须立即终止旧进程并通知 stopServersForWorkspace 完成
            allowLaunchReturn.countDown()
            assertTrue(harness.terminateStarted.await(5, TimeUnit.SECONDS))
            harness.allowTerminateFinish.countDown()
            withTimeout(5_000) {
                stopJob.join()
                connectJob.join()
            }
            assertTrue(harness.terminated.get())
            assertFalse(harness.registry.isManuallyStopped(serverId))
            assertFalse(serverId in harness.settingsStore.settingsFlow.value.stoppedMcpServerIds)
        } finally {
            allowLaunchReturn.countDown()
            harness.close()
        }
    }

    @Test
    fun `stopServersForWorkspace closes old process without marking rebound server stopped before reconcile`() =
        runBlocking {
            val oldWorkspaceId = "ws-prereconcile-old"
            val newWorkspaceId = "ws-prereconcile-new"
            val serverId = Uuid.parse("00000000-0000-0000-0000-000000000265")
            val oldServer = StdioMcpServer(
                id = serverId,
                commonOptions = McpCommonOptions(enable = true, name = "PreReconcileTool"),
                workspaceId = oldWorkspaceId,
                command = "node",
                startupTimeoutMs = 30_000L,
            )
            val newServer = oldServer.copy(workspaceId = newWorkspaceId)
            val harness = createRegistryHarness(
                workspaceId = oldWorkspaceId,
                servers = listOf(oldServer),
                suspendHandshake = false,
                extraWorkspaceIds = listOf(newWorkspaceId),
            )
            try {
                harness.registry.addClient(oldServer.toRuntimeConfig())
                assertTrue(harness.processLaunched.await(5, TimeUnit.SECONDS))

                // 设置已经改绑到新工作区，但异步 reconcile 尚未更新运行态 session.config
                harness.settingsStore.update { it.copy(stdioMcpServers = listOf(newServer)) }

                val stopCompleted = CompletableDeferred<Unit>()
                val stopJob = launch(Dispatchers.IO) {
                    harness.registry.stopServersForWorkspace(oldWorkspaceId)
                    stopCompleted.complete(Unit)
                }

                assertTrue(harness.terminateStarted.await(5, TimeUnit.SECONDS))
                assertFalse(stopCompleted.isCompleted)

                harness.allowTerminateFinish.countDown()
                withTimeout(5_000) {
                    stopJob.join()
                }
                assertTrue(harness.terminated.get())
                assertFalse(harness.registry.isManuallyStopped(serverId))
                assertFalse(serverId in harness.settingsStore.settingsFlow.value.stoppedMcpServerIds)
            } finally {
                harness.close()
            }
        }

    @Test
    fun `workspace delete runs teardown before db and disk removal and aborts cleanly on failure`() = runTest {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val workspaceUuid = Uuid.parse("00000000-0000-0000-0000-000000000250")
            val workspaceId = workspaceUuid.toString()
            val dao = FakeWorkspaceDAO()
            val manager = WorkspaceManager(tempFolder.newFolder("workspaces"))
            manager.ensureWorkspace(workspaceId)
            val entity = WorkspaceEntity(
                id = workspaceId,
                name = "TestWS",
                root = workspaceId,
                shellStatus = WorkspaceShellStatus.READY.name,
                createdAt = 1L,
                updatedAt = 1L,
            )
            dao.upsert(entity)

            val settingsStore = SettingsStore(InMemoryPreferencesDataStore(), scope)
            settingsStore.awaitLoaded()
            settingsStore.update { settings ->
                settings.copy(
                    assistants = listOf(Assistant(name = "A", workspaceId = workspaceUuid)),
                )
            }

            // 停服失败时不能半删除数据库或磁盘
            val failingRepo = WorkspaceRepository(
                dao = dao,
                manager = manager,
                rootfsInstaller = RootfsInstaller(manager),
                settingsStore = settingsStore,
                sshPool = SshConnectionPool(),
                withRootfsTeardown = { _, _ -> throw IllegalStateException("teardown boom") },
            )
            try {
                failingRepo.delete(workspaceId)
                fail("Expected teardown error to abort delete")
            } catch (e: IllegalStateException) {
                assertEquals("teardown boom", e.message)
            }
            assertNotNull("DB row must remain intact when teardown fails", dao.getById(workspaceId))
            assertTrue("Disk dir must remain intact when teardown fails", manager.workspaceDir(workspaceId).exists())
            assertEquals(workspaceUuid, settingsStore.settingsFlow.value.assistants.single().workspaceId)

            val events = mutableListOf<String>()
            var dirExistedDuringTeardown = false
            var dbRowDuringTeardown: WorkspaceEntity? = null

            val repo = WorkspaceRepository(
                dao = dao,
                manager = manager,
                rootfsInstaller = RootfsInstaller(manager),
                settingsStore = settingsStore,
                sshPool = SshConnectionPool(),
                withRootfsTeardown = { id, block ->
                    events += "teardown-enter:$id"
                    dirExistedDuringTeardown = manager.workspaceDir(workspaceId).exists()
                    dbRowDuringTeardown = dao.getById(id)
                    block()
                    events += "teardown-exit:$id"
                },
            )

            assertTrue(repo.delete(workspaceId))
            assertEquals(listOf("teardown-enter:$workspaceId", "teardown-exit:$workspaceId"), events)
            assertTrue(
                "Workspace files must still exist until bound MCP teardown completes",
                dirExistedDuringTeardown,
            )
            assertNotNull(
                "DB row should still exist during pre-delete teardown so failure leaves no partial delete",
                dbRowDuringTeardown,
            )
            assertNull("DB row should be deleted after teardown", dao.getById(workspaceId))
            assertFalse(
                "Workspace directory should be removed after teardown",
                manager.workspaceDir(workspaceId).exists(),
            )
            assertNull(settingsStore.settingsFlow.value.assistants.single().workspaceId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `installRootfs marks INSTALLING and invokes teardown before installer runs`() = runTest {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val workspaceId = "ws-reinstall"
            val dao = FakeWorkspaceDAO()
            val manager = WorkspaceManager(tempFolder.newFolder("workspaces-install"))
            manager.ensureWorkspace(workspaceId)
            dao.upsert(
                WorkspaceEntity(
                    id = workspaceId,
                    name = "ReinstallWS",
                    root = workspaceId,
                    shellStatus = WorkspaceShellStatus.READY.name,
                    createdAt = 1L,
                    updatedAt = 1L,
                )
            )
            val settingsStore = SettingsStore(InMemoryPreferencesDataStore(), scope)
            settingsStore.awaitLoaded()

            var statusDuringTeardown: String? = null
            var teardownInvoked = false
            val repo = WorkspaceRepository(
                dao = dao,
                manager = manager,
                rootfsInstaller = RootfsInstaller(manager),
                settingsStore = settingsStore,
                sshPool = SshConnectionPool(),
                withRootfsTeardown = { id, _ ->
                    teardownInvoked = true
                    statusDuringTeardown = dao.getById(id)?.shellStatus
                    throw CancellationException("stop before network download")
                },
            )

            try {
                repo.installRootfs(workspaceId, "https://example.invalid/rootfs.tar.gz")
                fail("Expected teardown cancellation to abort installRootfs")
            } catch (e: CancellationException) {
                assertEquals("stop before network download", e.message)
            }

            assertTrue(teardownInvoked)
            assertEquals(WorkspaceShellStatus.INSTALLING.name, statusDuringTeardown)
            assertEquals(WorkspaceShellStatus.READY.name, dao.getById(workspaceId)?.shellStatus)
        } finally {
            scope.cancel()
        }
    }

    private suspend fun createRegistryHarness(
        workspaceId: String,
        servers: List<StdioMcpServer>,
        suspendHandshake: Boolean,
        extraWorkspaceIds: List<String> = emptyList(),
        onLaunchEnter: (WorkspaceProcessSpec) -> Unit = {},
    ): RegistryHarness {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val settingsStore = SettingsStore(InMemoryPreferencesDataStore(), scope)
        settingsStore.awaitLoaded()
        settingsStore.update { it.copy(stdioMcpServers = servers) }

        val dao = FakeWorkspaceDAO()
        (listOf(workspaceId) + extraWorkspaceIds).forEach { wsId ->
            dao.upsert(
                WorkspaceEntity(
                    id = wsId,
                    name = "TestWS-$wsId",
                    root = wsId,
                    shellStatus = WorkspaceShellStatus.READY.name,
                    createdAt = 1L,
                    updatedAt = 1L,
                )
            )
        }

        val processLaunched = CountDownLatch(1)
        val terminateStarted = CountDownLatch(1)
        val allowTerminateFinish = CountDownLatch(1)
        val terminated = AtomicBoolean(false)
        val launchCount = AtomicInteger(0)
        val pipes = mutableListOf<PipedOutputStream>()
        val processExitLatch = CountDownLatch(1)

        val launcher = object : WorkspaceProcessLauncher {
            override fun launch(spec: WorkspaceProcessSpec): WorkspaceProcess {
                onLaunchEnter(spec)
                launchCount.incrementAndGet()
                val stdoutWrite = PipedOutputStream()
                val stdoutRead = PipedInputStream(stdoutWrite)
                pipes += stdoutWrite
                val stdin = ByteArrayOutputStream()
                val stderr = ByteArrayInputStream(ByteArray(0))
                val alive = AtomicBoolean(true)
                val proc = object : Process() {
                    override fun getOutputStream(): OutputStream = stdin
                    override fun getInputStream(): InputStream = stdoutRead
                    override fun getErrorStream(): InputStream = stderr
                    override fun waitFor(): Int {
                        processExitLatch.await(10, TimeUnit.SECONDS)
                        return 0
                    }

                    override fun exitValue(): Int = 0
                    override fun isAlive(): Boolean = alive.get()
                    override fun destroy() {
                        alive.set(false)
                        processExitLatch.countDown()
                    }
                }
                processLaunched.countDown()
                return WorkspaceProcess(
                    process = proc,
                    stdin = stdin,
                    stdout = stdoutRead,
                    stderr = stderr,
                    terminate = {
                        terminateStarted.countDown()
                        allowTerminateFinish.await(5, TimeUnit.SECONDS)
                        alive.set(false)
                        processExitLatch.countDown()
                        try {
                            stdoutWrite.close()
                        } catch (_: Exception) {
                            // ignore in test teardown
                        }
                        terminated.set(true)
                    },
                )
            }
        }

        val okHttp = OkHttpClient()
        val httpClient = HttpClient(OkHttp) { engine { preconfigured = okHttp } }
        val statusStore = McpStatusStore()
        val oauthCoordinator = McpOAuthCoordinator(
            settingsStore = settingsStore,
            appScope = scope,
            oauthClient = OAuthHttpClient(okHttp),
            discoveryClient = McpOAuthDiscoveryClient(okHttp),
            callbackServer = OAuthLoopbackCallbackServer(port = 0, callbackPath = "/cb"),
            authorizationLauncher = object : OAuthAuthorizationLauncher {
                override fun launch(context: Context, authorizationUrl: String) = Unit
            },
            updateStatus = statusStore::update,
        )
        val registry = McpSessionRegistry(
            settingsStore = settingsStore,
            appScope = scope,
            httpClient = httpClient,
            oauthCoordinator = oauthCoordinator,
            statusStore = statusStore,
            processLauncher = launcher,
            workspaceDao = dao,
            log = { _, _, _ -> },
            connectOverride = { config, _ ->
                if (suspendHandshake) {
                    CompletableDeferred<Unit>().await()
                }
                config
            },
        )
        return RegistryHarness(
            scope = scope,
            httpClient = httpClient,
            settingsStore = settingsStore,
            registry = registry,
            processLaunched = processLaunched,
            terminateStarted = terminateStarted,
            allowTerminateFinish = allowTerminateFinish,
            terminated = terminated,
            launchCount = launchCount,
            pipes = pipes,
            processExitLatch = processExitLatch,
        )
    }

    private class RegistryHarness(
        val scope: CoroutineScope,
        val httpClient: HttpClient,
        val settingsStore: SettingsStore,
        val registry: McpSessionRegistry,
        val processLaunched: CountDownLatch,
        val terminateStarted: CountDownLatch,
        val allowTerminateFinish: CountDownLatch,
        val terminated: AtomicBoolean,
        val launchCount: AtomicInteger,
        val pipes: MutableList<PipedOutputStream>,
        val processExitLatch: CountDownLatch,
    ) {
        fun close() {
            allowTerminateFinish.countDown()
            processExitLatch.countDown()
            pipes.forEach {
                try {
                    it.close()
                } catch (_: Exception) {
                    // ignore in test teardown
                }
            }
            scope.cancel()
            httpClient.close()
        }
    }

    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state.asStateFlow()
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            state.updateAndGet { current -> transform(current) }
    }

    private class FakeWorkspaceDAO : WorkspaceDAO {
        private val items = LinkedHashMap<String, WorkspaceEntity>()
        private val flow = MutableStateFlow<List<WorkspaceEntity>>(emptyList())

        override fun listFlow(): Flow<List<WorkspaceEntity>> = flow.asStateFlow()

        override suspend fun getById(id: String): WorkspaceEntity? = items[id]

        override suspend fun upsert(workspace: WorkspaceEntity) {
            items[workspace.id] = workspace
            flow.value = items.values.toList()
        }

        override suspend fun getAll(): List<WorkspaceEntity> = items.values.toList()

        override suspend fun updateShellStatus(id: String, shellStatus: String, updatedAt: Long): Int {
            val current = items[id] ?: return 0
            items[id] = current.copy(shellStatus = shellStatus, updatedAt = updatedAt)
            flow.value = items.values.toList()
            return 1
        }

        override suspend fun setShellCompatibilityMode(id: String, enabled: Boolean, updatedAt: Long): Int {
            val current = items[id] ?: return 0
            items[id] = current.copy(shellCompatibilityMode = enabled, updatedAt = updatedAt)
            flow.value = items.values.toList()
            return 1
        }

        override suspend fun deleteById(id: String): Int {
            val removed = items.remove(id) ?: return 0
            flow.value = items.values.toList()
            return 1
        }
    }
}
