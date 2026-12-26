package app.glow

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.ParcelUuid
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.glow.LampProtocol.ByteOrder
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Found(val device: BluetoothDevice, val name: String?, val rssi: Int, val likelyLamp: Boolean)

@SuppressLint("MissingPermission") // The UI only offers actions once the permissions are granted.
class DebugViewModel(app: Application) : AndroidViewModel(app) {
    private val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    private var scanJob: Job? = null
    private var job: Job? = null
    private var lamp: LampGatt? = null

    val found = mutableStateMapOf<String, Found>()
    val logLines = mutableStateListOf<String>()
    var scanning by mutableStateOf(false)
        private set
    var busy by mutableStateOf<String?>(null)
        private set
    var connectedTo by mutableStateOf<String?>(null)
        private set
    var power by mutableStateOf<Boolean?>(null)
        private set
    var brightness by mutableStateOf<Int?>(null)
        private set
    var cct by mutableStateOf<Int?>(null)
        private set
    var byteOrder by mutableStateOf<ByteOrder?>(null)
        private set

    fun log(line: String) {
        Log.d("Glow", line)
        logLines += "${LocalTime.now().format(timeFormat)} $line"
    }

    fun bluetoothOn() = adapter?.isEnabled == true

    fun scan() {
        val scanner = adapter?.bluetoothLeScanner?.takeIf { bluetoothOn() }
        if (scanner == null) return log("Bluetooth is off")
        found.clear()
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) = add(result)
                override fun onScanFailed(errorCode: Int) = log("Scan failed, error $errorCode")
            }
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            log("Scanning for 15 s")
            scanning = true
            try {
                scanner.startScan(null, settings, callback)
                delay(15_000)
                log("Scan finished, ${found.size} devices")
            } finally {
                if (bluetoothOn()) scanner.stopScan(callback)
                scanning = false
            }
        }
    }

    private fun add(result: ScanResult) {
        val address = result.device.address
        val old = found[address]
        val name = result.scanRecord?.deviceName ?: result.device.name ?: old?.name
        val advertised = result.scanRecord?.serviceUuids.orEmpty()
        val likely = old?.likelyLamp == true || name?.contains("lamp", ignoreCase = true) == true ||
            ParcelUuid(LampProtocol.SERVICE) in advertised
        if (likely && old?.likelyLamp != true) {
            log("Likely lamp ${label(name, address)}, advertises ${advertised.map { it.uuid.short() }}")
            log("ADV ${result.scanRecord?.bytes?.hex()}")
        }
        found[address] = Found(result.device, name, result.rssi, likely)
    }

    /** The log gets pasted elsewhere, so only the last two address bytes go in. */
    fun label(name: String?, address: String) = "${name ?: "(no name)"} …${address.takeLast(5)}"

    fun connect(target: Found, pin: String) = run("Connecting") {
        scanJob?.cancel()
        dropConnection()
        val title = label(target.name, target.device.address)
        for (candidate in listOf(pin, LampProtocol.FACTORY_PIN).distinct()) {
            val gatt = open(target.device, title) ?: return@run
            if (gatt.find(LampProtocol.PIN) == null) {
                logServices(gatt)
                gatt.close()
                return@run log("No FFBA characteristic: this is probably not a Paulmann lamp")
            }
            try {
                gatt.write(LampProtocol.PIN, LampProtocol.encodePin(candidate))
                gatt.read(LampProtocol.POWER)
            } catch (e: LampException) {
                log("PIN \"$candidate\" not accepted? ${e.message}")
                gatt.close()
                delay(1_000)
                continue
            } catch (e: CancellationException) {
                gatt.close() // Otherwise the lamp stays connected and other phones can't reach it.
                throw e
            }
            log("PIN \"$candidate\" works: FFB7 is readable")
            lamp = gatt
            connectedTo = title
            logServices(gatt)
            readEverything(gatt)
            return@run
        }
        log("No PIN worked. Enter the lamp's PIN above and connect again.")
    }

    private suspend fun open(device: BluetoothDevice, title: String): LampGatt? {
        repeat(3) { attempt ->
            log("Connecting to $title, attempt ${attempt + 1}")
            lateinit var gatt: LampGatt
            gatt = LampGatt(getApplication(), device, ::log) { if (lamp === gatt) dropConnection() }
            try {
                gatt.connect()
                return gatt
            } catch (e: LampException) {
                log("Failed: ${e.message}")
                gatt.close()
                delay(1_000)
            } catch (e: CancellationException) {
                gatt.close()
                throw e
            }
        }
        log("Could not connect: out of range, no mains power, or in use by another phone")
        return null
    }

    fun disconnect() {
        dropConnection()
        log("Disconnected by you")
    }

    private fun dropConnection() {
        lamp?.close()
        lamp = null
        connectedTo = null
        power = null
        brightness = null
        cct = null
        byteOrder = null
    }

    private fun logServices(gatt: LampGatt) = gatt.services.forEach { service ->
        log("SERVICE ${service.uuid.short()} ${LampProtocol.labels[service.uuid].orEmpty()}")
        service.characteristics.forEach { char ->
            val flags = listOf(
                BluetoothGattCharacteristic.PROPERTY_READ to "R",
                BluetoothGattCharacteristic.PROPERTY_WRITE to "W",
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE to "WNR",
                BluetoothGattCharacteristic.PROPERTY_NOTIFY to "N",
                BluetoothGattCharacteristic.PROPERTY_INDICATE to "I",
            ).filter { char.properties and it.first != 0 }.joinToString(",") { it.second }
            log("  CHAR ${char.uuid.short()} [$flags] ${LampProtocol.labels[char.uuid].orEmpty()}")
        }
    }

    fun readAll() = withLamp("Reading", ::readEverything)

    private suspend fun readEverything(gatt: LampGatt) {
        gatt.services.flatMap { it.characteristics }
            .filter { it.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0 }
            .forEach { char ->
                try {
                    show(char, gatt.read(char))
                } catch (e: LampException) {
                    log("Failed: ${e.message}")
                    if (lamp !== gatt) return
                }
            }
    }

    private fun show(char: BluetoothGattCharacteristic, value: ByteArray) {
        val first = value.firstOrNull()?.toInt()?.and(0xFF)
        when (char.uuid) {
            LampProtocol.POWER -> power = first?.let { it != 0 }
            LampProtocol.BRIGHTNESS -> brightness = first
            LampProtocol.NAME -> log("   name \"${value.toString(Charsets.UTF_8).trim('\u0000', ' ')}\"")
            LampProtocol.CCT -> {
                log(
                    "   little-endian ${LampProtocol.decodeCct(value, ByteOrder.LITTLE)} K, " +
                        "big-endian ${LampProtocol.decodeCct(value, ByteOrder.BIG)} K",
                )
                if (byteOrder == null) {
                    byteOrder = LampProtocol.inferCctOrder(value)
                    log("   inferred byte order: ${byteOrder ?: "unclear, choose one manually"}")
                }
                cct = byteOrder?.let { LampProtocol.decodeCct(value, it) }
            }
        }
    }

    fun chooseByteOrder(order: ByteOrder) {
        byteOrder = order
        log("Byte order set manually: $order")
    }

    fun setPower(on: Boolean) = withLamp("Writing power") {
        it.write(LampProtocol.POWER, LampProtocol.encodePower(on))
        reread(it, LampProtocol.POWER)
    }

    fun setBrightness(percent: Int) = withLamp("Writing brightness") {
        it.write(LampProtocol.BRIGHTNESS, LampProtocol.encodeBrightness(percent))
        reread(it, LampProtocol.BRIGHTNESS)
    }

    fun setCct(kelvin: Int) = withLamp("Writing colour temperature") {
        val order = byteOrder ?: return@withLamp log("Choose a byte order first")
        it.write(LampProtocol.CCT, LampProtocol.encodeCct(kelvin, order))
        reread(it, LampProtocol.CCT)
    }

    private suspend fun reread(gatt: LampGatt, uuid: java.util.UUID) {
        gatt.find(uuid)?.let { show(it, gatt.read(it)) }
    }

    /** Writes each temperature and reads it back, then restores the original value. */
    fun sweepCct(from: Int, to: Int, step: Int) = withLamp("Sweeping colour temperature") { gatt ->
        val order = byteOrder ?: return@withLamp log("Choose a byte order first")
        val original = gatt.read(LampProtocol.CCT)
        val accepted = mutableListOf<Int>()
        val changed = mutableListOf<String>()
        val refused = mutableListOf<Int>()
        log("SWEEP $from-$to K, step $step, $order")
        try {
            for (kelvin in from..to step step) {
                try {
                    gatt.write(LampProtocol.CCT, LampProtocol.encodeCct(kelvin, order))
                } catch (e: LampException) {
                    if (lamp !== gatt) throw e
                    log("Failed: ${e.message}")
                    refused += kelvin
                    continue
                }
                delay(150)
                val actual = LampProtocol.decodeCct(gatt.read(LampProtocol.CCT), order)
                cct = actual
                if (actual == kelvin) accepted += kelvin else changed += "$kelvin→$actual"
            }
        } finally {
            log("SWEEP accepted: ${accepted.ifEmpty { "none" }}")
            log("SWEEP read back differently: ${changed.ifEmpty { "none" }}")
            log("SWEEP refused with an error: ${refused.ifEmpty { "none" }}")
            log("SWEEP note: a matching read-back does not prove the light changed. Check by eye.")
            withContext(NonCancellable) {
                try {
                    gatt.write(LampProtocol.CCT, original)
                    cct = LampProtocol.decodeCct(original, order)
                    log("Original colour temperature written back")
                } catch (e: LampException) {
                    log("Could not restore FFB6 to ${original.hex()}: ${e.message}")
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    private fun withLamp(what: String, block: suspend (LampGatt) -> Unit) = run(what) {
        lamp?.let { block(it) } ?: log("Not connected")
    }

    private fun run(what: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = what
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: LampException) {
                log("Failed: ${e.message}")
            } finally {
                busy = null
            }
        }
    }

    override fun onCleared() = dropConnection()
}
