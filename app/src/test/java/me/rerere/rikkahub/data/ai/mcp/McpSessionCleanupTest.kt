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
}
