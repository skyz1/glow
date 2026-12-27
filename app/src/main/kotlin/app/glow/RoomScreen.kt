@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.glow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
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
    fun openSurfaces()
    fun openProtocolTest()
}

@Composable
fun RoomScreen(room: LampRoom, scenes: List<Scene>, onChange: (LampChange) -> Unit, actions: RoomActions) {
    var editing by remember { mutableStateOf<Lamp?>(null) }
    var editedScene by remember { mutableStateOf<Scene?>(null) }
    val state = room.state

    GlowPage(
        room.name,
        onBack = actions::back,
        actions = {
            if (room.pending) LoadingIndicator(Modifier.size(48.dp).semantics { contentDescription = "Updating" })
            RoomMenu(room, { editing = it }, actions)
        },
    ) {
        MainSwitch(room, onChange)
        if (room.error != null || state == null && !room.pending) {
            Button({ onChange(LampChange()) }) { Text("Try again") }
        }
        if (state != null) {
            Group("Brightness", card = false) {
                var beforeDrag by remember { mutableStateOf<Int?>(null) }
                BrightnessSlider(state.level, onFinished = { beforeDrag = null }) {
                    val before = beforeDrag ?: state.brightness.also { level -> beforeDrag = level }
                    onChange(if (it == 0) LampChange(power = false, brightness = before) else LampChange(brightness = it))
                }
            }
            Group("Colour temperature", card = false) { WarmthSlider(state.cct) { onChange(LampChange(cct = it)) } }
        }
        Group(
            "Scenes",
            action = {
                if (state != null) {
                    TextButton({ editedScene = Scene("", room.name, state.brightness, state.cct) }) { Text("Save current") }
                }
            },
        ) { SceneButtons(scenes.offeredIn(room.name), { onChange(it.change) }, { editedScene = it }) }
    }

    editing?.let { lamp -> LampDialog(lamp, actions) { editing = null } }
    editedScene?.let { scene ->
        SceneDialog(scene, listOf(room.name), actions::saveScene, actions::deleteScene) { editedScene = null }
    }
}

/** The prominent switch that Android's settings put on top of a page. */
@Composable
private fun MainSwitch(room: LampRoom, onChange: (LampChange) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme
    SegmentedListItem(
        checked = room.on,
        onCheckedChange = { on ->
            haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
            onChange(if (room.state == null) LampChange() else LampChange(power = on))
        },
        shapes = ListItemDefaults.shapes(shape = MaterialTheme.shapes.extraLarge),
        colors = ListItemDefaults.colors(
            containerColor = colors.surfaceBright,
            selectedContainerColor = colors.primaryContainer,
            selectedContentColor = colors.onPrimaryContainer,
            selectedSupportingContentColor = colors.onPrimaryContainer,
        ),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
        trailingContent = { Switch(room.on, onCheckedChange = null) },
        supportingContent = {
            (room.error?.text() ?: room.confirmedText())?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        },
    ) { Text(room.status(), style = MaterialTheme.typography.titleLarge) }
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
            item("Widgets and tiles", actions::openSurfaces)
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
