@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.glow

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Tap to apply, hold to edit. Scenes that do not fit move into a menu, where both work too. */
@Composable
fun SceneButtons(scenes: List<Scene>, onApply: (Scene) -> Unit, onEdit: (Scene) -> Unit) {
    val haptics = LocalHapticFeedback.current
    fun apply(scene: Scene) {
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        onApply(scene)
    }
    if (scenes.isEmpty()) return Text("No scenes yet. Open a room and tap Save as scene.")
    ButtonGroup({ ButtonGroupDefaults.OverflowIndicator(it) }, Modifier.fillMaxWidth()) {
        scenes.forEach { scene ->
            customItem(
                buttonGroupContent = {
                    val press = rememberLongPress({ apply(scene) }, { onEdit(scene) })
                    FilledTonalButton(
                        onClick = press.onClick,
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.animateWidth(press.interactions).then(press.semantics),
                        interactionSource = press.interactions,
                    ) { Text(scene.name, maxLines = 1) }
                },
                menuContent = { menu ->
                    val press = rememberLongPress(
                        onClick = {
                            menu.dismiss()
                            apply(scene)
                        },
                        onLongClick = {
                            menu.dismiss()
                            onEdit(scene)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(scene.name) },
                        onClick = press.onClick,
                        modifier = press.semantics,
                        interactionSource = press.interactions,
                    )
                },
            )
        }
    }
    Text("Hold a scene to edit it.", style = MaterialTheme.typography.bodySmall)
}

private class LongPress(val interactions: MutableInteractionSource, val onClick: () -> Unit, val semantics: Modifier)

/** Adds a long press to Material components, which only offer clicks. */
@Composable
private fun rememberLongPress(onClick: () -> Unit, onLongClick: () -> Unit): LongPress {
    val haptics = LocalHapticFeedback.current
    val timeout = LocalViewConfiguration.current.longPressTimeoutMillis
    val interactions = remember { MutableInteractionSource() }
    val longClick by rememberUpdatedState(onLongClick)
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(interactions) {
        interactions.interactions.collectLatest { interaction ->
            // Letting go after a long press still counts as a click, unless the press was cancelled.
            if (interaction is PressInteraction.Press || interaction is PressInteraction.Cancel) held = false
            if (interaction is PressInteraction.Press) {
                delay(timeout)
                held = true
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                longClick()
            }
        }
    }
    return LongPress(
        interactions,
        onClick = { if (held) held = false else onClick() },
        semantics = Modifier.semantics {
            onLongClick("Edit") {
                longClick()
                true
            }
        },
    )
}

/** For a new scene (id 0) or an existing one. [rooms] are the ones it can be limited to. */
@Composable
fun SceneDialog(
    scene: Scene,
    rooms: List<String>,
    onSave: (Scene) -> Unit,
    onDelete: (Scene) -> Unit,
    onClose: () -> Unit,
) {
    var edited by remember { mutableStateOf(scene) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (scene.id == 0L) "Save as scene" else "Edit scene") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    edited.name, { edited = edited.copy(name = it) }, label = { Text("Name") }, singleLine = true,
                )
                Buttons {
                    (rooms + scene.room).filterNotNull().distinct().forEach { room ->
                        FilterChip(edited.room == room, { edited = edited.copy(room = room) }, { Text("Only $room") })
                    }
                    FilterChip(edited.room == null, { edited = edited.copy(room = null) }, { Text("Whole home") })
                }
                Text("Brightness: ${edited.brightness} %")
                BrightnessSlider(edited.brightness, 1..100, SliderSize.MEDIUM) { edited = edited.copy(brightness = it) }
                Text("Colour temperature: ${edited.cct} K")
                WarmthSlider(edited.cct, SliderSize.MEDIUM) { edited = edited.copy(cct = LampProtocol.snapCct(it)) }
                if (scene.id != 0L) {
                    TextButton({
                        onDelete(scene)
                        onClose()
                    }) { Text("Remove scene", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton({
                onSave(edited.copy(name = edited.name.trim()))
                onClose()
            }, enabled = edited.name.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
