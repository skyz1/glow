package app.glow

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
fun FindLampScreen(model: OnboardingViewModel, onPicked: () -> Unit, onCancel: (() -> Unit)?) {
    val state by model.state.collectAsState()
    val context = LocalContext.current
    val find = rememberBluetoothGate(onBlocked = model::blocked, onReady = model::scan)
    // Asks for the permission on first launch. Keeps the list when coming back from a lamp.
    LaunchedEffect(Unit) { if (!state.scanning && !state.scanned) find() }

    Step {
        FindLamp(
            state, find,
            onPick = {
                model.pick(it)
                onPicked()
            },
            onAppSettings = {
                val uri = Uri.fromParts("package", context.packageName, null)
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
            },
        )
        if (onCancel != null) TextButton(onCancel) { Text("Cancel") }
    }
}

@Composable
fun SetUpLampScreen(model: OnboardingViewModel, onSaved: () -> Unit, onBack: () -> Unit) {
    val state by model.state.collectAsState()
    LaunchedEffect(state.saved, state.picked == null) {
        // Nothing is picked if Android ended the app in between.
        if (state.picked == null) onBack() else if (state.saved) onSaved()
    }
    Step {
        SetUpLamp(state.lamp, model::blink, model::retry, model::retryWithPin, model::save)
        TextButton(onBack) { Text("Choose another lamp") }
    }
}

@Composable
fun LampAddedScreen(onDone: () -> Unit, onAnother: () -> Unit) = Step {
    Title("Lamp added")
    Text("You can add a lamp in another place later, when you are near it.")
    Buttons {
        Button(onDone) { Text("Done") }
        OutlinedButton(onAnother) { Text("Add another lamp") }
    }
}

@Composable
private fun Step(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
    Arrangement.spacedBy(16.dp),
    content = content,
)

@Composable
private fun FindLamp(state: OnboardingState, onFind: () -> Unit, onPick: (Advert) -> Unit, onAppSettings: () -> Unit) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    val (lamps, others) = state.found.partition { it.likelyLamp }

    Title("Find your lamp")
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
    lamps.forEach { DeviceCard(it, onPick) }
    if (others.isNotEmpty()) {
        TextButton({ showAll = !showAll }) {
            Text(if (showAll) "Hide other devices" else "My lamp isn't listed: show all ${others.size} other devices")
        }
        if (showAll) others.forEach { DeviceCard(it, onPick) }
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
private fun DeviceCard(advert: Advert, onPick: (Advert) -> Unit) {
    Card(onClick = { onPick(advert) }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(advert.name ?: "Unnamed device", style = MaterialTheme.typography.titleMedium)
            val signal = if (advert.rssi >= -60) "very close" else if (advert.rssi >= -80) "nearby" else "weak signal"
            Text("…${advert.address.takeLast(5)} · $signal")
        }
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

    Title("Set up your lamp")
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

    Text("Which room is it in?", style = MaterialTheme.typography.titleMedium)
    Buttons {
        listOf("Living room", "Bedroom", "Office", "Kitchen").forEach {
            FilterChip(selected = room == it, onClick = { room = it }, label = { Text(it) })
        }
    }
    val words = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
    OutlinedTextField(room, { room = it }, label = { Text("Room") }, singleLine = true, keyboardOptions = words)
    OutlinedTextField(name, { name = it }, label = { Text("Lamp name") }, singleLine = true, keyboardOptions = words)
    Button({ onSave(name, room) }, enabled = connected && name.isNotBlank() && room.isNotBlank()) {
        Text("Save lamp")
    }
}

@Composable
private fun Title(text: String) =
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)

/** Read out by TalkBack whenever it changes. */
@Composable
private fun Status(text: String) = Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
