package me.rerere.rikkahub.ui.pages.extensions.workspace

import me.rerere.workspace.WorkspaceLayout
import me.rerere.workspace.WorkspaceStorageArea
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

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

    @Test
    fun resolveMarkdownImageTargetHandlesRelativeAbsoluteRemoteAndBlockedUrls() {
        val localLayout = WorkspaceLayout(
            workspaceDir = "/workspace",
            writableRoots = listOf("/workspace", "/tmp"),
        )
        val sshLayout = WorkspaceLayout(
            workspaceDir = "/home/ubuntu/repo",
            writableRoots = listOf("/"),
        )

        // Relative paths inside nested docs directory
        assertEquals(
            WorkspaceMarkdownImageTarget.AreaRelative(WorkspaceStorageArea.FILES, "docs/img/arch.png"),
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "./img/arch.png",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "docs/guide.md",
                layout = localLayout,
            ),
        )
        assertEquals(
            WorkspaceMarkdownImageTarget.AreaRelative(WorkspaceStorageArea.FILES, "assets/c++ logo.svg"),
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "../assets/c++%20logo.svg?v=2#light",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "docs/guide.md",
                layout = localLayout,
            ),
        )

        // Workspace absolute paths (local and SSH)
        assertEquals(
            WorkspaceMarkdownImageTarget.AreaRelative(WorkspaceStorageArea.FILES, "charts/plot.webp"),
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "/workspace/charts/plot.webp",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "README.md",
                layout = localLayout,
            ),
        )
        assertEquals(
            WorkspaceMarkdownImageTarget.AreaRelative(WorkspaceStorageArea.FILES, "img/fig.png"),
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "/home/ubuntu/repo/img/fig.png",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "docs/a.md",
                layout = sshLayout,
            ),
        )

        // Remote & data:image URLs pass through unchanged
        assertEquals(
            WorkspaceMarkdownImageTarget.RemoteUrl("https://example.com/a.png?token=1"),
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "https://example.com/a.png?token=1",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "README.md",
                layout = localLayout,
            ),
        )
        assertEquals(
            WorkspaceMarkdownImageTarget.RemoteUrl("https://cdn.example.com/b.jpg"),
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "//cdn.example.com/b.jpg",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "README.md",
                layout = localLayout,
            ),
        )
        assertEquals(
            WorkspaceMarkdownImageTarget.RemoteUrl("data:image/png;base64,AAAA"),
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "data:image/png;base64,AAAA",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "README.md",
                layout = localLayout,
            ),
        )

        // Dangerous schemes, traversal past area root, non-image extensions, and data:text/html are blocked
        assertEquals(
            WorkspaceMarkdownImageTarget.Blocked,
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "file:///data/data/app/files/secret.png",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "README.md",
                layout = localLayout,
            ),
        )
        assertEquals(
            WorkspaceMarkdownImageTarget.Blocked,
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "content://com.example.provider/1",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "README.md",
                layout = localLayout,
            ),
        )
        assertEquals(
            WorkspaceMarkdownImageTarget.Blocked,
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "data:text/html;base64,PHNjcmlwdD4=",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "README.md",
                layout = localLayout,
            ),
        )
        assertEquals(
            WorkspaceMarkdownImageTarget.Blocked,
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "../../outside.png",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "docs/guide.md",
                layout = localLayout,
            ),
        )
        assertEquals(
            WorkspaceMarkdownImageTarget.Blocked,
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "./secret.txt",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "docs/guide.md",
                layout = localLayout,
            ),
        )
        // Absolute path traversal, cross-area access, and invalid UTF-8 percent encoding are blocked
        assertEquals(
            WorkspaceMarkdownImageTarget.Blocked,
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "/workspace/../etc/a.png",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "README.md",
                layout = localLayout,
            ),
        )
        assertEquals(
            WorkspaceMarkdownImageTarget.Blocked,
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "/../../etc/a.png",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "README.md",
                layout = localLayout,
            ),
        )
        assertEquals(
            WorkspaceMarkdownImageTarget.Blocked,
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "/etc/a.png",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "README.md",
                layout = localLayout,
            ),
        )
        assertEquals(
            WorkspaceMarkdownImageTarget.Blocked,
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "./%FF%FE.png",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "README.md",
                layout = localLayout,
            ),
        )
        // Encoded traversal/backslash and LINUX -> FILES cross-area access are blocked
        assertEquals(
            WorkspaceMarkdownImageTarget.Blocked,
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "%2e%2e/outside.png",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "README.md",
                layout = localLayout,
            ),
        )
        assertEquals(
            WorkspaceMarkdownImageTarget.Blocked,
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "img%5ca.png",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "README.md",
                layout = localLayout,
            ),
        )
        assertEquals(
            WorkspaceMarkdownImageTarget.Blocked,
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "img\\a.png",
                area = WorkspaceStorageArea.FILES,
                markdownFilePath = "README.md",
                layout = localLayout,
            ),
        )
        assertEquals(
            WorkspaceMarkdownImageTarget.Blocked,
            WorkspacePreviewGuard.resolveMarkdownImageTarget(
                rawUrl = "/workspace/a.png",
                area = WorkspaceStorageArea.LINUX,
                markdownFilePath = "etc/notes.md",
                layout = localLayout,
            ),
        )
    }

    @Test
    fun boundedOutputStreamRejectsWritesBeyondCap() {
        val backing = ByteArrayOutputStream()
        val bounded = BoundedOutputStream(backing, maxBytes = 4)
        bounded.write(byteArrayOf(1, 2, 3, 4))
        assertEquals(4, backing.size())

        var threwSingle = false
        try {
            bounded.write(5)
        } catch (_: IOException) {
            threwSingle = true
        }
        assertTrue(threwSingle)
        assertEquals(4, backing.size())

        val backing2 = ByteArrayOutputStream()
        val bounded2 = BoundedOutputStream(backing2, maxBytes = 4)
        bounded2.write(byteArrayOf(1, 2), 0, 2)
        var threwSlice = false
        try {
            bounded2.write(byteArrayOf(3, 4, 5), 0, 3)
        } catch (_: IOException) {
            threwSlice = true
        }
        assertTrue(threwSlice)
        assertEquals(2, backing2.size())
    }

    @Test
    fun resolveBoundedImageFileEnforcesRootBoundaryAndExtensionAllowlist() {
        val root = tempFolder.newFolder("md_files")
        val sibling = tempFolder.newFolder("md_files_other")
        val nested = File(root, "img").apply { mkdirs() }
        val pic = File(nested, "ok.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val secret = File(root, "notes.txt").apply { writeText("secret") }
        val outside = File(sibling, "leak.png").apply { writeBytes(byteArrayOf(9)) }

        assertEquals(
            pic.canonicalFile,
            WorkspacePreviewGuard.resolveBoundedImageFile(root, "img/ok.png"),
        )
        assertNull(WorkspacePreviewGuard.resolveBoundedImageFile(root, "../md_files_other/${outside.name}"))
        assertNull(WorkspacePreviewGuard.resolveBoundedImageFile(root, secret.name))
        assertNull(WorkspacePreviewGuard.resolveBoundedImageFile(null, "img/ok.png"))
    }
}
