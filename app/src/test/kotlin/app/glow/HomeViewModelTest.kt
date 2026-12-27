package app.glow

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val bedroom = FakeLamp("A")
    private val office = FakeLamp("B")
    private val scenes = FakeSceneDao()
    private val settings = Settings(FakeDataStore())
    private lateinit var model: HomeViewModel

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcher) {
        val transport = FakeLampTransport(bedroom, office)
        val repository = LampRepository(FakeDao(), transport, settings, backgroundScope, testScheduler.timeSource)
        repository.save("A", "Lamp", "Bedroom")
        repository.save("B", "Lamp", "Office")
        model = HomeViewModel(repository, Scenes(scenes, settings), scenes, settings)
        backgroundScope.launch { model.rooms.collect {} }
        backgroundScope.launch { model.scenes.collect {} }
        model.rooms.filterNotNull().first { it.size == 2 }
        body()
    }

    private suspend fun room(name: String) = model.rooms.filterNotNull().first().first { it.name == name }

    @Test fun sceneAppliesToOneRoomOnly() = test {
        model.change(room("Bedroom"), STARTER_SCENES.first { it.name == "Night" }.change)
        delay(5_000)
        assertEquals(LampState(true, 5, 2700), room("Bedroom").state)
        assertTrue(office.writes.isEmpty())
    }

    @Test fun allOffReachesTheOtherLampWhenOneIsAway() = test {
        model.refresh()
        delay(5_000)
        office.nearby = false
        model.changeAll(LampChange(power = false))
        delay(5_000)
        assertFalse(room("Bedroom").on)
        assertNull(room("Bedroom").error)
        delay(60_000)
        assertEquals(LampError.OUT_OF_RANGE, room("Office").error)
        assertTrue("still the last known state", room("Office").on)
        assertFalse("the unreachable lamp must not block all on", model.rooms.value!!.anyOn())
        assertTrue(room("Office").status().startsWith("Last known: On"))
    }

    @Test fun scenesFollowARenamedRoom() = test {
        model.saveScene(Scene("Reading", "Bedroom", 60, 3500))
        model.saveScene(Scene("Cleaning", null, 100, 6500))
        runCurrent()
        assertEquals(listOf("Relax", "Focus", "Night", "Reading", "Cleaning"), model.scenes.value.offeredIn("Bedroom").map { it.name })
        assertEquals(listOf("Relax", "Focus", "Night", "Cleaning"), model.scenes.value.offeredIn(null).map { it.name })

        model.saveLamp(room("Bedroom").lamps.single(), "Lamp", "Guest room", "1234")
        runCurrent()
        assertTrue(model.scenes.value.offeredIn("Guest room").any { it.name == "Reading" })
        assertEquals(setOf("Guest room", "Office"), model.rooms.value!!.map { it.name }.toSet())
    }

    @Test fun starterScenesCanBeEditedAndStayRemoved() = test {
        runCurrent()
        val night = model.scenes.value.first { it.name == "Night" }
        model.saveScene(night.copy(name = "Late", brightness = 2))
        model.deleteScene(model.scenes.value.first { it.name == "Focus" })
        runCurrent()
        assertEquals(listOf("Relax", "Late"), model.scenes.value.map { it.name })
        assertEquals("not added a second time", 2, Scenes(scenes, settings).all.first().size)
    }
}
