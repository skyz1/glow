@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.glow

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.graphics.shapes.Morph
import java.text.DateFormat

private val WARM = Color(0xFFFFB25E)
private val NEUTRAL = Color(0xFFFFE9CF)
private val COOL = Color(0xFFCFE2FF)
val WARM_TO_COOL = listOf(WARM, NEUTRAL, COOL)

/** For display, not physically exact: real 2700 K and 6500 K look too similar on a screen. */
fun lightColor(cct: Int): Color {
    val range = LampProtocol.CCT_RANGE
    val position = (cct.coerceIn(range) - range.first) * 2f / (range.last - range.first)
    return if (position <= 1f) lerp(WARM, NEUTRAL, position) else lerp(NEUTRAL, COOL, position - 1f)
}

/** [surface] lit by the room's light; faint if the state shown is only the last known one. */
fun LampRoom.tint(surface: Color): Color {
    val state = state?.takeIf { on } ?: return surface
    val strength = 0.35f + 0.65f * state.brightness / 100f
    return lerp(surface, lightColor(state.cct), if (error == null) strength else strength * 0.3f)
}

/** Black or white, whichever has more contrast: always at least 4.5:1. */
fun contentOn(background: Color) = if (background.luminance() > 0.179f) Color.Black else Color.White

fun warmth(cct: Int) = when {
    cct < 3500 -> "warm"
    cct < 5000 -> "neutral"
    else -> "cool"
}

/** What is known about the room, and how well. */
fun LampRoom.status(): String {
    val light = state?.let { if (on) "On · ${it.brightness} % · ${warmth(it.cct)}" else "Off" }
    val problem = error
    return when {
        problem != null && light != null -> "Last known: $light"
        light == null && !pending -> "State unknown"
        light == null -> "Connecting…"
        else -> light
    }
}

/** Not DateUtils, which answers in the phone's language while the app speaks English. */
fun LampRoom.confirmedText(now: Long = System.currentTimeMillis()): String? = confirmedAt?.let { at ->
    val minutes = (now - at) / 60_000
    "Last confirmed " + when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 24 * 60 -> "${minutes / 60} h ago"
        else -> "on ${DateFormat.getDateInstance(DateFormat.SHORT).format(at)}"
    }
}

/** A round shape that turns into a sun when the light is on. */
@Composable
fun LightGlyph(on: Boolean, color: Color, modifier: Modifier = Modifier) {
    val morph = remember { Morph(MaterialShapes.Circle, MaterialShapes.Sunny) }
    val path = remember { Path() }
    val progress by animateFloatAsState(if (on) 1f else 0f, MaterialTheme.motionScheme.slowSpatialSpec(), label = "glyph")
    val fill by animateColorAsState(color, MaterialTheme.motionScheme.slowEffectsSpec(), label = "glyph colour")
    Canvas(modifier) {
        rotate(progress * 45f) {
            scale(size.width, size.height, Offset.Zero) {
                drawPath(morph.toPath(progress.coerceIn(0f, 1f), path), fill)
            }
        }
    }
}

/** Scenes that do not fit move into a menu. */
@Composable
fun SceneButtons(scenes: List<Scene>, onApply: (Scene) -> Unit, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    ButtonGroup({ ButtonGroupDefaults.OverflowIndicator(it) }, modifier.fillMaxWidth()) {
        scenes.forEach { scene ->
            clickableItem(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    onApply(scene)
                },
                label = scene.name,
            )
        }
    }
}
