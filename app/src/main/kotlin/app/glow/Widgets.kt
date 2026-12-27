package app.glow

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.action.actionStartService
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.components.FilledButton
import androidx.glance.appwidget.components.Scaffold
import androidx.glance.appwidget.components.SquareIconButton
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun repository(): LampRepository
    fun scenes(): Scenes
}

private fun Context.glow() = EntryPointAccessors.fromApplication(this, WidgetEntryPoint::class.java)

private val LAMP = stringPreferencesKey("lamp")

/** One room, chosen when the widget is added or reconfigured; otherwise the first. */
class RoomWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(DpSize(110.dp, 56.dp), DpSize(180.dp, 110.dp), DpSize(180.dp, 180.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val lampsNow = context.glow().repository().lamps
        val initial = lampsNow.first()
        provideContent {
            val lamps by lampsNow.collectAsState(initial)
            val rooms = lamps.toRooms()
            val chosen = currentState(LAMP)
            GlanceTheme {
                Frame {
                    val room = if (chosen == null) rooms.firstOrNull() else rooms.find { it.has(chosen) }
                    if (room == null) NoLamps() else RoomContent(room)
                }
            }
        }
    }

    @Composable
    private fun RoomContent(room: LampRoom) {
        val size = LocalSize.current
        val lamp = room.lamps.first().address
        Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            RoomRow(room)
            if (size.height >= 110.dp) {
                Spacer(GlanceModifier.height(8.dp))
                Steps {
                    icon(R.drawable.ic_remove, "Dim ${room.name}", LampCommand.Dim(lamp, -10))
                    if (size.height >= 180.dp) {
                        listOf(25, 50, 100).forEach { text("$it", "${room.name} $it percent", LampCommand.Set(lamp, LampChange(brightness = it))) }
                    } else {
                        text(room.state?.let { "${it.level} %" } ?: "–", "Refresh ${room.name}", LampCommand.Set(lamp, LampChange()))
                    }
                    icon(R.drawable.ic_add, "Brighten ${room.name}", LampCommand.Dim(lamp, 10))
                }
            }
            if (size.height >= 180.dp) {
                Spacer(GlanceModifier.height(8.dp))
                Steps {
                    listOf("Warm" to 2700, "Neutral" to 4000, "Cool" to 6500).forEach { (name, cct) ->
                        text(name, "${room.name} $name", LampCommand.Set(lamp, LampChange(power = true, cct = cct)))
                    }
                }
            }
        }
    }
}

/** All rooms, and the switch for everything. */
class HomeWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val lampsNow = context.glow().repository().lamps
        val initial = lampsNow.first()
        provideContent {
            val lamps by lampsNow.collectAsState(initial)
            val rooms = lamps.toRooms()
            GlanceTheme {
                Frame {
                    if (rooms.isEmpty()) return@Frame NoLamps()
                    Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        val fitting = ((LocalSize.current.height - 80.dp) / 60.dp).toInt().coerceIn(1, 4)
                        rooms.take(fitting).forEach {
                            RoomRow(it)
                            Spacer(GlanceModifier.height(8.dp))
                        }
                        FilledButton(
                            if (rooms.anyOn()) "All off" else "All on", tap(LampCommand.Toggle(null)),
                            GlanceModifier.fillMaxWidth(), icon = ImageProvider(R.drawable.ic_power),
                        )
                    }
                }
            }
        }
    }
}

/** Scenes for the whole home. */
class ScenesWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val scenesNow = context.glow().scenes().all
        val initial = scenesNow.first()
        provideContent {
            val scenes by scenesNow.collectAsState(initial)
            GlanceTheme {
                Frame {
                    val size = LocalSize.current
                    val columns = (size.width / 90.dp).toInt().coerceIn(1, 4)
                    val rows = ((size.height - 16.dp) / 56.dp).toInt().coerceAtLeast(1)
                    Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        scenes.offeredIn(null).take(columns * rows).chunked(columns).forEachIndexed { index, row ->
                            if (index > 0) Spacer(GlanceModifier.height(8.dp))
                            Steps { row.forEach { text(it.name, "Scene ${it.name}", LampCommand.Apply(null, it.id)) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Frame(content: @Composable () -> Unit) =
    Scaffold(GlanceModifier.appWidgetBackground(), horizontalPadding = 12.dp) {
        Box(GlanceModifier.fillMaxSize().padding(vertical = 8.dp)) { content() }
    }

@Composable
private fun NoLamps() {
    val context = LocalContext.current
    Box(
        GlanceModifier.fillMaxSize().clickable(actionStartActivity(Intent(context, MainActivity::class.java))),
        Alignment.Center,
    ) { Text("Open Glow to add or choose a lamp", style = TextStyle(GlanceTheme.colors.onSurface)) }
}

/** Name and honest state, opening the room, next to its switch. */
@Composable
private fun RoomRow(room: LampRoom) {
    val context = LocalContext.current
    val colors = GlanceTheme.colors
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(
            GlanceModifier.defaultWeight()
                .clickable(actionStartActivity(RoomActivity.intent(context, room.name).setAction(room.name))),
        ) {
            Text(room.name, style = TextStyle(colors.onSurface, 16.sp, FontWeight.Medium), maxLines = 1)
            Text(
                room.shortStatus(), maxLines = 2,
                style = TextStyle(if (room.error != null) colors.error else colors.onSurfaceVariant, 12.sp),
            )
        }
        Spacer(GlanceModifier.width(8.dp))
        SquareIconButton(
            ImageProvider(R.drawable.ic_power),
            if (room.on) "Turn off ${room.name}" else "Turn on ${room.name}",
            tap(LampCommand.Toggle(room.lamps.first().address)),
            GlanceModifier.size(52.dp),
            backgroundColor = if (room.on) colors.primary else colors.secondaryContainer,
            contentColor = if (room.on) colors.onPrimary else colors.onSecondaryContainer,
        )
    }
}

private class Step(val text: String?, val icon: Int?, val description: String, val command: LampCommand)

private class StepsScope {
    val steps = mutableListOf<Step>()
    fun text(text: String, description: String, command: LampCommand) = steps.add(Step(text, null, description, command))
    fun icon(icon: Int, description: String, command: LampCommand) = steps.add(Step(null, icon, description, command))
}

/** Equal segments in a row, since widgets have no sliders to drag. */
@Composable
private fun Steps(build: StepsScope.() -> Unit) {
    val colors = GlanceTheme.colors
    Row(GlanceModifier.fillMaxWidth().height(48.dp)) {
        StepsScope().apply(build).steps.forEachIndexed { index, step ->
            if (index > 0) Spacer(GlanceModifier.width(4.dp))
            Box(
                GlanceModifier.defaultWeight().height(48.dp).cornerRadius(16.dp).background(colors.secondaryContainer)
                    .clickable(tap(step.command)).semantics { contentDescription = step.description },
                Alignment.Center,
            ) {
                step.text?.let {
                    Text(
                        it, maxLines = 1,
                        style = TextStyle(colors.onSecondaryContainer, 14.sp, FontWeight.Medium, textAlign = TextAlign.Center),
                    )
                }
                step.icon?.let {
                    Image(
                        ImageProvider(it), null, GlanceModifier.size(24.dp),
                        colorFilter = ColorFilter.tint(colors.onSecondaryContainer),
                    )
                }
            }
        }
    }
}

@Composable
private fun tap(command: LampCommand): Action =
    actionStartService(LampService.intent(LocalContext.current, command), isForegroundService = true)

class RoomWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = RoomWidget()
}

class HomeWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = HomeWidget()
}

class ScenesWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = ScenesWidget()
}

private suspend fun chooseRoom(context: Context, widget: Int, lamp: String) {
    val id = GlanceAppWidgetManager(context).getGlanceIdBy(widget)
    updateAppWidgetState(context, id) { it[LAMP] = lamp }
    RoomWidget().update(context, id)
}

private fun Intent.widgetId() = getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)

/** Called by the launcher after the user accepted a room widget offered in the app. */
@AndroidEntryPoint
class RoomWidgetPinnedReceiver : BroadcastReceiver() {
    @Inject lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val lamp = intent.action ?: return
        val widget = intent.widgetId().takeIf { it != AppWidgetManager.INVALID_APPWIDGET_ID } ?: return
        val pending = goAsync()
        scope.launch {
            try {
                chooseRoom(context, widget, lamp)
            } finally {
                pending.finish()
            }
        }
    }
}

@AndroidEntryPoint
class RoomWidgetConfigActivity : PageActivity() {
    @Inject lateinit var repository: LampRepository
    @Inject lateinit var scope: CoroutineScope

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        if (intent.widgetId() == AppWidgetManager.INVALID_APPWIDGET_ID) finish()
    }

    @Composable
    override fun Page() {
        val lamps by repository.latestLamps.collectAsState()
        GlowPage("Which room?", onBack = ::finish) {
            val rooms = lamps.orEmpty().toRooms()
            if (lamps != null && rooms.isEmpty()) androidx.compose.material3.Text("Add a lamp in Glow first.")
            rooms.forEachIndexed { index, room ->
                SegmentedListItem(
                    onClick = { choose(room) },
                    shapes = ListItemDefaults.segmentedShapes(index, rooms.size),
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
                ) { androidx.compose.material3.Text(room.name) }
            }
        }
    }

    private fun choose(room: LampRoom) {
        scope.launch {
            chooseRoom(applicationContext, intent.widgetId(), room.lamps.first().address)
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, intent.widgetId()))
            finish()
        }
    }
}
