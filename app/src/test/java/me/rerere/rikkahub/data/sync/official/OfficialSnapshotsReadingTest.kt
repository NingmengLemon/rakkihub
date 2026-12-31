package me.rerere.rikkahub.data.sync.official

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OfficialSnapshotsReadingTest {

    @Test
    fun `known official versions resolve regardless of identity hash`() {
        assertEquals(31, OfficialSnapshots.forReading(31, null)?.version)
        assertEquals(32, OfficialSnapshots.forReading(32, null)?.version)
        assertEquals(32, OfficialSnapshots.forReading(32, "arbitrary-hash")?.version)
    }

    @Test
    fun `own intermediate and current fork versions resolve to official base snapshot when identity matches`() {
        for (version in (OfficialDatabaseSchema.VERSION + 1)..OfficialDatabaseSchema.ROOM_VERSION) {
            val ourIdentity = OfficialDatabaseSchema.KNOWN_OUR_IDENTITIES.getValue(version)
            val snapshot = OfficialSnapshots.forReading(version, ourIdentity)
            assertNotNull("自家 v$version 库应可按官方基线快照读取", snapshot)
            assertEquals(OfficialDatabaseSchema.VERSION, snapshot?.version)
        }
    }

    @Test
    fun `fork-range versions with unknown or missing identity are rejected`() {
        for (version in (OfficialDatabaseSchema.VERSION + 1)..OfficialDatabaseSchema.ROOM_VERSION) {
            assertNull(
                "未知结构的 v$version 库不应误判为自家旧库",
                OfficialSnapshots.forReading(version, "00000000000000000000000000000000"),
            )
            assertNull(
                "缺少指纹的 v$version 库不应误判为自家旧库",
                OfficialSnapshots.forReading(version, null),
            )
        }
    }

    @Test
    fun `out of range versions return null`() {
        assertNull(OfficialSnapshots.forReading(30, null))
        assertNull(
            OfficialSnapshots.forReading(
                OfficialDatabaseSchema.ROOM_VERSION + 1,
                OfficialDatabaseSchema.ROOM_IDENTITY_HASH,
            ),
        )
    }
}
