package app.glow

import android.app.Activity
import android.app.TaskStackBuilder
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleStartEffect
import dagger.hilt.android.AndroidEntryPoint

/**
 * One activity per page, as in Android's settings, so that the system animates opening and the back
 * gesture. In-app navigation could only imitate that.
 */
abstract class PageActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GlowTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer) { Page() }
            }
        }
    }

    @Composable
    abstract fun Page()
}

/** Reads all lamps whenever the page becomes visible, since another phone may have changed them. */
@Composable
private fun RefreshOnStart(home: HomeViewModel) = LifecycleStartEffect(Unit) {
    home.refresh()
    onStopOrDispose {}
}

@AndroidEntryPoint
class MainActivity : PageActivity() {
    private val home by viewModels<HomeViewModel>()

    @Composable
    override fun Page() {
        val rooms = home.rooms.collectAsState().value ?: return // Still loading.
        val scenes by home.scenes.collectAsState()
        var introduced by rememberSaveable { mutableStateOf(false) }
        RefreshOnStart(home)
        LaunchedEffect(Unit) {
            if (rooms.isEmpty() && !introduced) addLamp()
            introduced = true
        }
        HomeScreen(
            rooms, scenes, home::change, home::changeAll,
            onOpen = { startActivity(RoomActivity.intent(this, it.name)) },
            onAdd = ::addLamp,
            onSaveScene = home::saveScene,
            onDeleteScene = home::deleteScene,
        )
    }

    private fun addLamp() = startActivity(Intent(this, AddLampActivity::class.java))
}

@AndroidEntryPoint
class RoomActivity : PageActivity(), RoomActions {
    private val home by viewModels<HomeViewModel>()
    private var roomName by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        roomName = savedInstanceState?.getString(ROOM) ?: intent.getStringExtra(ROOM).orEmpty()
        super.onCreate(savedInstanceState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(ROOM, roomName) // The room may have been renamed since.
    }

    @Composable
    override fun Page() {
        val rooms = home.rooms.collectAsState().value ?: return // Still loading.
        val scenes by home.scenes.collectAsState()
        RefreshOnStart(home)
        LaunchedEffect(rooms) { if (rooms.none { it.name == roomName }) finish() }
        rooms.find { it.name == roomName }?.let { room -> RoomScreen(room, scenes, { home.change(room, it) }, this) }
    }

    override fun back() = finish()
    override fun saveScene(scene: Scene) = home.saveScene(scene)
    override fun deleteScene(scene: Scene) = home.deleteScene(scene)
    override suspend fun pin(lamp: Lamp) = home.pin(lamp)
    override fun removeLamp(lamp: Lamp) = home.removeLamp(lamp)
    override fun openSurfaces() = startActivity(Intent(this, SurfacesActivity::class.java))
    override fun openProtocolTest() = startActivity(Intent(this, ProtocolTestActivity::class.java))

    override fun saveLamp(lamp: Lamp, name: String, room: String, pin: String) {
        home.saveLamp(lamp, name, room, pin)
        roomName = room
    }

    companion object {
        private const val ROOM = "room"
        fun intent(context: Context, room: String): Intent =
            Intent(context, RoomActivity::class.java).putExtra(ROOM, room)

        /** For opening from outside the app: back leads to Home. */
        fun stack(context: Context, room: String): TaskStackBuilder =
            TaskStackBuilder.create(context).addNextIntentWithParentStack(intent(context, room).setAction(room))
    }
}

@AndroidEntryPoint
class AddLampActivity : PageActivity() {
    private val onboarding by viewModels<OnboardingViewModel>()
    private var added by mutableStateOf(false)
    private val setUp = registerForActivityResult(StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) added = true
    }

    @Composable
    override fun Page() {
        if (added) {
            LampAddedScreen(onDone = ::finish, onSurfaces = { startActivity(Intent(this, SurfacesActivity::class.java)) }) {
                onboarding.restart()
                added = false
            }
        } else {
            FindLampScreen(onboarding, onPick = { setUp.launch(SetUpLampActivity.intent(this, it)) }, onBack = ::finish)
        }
    }
}

@AndroidEntryPoint
class SetUpLampActivity : PageActivity() {
    private val onboarding by viewModels<OnboardingViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onboarding.pick(requireNotNull(intent.getStringExtra(ADDRESS)))
    }

    @Composable
    override fun Page() = SetUpLampScreen(
        onboarding,
        onSaved = {
            setResult(Activity.RESULT_OK)
            finish()
        },
        onBack = ::finish,
    )

    companion object {
        private const val ADDRESS = "address"
        fun intent(context: Context, advert: Advert): Intent =
            Intent(context, SetUpLampActivity::class.java).putExtra(ADDRESS, advert.address)
    }
}

@AndroidEntryPoint
class ProtocolTestActivity : PageActivity() {
    private val debug by viewModels<DebugViewModel>()

    @Composable
    override fun Page() = DebugScreen(debug)
}
