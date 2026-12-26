package app.glow

import app.glow.LampProtocol.ByteOrder.BIG
import app.glow.LampProtocol.ByteOrder.LITTLE
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class LampProtocolTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test fun expandsShortUuids() {
        assertEquals("0000ffb0-0000-1000-8000-00805f9b34fb", LampProtocol.SERVICE.toString())
        assertEquals("FFB0", LampProtocol.SERVICE.short())
    }

    @Test fun pinIsExactlyFourAsciiBytes() {
        assertArrayEquals(bytes(0x31, 0x32, 0x33, 0x34), LampProtocol.encodePin("1234"))
        listOf("", "123", "12345", "01231234", "12ü4").forEach {
            assertThrows(it, IllegalArgumentException::class.java) { LampProtocol.encodePin(it) }
        }
    }

    @Test fun powerAndBrightness() {
        assertArrayEquals(bytes(1), LampProtocol.encodePower(true))
        assertArrayEquals(bytes(0), LampProtocol.encodePower(false))
        assertArrayEquals(bytes(0x64), LampProtocol.encodeBrightness(100))
        listOf(-1, 101).forEach {
            assertThrows(IllegalArgumentException::class.java) { LampProtocol.encodeBrightness(it) }
        }
    }

    @Test fun cctInBothByteOrders() {
        assertArrayEquals(bytes(0x0A, 0x8C), LampProtocol.encodeCct(2700, BIG))
        assertArrayEquals(bytes(0x8C, 0x0A), LampProtocol.encodeCct(2700, LITTLE))
        assertEquals(2700, LampProtocol.decodeCct(bytes(0x0A, 0x8C), BIG))
        assertEquals(2700, LampProtocol.decodeCct(bytes(0x8C, 0x0A), LITTLE))
        assertNull(LampProtocol.decodeCct(bytes(0x0A), BIG))
    }

    @Test fun snapsCctToWhatTheLampAccepts() {
        assertEquals(2700, LampProtocol.snapCct(1000))
        assertEquals(3400, LampProtocol.snapCct(3449))
        assertEquals(3500, LampProtocol.snapCct(3450))
        assertEquals(6500, LampProtocol.snapCct(9000))
    }

    @Test fun infersByteOrderOnlyWhenUnambiguous() {
        assertEquals(BIG, LampProtocol.inferCctOrder(bytes(0x0A, 0x8C)))
        assertEquals(LITTLE, LampProtocol.inferCctOrder(bytes(0x8C, 0x0A)))
        assertNull(LampProtocol.inferCctOrder(bytes(0, 0)))
        assertNull(LampProtocol.inferCctOrder(bytes(0x0A, 0x14))) // 2580 K or 5130 K
        assertNull(LampProtocol.inferCctOrder(bytes(0x0A)))
    }
}
