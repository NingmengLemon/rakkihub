package me.rerere.rikkahub.ui.pages.extensions.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WorkspacePreviewGuardTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun buildBaseUrlPreservesDirectoryAndEncodesSpecialChars() {
        assertEquals(
            "https://workspace-preview.invalid/",
            WorkspacePreviewGuard.buildBaseUrl("diagram.svg"),
        )
        assertEquals(
            "https://workspace-preview.invalid/charts/my%20images/",
            WorkspacePreviewGuard.buildBaseUrl("charts/my images/arch.svg"),
        )
        assertEquals(
            "https://workspace-preview.invalid/sub/",
            WorkspacePreviewGuard.buildBaseUrl("../sub/./pic.svg"),
        )
    }

    @Test
    fun resolveStaticAssetAllowsImagesInsideRootAndBlocksTraversalAndExternalHosts() {
        val root = tempFolder.newFolder("workspace_files")
        val sibling = tempFolder.newFolder("workspace_files_secret")
        val nested = File(root, "diagrams").apply { mkdirs() }
        val pic = File(nested, "pic.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val textFile = File(root, "secret.txt").apply { writeText("nope") }
        val outsidePic = File(sibling, "leak.png").apply { writeBytes(byteArrayOf(9)) }

        val allowed = WorkspacePreviewGuard.resolveStaticAsset(
            allowedRootDir = root,
            scheme = "https",
            host = WorkspacePreviewGuard.PREVIEW_HOST,
            decodedPath = "/diagrams/pic.png",
        )
        assertNotNull(allowed)
        assertEquals(pic.canonicalFile, allowed?.file)
        assertEquals("image/png", allowed?.mimeType)

        // 拒绝外部域名、file 协议、路径穿越、非静态资源类型与 null 根目录
        assertNull(
            WorkspacePreviewGuard.resolveStaticAsset(
                allowedRootDir = root,
                scheme = "https",
                host = "attacker.example",
                decodedPath = "/diagrams/pic.png",
            )
        )
        assertNull(
            WorkspacePreviewGuard.resolveStaticAsset(
                allowedRootDir = root,
                scheme = "file",
                host = "",
                decodedPath = pic.absolutePath,
            )
        )
        assertNull(
            WorkspacePreviewGuard.resolveStaticAsset(
                allowedRootDir = root,
                scheme = "https",
                host = WorkspacePreviewGuard.PREVIEW_HOST,
                decodedPath = "/../workspace_files_secret/${outsidePic.name}",
            )
        )
        assertNull(
            WorkspacePreviewGuard.resolveStaticAsset(
                allowedRootDir = root,
                scheme = "https",
                host = WorkspacePreviewGuard.PREVIEW_HOST,
                decodedPath = "/${textFile.name}",
            )
        )
        assertNull(
            WorkspacePreviewGuard.resolveStaticAsset(
                allowedRootDir = null,
                scheme = "https",
                host = WorkspacePreviewGuard.PREVIEW_HOST,
                decodedPath = "/diagrams/pic.png",
            )
        )
    }

    @Test
    fun htmlPreviewBlocksFileAndContentSchemesOnly() {
        assertTrue(WorkspacePreviewGuard.isForbiddenHtmlScheme("file"))
        assertTrue(WorkspacePreviewGuard.isForbiddenHtmlScheme("FILE"))
        assertTrue(WorkspacePreviewGuard.isForbiddenHtmlScheme("content"))
        assertFalse(WorkspacePreviewGuard.isForbiddenHtmlScheme("https"))
        assertFalse(WorkspacePreviewGuard.isForbiddenHtmlScheme("data"))
    }
}
