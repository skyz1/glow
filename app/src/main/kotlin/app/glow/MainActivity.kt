@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.glow

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val home by viewModels<HomeViewModel>()
    private val onboarding by viewModels<OnboardingViewModel>()
    private val debug by viewModels<DebugViewModel>()

    /** A room another app surface asked for. Consumed by the UI. */
    private var requestedRoom by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) requestedRoom = intent.getStringExtra(EXTRA_ROOM)
        setContent {
            GlowTheme {
                Surface(Modifier.fillMaxSize()) {
                    Glow(home, onboarding, debug, requestedRoom) { requestedRoom = null }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        requestedRoom = intent.getStringExtra(EXTRA_ROOM)
    }

    companion object {
        const val EXTRA_ROOM = "room"
    }
}

@Composable
fun GlowTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    MaterialExpressiveTheme(
        colorScheme = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context),
        content = content,
    )
}

private enum class Screen { HOME, ROOM, ADD, PROTOCOL_TEST }

@Composable
private fun Glow(
    home: HomeViewModel,
    onboarding: OnboardingViewModel,
    debug: DebugViewModel,
    requestedRoom: String?,
    onRequestHandled: () -> Unit,
) {
    val rooms = home.rooms.collectAsState().value ?: return // Still loading.
    val scenes by home.scenes.collectAsState()
    var screen by rememberSaveable { mutableStateOf(if (rooms.isEmpty()) Screen.ADD else Screen.HOME) }
    var roomName by rememberSaveable { mutableStateOf<String?>(null) }

    if (requestedRoom != null) {
        if (rooms.any { it.name == requestedRoom }) {
            roomName = requestedRoom
            screen = Screen.ROOM
        }
        onRequestHandled()
    }
    // The last lamp was removed, or the open room is gone.
    if (screen == Screen.HOME && rooms.isEmpty()) screen = Screen.ADD
    if (screen == Screen.ROOM && rooms.none { it.name == roomName }) screen = Screen.HOME

    LifecycleStartEffect(Unit) {
        home.refresh()
        onStopOrDispose {}
    }
    BackHandler(screen == Screen.ROOM || screen == Screen.PROTOCOL_TEST) {
        screen = if (screen == Screen.PROTOCOL_TEST) Screen.ROOM else Screen.HOME
    }

    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    AnimatedContent(
        screen,
        transitionSpec = { fadeIn(effects) + scaleIn(spatial, initialScale = 0.94f) togetherWith fadeOut(effects) },
        label = "screen",
    ) { shown ->
        when (shown) {
            Screen.HOME -> HomeScreen(
                rooms, scenes, home::change, home::changeAll,
                onOpen = {
                    roomName = it.name
                    screen = Screen.ROOM
                },
                onAdd = { screen = Screen.ADD },
                onSaveScene = home::saveScene,
                onDeleteScene = home::deleteScene,
            )
            Screen.ROOM -> rooms.find { it.name == roomName }?.let { room ->
                RoomScreen(room, scenes, { home.change(room, it) }, object : RoomActions {
                    override fun back() {
                        screen = Screen.HOME
                    }

                    override fun saveScene(scene: Scene) = home.saveScene(scene)
                    override fun deleteScene(scene: Scene) = home.deleteScene(scene)
                    override suspend fun pin(lamp: Lamp) = home.pin(lamp)

                    override fun saveLamp(lamp: Lamp, name: String, room: String, pin: String) =
                        home.saveLamp(lamp, name, room, pin)

                    override fun removeLamp(lamp: Lamp) = home.removeLamp(lamp)

                    override fun openProtocolTest() {
                        screen = Screen.PROTOCOL_TEST
                    }
                })
            }
            Screen.ADD -> OnboardingScreen(onboarding, canLeave = rooms.isNotEmpty(), onDone = { screen = Screen.HOME })
            Screen.PROTOCOL_TEST -> DebugScreen(debug)
        }
    }
}
