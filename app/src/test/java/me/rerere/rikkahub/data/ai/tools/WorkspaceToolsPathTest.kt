package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.workspace.WorkspaceLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceToolsPathTest {
    private val layout = WorkspaceLayout(
        workspaceDir = "/workspace",
        writableRoots = listOf("/workspace", "/tmp", "/skills"),
    )

    @Test
    fun dotDotTraversalOutsideWritableRootsRequiresApproval() {
        val escapingPaths = listOf(
            "/workspace/../etc/profile",
            "/tmp/../root/.bashrc",
            "/skills/demo/../../etc/passwd",
            "\\workspace\\..\\etc\\profile",
            "/workspace/a/../../upload/secret.txt",
        )
        escapingPaths.forEach { path ->
            val args = buildJsonObject { put("path", path) }
            assertTrue("Expected $path to require approval", args.pathOutsideWritableRoots(layout, "path"))
        }
    }

    @Test
    fun normalizedPathsInsideWritableRootsRemainWritable() {
        val safeArgs = buildJsonObject { put("path", "/workspace/notes/../src/./Main.kt") }
        assertEquals("/workspace/src/Main.kt", safeArgs.absolutePath("path"))
        assertFalse(safeArgs.pathOutsideWritableRoots(layout, "path"))
    }
}
