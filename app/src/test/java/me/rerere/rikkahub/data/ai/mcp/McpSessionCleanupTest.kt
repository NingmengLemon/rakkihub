package me.rerere.rikkahub.data.ai.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpSessionCleanupTest {

    @Test
    fun `cleanup completes suspending client and process close even when coroutine is cancelled`() = runTest {
        val started = CompletableDeferred<Unit>()
        var clientClosed = false
        var processClosed = false
        var failureCount = 0

        val job = launch {
            try {
                started.complete(Unit)
                CompletableDeferred<Unit>().await()
            } catch (e: CancellationException) {
                closeMcpResourcesNonCancellable(
                    closeClient = {
                        yield()
                        clientClosed = true
                    },
                    onClientCloseFailure = { failureCount++ },
                    closeProcess = {
                        yield()
                        processClosed = true
                    },
                )
                throw e
            }
        }

        started.await()
        job.cancel()
        job.join()

        assertTrue("Cancelled coroutine must still finish suspending client.close()", clientClosed)
        assertTrue("Cancelled coroutine must still finish closing stdio process", processClosed)
        assertEquals(0, failureCount)
    }

    @Test
    fun `process close still runs when client close throws`() = runTest {
        val recorded = mutableListOf<String>()
        var processClosed = false

        closeMcpResourcesNonCancellable(
            closeClient = { throw IllegalStateException("close boom") },
            onClientCloseFailure = { recorded += it.message.orEmpty() },
            closeProcess = { processClosed = true },
        )

        assertEquals(listOf("close boom"), recorded)
        assertTrue(processClosed)
    }

    @Test
    fun `process closes before client and client still closes when process close throws`() = runTest {
        val order = mutableListOf<String>()

        closeMcpResourcesNonCancellable(
            closeClient = { order += "client" },
            closeProcess = { order += "process" },
        )
        assertEquals(listOf("process", "client"), order)

        var clientClosed = false
        try {
            closeMcpResourcesNonCancellable(
                closeClient = { clientClosed = true },
                closeProcess = { throw IllegalStateException("process boom") },
            )
        } catch (e: IllegalStateException) {
            assertEquals("process boom", e.message)
        }
        assertTrue("SDK client must still close when process close throws", clientClosed)
    }
}
