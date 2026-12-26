package app.glow

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.BLUETOOTH_SCAN
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.time.measureTime
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@SuppressLint("MissingPermission") // readyAdapter() checks them.
class BluetoothLampTransport @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : LampTransport {

    override fun scan() = scan(null)

    override suspend fun isNearby(address: String) = withTimeoutOrNull(4_000) { scan(address).first() } != null

    override suspend fun connect(address: String): LampLink {
        val link = LampGatt(context, readyAdapter().getRemoteDevice(address), { Log.d("Glow", it) })
        try {
            val time = measureTime { link.connect() }
            Log.d("Glow", "Connected in ${time.inWholeMilliseconds} ms")
            return link
        } catch (e: Exception) {
            link.close()
            throw e
        }
    }

    private fun scan(address: String?): Flow<Advert> = callbackFlow {
        val adapter = readyAdapter()
        val scanner = adapter.bluetoothLeScanner ?: throw LampException("Bluetooth is off", LampError.BLUETOOTH_OFF)
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val record = result.scanRecord
                trySend(
                    Advert(
                        address = result.device.address,
                        name = (record?.deviceName ?: result.device.name)?.trim('\u0000', ' ')?.ifEmpty { null },
                        rssi = result.rssi,
                        services = record?.serviceUuids.orEmpty().map { it.uuid },
                        raw = record?.bytes ?: byteArrayOf(),
                    ),
                )
            }

            override fun onScanFailed(errorCode: Int) {
                close(LampException("Scan failed, error $errorCode"))
            }
        }
        val filters = address?.let { listOf(ScanFilter.Builder().setDeviceAddress(it).build()) }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(filters, settings, callback)
        awaitClose { if (adapter.isEnabled) scanner.stopScan(callback) }
    }

    private fun readyAdapter(): BluetoothAdapter {
        if (listOf(BLUETOOTH_SCAN, BLUETOOTH_CONNECT).any {
                context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
            }
        ) {
            throw LampException("Nearby devices permission is missing", LampError.PERMISSION_DENIED)
        }
        return context.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }
            ?: throw LampException("Bluetooth is off", LampError.BLUETOOTH_OFF)
    }
}
