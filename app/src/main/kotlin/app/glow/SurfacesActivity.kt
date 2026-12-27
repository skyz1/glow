package app.glow

import android.app.PendingIntent
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Offers everything that controls the lamps without opening the app. */
@AndroidEntryPoint
class SurfacesActivity : PageActivity() {
    @Inject lateinit var repository: LampRepository

    @Composable
    override fun Page() {
        val lamps by repository.latestLamps.collectAsState()
        val rooms = lamps.orEmpty().toRooms()
        GlowPage("Widgets and tiles", onBack = ::finish) {
            if (AppWidgetManager.getInstance(this@SurfacesActivity).isRequestPinAppWidgetSupported) {
                Offers(
                    "Home screen widgets",
                    rooms.map { room -> room.name to { pinRoom(room) } } +
                        ("All rooms" to { pin(HomeWidgetReceiver::class.java) }) +
                        ("Scenes" to { pin(ScenesWidgetReceiver::class.java) }),
                )
            }
            if (Build.VERSION.SDK_INT >= 33) {
                Offers(
                    "Quick Settings tiles",
                    rooms.zip(ROOM_TILES) { room, tile -> room.name to { addTile(tile, room.name, R.drawable.ic_light) } } +
                        ("All lamps" to { addTile(HomeTile::class.java, "All lamps", R.drawable.ic_power) }),
                )
            } else {
                Text("For tiles, open Quick Settings, tap the pencil and drag the Glow tiles up.")
            }
            Text("Your lamps also appear in Android's device controls, and your scenes when you hold the Glow icon.")
        }
    }

    @Composable
    private fun Offers(title: String, offers: List<Pair<String, () -> Unit>>) = Group(title, card = false) {
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            offers.forEachIndexed { index, (name, add) ->
                SegmentedListItem(
                    onClick = add,
                    shapes = ListItemDefaults.segmentedShapes(index, offers.size),
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
                    trailingContent = { Text("Add") },
                ) { Text(name) }
            }
        }
    }

    private fun pin(receiver: Class<*>, added: PendingIntent? = null) {
        AppWidgetManager.getInstance(this).requestPinAppWidget(ComponentName(this, receiver), null, added)
    }

    private fun pinRoom(room: LampRoom) {
        val chosen = Intent(this, RoomWidgetPinnedReceiver::class.java).setAction(room.lamps.first().address)
        // Mutable, because the launcher adds the id of the new widget.
        val flags = PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        pin(RoomWidgetReceiver::class.java, PendingIntent.getBroadcast(this, 0, chosen, flags))
    }

    private fun addTile(tile: Class<*>, label: String, icon: Int) {
        if (Build.VERSION.SDK_INT < 33) return
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, tile), label, Icon.createWithResource(this, icon), mainExecutor,
        ) {}
    }
}
