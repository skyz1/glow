package app.glow

import java.util.UUID
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** A lamp that behaves like the one we measured. */
class FakeLamp(val address: String, var pin: String = LampProtocol.DEFAULT_PIN) {
    var nearby = true
    var rssi = -60
    val values = mutableMapOf(
        LampProtocol.POWER to LampProtocol.encodePower(true),
        LampProtocol.BRIGHTNESS to LampProtocol.encodeBrightness(10),
        LampProtocol.CCT to LampProtocol.encodeCct(2700),
    )

    /** Writes the lamp accepted, except PINs. */
    val writes = mutableListOf<Pair<UUID, ByteArray>>()
    var connections = 0
    var connected = false

    /** Called before each write; throw a [LampException] to make it fail. */
    var beforeWrite: (UUID) -> Unit = {}
}

/** For tests and previews. */
class FakeLampTransport(vararg lamps: FakeLamp) : LampTransport {
    private val lamps = lamps.associateBy { it.address }
    var blocked: LampError? = null

    override fun scan(): Flow<Advert> = flow {
        blocked?.let { throw LampException("blocked", it) }
        lamps.values.filter { it.nearby }.forEach {
            emit(Advert(it.address, "Lamp-WC", it.rssi, listOf(LampProtocol.SERVICE), byteArrayOf()))
        }
        awaitCancellation()
    }

    override suspend fun isNearby(address: String) = lamps.getValue(address).nearby

    override suspend fun connect(address: String): LampLink {
        blocked?.let { throw LampException("blocked", it) }
        val lamp = lamps.getValue(address)
        delay(500)
        if (!lamp.nearby) throw LampException("no answer")
        lamp.connections++
        lamp.connected = true
        return Link(lamp)
    }

    private class Link(private val lamp: FakeLamp) : LampLink {
        private var unlocked = false
        override var isOpen = true

        override suspend fun read(uuid: UUID): ByteArray {
            access()
            return lamp.values.getValue(uuid)
        }

        override suspend fun write(uuid: UUID, value: ByteArray) {
            if (uuid == LampProtocol.PIN) {
                delay(LATENCY_MS)
                unlocked = value.decodeToString() == lamp.pin
                return
            }
            lamp.beforeWrite(uuid)
            access()
            if (uuid == LampProtocol.CCT && LampProtocol.decodeCct(value)!! !in LampProtocol.CCT_RANGE) {
                throw LampException("GATT status 128", LampError.REFUSED)
            }
            lamp.values[uuid] = value
            lamp.writes += uuid to value
        }

        override suspend fun rssi() = lamp.rssi

        override fun close() {
            isOpen = false
            lamp.connected = false
        }

        private suspend fun access() {
            delay(LATENCY_MS)
            if (!lamp.nearby) {
                close()
                throw LampException("connection lost")
            }
            if (!unlocked) {
                close()
                throw LampException("dropped", LampError.DROPPED_BY_LAMP)
            }
        }
    }

    private companion object {
        const val LATENCY_MS = 85L
    }
}
