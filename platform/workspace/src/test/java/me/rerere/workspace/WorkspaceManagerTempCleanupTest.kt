package me.rerere.workspace

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class WorkspaceManagerTempCleanupTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class ToggleableProcess : Process() {
        val alive = AtomicBoolean(true)
        private val stdin = ByteArrayOutputStream()
        private val stdout = ByteArrayInputStream(ByteArray(0))
        private val stderr = ByteArrayInputStream(ByteArray(0))

        override fun getOutputStream(): OutputStream = stdin
        override fun getInputStream(): InputStream = stdout
        override fun getErrorStream(): InputStream = stderr
        override fun waitFor(): Int = 0
        override fun exitValue(): Int = if (alive.get()) throw IllegalThreadStateException("still running") else 0
        override fun isAlive(): Boolean = alive.get()
        override fun destroy() {
            alive.set(false)
        }
    }

    private fun seedTempFiles(manager: WorkspaceManager, root: String): List<File> {
        manager.ensureWorkspace(root)
        val prootTmp = File(manager.tempDir(root), "proot.sock").apply {
            parentFile?.mkdirs()
            writeText("proot")
        }
        val linuxTmp = File(manager.linuxDir(root), "tmp/rikkahub/mcp/server.env").apply {
            parentFile?.mkdirs()
            writeText("KEY=VALUE")
        }
        val varTmp = File(manager.linuxDir(root), "var/tmp/cache.tmp").apply {
            parentFile?.mkdirs()
            writeText("cache")
        }
        return listOf(prootTmp, linuxTmp, varTmp)
    }

    @Test
    fun `cleanupAllTempDirs cleans idle roots while skipping roots with live tracked processes`() {
        val fakeProcess = ToggleableProcess()
        val runner = object : WorkspaceShellRunner {
            override fun execute(context: WorkspaceShellContext): WorkspaceCommandResult = error("not used")
            override fun launchProcess(context: WorkspaceProcessContext): WorkspaceProcess = WorkspaceProcess(
                process = fakeProcess,
                stdin = fakeProcess.outputStream,
                stdout = fakeProcess.inputStream,
                stderr = fakeProcess.errorStream,
                terminate = { fakeProcess.destroy() },
            )
        }
        val manager = WorkspaceManager(tempFolder.newFolder("workspaces"), shellRunner = runner)
        val activeFiles = seedTempFiles(manager, "active-ws")
        val idleFiles = seedTempFiles(manager, "idle-ws")

        val handle = manager.launchProcess(
            "active-ws",
            WorkspaceProcessSpec(root = "active-ws", id = "mcp-1", command = "node"),
        )

        manager.cleanupAllTempDirs()

        assertTrue(manager.isRootBusy("active-ws"))
        activeFiles.forEach { file ->
            assertTrue("Expected live root temp file to remain: ${file.path}", file.exists())
        }
        idleFiles.forEach { file ->
            assertFalse("Expected idle root temp file to be deleted: ${file.path}", file.exists())
        }

        handle.close(graceMillis = 0)
        assertFalse(manager.isRootBusy("active-ws"))

        manager.cleanupAllTempDirs()
        activeFiles.forEach { file ->
            assertFalse("Expected stopped root temp file to be deleted: ${file.path}", file.exists())
        }
    }

    @Test
    fun `cleanupAllTempDirs cleans root once tracked process exits naturally without close`() {
        val fakeProcess = ToggleableProcess()
        val runner = object : WorkspaceShellRunner {
            override fun execute(context: WorkspaceShellContext): WorkspaceCommandResult = error("not used")
            override fun launchProcess(context: WorkspaceProcessContext): WorkspaceProcess = WorkspaceProcess(
                process = fakeProcess,
                stdin = fakeProcess.outputStream,
                stdout = fakeProcess.inputStream,
                stderr = fakeProcess.errorStream,
            )
        }
        val manager = WorkspaceManager(tempFolder.newFolder("workspaces-exit"), shellRunner = runner)
        val files = seedTempFiles(manager, "natural-exit-ws")

        manager.launchProcess(
            "natural-exit-ws",
            WorkspaceProcessSpec(root = "natural-exit-ws", id = "mcp-1", command = "node"),
        )
        fakeProcess.alive.set(false)

        manager.cleanupAllTempDirs()

        assertFalse(manager.isRootBusy("natural-exit-ws"))
        files.forEach { file ->
            assertFalse("Expected exited process root temp file to be deleted: ${file.path}", file.exists())
        }
    }

    @Test
    fun `cleanupAllTempDirs skips root while launchProcess is still creating env files`() {
        val envCreated = CountDownLatch(1)
        val allowFinish = CountDownLatch(1)
        val fakeProcess = ToggleableProcess()
        lateinit var createdEnv: File

        val runner = object : WorkspaceShellRunner {
            override fun execute(context: WorkspaceShellContext): WorkspaceCommandResult = error("not used")
            override fun launchProcess(context: WorkspaceProcessContext): WorkspaceProcess {
                createdEnv = File(context.linuxDir, "tmp/rikkahub/mcp/inflight.env").apply {
                    parentFile?.mkdirs()
                    writeText("TOKEN=1")
                }
                envCreated.countDown()
                assertTrue(allowFinish.await(5, TimeUnit.SECONDS))
                return WorkspaceProcess(
                    process = fakeProcess,
                    stdin = fakeProcess.outputStream,
                    stdout = fakeProcess.inputStream,
                    stderr = fakeProcess.errorStream,
                    terminate = { fakeProcess.destroy() },
                )
            }
        }
        val manager = WorkspaceManager(tempFolder.newFolder("workspaces-inflight"), shellRunner = runner)
        manager.ensureWorkspace("inflight-ws")

        var launched: WorkspaceProcess? = null
        val launchThread = Thread {
            launched = manager.launchProcess(
                "inflight-ws",
                WorkspaceProcessSpec(root = "inflight-ws", id = "mcp-1", command = "node"),
            )
        }.apply { start() }

        assertTrue(envCreated.await(5, TimeUnit.SECONDS))
        manager.cleanupAllTempDirs()
        assertTrue("In-flight launch env file must not be deleted by cleanupAllTempDirs", createdEnv.exists())

        allowFinish.countDown()
        launchThread.join(5_000)
        assertFalse(launchThread.isAlive)
        launched?.close()
    }

    @Test
    fun `cleanupAllTempDirs skips root while executeCommand is in flight`() {
        val commandStarted = CountDownLatch(1)
        val allowFinish = CountDownLatch(1)
        lateinit var tempFile: File

        val runner = object : WorkspaceShellRunner {
            override fun execute(context: WorkspaceShellContext): WorkspaceCommandResult {
                tempFile = File(context.tempDir, "proot-exec.tmp").apply {
                    parentFile?.mkdirs()
                    writeText("running")
                }
                commandStarted.countDown()
                assertTrue(allowFinish.await(5, TimeUnit.SECONDS))
                return WorkspaceCommandResult(exitCode = 0, stdout = "ok", stderr = "")
            }
        }
        val manager = WorkspaceManager(tempFolder.newFolder("workspaces-exec"), shellRunner = runner)
        manager.ensureWorkspace("exec-ws")

        val execThread = Thread {
            manager.executeCommand("exec-ws", "echo ok")
        }.apply { start() }

        assertTrue(commandStarted.await(5, TimeUnit.SECONDS))
        manager.cleanupAllTempDirs()
        assertTrue("In-flight executeCommand temp file must not be deleted", tempFile.exists())

        allowFinish.countDown()
        execThread.join(5_000)
        assertFalse(execThread.isAlive)

        manager.cleanupAllTempDirs()
        assertFalse("Temp file should be deleted after executeCommand completes", tempFile.exists())
    }
}
