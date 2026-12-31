package me.rerere.rikkahub.ui.pages.backup

import me.rerere.rikkahub.data.sync.BackupProgress
import me.rerere.rikkahub.data.sync.BackupStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupOperationGateTest {

    @Test
    fun `mismatched release does not unlock active operation or clear its progress`() {
        val gate = BackupOperationGate()
        assertTrue(gate.claim(BackupOperation.EXPORT_SELF))
        assertFalse(gate.claim(BackupOperation.WEBDAV_BACKUP))

        val progress = BackupProgress(BackupStage.FILES, done = 3, total = 10)
        gate.setExportProgress(progress)

        assertFalse(gate.release(BackupOperation.WEBDAV_BACKUP))
        assertEquals(BackupOperation.EXPORT_SELF, gate.operation.value)
        assertEquals(progress, gate.exportProgress.value)
    }

    @Test
    fun `matching release unlocks operation and clears export and restore progress`() {
        val gate = BackupOperationGate()
        assertTrue(gate.claim(BackupOperation.IMPORT_SELF))
        gate.setExportProgress(BackupProgress(BackupStage.DATABASE))
        gate.setRestoreProgress(BackupProgress(BackupStage.EXTRACTING, done = 1, total = 5))

        assertTrue(gate.release(BackupOperation.IMPORT_SELF))
        assertNull(gate.operation.value)
        assertNull(gate.exportProgress.value)
        assertNull(gate.restoreProgress.value)
        assertTrue(gate.claim(BackupOperation.WEBDAV_BACKUP))
    }
}
