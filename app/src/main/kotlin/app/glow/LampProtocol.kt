package app.glow

import java.util.UUID

/**
 * Byte formats of the Paulmann BLE lamps. Community reverse-engineered and UNVERIFIED on our lamps:
 * https://forum.fhem.de/index.php?topic=57104.0
 */
object LampProtocol {
    val SERVICE = uuid(0xFFB0)
    val CLOCK = uuid(0xFFB3)
    val TIMER = uuid(0xFFB4)
    val NAME = uuid(0xFFB5)
    val CCT = uuid(0xFFB6)
    val POWER = uuid(0xFFB7)
    val BRIGHTNESS = uuid(0xFFB8)
    val MODE = uuid(0xFFB9)
    val PIN = uuid(0xFFBA)

    const val DEFAULT_PIN = "1234"
    const val FACTORY_PIN = "0123"

    val labels = mapOf(
        SERVICE to "Paulmann service",
        uuid(0xFFB1) to "auto change",
        uuid(0xFFB2) to "RGB",
        CLOCK to "clock",
        TIMER to "timer",
        NAME to "name",
        CCT to "colour temperature",
        POWER to "power",
        BRIGHTNESS to "brightness",
        MODE to "working mode",
        PIN to "PIN",
        uuid(0xFFBB) to "controller enable",
    )

    /** The range our first lamp accepts; it answers anything outside with GATT error 0x80. */
    val CCT_RANGE = 2700..6500

    enum class ByteOrder { LITTLE, BIG }

    fun uuid(short: Int): UUID = UUID.fromString("%08x-0000-1000-8000-00805f9b34fb".format(short))

    fun isValidPin(pin: String) = pin.length == 4 && pin.all { it in ' '..'~' }

    /** Always exactly 4 bytes: an 8-byte write (old PIN + new PIN) would change the lamp's PIN. */
    fun encodePin(pin: String): ByteArray {
        require(isValidPin(pin)) { "PIN must be 4 ASCII characters" }
        return pin.toByteArray(Charsets.US_ASCII)
    }

    fun encodePower(on: Boolean) = byteArrayOf(if (on) 1 else 0)

    fun encodeBrightness(percent: Int): ByteArray {
        require(percent in 0..100) { "Brightness must be 0-100" }
        return byteArrayOf(percent.toByte())
    }

    /** Clamps to [CCT_RANGE] in steps of 100 K, the only steps tested so far. */
    fun snapCct(kelvin: Int) = ((kelvin + 50) / 100 * 100).coerceIn(CCT_RANGE)

    fun encodeCct(kelvin: Int, order: ByteOrder = ByteOrder.LITTLE): ByteArray {
        require(kelvin in 0..0xFFFF) { "Colour temperature must fit 16 bits" }
        val high = (kelvin shr 8).toByte()
        val low = kelvin.toByte()
        return if (order == ByteOrder.BIG) byteArrayOf(high, low) else byteArrayOf(low, high)
    }

    /** Null unless [bytes] is exactly 2 bytes long. */
    fun decodeCct(bytes: ByteArray, order: ByteOrder = ByteOrder.LITTLE): Int? {
        if (bytes.size != 2) return null
        val first = bytes[0].toInt() and 0xFF
        val second = bytes[1].toInt() and 0xFF
        return if (order == ByteOrder.BIG) (first shl 8) or second else (second shl 8) or first
    }

    /** The only byte order giving a believable lamp temperature, or null if neither or both do. */
    fun inferCctOrder(bytes: ByteArray): ByteOrder? =
        ByteOrder.entries.singleOrNull { decodeCct(bytes, it) in 1500..10000 }
}

fun ByteArray.hex() = if (isEmpty()) "(empty)" else joinToString(" ") { "%02X".format(it) }
