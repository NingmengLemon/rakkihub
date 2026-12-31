package me.rerere.rikkahub.web.routes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FilesRoutesSecurityTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun resolvePublicFileAllowsWhitelistedFoldersOnly() {
        val filesDir = tempFolder.newFolder("files")
        val uploadFile = File(filesDir, "upload/sample.png").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1, 2))
        }
        val imageFile = File(filesDir, "images/legacy.jpg").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(3, 4))
        }
        val mediaFile = File(filesDir, "media_creation/s1/out.png").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(5, 6))
        }
        File(filesDir, "datastore/settings.preferences_pb").apply {
            parentFile?.mkdirs()
            writeText("secret")
        }
        File(filesDir, "workspaces/w1/files/a.txt").apply {
            parentFile?.mkdirs()
            writeText("workspace")
        }
        File(filesDir, "upload_secret/leak.png").apply {
            parentFile?.mkdirs()
            writeText("sibling")
        }

        assertEquals(uploadFile.canonicalFile, resolvePublicFile(filesDir, "upload/sample.png"))
        assertEquals(imageFile.canonicalFile, resolvePublicFile(filesDir, "images/legacy.jpg"))
        assertEquals(mediaFile.canonicalFile, resolvePublicFile(filesDir, "media_creation/s1/out.png"))

        assertNull(resolvePublicFile(filesDir, "datastore/settings.preferences_pb"))
        assertNull(resolvePublicFile(filesDir, "workspaces/w1/files/a.txt"))
        assertNull(resolvePublicFile(filesDir, "skills/demo/SKILL.md"))
        assertNull(resolvePublicFile(filesDir, "tool_outputs/out.txt"))
        assertNull(resolvePublicFile(filesDir, "upload_secret/leak.png"))
        assertNull(resolvePublicFile(filesDir, "upload/../datastore/settings.preferences_pb"))
        assertNull(resolvePublicFile(filesDir, "upload/./sample.png"))
        assertNull(resolvePublicFile(filesDir, "upload\\sample.png"))
        assertNull(resolvePublicFile(filesDir, "/upload/sample.png"))
        assertNull(resolvePublicFile(filesDir, "upload"))
        assertNull(resolvePublicFile(filesDir, "upload/"))
    }

    @Test
    fun activeDocumentTypesAreFlaggedForAttachmentDisposition() {
        assertTrue(isActiveDocumentType("text/html; charset=utf-8"))
        assertTrue(isActiveDocumentType("image/svg+xml"))
        assertTrue(isActiveDocumentType("application/xhtml+xml"))
        assertTrue(isActiveDocumentType("application/octet-stream", "html"))
        assertTrue(isActiveDocumentType("application/octet-stream", "SVG"))
        assertTrue(isActiveDocumentType("application/octet-stream", "bin", "html"))
        assertTrue(isActiveDocumentType("application/octet-stream", "bin", "SVG"))
        assertFalse(isActiveDocumentType("application/octet-stream", "bin", ""))
        assertFalse(isActiveDocumentType("image/png", "png"))
        assertFalse(isActiveDocumentType("application/pdf", "pdf"))
        assertFalse(isActiveDocumentType("text/plain", "txt"))
        assertNotNull(resolvePublicFile(tempFolder.newFolder("files2"), "upload/doc.pdf"))
    }
}
