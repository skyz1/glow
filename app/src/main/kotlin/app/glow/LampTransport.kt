package app.glow

import java.util.UUID
import kotlinx.coroutines.flow.Flow

enum class LampError {
    BLUETOOTH_OFF,
    PERMISSION_DENIED,

    /** No signal from the lamp, and nothing suggests why. */
    OUT_OF_RANGE,

    /** No signal, although it was strong minutes ago. A guess: BLE cannot tell the cause. */
    NO_POWER,
    WRONG_PIN,

    /** Connected, but the device lacks the Paulmann characteristics. */
    NOT_A_LAMP,

    /** The lamp answered with an error; the connection is still usable. */
    REFUSED,

    /** The lamp hung up on us, which is how it reacts to a missing PIN. */
    DROPPED_BY_LAMP,
    CONNECTION_FAILED,
}

class LampException(message: String, val error: LampError = LampError.CONNECTION_FAILED) : Exception(message)

class Advert(val address: String, val name: String?, val rssi: Int, val services: List<UUID>, val raw: ByteArray) {
    val likelyLamp get() = name?.contains("lamp", ignoreCase = true) == true || LampProtocol.SERVICE in services
}

/** All functions throw [LampException]. */
interface LampTransport {
    /** Scans until the collector stops. */
    fun scan(): Flow<Advert>

    /** Whether the lamp is advertising. Lamps usually stop while another phone is connected. */
    suspend fun isNearby(address: String): Boolean

    /** Connects and discovers services, but does not send the PIN. */
    suspend fun connect(address: String): LampLink
}

interface LampLink {
    val isOpen: Boolean
    suspend fun read(uuid: UUID): ByteArray
    suspend fun write(uuid: UUID, value: ByteArray)
    suspend fun rssi(): Int
    fun close()
}
