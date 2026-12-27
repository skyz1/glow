package app.glow

import android.app.ForegroundServiceStartNotAllowedException
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.activity.ComponentActivity
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

abstract class LampTile : TileService() {
    @Inject lateinit var repository: LampRepository
    @Inject lateinit var commands: LampCommands
    @Inject lateinit var scope: CoroutineScope
    private var listening: Job? = null

    /** Rooms this tile switches. */
    abstract fun rooms(all: List<LampRoom>): List<LampRoom>

    /** Null for the whole home. */
    abstract fun command(rooms: List<LampRoom>): LampCommand?

    override fun onStartListening() {
        listening?.cancel()
        listening = scope.launch { repository.lamps.collect { show(rooms(it.toRooms())) } }
    }

    override fun onStopListening() {
        listening?.cancel()
    }

    private fun show(rooms: List<LampRoom>) {
        val tile = qsTile ?: return
        tile.state = if (rooms.isEmpty()) Tile.STATE_UNAVAILABLE else if (rooms.anyOn()) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        label(rooms)?.let { tile.label = it }
        tile.subtitle = when {
            rooms.isEmpty() -> "No lamp"
            rooms.any { it.pending } -> "Updating…"
            rooms.all { it.error != null } -> rooms.first().error?.shortText()
            rooms.size == 1 -> rooms.single().state?.let { if (it.on) "${it.level} %" else "Off" }
            else -> "${rooms.count { it.on && it.error == null }} on"
        }
        tile.updateTile()
    }

    open fun label(rooms: List<LampRoom>): String? = null

    override fun onClick() {
        scope.launch {
            val command = command(rooms(repository.lamps.first().toRooms())) ?: return@launch
            try {
                startForegroundService(LampService.intent(this@LampTile, command))
            } catch (e: ForegroundServiceStartNotAllowedException) {
                // The open Quick Settings panel keeps this process alive, if only that long.
                Log.w("Glow", "Tile runs without the service", e)
                commands.run(command)
            }
        }
    }
}

@AndroidEntryPoint
class HomeTile : LampTile() {
    override fun rooms(all: List<LampRoom>) = all
    override fun command(rooms: List<LampRoom>) = LampCommand.Toggle(null)
}

/** Android needs a class per tile. Each shows the room at its position, in the order they were added. */
abstract class RoomTile(private val index: Int) : LampTile() {
    override fun rooms(all: List<LampRoom>) = listOfNotNull(all.getOrNull(index))
    override fun command(rooms: List<LampRoom>) = rooms.firstOrNull()?.let { LampCommand.Toggle(it.lamps.first().address) }
    override fun label(rooms: List<LampRoom>) = rooms.firstOrNull()?.name
}

@AndroidEntryPoint class RoomTile1 : RoomTile(0)
@AndroidEntryPoint class RoomTile2 : RoomTile(1)
@AndroidEntryPoint class RoomTile3 : RoomTile(2)
@AndroidEntryPoint class RoomTile4 : RoomTile(3)

// ponytail: four rooms at most; add another class and manifest entry for more.
val ROOM_TILES = listOf(RoomTile1::class.java, RoomTile2::class.java, RoomTile3::class.java, RoomTile4::class.java)

/** Opened by a long press on a tile. */
@AndroidEntryPoint
class TileSettingsActivity : ComponentActivity() {
    @Inject lateinit var repository: LampRepository
    @Inject lateinit var scope: CoroutineScope

    @Suppress("DEPRECATION") // The typed getter needs API 33.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tile = intent.getParcelableExtra<ComponentName>(Intent.EXTRA_COMPONENT_NAME)
        val index = ROOM_TILES.indexOfFirst { it.name == tile?.className }
        val app = applicationContext
        scope.launch {
            val room = repository.lamps.first().toRooms().getOrNull(index)
            if (room != null) {
                RoomActivity.stack(app, room.name).startActivities()
            } else {
                app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        finish()
    }
}
