@file:SuppressLint("RestrictedApi") // RemoteCompose is alpha, and its widget profile not public yet.

package app.glow

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.view.accessibility.AccessibilityManager
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.remote.core.operations.Header
import androidx.compose.remote.core.operations.layout.managers.CollapsiblePriority
import androidx.compose.remote.core.operations.layout.managers.ColumnLayout
import androidx.compose.remote.core.operations.layout.managers.RowLayout
import androidx.compose.remote.creation.Rc
import androidx.compose.remote.creation.RemoteComposeContextAndroid
import androidx.compose.remote.creation.RemoteComposeWriter
import androidx.compose.remote.creation.actions.HostAction
import androidx.compose.remote.creation.modifiers.RecordingModifier
import androidx.compose.remote.creation.profile.RcPlatformProfiles
import androidx.compose.ui.graphics.toArgb

/** Where Android puts the value of a slider when it sends the intent. */
const val EXTRA_SLIDER_VALUE = "remotecompose_metadata"

/**
 * Whether the room widget can have sliders to drag. Android 17 plays them and keeps the launcher from
 * taking over the drag. TalkBack cannot operate them, so its users keep the widget made of buttons.
 */
fun Context.canDragWidgets() = Build.VERSION.SDK_INT >= 37 &&
    getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true

/**
 * The room widget as one interactive RemoteCompose document. It has to be the whole widget, because
 * Android refuses such documents inside other widgets, including Glance ones.
 *
 * It fits itself to the space it gets and drops the sliders that have none, because launchers do not
 * report size changes reliably.
 */
@RequiresApi(37)
class InteractiveRoomWidget(private val context: Context, private val room: LampRoom) {
    private val density = context.resources.displayMetrics.density
    private val lamp = room.lamps.first().address
    private val background: Int
    private val content: Int
    private val control: Int
    private val intents = mutableListOf<PendingIntent>()

    init {
        // ponytail: colours are fixed until the next update, so a change of dark mode shows late.
        val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val scheme = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        val tint = room.tint(scheme.secondaryContainer)
        background = tint.toArgb()
        content = contentOn(tint).toArgb()
        control = contentOn(tint).copy(alpha = 0.15f).toArgb()
    }

    private val Int.dp get() = this * density
    private val titleHeight get() = 52.dp
    private val sliderHeight get() = 48.dp

    fun build(): RemoteViews {
        val document = RemoteComposeContextAndroid(
            RcPlatformProfiles.WIDGETS_V7,
            RemoteComposeWriter.HTag(Header.DOC_CONTENT_DESCRIPTION, "${room.name}: ${room.shortStatus()}"),
            RemoteComposeWriter.HTag(Header.FEATURE_DISALLOW_INTERCEPT_TOUCH, 1),
        ) {
            root {
                collapsibleColumn(
                    RecordingModifier().fillMaxSize().background(background).padding(12.dp, 4.dp, 12.dp, 4.dp),
                    ColumnLayout.START, ColumnLayout.CENTER,
                ) {
                    title()
                    room.state?.let { state ->
                        slider(LampCommand.Slide(lamp, warmth = false), state.level, 0..100, " %", null, keep = 2f)
                        val colors = WARM_TO_COOL.map { it.toArgb() }.toIntArray()
                        slider(
                            LampCommand.Slide(lamp, warmth = true), state.cct, LampProtocol.CCT_RANGE, " K", colors, keep = 1f,
                        )
                    }
                }
            }
        }.buffer()
        return RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(document)).build()).apply {
            intents.forEachIndexed { index, intent -> setOnClickPendingIntent(index + 1, intent) }
        }
    }

    /** Of two elements that do not both fit, the one with the higher [priority] stays. */
    private fun RecordingModifier.keep(priority: Float) = collapsiblePriority(CollapsiblePriority.VERTICAL, priority)

    private fun RemoteComposeContextAndroid.title() = row(
        RecordingModifier().fillMaxWidth().height(titleHeight.toInt()).keep(3f), vertical = RowLayout.CENTER,
    ) {
        val open = RoomActivity.stack(context, room.name).getPendingIntent(0, IMMUTABLE)
        column(RecordingModifier().horizontalWeight(1f).onClick(action(open)), vertical = ColumnLayout.CENTER) {
            text(room.name, 17.dp)
            text(room.shortStatus(), 12.dp)
        }
        canvas(
            RecordingModifier().width(titleHeight.toInt()).height(titleHeight.toInt())
                .onClick(action(service(LampCommand.Toggle(lamp), IMMUTABLE))),
        ) {
            painter.setColor(if (room.on) content else control).commit()
            drawRoundRect(0f, 0f, titleHeight, titleHeight, 16.dp, 16.dp)
            // The power symbol: an open circle with a line at the top.
            painter.setColor(if (room.on) background else content).setStyle(Paint.Style.STROKE).setStrokeWidth(2.5f * density)
                .setStrokeCap(Paint.Cap.ROUND).commit()
            drawArc(17.dp, 18.dp, 35.dp, 36.dp, -50f, 280f)
            drawLine(26.dp, 16.dp, 26.dp, 26.dp)
            painter.setStyle(Paint.Style.FILL).commit()
        }
    }

    private fun RemoteComposeContextAndroid.text(text: String, size: Float) = textComponent(
        RecordingModifier().padding(0f, 0f, 8.dp, 0f), addText(text), content, size,
        /* fontStyle = */ 0, /* fontWeight = */ 400f, /* fontFamily = */ null, Rc.Text.ALIGN_START,
        Rc.Text.OVERFLOW_ELLIPSIS, /* maxLines = */ 1,
    ) {}

    /**
     * The value moves with the finger from wherever it starts, as in Android's device controls. The
     * library can also jump to the finger, but then adds momentum, which might end at full brightness.
     */
    private fun RemoteComposeContextAndroid.slider(
        command: LampCommand, value: Int, range: IntRange, unit: String, gradient: IntArray?, keep: Float,
    ) {
        // Reserved first, because the action is written before the value it sends.
        val released = writer.nextId()
        // Mutable, because Android adds the value. The empty onTouchDown makes Android report the release.
        val action = action(service(command, PendingIntent.FLAG_MUTABLE), released)
        canvas(
            RecordingModifier().fillMaxWidth().keep(keep).padding(0f, 8.dp, 0f, 0f).height(sliderHeight.toInt())
                .onTouchDown().onTouchUp(action),
        ) {
            val track = addComponentWidthValue()
            val height = sliderHeight
            val corner = 16.dp
            val first = range.first.toFloat()
            val span = (range.last - range.first).toFloat()
            val current = addTouch(
                value.toFloat(), first, range.last.toFloat(), Rc.Touch.STOP_INSTANTLY, 0f, 0, null, null,
                Rc.Touch.POSITION_X, track, Rc.FloatExpression.DIV, span, Rc.FloatExpression.MUL,
            )
            writer.buffer.createTextFromFloat(released, current, 4, 0, Rc.TextFromFloat.PAD_PRE_NONE)
            val end = floatExpression(
                current, first, Rc.FloatExpression.SUB, span, Rc.FloatExpression.DIV, track, Rc.FloatExpression.MUL,
            )
            val label = textMerge(released, addText(unit))
            if (gradient == null) {
                painter.setColor(control).commit()
                drawRoundRect(0f, 0f, track, height, corner, corner)
                label(label, content, track)
                // Everything left of the handle again in the colours of the filled part.
                save()
                clipRect(0f, 0f, end, height)
                painter.setColor(content).commit()
                drawRoundRect(0f, 0f, track, height, corner, corner)
                label(label, background, track)
                restore()
            } else {
                painter.setLinearGradient(0f, 0f, track, 0f, gradient, null, Shader.TileMode.CLAMP).commit()
                drawRoundRect(0f, 0f, track, height, corner, corner)
                painter.setShader(0).commit()
                label(label, android.graphics.Color.BLACK, track)
                val thumb = 6.dp
                val left = floatExpression(
                    end, track, Rc.FloatExpression.DIV, track, thumb, Rc.FloatExpression.SUB, Rc.FloatExpression.MUL,
                )
                painter.setColor(android.graphics.Color.BLACK).commit()
                drawRoundRect(left, 0f, floatExpression(left, thumb, Rc.FloatExpression.ADD), height, thumb / 2, thumb / 2)
            }
        }
    }

    private fun RemoteComposeContextAndroid.label(text: Int, color: Int, track: Float) {
        painter.setColor(color).setTextSize(14.dp).commit()
        drawTextAnchored(text, floatExpression(track, 2f, Rc.FloatExpression.DIV), sliderHeight / 2, 0f, 0f, 0)
    }

    /** Actions carry a number, under which the widget registers the intent to send. */
    private fun action(intent: PendingIntent, value: Int? = null): HostAction {
        intents += intent
        return if (value == null) HostAction(intents.size) else HostAction(intents.size, value)
    }

    private fun service(command: LampCommand, flag: Int) = PendingIntent.getForegroundService(
        context, 0, LampService.intent(context, command), flag or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        const val IMMUTABLE = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}
