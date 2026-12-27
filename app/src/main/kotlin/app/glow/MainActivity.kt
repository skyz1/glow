@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.glow

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.serialization.Serializable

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

@Serializable private data object HomeKey : NavKey
@Serializable private data class RoomKey(val name: String) : NavKey
@Serializable private data object ProtocolTestKey : NavKey
@Serializable private data object FindLampKey : NavKey
@Serializable private data object SetUpLampKey : NavKey
@Serializable private data object LampAddedKey : NavKey

@Composable
private fun Glow(
    home: HomeViewModel,
    onboarding: OnboardingViewModel,
    debug: DebugViewModel,
    requestedRoom: String?,
    onRequestHandled: () -> Unit,
) {
    val loadedRooms by home.rooms.collectAsState()
    val scenes by home.scenes.collectAsState()
    val rooms = loadedRooms ?: return
    val stack = rememberNavBackStack(if (rooms.isEmpty()) FindLampKey else HomeKey)
    fun show(vararg keys: NavKey) {
        stack.clear()
        stack.addAll(keys)
    }
    fun goBack() {
        if (stack.last() == FindLampKey) onboarding.stopScan()
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    LaunchedEffect(requestedRoom) {
        if (requestedRoom != null && rooms.any { it.name == requestedRoom }) show(HomeKey, RoomKey(requestedRoom))
        onRequestHandled()
    }
    LaunchedEffect(rooms) {
        if (rooms.isEmpty() && stack.first() == HomeKey) {
            onboarding.restart()
            show(FindLampKey)
        } else if (stack.any { key -> key is RoomKey && rooms.none { it.name == key.name } }) {
            show(HomeKey)
        }
    }
    LifecycleStartEffect(Unit) {
        home.refresh()
        onStopOrDispose {}
    }

    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    NavDisplay(
        stack,
        onBack = ::goBack,
        // The back gesture keeps Navigation's default: the screen shrinks and reveals the previous one.
        transitionSpec = { fadeIn(effects) + scaleIn(spatial, initialScale = 0.94f) togetherWith fadeOut(effects) },
        popTransitionSpec = { fadeIn(effects) togetherWith fadeOut(effects) + scaleOut(spatial, targetScale = 0.94f) },
        entryProvider = entryProvider {
            entry<HomeKey> {
                Page {
                    HomeScreen(
                        loadedRooms.orEmpty(), scenes, home::change, home::changeAll,
                        onOpen = { stack.add(RoomKey(it.name)) },
                        onAdd = {
                            onboarding.restart()
                            stack.add(FindLampKey)
                        },
                        onSaveScene = home::saveScene,
                        onDeleteScene = home::deleteScene,
                    )
                }
            }
            entry<RoomKey> { key ->
                Page {
                    loadedRooms?.find { it.name == key.name }?.let { room ->
                        RoomScreen(room, scenes, { home.change(room, it) }, object : RoomActions {
                            override fun back() = goBack()
                            override fun saveScene(scene: Scene) = home.saveScene(scene)
                            override fun deleteScene(scene: Scene) = home.deleteScene(scene)
                            override suspend fun pin(lamp: Lamp) = home.pin(lamp)

                            override fun saveLamp(lamp: Lamp, name: String, room: String, pin: String) =
                                home.saveLamp(lamp, name, room, pin)

                            override fun removeLamp(lamp: Lamp) = home.removeLamp(lamp)

                            override fun openProtocolTest() {
                                stack.add(ProtocolTestKey)
                            }
                        })
                    }
                }
            }
            entry<ProtocolTestKey> { Page { DebugScreen(debug) } }
            entry<FindLampKey> {
                Page {
                    FindLampScreen(
                        onboarding,
                        onPicked = { stack.add(SetUpLampKey) },
                        onCancel = if (stack.first() == HomeKey) ::goBack else null,
                    )
                }
            }
            entry<SetUpLampKey> {
                Page { SetUpLampScreen(onboarding, onSaved = { show(HomeKey, LampAddedKey) }, onBack = ::goBack) }
            }
            entry<LampAddedKey> {
                Page {
                    LampAddedScreen(onDone = ::goBack) {
                        onboarding.restart()
                        show(HomeKey, FindLampKey)
                    }
                }
            }
        },
    )
}

/** Opaque and rounded like the display, so that a shrinking screen looks like a sheet over the previous one. */
@Composable
private fun Page(content: @Composable () -> Unit) =
    Surface(Modifier.fillMaxSize(), shape = MaterialTheme.shapes.extraLarge, content = content)
