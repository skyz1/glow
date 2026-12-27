package app.glow

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType

@Composable
fun FindLampScreen(model: OnboardingViewModel, onPick: (Advert) -> Unit, onBack: () -> Unit) {
    val state by model.state.collectAsState()
    val context = LocalContext.current
    val find = rememberBluetoothGate(onBlocked = model::blocked, onReady = model::scan)
    // Asks for the permission on first launch. Keeps the list when coming back from a lamp.
    LaunchedEffect(Unit) { if (!state.scanning && !state.scanned) find() }

    GlowPage("Find your lamp", onBack = onBack) {
        FindLamp(
            state, find,
            onPick = {
                model.stopScan()
                onPick(it)
            },
            onAppSettings = {
                val uri = Uri.fromParts("package", context.packageName, null)
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
            },
        )
    }
}

@Composable
fun SetUpLampScreen(model: OnboardingViewModel, onSaved: () -> Unit, onBack: () -> Unit) {
    val state by model.state.collectAsState()
    LaunchedEffect(state.saved) { if (state.saved) onSaved() }
    GlowPage("Set up your lamp", onBack = onBack) {
        SetUpLamp(state.lamp, model::blink, model::retry, model::retryWithPin, model::save)
    }
}

@Composable
fun LampAddedScreen(onDone: () -> Unit, onSurfaces: () -> Unit, onAnother: () -> Unit) = GlowPage("Lamp added") {
    Text("You can add a lamp in another place later, when you are near it.")
    Text("Next, put it on your home screen and in Quick Settings, to control it without opening Glow.")
    Button(onSurfaces) { Text("Add widgets and tiles") }
    Buttons {
        OutlinedButton(onDone) { Text("Done") }
        OutlinedButton(onAnother) { Text("Add another lamp") }
    }
}

@Composable
private fun FindLamp(state: OnboardingState, onFind: () -> Unit, onPick: (Advert) -> Unit, onAppSettings: () -> Unit) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    val (lamps, others) = state.found.partition { it.likelyLamp }

    Text("Switch the lamp on at the wall, stay near it, and close the Paulmann app.")
    if (state.scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
    Status(
        when {
            state.error != null -> state.error.text()
            state.scanning && lamps.isEmpty() -> "Searching…"
            lamps.isNotEmpty() -> "Tap your lamp. You can make it blink next."
            state.scanned -> "No lamp found. Another phone may be using it, or it goes by an unusual name."
            else -> ""
        },
    )
    if (lamps.isNotEmpty()) DeviceList(lamps, onPick)
    if (others.isNotEmpty()) {
        TextButton({ showAll = !showAll }) {
            Text(if (showAll) "Hide other devices" else "My lamp isn't listed: show all ${others.size} other devices")
        }
        if (showAll) DeviceList(others, onPick)
    }
    if (!state.scanning) {
        Buttons {
            Button(onFind) { Text(if (state.scanned) "Search again" else "Find my lamp") }
            if (state.error == LampError.PERMISSION_DENIED) {
                OutlinedButton(onAppSettings) { Text("Open app settings") }
            }
        }
    }
}

@Composable
private fun DeviceList(devices: List<Advert>, onPick: (Advert) -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        devices.forEachIndexed { index, advert ->
            val signal = if (advert.rssi >= -60) "very close" else if (advert.rssi >= -80) "nearby" else "weak signal"
            SegmentedListItem(
                onClick = { onPick(advert) },
                shapes = ListItemDefaults.segmentedShapes(index, devices.size),
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
                supportingContent = { Text("…${advert.address.takeLast(5)} · $signal") },
            ) { Text(advert.name ?: "Unnamed device") }
        }
    }

@Composable
private fun SetUpLamp(
    lamp: LiveLamp,
    onBlink: () -> Unit,
    onRetry: () -> Unit,
    onPin: (String) -> Unit,
    onSave: (name: String, room: String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("Lamp") }
    var room by rememberSaveable { mutableStateOf("") }
    var pin by rememberSaveable { mutableStateOf("") }
    val connected = lamp.confirmed != null

    if (lamp.pending) LinearProgressIndicator(Modifier.fillMaxWidth())
    Status(
        when {
            lamp.error != null -> lamp.error.text()
            connected -> "Connected."
            else -> "Connecting…"
        },
    )
    if (lamp.error == LampError.WRONG_PIN) {
        OutlinedTextField(
            pin,
            { pin = it.take(4) },
            label = { Text("Lamp PIN (4 characters)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Button({ onPin(pin) }, enabled = LampProtocol.isValidPin(pin)) { Text("Try this PIN") }
    } else if (lamp.error != null) {
        Button(onRetry) { Text("Try again") }
    }
    if (connected) OutlinedButton(onBlink, enabled = !lamp.pending) { Text("Blink this lamp") }

    Group("Room and name") {
        Buttons {
            listOf("Living room", "Bedroom", "Office", "Kitchen").forEach {
                FilterChip(selected = room == it, onClick = { room = it }, label = { Text(it) })
            }
        }
        val words = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
        OutlinedTextField(room, { room = it }, label = { Text("Room") }, singleLine = true, keyboardOptions = words)
        OutlinedTextField(name, { name = it }, label = { Text("Lamp name") }, singleLine = true, keyboardOptions = words)
    }
    Button({ onSave(name, room) }, enabled = connected && name.isNotBlank() && room.isNotBlank()) {
        Text("Save lamp")
    }
}

/** Read out by TalkBack whenever it changes. */
@Composable
private fun Status(text: String) = Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
