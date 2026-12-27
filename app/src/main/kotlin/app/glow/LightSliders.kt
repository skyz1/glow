@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.glow

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun BrightnessSlider(value: Int, range: IntRange = 0..100, onFinished: () -> Unit = {}, onChange: (Int) -> Unit) {
    val colors = SliderDefaults.colors(inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
    LightSlider(
        value, range, hapticStep = 10, "Brightness", if (value > 0) "$value %" else "Off, 0 %", onChange, onFinished,
    ) {
        SliderDefaults.Track(
            it, trackCornerSize = 28.dp, modifier = Modifier.height(96.dp), colors = colors, drawStopIndicator = null,
        )
    }
}

/** The standard track serves as a stencil, so that shape, gap and motion match every other slider. */
@Composable
fun WarmthSlider(value: Int, onChange: (Int) -> Unit) = LightSlider(
    value, LampProtocol.CCT_RANGE, hapticStep = 500, "Colour temperature", "$value kelvin, ${warmth(value)}", onChange,
) {
    SliderDefaults.Track(
        it,
        trackCornerSize = 28.dp,
        modifier = Modifier.height(96.dp)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val colors = if (layoutDirection == LayoutDirection.Ltr) WARM_TO_COOL else WARM_TO_COOL.reversed()
                drawRect(Brush.horizontalGradient(colors), blendMode = BlendMode.SrcIn)
            },
        colors = SliderDefaults.colors(activeTrackColor = Color.White, inactiveTrackColor = Color.White),
        drawStopIndicator = null,
    )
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
        thumb = { SliderDefaults.Thumb(interactions, thumbSize = DpSize(4.dp, 108.dp)) },
        track = track,
        modifier = Modifier.semantics {
            contentDescription = label
            stateDescription = spoken
        },
    )
}
