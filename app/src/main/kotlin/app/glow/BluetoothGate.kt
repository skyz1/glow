package app.glow

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.BLUETOOTH_SCAN
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext

private val permissions = arrayOf(BLUETOOTH_SCAN, BLUETOOTH_CONNECT)

fun Context.hasBluetoothPermissions() =
    permissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

private fun Context.bluetoothOn() = getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

/** Returns an action that asks for permissions and Bluetooth where needed, then calls [onReady]. */
@Composable
fun rememberBluetoothGate(onBlocked: (LampError) -> Unit, onReady: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val blocked by rememberUpdatedState(onBlocked)
    val ready by rememberUpdatedState(onReady)
    val enable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.bluetoothOn()) ready() else blocked(LampError.BLUETOOTH_OFF)
    }
    fun checkBluetooth() =
        if (context.bluetoothOn()) ready() else enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (context.hasBluetoothPermissions()) checkBluetooth() else blocked(LampError.PERMISSION_DENIED)
    }
    return { if (context.hasBluetoothPermissions()) checkBluetooth() else ask.launch(permissions) }
}

fun LampError.text() = when (this) {
    LampError.BLUETOOTH_OFF -> "Bluetooth is off."
    LampError.PERMISSION_DENIED -> "Glow needs the Nearby devices permission to reach your lamps."
    LampError.OUT_OF_RANGE -> "No signal: out of range, without power, or in use by another phone."
    LampError.NO_POWER ->
        "No signal, but it was strong a moment ago: probably switched off at the wall, or in use by another phone."
    LampError.WRONG_PIN -> "The lamp did not accept the PIN."
    LampError.NOT_A_LAMP -> "This is not a Paulmann lamp Glow can control."
    LampError.REFUSED -> "The lamp refused the command."
    LampError.DROPPED_BY_LAMP, LampError.CONNECTION_FAILED -> "The connection failed."
}
