package app.glow

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.View.MeasureSpec.EXACTLY
import android.view.View.MeasureSpec.makeMeasureSpec
import android.widget.FrameLayout
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Runs the widgets in Android 17's own code. Pictures end up in build/widgets. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class, qualifiers = "w400dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetTest {
    private val activity = Robolectric.buildActivity(HostActivity::class.java).setup().get()
    private val density = activity.resources.displayMetrics.density

    private fun room(state: LampState?, error: LampError? = null) =
        LampRoom("Bedroom", listOf(Lamp("AA:01", "Lamp", "Bedroom", state, 0, pending = false, error)))

    private fun show(name: String, width: Int, height: Int, create: (FrameLayout) -> View): View {
        val frame = FrameLayout(activity)
        activity.setContentView(frame)
        val view = create(frame)
        val (w, h) = (width * density).toInt() to (height * density).toInt()
        frame.addView(view, FrameLayout.LayoutParams(w, h))
        settle()
        view.measure(makeMeasureSpec(w, EXACTLY), makeMeasureSpec(h, EXACTLY))
        view.layout(0, 0, w, h)
        picture(view, name)
        return view
    }

    private fun widget(name: String, room: LampRoom, width: Int = 300, height: Int = 190) =
        show(name, width, height) { InteractiveRoomWidget(activity, room).build().apply(activity, it) }

    private fun picture(view: View, name: String) {
        repeat(3) { // The player settles over a few frames.
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            settle()
            if (it == 2) {
                val file = File("build/widgets/$name.png").apply { parentFile!!.mkdirs() }
                file.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            }
        }
    }

    /** Lets Android's animations finish. */
    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS)

    private var downAt = 0L

    private fun View.touch(action: Int, xDp: Float, yDp: Float) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downAt = now
        val event = MotionEvent.obtain(downAt, now, action, xDp * density, yDp * density, 0)
        dispatchTouchEvent(event)
        shadowOf(Looper.getMainLooper()).idle() // No time passes, or a tap becomes a long press.
        draw(Canvas(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun sentCommand(): LampCommand? {
        val intent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedService ?: return null
        val command = LampCommand.decode(intent.action)
        return if (command is LampCommand.Slide) {
            command.withValue(activity.filledIn?.getStringExtra(EXTRA_SLIDER_VALUE))
        } else {
            command
        }
    }

    /** Android merges [filledIn] into a mutable pending intent; Robolectric leaves it out. */
    class HostActivity : Activity() {
        var filledIn: Intent? = null

        override fun startIntentSender(
            sender: IntentSender, fillIn: Intent?, mask: Int, values: Int, extra: Int, options: Bundle?,
        ) {
            filledIn = fillIn
            super.startIntentSender(sender, fillIn, mask, values, extra, options)
        }
    }

    @Test fun draggingSendsTheValueOnRelease() {
        val view = widget("room", room(LampState(true, 40, 2700)))
        view.touch(MotionEvent.ACTION_DOWN, 100f, 108f)
        (1..10).forEach { view.touch(MotionEvent.ACTION_MOVE, 100f + 8.28f * it, 108f) } // 30 % of the 276 dp track.
        picture(view, "room-dragging")
        assertNull("nothing goes out before the release", sentCommand())
        view.touch(MotionEvent.ACTION_UP, 182.8f, 108f)
        val sent = sentCommand() as LampCommand.Set
        assertEquals("AA:01", sent.lamp)
        assertEquals(70f, sent.change.brightness!!.toFloat(), 1f)
    }

    @Test fun warmthSliderIsIndependent() {
        val view = widget("room-warmth", room(LampState(true, 40, 2700)))
        view.touch(MotionEvent.ACTION_DOWN, 50f, 160f)
        (1..10).forEach { view.touch(MotionEvent.ACTION_MOVE, 50f + 13.8f * it, 160f) } // Half the track.
        view.touch(MotionEvent.ACTION_UP, 188f, 160f)
        val change = (sentCommand() as LampCommand.Set).change
        assertNull(change.brightness)
        assertEquals(4600f, change.cct!!.toFloat(), 60f)
    }

    @Test fun powerButtonToggles() {
        val view = widget("room-off", room(LampState(false, 40, 2700)))
        view.touch(MotionEvent.ACTION_DOWN, 262f, 40f)
        view.touch(MotionEvent.ACTION_UP, 262f, 40f)
        assertEquals(LampCommand.Toggle("AA:01"), sentCommand())
    }

    @Test fun fitsSmallSizesAndLongMessages() {
        widget("room-small", room(LampState(true, 100, 6500)), 180, 60)
        widget("room-medium", room(LampState(true, 100, 6500)), 180, 110)
        widget("room-tall", room(LampState(true, 60, 4600)), 380, 260)
        widget("room-error", room(LampState(true, 40, 2700), LampError.OUT_OF_RANGE), 220, 120)
        widget("room-unknown", room(null), 220, 120)
    }

    @Test fun hidesSlidersWhenTheLauncherShrinksTheWidgetWithoutAWord() {
        val view = widget("resize-before", room(LampState(true, 40, 2700)), 300, 190)
        fun resize(height: Int, name: String) {
            val (w, h) = (300 * density).toInt() to (height * density).toInt()
            view.layoutParams = FrameLayout.LayoutParams(w, h)
            view.measure(makeMeasureSpec(w, EXACTLY), makeMeasureSpec(h, EXACTLY))
            view.layout(0, 0, w, h)
            picture(view, name)
        }
        resize(125, "resize-one")
        resize(64, "resize-none")
        resize(190, "resize-back")
    }

    @Test fun previewsAreValidWidgetLayouts() {
        listOf("room" to R.layout.preview_room, "home" to R.layout.preview_home, "scenes" to R.layout.preview_scenes)
            .forEach { (name, layout) ->
                assertNotNull(show("preview-$name", 250, if (name == "home") 200 else 130) {
                    android.widget.RemoteViews(activity.packageName, layout).apply(activity, it)
                })
            }
    }
}
