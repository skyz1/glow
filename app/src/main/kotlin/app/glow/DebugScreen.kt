package app.glow

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.glow.LampProtocol.ByteOrder
import kotlin.math.roundToInt

/** Raw protocol access for checking a lamp we have not measured yet. */
@Composable
fun DebugScreen(model: DebugViewModel) {
    val context = LocalContext.current
    var pin by rememberSaveable { mutableStateOf(LampProtocol.DEFAULT_PIN) }
    val scan = rememberBluetoothGate(onBlocked = { model.log(it.text()) }, onReady = model::scan)

    LazyColumn(
        Modifier.fillMaxSize().safeDrawingPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { Text("Raw protocol test", style = MaterialTheme.typography.headlineSmall) }
        item {
            OutlinedTextField(
                pin,
                { pin = it.take(4) },
                label = { Text("Lamp PIN (4 characters)") },
                isError = !LampProtocol.isValidPin(pin),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
        item {
            Buttons {
                Button(scan, enabled = !model.scanning) {
                    Text(if (model.scanning) "Scanning…" else "Scan")
                }
                OutlinedButton({
                    val clip = ClipData.newPlainText("Glow log", model.logLines.joinToString("\n"))
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                }) { Text("Copy log") }
                OutlinedButton({ model.logLines.clear() }) { Text("Clear log") }
            }
        }
        model.busy?.let { what ->
            item {
                Buttons {
                    Text("$what…")
                    OutlinedButton(model::stop) { Text("Stop") }
                }
            }
        }

        if (model.connectedTo != null) {
            item { LampControls(model) }
        } else {
            val devices = model.found.values.sortedWith(
                compareByDescending<Found> { it.likelyLamp }.thenByDescending { it.name != null }
                    .thenBy { it.address },
            )
            items(devices, key = { it.address }) { found ->
                val enabled = model.busy == null && LampProtocol.isValidPin(pin)
                ListItem(
                    headlineContent = { Text(model.label(found.name, found.address)) },
                    supportingContent = {
                        Text("${found.rssi} dBm" + (if (found.likelyLamp) " · likely a lamp" else "") + " · tap for raw test")
                    },
                    modifier = Modifier.clickable(enabled) { model.connect(found, pin) },
                )
            }
        }

        item { HorizontalDivider() }
        items(model.logLines.asReversed()) {
            Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun LampControls(model: DebugViewModel) {
    val idle = model.busy == null
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Connected: ${model.connectedTo}", style = MaterialTheme.typography.titleMedium)
        Buttons {
            OutlinedButton(model::disconnect, enabled = idle) { Text("Disconnect") }
            OutlinedButton(model::readAll, enabled = idle) { Text("Read all") }
        }

        Text("Power: ${when (model.power) { true -> "on"; false -> "off"; null -> "unknown" }}")
        Buttons {
            Button({ model.setPower(true) }, enabled = idle) { Text("On") }
            Button({ model.setPower(false) }, enabled = idle) { Text("Off") }
        }

        var level by remember(model.brightness) { mutableFloatStateOf((model.brightness ?: 0).toFloat()) }
        Text("Brightness: ${level.roundToInt()} % (lamp reports ${model.brightness ?: "unknown"})")
        Slider(
            value = level,
            onValueChange = { level = it },
            onValueChangeFinished = { model.setBrightness(level.roundToInt()) },
            valueRange = 0f..100f,
            enabled = idle,
            modifier = Modifier.semantics { contentDescription = "Brightness in percent" },
        )

        Text("Colour temperature: ${model.cct?.let { "$it K" } ?: "unknown"}")
        Buttons {
            ByteOrder.entries.forEach { order ->
                FilterChip(
                    selected = model.byteOrder == order,
                    onClick = { model.chooseByteOrder(order) },
                    label = { Text(if (order == ByteOrder.LITTLE) "Little-endian" else "Big-endian") },
                )
            }
        }
        val canWriteCct = idle && model.byteOrder != null
        Buttons {
            listOf(2700, 3000, 4000, 5000, 6500).forEach { kelvin ->
                OutlinedButton({ model.setCct(kelvin) }, enabled = canWriteCct) { Text("$kelvin K") }
            }
        }

        var from by rememberSaveable { mutableStateOf("2000") }
        var to by rememberSaveable { mutableStateOf("7000") }
        var step by rememberSaveable { mutableStateOf("100") }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            NumberField("From K", from, Modifier.weight(1f)) { from = it }
            NumberField("To K", to, Modifier.weight(1f)) { to = it }
            NumberField("Step", step, Modifier.weight(1f)) { step = it }
        }
        val first = from.toIntOrNull() ?: 0
        val last = to.toIntOrNull() ?: 0
        val by = step.toIntOrNull() ?: 0
        // The bounds keep a typo from sending the lamp nonsense values.
        val valid = first in 1000..last && last <= 10_000 && by > 0
        Button({ model.sweepCct(first, last, by) }, enabled = canWriteCct && valid) {
            Text("Sweep and read back")
        }
    }
}

@Composable
private fun NumberField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) =
    OutlinedTextField(
        value,
        { text -> onChange(text.filter(Char::isDigit).take(5)) },
        modifier,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )

@Composable
fun Buttons(content: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
