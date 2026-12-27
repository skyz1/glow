package app.glow

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Null fields stay as they are. An empty change only reads the lamp. Brightness 0 switches off, any
 * other brightness switches on, unless [power] is false: then it is the one to switch on with later.
 */
data class LampChange(val power: Boolean? = null, val brightness: Int? = null, val cct: Int? = null) {
    val isEmpty get() = this == LampChange()

    /** [later] wins. */
    operator fun plus(later: LampChange) =
        LampChange(later.power ?: power, later.brightness ?: brightness, later.cct ?: cct)

    fun normalized() = when {
        brightness == null -> this
        brightness <= 0 -> copy(power = false, brightness = null)
        else -> copy(power = power ?: true, brightness = brightness.coerceAtMost(100))
    }.let { it.copy(cct = it.cct?.let(LampProtocol::snapCct)) }

    fun applyTo(state: LampState) =
        LampState(power ?: state.power, brightness ?: state.brightness, cct ?: state.cct)
}

/**
 * [state] includes changes still being sent while [pending]; otherwise it is what the lamp last
 * confirmed, at [confirmedAt] (epoch milliseconds). While off, its brightness is the one the lamp
 * will switch on with. It is null until the first successful read.
 */
data class Lamp(
    val address: String,
    val name: String,
    val room: String,
    val state: LampState?,
    val confirmedAt: Long?,
    val pending: Boolean,
    val error: LampError?,
)

/** What this process knows about a lamp, whether the user has added it or not. */
data class LiveLamp(
    val confirmed: LampState? = null,
    val wanted: LampChange = LampChange(),
    val pending: Boolean = false,
    val error: LampError? = null,
)

/** Single source of truth for app, widgets, tiles and device controls. */
@Singleton
class LampRepository @Inject constructor(
    private val dao: LampDao,
    private val transport: LampTransport,
    private val settings: Settings,
    /** Must be single-threaded; all mutable state here relies on it. */
    private val scope: CoroutineScope,
    private val clock: TimeSource,
) {
    private class Controller(val session: LampSession) {
        /** Changes not yet written. New ones merge in, so a fast slider skips to its latest value. */
        var unsent = LampChange()
        var worker: Job? = null
    }

    private val controllers = mutableMapOf<String, Controller>()
    private val live = MutableStateFlow(emptyMap<String, LiveLamp>())

    val lamps: Flow<List<Lamp>> = combine(dao.all(), live) { saved, live ->
        saved.map { lamp ->
            val now = live[lamp.address] ?: LiveLamp()
            Lamp(
                address = lamp.address,
                name = lamp.name,
                room = lamp.room,
                state = (now.confirmed ?: lamp.state)?.resuming(lamp.resume)?.let(now.wanted::applyTo),
                confirmedAt = lamp.confirmedAt,
                pending = now.pending,
                error = now.error,
            )
        }
    }.distinctUntilChanged()

    /** The latest [lamps], so that a new screen can draw at once. Null until the database is read. */
    val latestLamps = lamps.stateIn(scope, SharingStarted.Eagerly, null)

    /** For lamps that are not added yet; [lamps] covers the others. */
    fun observe(address: String): Flow<LiveLamp> = live.map { it[address] ?: LiveLamp() }.distinctUntilChanged()

    /** Adds a lamp, or renames a known one without losing its state. */
    suspend fun save(address: String, name: String, room: String) {
        val known = dao.get(address) ?: SavedLamp(address, name, room)
        dao.save(known.copy(name = name, room = room))
    }

    suspend fun remove(address: String) {
        dao.delete(address)
        scope.launch {
            controllers.remove(address)?.session?.close()
            live.update { it - address }
        }.join()
    }

    /** Until this returns, the app must not be frozen, or a lamp would stay blocked for other phones. */
    suspend fun awaitDisconnected() = withContext(scope.coroutineContext.minusKey(Job)) {
        controllers.values.toList().forEach {
            it.worker?.join()
            it.session.awaitIdleDisconnect()
        }
    }

    fun refresh(address: String): Job = set(address, LampChange())

    /** Shows the change at once and sends it. The job ends when the lamp confirmed it or it failed. */
    fun set(address: String, change: LampChange): Job = scope.launch {
        val valid = change.normalized()
        val controller = controller(address)
        controller.unsent += valid
        edit(address) { it.copy(wanted = it.wanted + valid, pending = true, error = null) }
        val worker = controller.worker?.takeIf { it.isActive }
            ?: scope.launch { work(address, controller) }.also { controller.worker = it }
        worker.join()
    }

    /** Switches the lamp over and back three times. The job ends with the original state restored. */
    fun blink(address: String): Job = scope.launch {
        val controller = controller(address)
        while (controller.worker?.isActive == true) controller.worker?.join()
        edit(address) { it.copy(pending = true, error = null) }
        // Outside the block, because a retry may find the lamp switched over.
        var original: Boolean? = null
        var done = false
        val worker = scope.launch {
            work(address, controller) { link ->
                if (!done) {
                    val power = original ?: readState(link).power.also { original = it }
                    repeat(3) {
                        link.write(LampProtocol.POWER, LampProtocol.encodePower(!power))
                        delay(BLINK_INTERVAL)
                        link.write(LampProtocol.POWER, LampProtocol.encodePower(power))
                        delay(BLINK_INTERVAL)
                    }
                    done = true
                }
            }
        }
        controller.worker = worker
        worker.join()
    }

    private fun controller(address: String) = controllers.getOrPut(address) {
        Controller(LampSession(address, transport, settings, scope, clock))
    }

    /** Runs [first], sends what is unsent and reads the result back. */
    private suspend fun work(address: String, controller: Controller, first: suspend (LampLink) -> Unit = {}) {
        if (live.value[address]?.confirmed == null) {
            val saved = dao.get(address)?.state
            edit(address) { it.copy(confirmed = saved) }
        }
        var error: LampError? = null
        try {
            do {
                val state = controller.session.use { link ->
                    first(link)
                    sendAll(address, controller, link)
                    readState(link)
                }
                if (state.on) dao.setResume(address, null)
                edit(address) { it.copy(confirmed = state, wanted = controller.unsent) }
                dao.saveState(address, state.power, state.brightness, state.cct, System.currentTimeMillis())
            } while (!controller.unsent.isEmpty)
        } catch (e: LampException) {
            error = e.error
            controller.unsent = LampChange()
        }
        // No suspension from the last check of `unsent` to here, so no change can slip in between.
        edit(address) { it.copy(wanted = LampChange(), pending = false, error = error) }
    }

    private suspend fun sendAll(address: String, controller: Controller, link: LampLink) {
        var switchedOn = false // Saves a write per step while a slider moves.
        while (!controller.unsent.isEmpty) {
            val change = controller.unsent
            controller.unsent = LampChange()
            val started = clock.markNow()
            try {
                if (change.power == false) {
                    // Nothing else, since a light setting might wake the lamp again.
                    send(address, link, LampChange(power = false))
                    change.brightness?.let { dao.setResume(address, it) }
                    switchedOn = false
                } else {
                    // Light settings go out before switching on, to avoid a flash of the old ones.
                    change.cct?.let { send(address, link, LampChange(cct = it)) }
                    val brightness = change.brightness ?: if (change.power == true) resumeBrightness(address) else null
                    brightness?.let { send(address, link, LampChange(brightness = it)) }
                    if (change.power == true && !switchedOn) {
                        send(address, link, LampChange(power = true))
                        switchedOn = true
                    }
                }
            } catch (e: LampException) {
                controller.unsent = change + controller.unsent // For the session's retry.
                throw e
            }
            delay(WRITE_INTERVAL - started.elapsedNow())
        }
    }

    private suspend fun resumeBrightness(address: String): Int? =
        dao.get(address)?.resume ?: FALLBACK_BRIGHTNESS.takeIf { live.value[address]?.confirmed?.brightness == 0 }

    private fun LampState.resuming(resume: Int?) = when {
        on -> this
        resume != null -> copy(brightness = resume)
        brightness == 0 -> copy(power = false, brightness = FALLBACK_BRIGHTNESS)
        else -> this
    }

    private suspend fun send(address: String, link: LampLink, one: LampChange) {
        one.power?.let { link.write(LampProtocol.POWER, LampProtocol.encodePower(it)) }
        one.brightness?.let { link.write(LampProtocol.BRIGHTNESS, LampProtocol.encodeBrightness(it)) }
        one.cct?.let { link.write(LampProtocol.CCT, LampProtocol.encodeCct(it)) }
        edit(address) { it.copy(confirmed = it.confirmed?.let(one::applyTo)) }
    }

    private suspend fun readState(link: LampLink): LampState {
        val power = link.read(LampProtocol.POWER)
        val brightness = link.read(LampProtocol.BRIGHTNESS)
        val cct = LampProtocol.decodeCct(link.read(LampProtocol.CCT))
        if (power.size != 1 || brightness.size != 1 || cct == null) {
            throw LampException("Unexpected answer from the lamp", LampError.REFUSED)
        }
        return LampState(power[0] != 0.toByte(), brightness[0].toInt() and 0xFF, cct)
    }

    private fun edit(address: String, change: (LiveLamp) -> LiveLamp) =
        live.update { it + (address to change(it[address] ?: LiveLamp())) }

    private companion object {
        val WRITE_INTERVAL = 100.milliseconds
        /** For switching on a lamp that another app left at 0 %. */
        const val FALLBACK_BRIGHTNESS = 50
        val BLINK_INTERVAL = 400.milliseconds
    }
}
