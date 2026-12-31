package me.rerere.workspace

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.util.concurrent.TimeUnit

private const val KILL_WAIT_MS = 2_000L
private const val KILL_ROUNDS = 10
private const val KILL_ROUND_WAIT_MS = 200L
private const val PID_WAIT_MS = 1_000L

/**
 * 终止 PRoot 及其中运行的所有进程, 阻塞到 PRoot 退出。
 *
 * PRoot 被 SIGKILL 后它跟踪的进程会脱离跟踪继续运行, 所以不能直接 [Process.destroyForcibly];
 * 也不能靠 PRoot 收到 SIGQUIT 后清理: 它从应用进程继承了屏蔽 SIGQUIT 的信号掩码, 信号一直挂起。
 * 做法是在 PRoot 还活着时 SIGKILL 它跟踪的所有进程, 最后一个退出后 PRoot 自己退出;
 * 命令可能正在派生新进程, 所以多扫几轮。
 * [graceMillis] 大于 0 时先发 SIGTERM，留出这段时间让进程正常退出。
 * 前台脚本（[includeRootInGracefulTerm] 为 false）的根进程是外壳 shell，只给其子进程发 SIGTERM，
 * 避免外壳先退触发 `--kill-on-exit` 立刻 SIGKILL 子进程；`exec "$@"` 启动的长期进程
 * （[includeRootInGracefulTerm] 为 true）的根进程就是目标进程本身，必须也收到 SIGTERM。
 *
 * 进程号由 shell 启动时写入 [pidFile] (`$$ $PPID`), 即根进程自身与 PRoot 的进程号。
 */
internal fun terminateProot(
    process: Process,
    pidFile: File,
    graceMillis: Long = 0,
    includeRootInGracefulTerm: Boolean = false,
) {
    val pids = readPids(process, pidFile)
    if (pids == null) {
        process.destroyForcibly()
        process.waitFor(KILL_WAIT_MS, TimeUnit.MILLISECONDS)
        return
    }
    val (shellPid, prootPid) = pids
    if (graceMillis > 0) {
        selectGracefulSignalTargets(
            tracees = traceesOf(prootPid),
            rootPid = shellPid,
            includeRoot = includeRootInGracefulTerm,
        ).forEach { signal(it, OsConstants.SIGTERM) }
        if (process.waitFor(graceMillis, TimeUnit.MILLISECONDS)) return
    }
    repeat(KILL_ROUNDS) {
        traceesOf(prootPid).forEach { signal(it, OsConstants.SIGKILL) }
        if (process.waitFor(KILL_ROUND_WAIT_MS, TimeUnit.MILLISECONDS)) return
    }
    process.destroyForcibly()
    process.waitFor(KILL_WAIT_MS, TimeUnit.MILLISECONDS)
}

/**
 * 计算优雅终止阶段应收到 SIGTERM 的目标进程列表。
 *
 * - [includeRoot] 为 false（外壳 shell 模式）：排除 [rootPid]，仅发给子进程；没有子进程时退回 [rootPid]。
 * - [includeRoot] 为 true（`exec "$@"` 直接进程模式）：先给子进程发 SIGTERM，再给仍在跟踪中的 [rootPid] 发 SIGTERM，
 *   避免主进程在有子进程时收不到 SIGTERM，同时尽量在根进程退出触发 `--kill-on-exit` 前通知子进程。
 */
internal fun selectGracefulSignalTargets(
    tracees: List<Int>,
    rootPid: Int,
    includeRoot: Boolean,
): List<Int> {
    val children = tracees.filter { it != rootPid }
    if (!includeRoot) {
        return children.ifEmpty { listOf(rootPid) }
    }
    val targets = if (rootPid in tracees) children + rootPid else children
    return targets.ifEmpty { listOf(rootPid) }
}

// 刚启动时 shell 可能还没写入进程号, 稍等片刻
private fun readPids(process: Process, pidFile: File): Pair<Int, Int>? {
    val deadline = System.currentTimeMillis() + PID_WAIT_MS
    while (true) {
        val pids = runCatching { pidFile.readText() }.getOrNull()
            ?.trim()
            ?.split(' ')
            ?.mapNotNull { it.toIntOrNull() }
        if (pids != null && pids.size == 2) return pids[0] to pids[1]
        if (!process.isAlive || System.currentTimeMillis() > deadline) return null
        Thread.sleep(50)
    }
}

/** 被 [tracerPid] 跟踪的进程, 即 PRoot 内运行的所有进程 (包括脱离了进程树的守护进程) */
private fun traceesOf(tracerPid: Int): List<Int> =
    File("/proc").listFiles().orEmpty().mapNotNull { dir ->
        val pid = dir.name.toIntOrNull() ?: return@mapNotNull null
        val tracer = runCatching {
            File(dir, "status").useLines { lines ->
                lines.firstOrNull { it.startsWith("TracerPid:") }?.substringAfter(':')?.trim()?.toIntOrNull()
            }
        }.getOrNull()
        pid.takeIf { tracer == tracerPid }
    }

private fun signal(pid: Int, signal: Int) {
    try {
        Os.kill(pid, signal)
    } catch (_: ErrnoException) {
        // 进程已经退出
    }
}
