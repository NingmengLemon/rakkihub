package me.rerere.rikkahub.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import me.rerere.ai.agent.RetryAttempt
import me.rerere.rikkahub.data.model.Conversation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

class RetryAttemptsTest {
    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private fun newSession(id: Uuid, scope: CoroutineScope = newScope()) = ConversationSession(
        id = id,
        initial = Conversation.ofId(id),
        scope = scope,
        store = FakeConversationStore(),
        onIdle = {},
    )

    private fun newManager(scope: CoroutineScope) = ConversationSessionManager(
        scope = scope,
        store = FakeConversationStore(),
        createInitialConversation = { Conversation.ofId(it) },
        onGenerationFinished = { _, _ -> },
    )

    private fun attempt(retry: Int, message: String = "network") = RetryAttempt(
        cause = IOException(message),
        retry = retry,
        maxRetries = 3,
        delay = 1.seconds,
    )

    @Test
    fun `countdown rounds up and clamps at zero`() {
        assertEquals(3L, retryRemainingSeconds(0, 3_000, 0))
        assertEquals(2L, retryRemainingSeconds(0, 3_000, 1_000))
        assertEquals(1L, retryRemainingSeconds(0, 3_000, 2_999))
        assertEquals(0L, retryRemainingSeconds(0, 3_000, 3_000))
        assertEquals(0L, retryRemainingSeconds(0, 3_000, 5_000))
    }

    @Test
    fun `session records and clears retry attempts`() {
        val id = Uuid.random()
        val session = newSession(id)
        val retry = attempt(1)

        session.recordRetryAttempt(retry)

        assertEquals(1, session.retryAttempts.value.size)
        assertEquals(retry, session.retryAttempts.value.single().attempt)
        assertEquals(true, session.retrying.value)
        session.clearRetryAttempts()
        assertTrue(session.retryAttempts.value.isEmpty())
        assertEquals(false, session.retrying.value)
    }

    @Test
    fun `dismissal survives idle session recycling and resets on next retry`() = runBlocking {
        val scope = newScope()
        val manager = newManager(scope)
        try {
            val id = Uuid.random()
            val dismissed = manager.getRetryAttemptsCardDismissedFlow(id)
            manager.dismissRetryAttemptsCard(id)
            assertTrue(dismissed.value)

            val session = manager.acquire(id)
            manager.release(id)
            manager.removeIfIdle(session)
            assertNull(manager.get(id))
            assertTrue(dismissed.value)

            val reopened = manager.getOrCreate(id)
            reopened.clearRetryAttempts()
            assertTrue(dismissed.value)
            reopened.recordRetryAttempt(attempt(1, "network again"))
            assertFalse(dismissed.value)
            assertEquals(1, reopened.retryAttempts.value.size)
        } finally {
            manager.cleanup()
            scope.cancel()
        }
    }

    @Test
    fun `dismissal survives a new turn but session replacement clears it`() = runBlocking {
        val scope = newScope()
        val manager = newManager(scope)
        try {
            val id = Uuid.random()
            val session = manager.getOrCreate(id)
            val dismissed = manager.getRetryAttemptsCardDismissedFlow(id)
            manager.dismissRetryAttemptsCard(id)

            session.clearRetryAttempts()
            assertTrue(dismissed.value)

            session.replace(Conversation.ofId(id), existsInDatabase = true) {}
            assertFalse(dismissed.value)
        } finally {
            manager.cleanup()
            scope.cancel()
        }
    }

    @Test
    fun `session keeps the newest twenty attempts`() {
        val id = Uuid.random()
        val session = newSession(id)
        repeat(25) { index ->
            session.recordRetryAttempt(
                RetryAttempt(
                    cause = IOException("network $index"),
                    retry = index + 1,
                    maxRetries = 30,
                    delay = 1.seconds,
                )
            )
        }

        assertEquals(20, session.retryAttempts.value.size)
        assertEquals(6, session.retryAttempts.value.first().attempt.retry)
        assertEquals(25, session.retryAttempts.value.last().attempt.retry)
    }

    @Test
    fun `replace clears attempts and retrying state`() {
        val id = Uuid.random()
        val session = newSession(id)
        session.recordRetryAttempt(attempt(1))

        runBlocking {
            session.replace(Conversation.ofId(id), existsInDatabase = true) {}
        }

        assertTrue(session.retryAttempts.value.isEmpty())
        assertEquals(false, session.retrying.value)
    }
}
