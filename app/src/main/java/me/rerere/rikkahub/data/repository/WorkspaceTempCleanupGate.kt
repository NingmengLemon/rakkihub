package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.CompletableDeferred

/**
 * 启动阶段工作区临时目录清理的完成屏障。
 *
 * [me.rerere.rikkahub.RikkaHubApp] 在 `cleanupWorkspaceTempDirs()` 收尾时标记完成，
 * [me.rerere.rikkahub.data.ai.mcp.McpManager] 在开始自动拉起 MCP 连接前等待该屏障，
 * 避免冷启动清理误删刚启动的 stdio MCP 临时文件（`.env` / `.pid` / `PROOT_TMP_DIR`）。
 */
class WorkspaceTempCleanupGate {
    private val completed = CompletableDeferred<Unit>()

    val isCompleted: Boolean
        get() = completed.isCompleted

    fun markCompleted() {
        completed.complete(Unit)
    }

    suspend fun await() {
        completed.await()
    }
}
