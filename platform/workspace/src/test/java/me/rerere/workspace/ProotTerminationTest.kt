package me.rerere.workspace

import org.junit.Assert.assertEquals
import org.junit.Test

class ProotTerminationTest {

    @Test
    fun `exec wrapper signals children first and includes root process`() {
        val targets = selectGracefulSignalTargets(
            tracees = listOf(100, 101, 102),
            rootPid = 100,
            includeRoot = true,
        )

        assertEquals(listOf(101, 102, 100), targets)
    }

    @Test
    fun `exec wrapper signals root when no child processes exist`() {
        val targets = selectGracefulSignalTargets(
            tracees = listOf(100),
            rootPid = 100,
            includeRoot = true,
        )

        assertEquals(listOf(100), targets)
    }

    @Test
    fun `exec wrapper does not signal dead root when only children remain`() {
        val targets = selectGracefulSignalTargets(
            tracees = listOf(101, 102),
            rootPid = 100,
            includeRoot = true,
        )

        assertEquals(listOf(101, 102), targets)
    }

    @Test
    fun `exec wrapper falls back to root when tracees scan is empty`() {
        val targets = selectGracefulSignalTargets(
            tracees = emptyList(),
            rootPid = 100,
            includeRoot = true,
        )

        assertEquals(listOf(100), targets)
    }

    @Test
    fun `shell wrapper excludes root when child processes exist`() {
        val targets = selectGracefulSignalTargets(
            tracees = listOf(100, 101, 102),
            rootPid = 100,
            includeRoot = false,
        )

        assertEquals(listOf(101, 102), targets)
    }

    @Test
    fun `shell wrapper falls back to root when no child processes exist`() {
        val targets = selectGracefulSignalTargets(
            tracees = listOf(100),
            rootPid = 100,
            includeRoot = false,
        )

        assertEquals(listOf(100), targets)
    }
}
