package app.glow

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Two rooms on the fake transport, so the interactive preview reacts like the app. */
@Composable
private fun FakeHome(content: @Composable (LampRepository, List<LampRoom>) -> Unit) = GlowTheme {
    val scope = rememberCoroutineScope()
    val repository = remember {
        val dao = FakeDao()
        runBlocking {
            dao.save(SavedLamp("A", "Lamp", "Living room", LampState(true, 70, 3000), System.currentTimeMillis()))
            dao.save(SavedLamp("B", "Lamp", "Bedroom", LampState(false, 10, 5000), System.currentTimeMillis()))
        }
        val transport = FakeLampTransport(FakeLamp("A"), FakeLamp("B").apply { nearby = false })
        LampRepository(dao, transport, Settings(FakeDataStore()), scope, TimeSource.Monotonic)
    }
    val lamps by repository.lamps.collectAsState(remember { runBlocking { repository.lamps.first() } })
    Surface { content(repository, lamps.toRooms()) }
}

private fun LampRepository.change(room: LampRoom, change: LampChange) = room.lamps.forEach { set(it.address, change) }

@PreviewLightDark
@Preview(name = "Large font", fontScale = 2f)
@Composable
private fun HomePreview() = FakeHome { repository, rooms ->
    HomeScreen(
        rooms, STARTER_SCENES, repository::change,
        onChangeAll = { change -> rooms.forEach { repository.change(it, change) } }, onOpen = {}, onAdd = {},
        onSaveScene = {}, onDeleteScene = {},
    )
}

@PreviewLightDark
@Preview(name = "Large font", fontScale = 2f)
@Composable
private fun RoomPreview() = FakeHome { repository, rooms ->
    val room = rooms.first()
    RoomScreen(room, STARTER_SCENES, { repository.change(room, it) }, object : RoomActions {
        override fun back() = Unit
        override fun saveScene(scene: Scene) = Unit
        override fun deleteScene(scene: Scene) = Unit
        override suspend fun pin(lamp: Lamp) = LampProtocol.DEFAULT_PIN
        override fun saveLamp(lamp: Lamp, name: String, room: String, pin: String) = Unit
        override fun removeLamp(lamp: Lamp) = Unit
        override fun openSurfaces() = Unit
        override fun openProtocolTest() = Unit
    })
}
