@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.glow

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumExtendedFloatingActionButton
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun HomeScreen(
    rooms: List<LampRoom>,
    scenes: List<Scene>,
    onChange: (LampRoom, LampChange) -> Unit,
    onChangeAll: (LampChange) -> Unit,
    onOpen: (LampRoom) -> Unit,
    onAdd: () -> Unit,
    onSurfaces: () -> Unit,
    onSaveScene: (Scene) -> Unit,
    onDeleteScene: (Scene) -> Unit,
) {
    var editedScene by remember { mutableStateOf<Scene?>(null) }
    val haptics = LocalHapticFeedback.current
    GlowPage(
        "Glow",
        fab = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                FloatingActionButton(
                    onAdd,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) { Icon(painterResource(R.drawable.ic_add), "Add a lamp") }
                if (rooms.isNotEmpty()) {
                    val on = !rooms.anyOn()
                    MediumExtendedFloatingActionButton(onClick = {
                        haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                        onChangeAll(LampChange(power = on))
                    }) {
                        Icon(painterResource(R.drawable.ic_power), null, Modifier.size(28.dp))
                        Box(Modifier.padding(start = 12.dp)) {
                            // Both labels take up room, so that the button keeps the width of the wider one.
                            listOf("All on" to on, "All off" to !on).forEach { (label, shown) ->
                                Text(label, if (shown) Modifier else Modifier.alpha(0f).clearAndSetSemantics {})
                            }
                        }
                    }
                }
            }
        },
    ) {
        if (rooms.isEmpty()) {
            Text("No lamps yet. Tap + to add one.", style = MaterialTheme.typography.bodyLarge)
            return@GlowPage
        }
        rooms.forEach { room -> RoomCard(room, { onChange(room, it) }, { onOpen(room) }) }
        Group("Whole home") { SceneButtons(scenes.offeredIn(null), { onChangeAll(it.change) }, { editedScene = it }) }
        SegmentedListItem(
            onClick = onSurfaces,
            shapes = ListItemDefaults.shapes(shape = MaterialTheme.shapes.extraLarge),
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
            supportingContent = { Text("Control your lamps without opening Glow") },
        ) { Text("Widgets and tiles") }
        Spacer(Modifier.height(88.dp)) // So that the buttons never cover the last scene.
    }
    editedScene?.let { scene ->
        SceneDialog(scene, rooms.map { it.name }, onSaveScene, onDeleteScene) { editedScene = null }
    }
}

@Composable
private fun RoomCard(room: LampRoom, onChange: (LampChange) -> Unit, onOpen: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val tint = room.tint(MaterialTheme.colorScheme.surfaceBright)
    val container by animateColorAsState(tint, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "card")
    val corner by animateDpAsState(
        if (room.on) 44.dp else 28.dp, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "corner",
    )
    val content = contentOn(container)
    Surface(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(corner.coerceAtLeast(0.dp)),
        color = container,
        contentColor = content,
    ) {
        Column(Modifier.heightIn(min = 200.dp).padding(24.dp), Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                LightGlyph(room.on, content.copy(alpha = if (room.on) 0.85f else 0.3f), Modifier.size(56.dp))
                if (room.pending) {
                    LoadingIndicator(Modifier.size(48.dp).semantics { contentDescription = "Updating" }, color = content)
                } else {
                    Spacer(Modifier.size(48.dp))
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text(room.name, style = MaterialTheme.typography.headlineMediumEmphasized)
                    Text(room.status(), style = MaterialTheme.typography.bodyLarge)
                    room.error?.let {
                        Text(
                            it.text(),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                FilledIconToggleButton(
                    checked = room.on,
                    onCheckedChange = { on ->
                        haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                        // Without a known state, "on" would be a guess, so look first.
                        onChange(if (room.state == null) LampChange() else LampChange(power = on))
                    },
                    shapes = IconButtonDefaults.toggleableShapes(),
                    modifier = Modifier.size(72.dp),
                    colors = IconButtonDefaults.filledIconToggleButtonColors(
                        containerColor = content.copy(alpha = 0.15f),
                        contentColor = content,
                        checkedContainerColor = content,
                        checkedContentColor = container,
                    ),
                ) { Icon(painterResource(R.drawable.ic_power), "${room.name} light", Modifier.size(32.dp)) }
            }
        }
    }
}
