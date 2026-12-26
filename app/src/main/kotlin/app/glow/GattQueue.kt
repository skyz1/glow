package app.glow

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Runs one GATT operation at a time, in call order. Not thread-safe: use it from one thread. */
class GattQueue(private val onTimeout: () -> Unit) {
    private val mutex = Mutex()
    private var pending: CompletableDeferred<ByteArray>? = null
    private var endReason: LampException? = null

    val ended get() = endReason != null

    /**
     * Not cancellable, because Android cannot abort a started operation: its late callback would be
     * taken for the result of the next one. For the same reason a timeout must end the connection.
     */
    suspend fun run(name: String, timeoutMs: Long, start: () -> Boolean): ByteArray =
        withContext(NonCancellable) {
            mutex.withLock {
                endReason?.let { throw LampException("$name: ${it.message}", it.error) }
                val result = CompletableDeferred<ByteArray>()
                pending = result
                try {
                    if (!start()) throw LampException("Android refused to start it")
                    withTimeout(timeoutMs) { result.await() }
                } catch (_: TimeoutCancellationException) {
                    onTimeout()
                    throw LampException("$name: timed out after $timeoutMs ms")
                } catch (e: LampException) {
                    throw LampException("$name: ${e.message}", e.error)
                } finally {
                    pending = null
                }
            }
        }

    fun complete(value: ByteArray) {
        pending?.complete(value)
    }

    fun fail(reason: LampException) {
        pending?.completeExceptionally(reason)
    }

    /** Fails the running operation and every later one. */
    fun end(reason: LampException) {
        if (endReason != null) return
        endReason = reason
        fail(reason)
    }
}
