package app.glow

import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Short because the lamp serves one phone at a time, long enough to cover a pause between taps. */
const val IDLE_DISCONNECT_MS = 5_000L
private const val ATTEMPTS = 3
private const val FIRST_BACKOFF_MS = 300L
private const val STRONG_RSSI = -75

/** Opens the connection to one lamp on demand: PIN, retries and idle disconnect. */
class LampSession(
    private val address: String,
    private val transport: LampTransport,
    private val settings: Settings,
    private val scope: CoroutineScope,
    private val clock: TimeSource,
) {
    private val mutex = Mutex()
    private var link: LampLink? = null
    private var idle: Job? = null
    private var strongSignalAt: TimeMark? = null

    /** Runs [block] with an unlocked lamp, again from the start if the connection fails. */
    suspend fun <T> use(block: suspend (LampLink) -> T): T = mutex.withLock {
        idle?.cancel()
        try {
            retrying(block)
        } finally {
            idle = scope.launch {
                delay(IDLE_DISCONNECT_MS)
                mutex.withLock {
                    noteSignal()
                    drop()
                }
            }
        }
    }

    /** Returns once an idle connection has been given up. */
    suspend fun awaitIdleDisconnect() {
        idle?.join()
    }

    suspend fun close() = mutex.withLock { drop() }

    private suspend fun <T> retrying(block: suspend (LampLink) -> T): T {
        var backoff = FIRST_BACKOFF_MS
        var attempt = 1
        while (true) {
            try {
                val current = link?.takeIf { it.isOpen } ?: unlock().also { link = it }
                return block(current)
            } catch (e: LampException) {
                if (e.error == LampError.REFUSED) throw e
                drop()
                val retryable = e.error == LampError.CONNECTION_FAILED || e.error == LampError.DROPPED_BY_LAMP
                if (!retryable || attempt++ == ATTEMPTS) throw e
            }
            delay(backoff)
            backoff *= 2
        }
    }

    private suspend fun unlock(): LampLink {
        val saved = settings.pin(address)
        for (pin in listOf(saved, LampProtocol.FACTORY_PIN).distinct()) {
            val candidate = connect()
            var unlocked = false
            try {
                candidate.write(LampProtocol.PIN, LampProtocol.encodePin(pin))
                candidate.read(LampProtocol.POWER)
                if (pin != saved) settings.setPin(address, pin)
                unlocked = true
                return candidate
            } catch (e: LampException) {
                if (e.error != LampError.REFUSED && e.error != LampError.DROPPED_BY_LAMP) throw e
            } finally {
                if (!unlocked) candidate.close()
            }
            delay(FIRST_BACKOFF_MS)
        }
        throw LampException("No PIN was accepted", LampError.WRONG_PIN)
    }

    private suspend fun connect(): LampLink = try {
        transport.connect(address)
    } catch (e: LampException) {
        if (e.error != LampError.CONNECTION_FAILED || transport.isNearby(address)) throw e
        val strongRecently = strongSignalAt?.let { it.elapsedNow() < 10.minutes } == true
        throw LampException("No signal", if (strongRecently) LampError.NO_POWER else LampError.OUT_OF_RANGE)
    }

    /** Done just before hanging up, where it delays nobody. */
    private suspend fun noteSignal() {
        val open = link?.takeIf { it.isOpen } ?: return
        try {
            strongSignalAt = if (open.rssi() >= STRONG_RSSI) clock.markNow() else null
        } catch (_: LampException) {
            // Only a hint for a later error message.
        }
    }

    private fun drop() {
        link?.close()
        link = null
    }
}
