package app.glow

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattCharacteristic.PROPERTY_READ
import android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE
import android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
import android.bluetooth.BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
import android.bluetooth.BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class LampException(message: String) : Exception(message)

/**
 * One connection attempt to one lamp, running one GATT operation at a time. Main thread only:
 * callbacks are delivered there too, so the fields need no locking. Not reusable after [close].
 */
@SuppressLint("MissingPermission") // The UI only gets here with BLUETOOTH_CONNECT granted.
class LampGatt(
    private val context: Context,
    private val device: BluetoothDevice,
    private val log: (String) -> Unit,
    private val onLost: () -> Unit,
) {
    private val mutex = Mutex()
    private var gatt: BluetoothGatt? = null
    private var pending: CompletableDeferred<ByteArray>? = null
    private var ended: LampException? = null

    val services: List<BluetoothGattService> get() = gatt?.services.orEmpty()

    suspend fun connect() {
        op("connect", 20_000) {
            gatt = device.connectGatt(
                context, false, callback, BluetoothDevice.TRANSPORT_LE,
                BluetoothDevice.PHY_LE_1M_MASK, Handler(Looper.getMainLooper()),
            )
            gatt != null
        }
        op("discover services") { gatt!!.discoverServices() }
    }

    fun find(uuid: UUID): BluetoothGattCharacteristic? =
        services.flatMap { it.characteristics }.find { it.uuid == uuid }

    suspend fun read(uuid: UUID): ByteArray = read(require(uuid))

    suspend fun read(char: BluetoothGattCharacteristic): ByteArray {
        if (char.properties and PROPERTY_READ == 0) throw LampException("${char.uuid.short()} is not readable")
        val value = op("read ${char.uuid.short()}") { gatt!!.readCharacteristic(char) }
        log("RX ${char.uuid.short()} ${value.hex()}")
        return value
    }

    suspend fun write(uuid: UUID, value: ByteArray) {
        val char = require(uuid)
        val type = when {
            char.properties and PROPERTY_WRITE != 0 -> WRITE_TYPE_DEFAULT
            char.properties and PROPERTY_WRITE_NO_RESPONSE != 0 -> WRITE_TYPE_NO_RESPONSE
            else -> throw LampException("${uuid.short()} is not writable")
        }
        log("TX ${uuid.short()} ${value.hex()}${if (type == WRITE_TYPE_NO_RESPONSE) " (no response)" else ""}")
        op("write ${uuid.short()}") {
            if (Build.VERSION.SDK_INT >= 33) {
                gatt!!.writeCharacteristic(char, value, type) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    char.writeType = type
                    char.value = value
                    gatt!!.writeCharacteristic(char)
                }
            }
        }
    }

    fun close() = end(LampException("connection closed"))

    private fun end(reason: LampException) {
        if (ended != null) return
        ended = reason
        pending?.completeExceptionally(reason)
        gatt?.disconnect()
        gatt?.close()
    }

    private fun require(uuid: UUID) = find(uuid) ?: throw LampException("${uuid.short()} not found on this device")

    /**
     * Not cancellable, because Android cannot abort a started operation: its late callback would be
     * taken for the result of the next one. For the same reason a timeout ends the connection.
     */
    private suspend fun op(name: String, timeoutMs: Long = 10_000, start: () -> Boolean): ByteArray =
        withContext(NonCancellable) {
            mutex.withLock {
                ended?.let { throw LampException("$name: ${it.message}") }
                val result = CompletableDeferred<ByteArray>()
                pending = result
                try {
                    if (!start()) throw LampException("$name: Android refused to start it")
                    withTimeout(timeoutMs) { result.await() }
                } catch (_: TimeoutCancellationException) {
                    close()
                    throw LampException("$name: timed out after ${timeoutMs / 1000} s")
                } catch (e: LampException) {
                    throw LampException("$name: ${e.message?.removePrefix("$name: ")}")
                } finally {
                    pending = null
                }
            }
        }

    private fun finish(status: Int, value: ByteArray = byteArrayOf()) {
        if (status == BluetoothGatt.GATT_SUCCESS) {
            pending?.complete(value)
        } else {
            pending?.completeExceptionally(LampException("GATT status $status (0x%02X)".format(status)))
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                finish(status)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED && ended == null) {
                log("Disconnected, status $status (0x%02X)".format(status))
                end(LampException("disconnected, status $status"))
                onLost()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = finish(status)

        override fun onCharacteristicRead(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int,
        ) = finish(status, value)

        @Deprecated("Called by Android 12 only")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
            finish(status, c.value ?: byteArrayOf())

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
            finish(status)
    }
}

/** "FFB7" for Bluetooth base UUIDs, otherwise the full UUID. */
fun UUID.short(): String {
    val text = toString()
    return if (text.startsWith("0000") && text.endsWith("-0000-1000-8000-00805f9b34fb")) {
        text.substring(4, 8).uppercase()
    } else {
        text
    }
}
