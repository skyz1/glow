@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.glow

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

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
                    val interactions = remember { MutableInteractionSource() }
                    SceneButton(
                        scene.name, interactions, Modifier.animateWidth(interactions), { apply(scene) }, { onEdit(scene) },
                    )
                },
                menuContent = { menu ->
                    Text(
                        scene.name,
                        Modifier.fillMaxWidth().combinedClickable(
                            onLongClickLabel = "Edit",
                            onLongClick = {
                                menu.dismiss()
                                onEdit(scene)
                            },
                        ) {
                            menu.dismiss()
                            apply(scene)
                        }.padding(16.dp),
                    )
                },
            )
        }
    }
    Text("Hold a scene to edit it.", style = MaterialTheme.typography.bodySmall)
}

/** Material's Button has no long press. */
@Composable
private fun SceneButton(
    name: String,
    interactions: MutableInteractionSource,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val pressed by interactions.collectIsPressedAsState()
    val corner by animateDpAsState(
        if (pressed) 8.dp else 24.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "corner",
    )
    Box(
        modifier.heightIn(min = 48.dp)
            .clip(RoundedCornerShape(corner.coerceAtLeast(0.dp)))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .combinedClickable(
                interactionSource = interactions,
                indication = LocalIndication.current,
                role = Role.Button,
                onLongClickLabel = "Edit",
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .padding(horizontal = 24.dp, vertical = 12.dp),
        Alignment.Center,
    ) {
        Text(
            name, maxLines = 1, color = MaterialTheme.colorScheme.onSecondaryContainer,
            style = MaterialTheme.typography.labelLarge,
        )
    }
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
                BrightnessSlider(edited.brightness, 1..100) { edited = edited.copy(brightness = it) }
                Text("Colour temperature: ${edited.cct} K")
                WarmthSlider(edited.cct) { edited = edited.copy(cct = LampProtocol.snapCct(it)) }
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
