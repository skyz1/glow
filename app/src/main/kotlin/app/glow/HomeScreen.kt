@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.glow

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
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
) {
    val haptics = LocalHapticFeedback.current
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 112.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            Text("Glow", Modifier.semantics { heading() }, style = MaterialTheme.typography.displaySmallEmphasized)
            rooms.forEach { room -> RoomCard(room, { onChange(room, it) }, { onOpen(room) }) }
            Text(
                "Whole home",
                Modifier.padding(top = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMediumEmphasized,
            )
            SceneButtons(scenes.offeredIn(null), { onChangeAll(it.change) })
        }
        HorizontalFloatingToolbar(
            expanded = true,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = FloatingToolbarDefaults.ScreenOffset),
            colors = FloatingToolbarDefaults.vibrantFloatingToolbarColors(),
        ) {
            TextButton(onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.ToggleOff)
                onChangeAll(LampChange(power = false))
            }, colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current)) {
                Icon(painterResource(R.drawable.ic_power), null)
                Text("All off", Modifier.padding(start = 8.dp))
            }
            IconButton(onAdd) { Icon(painterResource(R.drawable.ic_add), "Add a lamp") }
        }
    }
}

@Composable
private fun RoomCard(room: LampRoom, onChange: (LampChange) -> Unit, onOpen: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val tint = room.tint(MaterialTheme.colorScheme.surfaceContainerHigh)
    val container by animateColorAsState(tint, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "card")
    val corner by animateDpAsState(
        if (room.on) 48.dp else 24.dp, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "corner",
    )
    val content = contentOn(container)
    Surface(
        checked = room.on,
        onCheckedChange = { on ->
            haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
            // Without a known state, "on" would be a guess, so look first.
            onChange(if (room.state == null) LampChange() else LampChange(power = on))
        },
        modifier = Modifier.fillMaxWidth().semantics { role = Role.Switch },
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
                IconButton(onOpen) { Icon(painterResource(R.drawable.ic_open), "Open ${room.name}") }
            }
        }
    }
}
