@file:SuppressLint("RestrictedApi") // RemoteCompose is alpha, and its widget profile not public yet.

package app.glow

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.text.TextPaint
import android.text.TextUtils
import android.view.accessibility.AccessibilityManager
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.remote.core.operations.Header
import androidx.compose.remote.core.operations.layout.managers.ColumnLayout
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
 */
@RequiresApi(37)
class InteractiveRoomWidget(private val context: Context, private val room: LampRoom, widthDp: Int, private val heightDp: Int) {
    private val density = context.resources.displayMetrics.density
    private val width = widthDp * density
    private val pad = 12.dp
    private val padY = (if (heightDp >= 130) 12 else if (heightDp >= 76) 8 else 4).dp

    /** As many sliders as fit below the title, each at least 32 dp high and at most 56. */
    private val spaceLeft = heightDp - 2 * (padY / density).toInt() - TITLE_DP
    private val sliders = (spaceLeft / (32 + GAP_DP)).coerceIn(0, 2)
    private val sliderHeight = if (sliders == 0) 0f else (spaceLeft / sliders - GAP_DP).coerceAtMost(56).dp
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

    fun build(): RemoteViews {
        val document = RemoteComposeContextAndroid(
            RcPlatformProfiles.WIDGETS_V7,
            RemoteComposeWriter.HTag(Header.DOC_CONTENT_DESCRIPTION, "${room.name}: ${room.shortStatus()}"),
            RemoteComposeWriter.HTag(Header.FEATURE_DISALLOW_INTERCEPT_TOUCH, 1),
        ) {
            root {
                column(
                    RecordingModifier().fillMaxSize().background(background).padding(pad, padY, pad, padY),
                    vertical = ColumnLayout.CENTER,
                ) {
                    title()
                    room.state?.let { state ->
                        if (sliders >= 1) {
                            space()
                            slider(LampCommand.Slide(lamp, warmth = false), state.level, 0..100, " %", null)
                        }
                        if (sliders >= 2) {
                            space()
                            val colors = WARM_TO_COOL.map { it.toArgb() }.toIntArray()
                            slider(LampCommand.Slide(lamp, warmth = true), state.cct, LampProtocol.CCT_RANGE, " K", colors)
                        }
                    }
                }
            }
        }.buffer()
        return RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(document)).build()).apply {
            intents.forEachIndexed { index, intent -> setOnClickPendingIntent(index + 1, intent) }
        }
    }

    private fun RemoteComposeContextAndroid.space() = box(RecordingModifier().fillMaxWidth().height(GAP_DP.dp.toInt())) {}

    private fun RemoteComposeContextAndroid.title() = row(RecordingModifier().fillMaxWidth().height(TITLE_DP.dp.toInt())) {
        val button = TITLE_DP.dp
        val textWidth = width - 2 * pad - button
        val open = RoomActivity.stack(context, room.name).getPendingIntent(0, IMMUTABLE)
        canvas(RecordingModifier().width(textWidth.toInt()).fillMaxHeight().onClick(action(open))) {
            text(room.name, 17.dp, 17.dp, textWidth - 8.dp)
            text(room.shortStatus(), 12.dp, 38.dp, textWidth - 8.dp)
        }
        canvas(RecordingModifier().width(button.toInt()).fillMaxHeight().onClick(action(service(LampCommand.Toggle(lamp), IMMUTABLE)))) {
            painter.setColor(if (room.on) content else control).commit()
            drawRoundRect(0f, 0f, button, button, 16.dp, 16.dp)
            // The power symbol: an open circle with a line at the top.
            painter.setColor(if (room.on) background else content).setStyle(Paint.Style.STROKE).setStrokeWidth(2.5f * density)
                .setStrokeCap(Paint.Cap.ROUND).commit()
            drawArc(17.dp, 18.dp, 35.dp, 36.dp, -50f, 280f)
            drawLine(26.dp, 16.dp, 26.dp, 26.dp)
            painter.setStyle(Paint.Style.FILL).commit()
        }
    }

    private fun RemoteComposeContextAndroid.text(text: String, size: Float, centerY: Float, maxWidth: Float) {
        val paint = TextPaint().apply { textSize = size }
        val fitting = TextUtils.ellipsize(text, paint, maxWidth, TextUtils.TruncateAt.END).toString()
        painter.setColor(content).setTextSize(size).commit()
        drawTextAnchored(fitting, 0f, centerY, -1f, 0f, 0)
    }

    /**
     * The value moves with the finger from wherever it starts, as in Android's device controls. The
     * library can also jump to the finger, but then adds momentum, which might end at full brightness.
     */
    private fun RemoteComposeContextAndroid.slider(
        command: LampCommand, value: Int, range: IntRange, unit: String, gradient: IntArray?,
    ) {
        // Reserved first, because the action is written before the value it sends.
        val released = writer.nextId()
        // Mutable, because Android adds the value. The empty onTouchDown makes Android report the release.
        val action = action(service(command, PendingIntent.FLAG_MUTABLE), released)
        canvas(RecordingModifier().fillMaxWidth().height(sliderHeight.toInt()).onTouchDown().onTouchUp(action)) {
            val track = width - 2 * pad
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
                    end, track, Rc.FloatExpression.DIV, track - thumb, Rc.FloatExpression.MUL,
                )
                painter.setColor(android.graphics.Color.BLACK).commit()
                drawRoundRect(left, 0f, floatExpression(left, thumb, Rc.FloatExpression.ADD), height, thumb / 2, thumb / 2)
            }
        }
    }

    private fun RemoteComposeContextAndroid.label(text: Int, color: Int, track: Float) {
        painter.setColor(color).setTextSize(14.dp).commit()
        drawTextAnchored(text, track / 2, sliderHeight / 2, 0f, 0f, 0)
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
        const val TITLE_DP = 52
        const val GAP_DP = 8
        const val IMMUTABLE = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}

/** The size Android reports for a widget in portrait, in dp. */
fun AppWidgetManager.portraitSize(widget: Int) = getAppWidgetOptions(widget).let {
    it.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 180) to it.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 110)
}
