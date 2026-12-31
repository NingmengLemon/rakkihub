package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceTempCleanupGateTest {

    @Test
    fun `await suspends until markCompleted and subsequent awaits return immediately`() = runTest {
        val gate = WorkspaceTempCleanupGate()
        assertFalse(gate.isCompleted)

        val resumed = CompletableDeferred<Unit>()
        val waiter = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.await()
            resumed.complete(Unit)
        }

        assertFalse("Waiter must remain suspended before markCompleted", resumed.isCompleted)

        gate.markCompleted()
        gate.markCompleted() // idempotent
        waiter.join()

        assertTrue(gate.isCompleted)
        assertTrue(resumed.isCompleted)
        gate.await()
    }
}
