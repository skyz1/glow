package app.glow

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GattQueueTest {
    private val started = mutableListOf<String>()
    private val queue: GattQueue = GattQueue(onTimeout = { end() })

    private fun end() = queue.end(LampException("closed"))

    private fun TestScope.enqueue(name: String) = async {
        runCatching { queue.run(name, 1_000) { started.add(name) } }
    }

    @Test fun runsOneOperationAtATimeInOrder() = runTest {
        val a = enqueue("a")
        val b = enqueue("b")
        runCurrent()
        assertEquals(listOf("a"), started)

        queue.complete(byteArrayOf(1))
        runCurrent()
        assertEquals(listOf("a", "b"), started)

        queue.complete(byteArrayOf(2))
        assertEquals(1, a.await().getOrThrow().single().toInt())
        assertEquals(2, b.await().getOrThrow().single().toInt())
    }

    @Test fun errorLeavesTheQueueUsable() = runTest {
        val a = enqueue("a")
        val b = enqueue("b")
        runCurrent()
        queue.fail(LampException("status 128", LampError.REFUSED))
        runCurrent()
        queue.complete(byteArrayOf())
        assertEquals(LampError.REFUSED, (a.await().exceptionOrNull() as LampException).error)
        assertTrue(b.await().isSuccess)
    }

    @Test fun timeoutEndsTheConnectionSoLateResultsCannotBeMixedUp() = runTest {
        val a = enqueue("a")
        val b = enqueue("b")
        advanceTimeBy(1_001)
        runCurrent()
        queue.complete(byteArrayOf(1))
        assertTrue(a.await().isFailure)
        assertTrue(b.await().isFailure)
        assertEquals(listOf("a"), started)
        assertTrue(queue.ended)
    }

    @Test fun cancelledCallerStillBlocksTheQueueUntilAndroidAnswers() = runTest {
        val a = launch { queue.run("a", 1_000) { started.add("a") } }
        val b = enqueue("b")
        runCurrent()
        a.cancel()
        runCurrent()
        assertEquals(listOf("a"), started)
        queue.complete(byteArrayOf(1))
        runCurrent()
        assertEquals(listOf("a", "b"), started)
        queue.complete(byteArrayOf(2))
        assertEquals(2, b.await().getOrThrow().single().toInt())
    }
}
