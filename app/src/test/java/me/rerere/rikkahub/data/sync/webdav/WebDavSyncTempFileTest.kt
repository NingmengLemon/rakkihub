package me.rerere.rikkahub.data.sync.webdav

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class WebDavSyncTempFileTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `deletes temporary backup zip when upload throws IOException`() = runTest {
        val archive = tempFolder.newFile("backup_failed.zip")
        assertTrue(archive.exists())

        val error = runCatching {
            useTemporaryBackupFile(create = { archive }) {
                throw IOException("network error")
            }
        }.exceptionOrNull()

        assertTrue(error is IOException)
        assertFalse("Temp zip must be deleted on upload failure", archive.exists())
    }

    @Test
    fun `deletes temporary backup zip when upload is cancelled`() = runTest {
        val archive = tempFolder.newFile("backup_cancelled.zip")
        assertTrue(archive.exists())

        val error = runCatching {
            useTemporaryBackupFile(create = { archive }) {
                throw CancellationException("cancelled")
            }
        }.exceptionOrNull()

        assertTrue(error is CancellationException)
        assertFalse("Temp zip must be deleted on cancellation", archive.exists())
    }

    @Test
    fun `deletes temporary backup zip when upload succeeds`() = runTest {
        val archive = tempFolder.newFile("backup_ok.zip")
        assertTrue(archive.exists())

        useTemporaryBackupFile(create = { archive }) { file ->
            assertTrue(file.exists())
        }

        assertFalse("Temp zip must be deleted after upload completes", archive.exists())
    }
}
