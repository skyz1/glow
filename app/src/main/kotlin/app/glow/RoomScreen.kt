@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.glow

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** What the room screen can do besides changing the light. */
interface RoomActions {
    fun back()
    fun saveScene(scene: Scene)
    fun deleteScene(scene: Scene)
    suspend fun pin(lamp: Lamp): String
    fun saveLamp(lamp: Lamp, name: String, room: String, pin: String)
    fun removeLamp(lamp: Lamp)
    fun openProtocolTest()
}

@Composable
fun RoomScreen(room: LampRoom, scenes: List<Scene>, onChange: (LampChange) -> Unit, actions: RoomActions) {
    val haptics = LocalHapticFeedback.current
    var editing by remember { mutableStateOf<Lamp?>(null) }
    var editedScene by remember { mutableStateOf<Scene?>(null) }
    val state = room.state
    val surface = MaterialTheme.colorScheme.surface
    // A hint of the light behind the controls; the text colours stay those of the theme.
    val glow by animateColorAsState(
        room.tint(surface).copy(alpha = 0.25f), MaterialTheme.motionScheme.slowEffectsSpec(), label = "background",
    )

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(glow, surface))).safeDrawingPadding()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(actions::back) { Icon(painterResource(R.drawable.ic_back), "Back") }
                Text(
                    room.name,
                    Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineMediumEmphasized,
                )
                if (room.pending) LoadingIndicator(Modifier.size(48.dp).semantics { contentDescription = "Updating" })
                RoomMenu(room, { editing = it }, actions)
            }
            Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(room.status(), style = MaterialTheme.typography.titleLarge)
                (room.error?.text() ?: room.confirmedText())?.let { Text(it) }
            }
            if (room.error != null || state == null && !room.pending) {
                Button({ onChange(LampChange()) }) { Text("Try again") }
            }
            if (state != null) {
                Text("Brightness", style = MaterialTheme.typography.titleMediumEmphasized)
                var beforeDrag by remember { mutableStateOf<Int?>(null) }
                BrightnessSlider(state.level, onFinished = { beforeDrag = null }) {
                    val before = beforeDrag ?: state.brightness.also { level -> beforeDrag = level }
                    onChange(if (it == 0) LampChange(power = false, brightness = before) else LampChange(brightness = it))
                }
                Text("Colour temperature", style = MaterialTheme.typography.titleMediumEmphasized)
                WarmthSlider(state.cct) { onChange(LampChange(cct = it)) }
            }
            Text("Scenes", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMediumEmphasized)
            SceneButtons(scenes.offeredIn(room.name), { onChange(it.change) }, { editedScene = it })
        }
        if (state != null) {
            HorizontalFloatingToolbar(
                expanded = true,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = FloatingToolbarDefaults.ScreenOffset),
            ) {
                ToggleButton(room.on, { on ->
                    haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                    onChange(LampChange(power = on))
                }) {
                    Icon(painterResource(R.drawable.ic_power), null)
                    Text(if (room.on) "On" else "Off", Modifier.padding(start = 8.dp))
                }
                TextButton({ editedScene = Scene("", room.name, state.brightness, state.cct) }) { Text("Save as scene") }
            }
        }
    }

    editing?.let { lamp -> LampDialog(lamp, actions) { editing = null } }
    editedScene?.let { scene ->
        SceneDialog(scene, listOf(room.name), actions::saveScene, actions::deleteScene) { editedScene = null }
    }
}

@Composable
private fun RoomMenu(room: LampRoom, onEdit: (Lamp) -> Unit, actions: RoomActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more), "More options") }
        DropdownMenu(open, { open = false }) {
            @Composable
            fun item(text: String, onClick: () -> Unit) = DropdownMenuItem({ Text(text) }, {
                open = false
                onClick()
            })
            room.lamps.forEach { lamp -> item("Settings for ${lamp.name}") { onEdit(lamp) } }
            item("Protocol test", actions::openProtocolTest)
        }
    }
}

@Composable
private fun LampDialog(lamp: Lamp, actions: RoomActions, onClose: () -> Unit) {
    var name by remember { mutableStateOf(lamp.name) }
    var room by remember { mutableStateOf(lamp.room) }
    var pin by remember { mutableStateOf("") }
    LaunchedEffect(lamp.address) { pin = actions.pin(lamp) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Lamp settings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Lamp name") }, singleLine = true)
                OutlinedTextField(room, { room = it }, label = { Text("Room") }, singleLine = true)
                OutlinedTextField(
                    pin, { pin = it.take(4) }, label = { Text("PIN Glow uses") },
                    supportingText = { Text("Does not change the PIN in the lamp.") }, singleLine = true,
                )
                TextButton({
                    actions.removeLamp(lamp)
                    onClose()
                }) { Text("Remove lamp from Glow", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton({
                actions.saveLamp(lamp, name.trim(), room.trim(), pin)
                onClose()
            }, enabled = name.isNotBlank() && room.isNotBlank() && LampProtocol.isValidPin(pin)) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
