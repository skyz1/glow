package app.glow

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.glance.appwidget.updateAll
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Passes changes on to everything outside the app. All changes happen in this process, so no polling. */
@Singleton
class Surfaces @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val repository: LampRepository,
    private val scenes: Scenes,
    private val scope: CoroutineScope,
) {
    fun keepUpToDate() {
        scope.launch {
            repository.lamps.collectLatest {
                delay(50) // Skips the values in between while a slider moves.
                RoomWidget().updateAll(context)
                HomeWidget().updateAll(context)
            }
        }
        scope.launch {
            repository.lamps.map { it.toRooms().size }.distinctUntilChanged().collect(::offerRoomTiles)
        }
        scope.launch {
            scenes.all.collect {
                ScenesWidget().updateAll(context)
                publishShortcuts(it.offeredIn(null))
            }
        }
    }

    private fun offerRoomTiles(rooms: Int) = ROOM_TILES.forEachIndexed { index, tile ->
        val state = if (index < rooms) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, tile), state, PackageManager.DONT_KILL_APP,
        )
    }

    private fun publishShortcuts(scenes: List<Scene>) {
        val manager = context.getSystemService(ShortcutManager::class.java)
        manager.dynamicShortcuts = scenes.take(minOf(4, manager.maxShortcutCountPerActivity)).map { scene ->
            ShortcutInfo.Builder(context, "scene-${scene.id}")
                .setShortLabel(scene.name)
                .setIcon(Icon.createWithResource(context, R.mipmap.ic_shortcut))
                .setIntent(
                    Intent(context, SceneShortcutActivity::class.java)
                        .setAction(LampCommand.Apply(null, scene.id).encode()),
                )
                .build()
        }
    }
}

/** Shortcuts can only open activities, so this one passes the command on without showing anything. */
class SceneShortcutActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LampCommand.decode(intent.action)?.let { startForegroundService(LampService.intent(this, it)) }
        finish()
    }
}
