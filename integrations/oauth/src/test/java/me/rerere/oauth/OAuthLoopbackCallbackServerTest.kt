package me.rerere.oauth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import kotlin.time.Duration.Companion.seconds

class OAuthLoopbackCallbackServerTest {
    private val httpClient = OkHttpClient()

    @Test
    fun `callback is delivered only to matching state`() = runBlocking {
        val server = OAuthLoopbackCallbackServer()
        val session = server.openSession("expected-state")
        try {
            assertTrue(session.redirectUri.startsWith("http://localhost:"))
            execute("${session.redirectUri}?code=wrong-code&state=wrong-state").use { response ->
                assertEquals(400, response.code)
            }

            val callbackAndClose = async(Dispatchers.IO) {
                session.awaitCallback(2.seconds).also { session.close() }
            }
            withContext(Dispatchers.IO) {
                execute("${session.redirectUri}?code=auth-code&state=expected-state").use { response ->
                    assertEquals(200, response.code)
                    assertTrue(response.body.string().contains("Authorization complete"))
                }
            }

            val callback = callbackAndClose.await()
            assertEquals("auth-code", callback?.code)
            assertEquals("expected-state", callback?.state)
            assertFalse(callback?.error != null)
        } finally {
            session.close()
        }
    }

    @Test
    fun `closing session from cancelled coroutine still stops server and releases port`() = runBlocking {
        val server = OAuthLoopbackCallbackServer()
        val opened = CompletableDeferred<Int>()

        val job = launch(Dispatchers.IO) {
            val session = server.openSession("cancelled-state")
            try {
                opened.complete(URI(session.redirectUri).port)
                CompletableDeferred<Unit>().await()
            } catch (e: CancellationException) {
                // Deliberately omit NonCancellable at the call site to verify close() handles cancellation itself.
                session.close()
                throw e
            }
        }

        val boundPort = opened.await()
        job.cancel()
        job.join()

        // Re-binding the exact same port verifies the previous server actually stopped and released the socket.
        val replacement = OAuthLoopbackCallbackServer(port = boundPort)
        val newSession = replacement.openSession("replacement-state")
        try {
            assertEquals(boundPort, URI(newSession.redirectUri).port)
        } finally {
            newSession.close()
        }

        // Reusing the original server with the same state verifies callbacks and internal server references were reset.
        val reopened = server.openSession("cancelled-state")
        try {
            assertTrue(reopened.redirectUri.startsWith("http://localhost:"))
        } finally {
            reopened.close()
        }
    }

    private fun execute(url: String) = httpClient.newCall(
        Request.Builder()
            .url(url)
            .build()
    ).execute()
}
