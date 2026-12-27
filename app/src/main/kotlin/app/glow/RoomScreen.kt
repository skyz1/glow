@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.glow

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** What the room screen can do besides changing the light. */
interface RoomActions {
    fun back()
    fun addScene(scene: Scene)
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
    var savingScene by remember { mutableStateOf(false) }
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
                RoomMenu(room, scenes, { editing = it }, actions)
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
                BrightnessSlider(state, onChange)
                Text("Colour temperature", style = MaterialTheme.typography.titleMediumEmphasized)
                WarmthSlider(state.cct) { onChange(LampChange(cct = it)) }
            }
            Text("Scenes", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMediumEmphasized)
            SceneButtons(scenes.offeredIn(room.name), { onChange(it.change) })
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
                TextButton({ savingScene = true }) { Text("Save as scene") }
            }
        }
    }

    editing?.let { lamp -> LampDialog(lamp, actions) { editing = null } }
    if (savingScene && state != null) {
        SceneDialog(room.name, state, actions::addScene) { savingScene = false }
    }
}

@Composable
private fun RoomMenu(room: LampRoom, scenes: List<Scene>, onEdit: (Lamp) -> Unit, actions: RoomActions) {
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
            scenes.offeredIn(room.name).filter { it.id != 0L }.forEach { scene ->
                item("Delete scene ${scene.name}") { actions.deleteScene(scene) }
            }
            item("Protocol test", actions::openProtocolTest)
        }
    }
}

@Composable
private fun BrightnessSlider(state: LampState, onChange: (LampChange) -> Unit) {
    var beforeDrag by remember { mutableStateOf<Int?>(null) }
    val colors = SliderDefaults.colors(
        activeTrackColor = MaterialTheme.colorScheme.primary,
        inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    )
    LightSlider(
        state.level, 0..100, hapticStep = 10, "Brightness", if (state.on) "${state.level} %" else "Off, 0 %",
        onChange = {
            val before = beforeDrag ?: state.brightness.also { level -> beforeDrag = level }
            onChange(if (it == 0) LampChange(power = false, brightness = before) else LampChange(brightness = it))
        },
        onFinished = { beforeDrag = null },
        thumb = { SliderDefaults.Thumb(it, thumbSize = DpSize(4.dp, 108.dp)) },
    ) {
        SliderDefaults.Track(
            it, trackCornerSize = 28.dp, modifier = Modifier.height(96.dp), colors = colors, drawStopIndicator = null,
        )
    }
}

@Composable
private fun WarmthSlider(value: Int, onChange: (Int) -> Unit) = LightSlider(
    value, LampProtocol.CCT_RANGE, hapticStep = 500, "Colour temperature", "$value kelvin, ${warmth(value)}", onChange,
    // Light with a dark rim, to stand out from every part of the gradient in both themes.
    thumb = {
        val shape = RoundedCornerShape(8.dp)
        Box(Modifier.size(16.dp, 68.dp).background(Color.White, shape).border(4.dp, Color(0xFF2B2118), shape))
    },
) {
    Box(Modifier.fillMaxWidth().height(56.dp).background(Brush.horizontalGradient(WARM_TO_COOL), RoundedCornerShape(20.dp)))
}

@Composable
private fun LightSlider(
    value: Int,
    range: IntRange,
    hapticStep: Int,
    label: String,
    spoken: String,
    onChange: (Int) -> Unit,
    onFinished: () -> Unit = {},
    thumb: @Composable (MutableInteractionSource) -> Unit,
    track: @Composable (SliderState) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val interactions = remember { MutableInteractionSource() }
    val slider = remember { SliderState(value.toFloat(), trackRange = range.first.toFloat()..range.last.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    // The lamp's answers must not pull the thumb away from the finger.
    LaunchedEffect(value, dragging) { if (!dragging) slider.value = value.toFloat() }
    Slider(
        state = slider,
        onValueChange = { new ->
            dragging = true
            if (new.toInt() / hapticStep != slider.value.toInt() / hapticStep) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            }
            slider.value = new
            onChange(new.roundToInt())
        },
        onValueChangeFinished = {
            dragging = false
            onFinished()
        },
        interactionSource = interactions,
        thumb = { thumb(interactions) },
        track = track,
        modifier = Modifier.semantics {
            contentDescription = label
            stateDescription = spoken
        },
    )
}

@Composable
private fun SceneDialog(room: String, state: LampState, onSave: (Scene) -> Unit, onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var everywhere by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Save as scene") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${state.brightness} % · ${state.cct} K")
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                Buttons {
                    FilterChip(!everywhere, { everywhere = false }, { Text("Only $room") })
                    FilterChip(everywhere, { everywhere = true }, { Text("Whole home") })
                }
            }
        },
        confirmButton = {
            TextButton({
                onSave(Scene(name.trim(), room.takeIf { !everywhere }, state.brightness, state.cct))
                onClose()
            }, enabled = name.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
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
