package app.glow

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LampCommandTest {
    private val bedroom = FakeLamp("AA:01")
    private val office = FakeLamp("AA:02")
    private lateinit var repository: LampRepository
    private lateinit var commands: LampCommands

    private fun test(body: suspend TestScope.() -> Unit) = runTest {
        val settings = Settings(FakeDataStore())
        val transport = FakeLampTransport(bedroom, office)
        repository = LampRepository(FakeDao(), transport, settings, backgroundScope, testScheduler.timeSource)
        repository.save("AA:01", "Lamp", "Bedroom")
        repository.save("AA:02", "Lamp", "Office")
        commands = LampCommands(repository, Scenes(FakeSceneDao(), settings))
        listOf("AA:01", "AA:02").forEach { repository.refresh(it).join() }
        body()
    }

    private suspend fun state(address: String) = repository.lamps.first().first { it.address == address }.state!!

    @Test fun survivesTheTripThroughAnIntent() {
        listOf(
            LampCommand.Toggle(null),
            LampCommand.Toggle("AA:01"),
            LampCommand.Dim("AA:01", -10),
            LampCommand.Set("AA:01", LampChange()),
            LampCommand.Set("AA:01", LampChange(power = false, cct = 4000)),
            LampCommand.Set(null, LampChange(brightness = 50)),
            LampCommand.Slide("AA:01", warmth = true),
            LampCommand.Apply(null, 3),
        ).forEach { assertEquals(it, LampCommand.decode(it.encode())) }
        listOf(null, "", "android.intent.action.MAIN", "dim|AA:01|x", "toggle").forEach {
            assertNull(LampCommand.decode(it))
        }
    }

    @Test fun sliderValueBecomesAChange() {
        val brightness = LampCommand.Slide("AA:01", warmth = false)
        assertEquals(LampCommand.Set("AA:01", LampChange(brightness = 42)), brightness.withValue(" 42"))
        assertEquals(LampCommand.Set("AA:01", LampChange(brightness = 42)), brightness.withValue("41.7"))
        val warmth = LampCommand.Slide("AA:01", warmth = true)
        assertEquals(LampCommand.Set("AA:01", LampChange(power = true, cct = 3400)), warmth.withValue("3400"))
        listOf(null, "", "x").forEach { assertNull(brightness.withValue(it)) }
    }

    @Test fun togglesOneRoomOnly() = test {
        commands.run(LampCommand.Toggle("AA:01"))
        assertFalse(state("AA:01").on)
        assertTrue(office.writes.isEmpty())
        commands.run(LampCommand.Toggle("AA:01"))
        assertTrue(state("AA:01").on)
    }

    @Test fun homeToggleSwitchesAllOffBeforeAllOn() = test {
        commands.run(LampCommand.Toggle("AA:01"))
        commands.run(LampCommand.Toggle(null))
        assertFalse(state("AA:01").on || state("AA:02").on)
        commands.run(LampCommand.Toggle(null))
        assertTrue(state("AA:01").on && state("AA:02").on)
    }

    @Test fun dimmingNeverSwitchesOff() = test {
        commands.run(LampCommand.Dim("AA:01", -10)) // From 10 %.
        assertEquals(1, state("AA:01").level)
        commands.run(LampCommand.Dim("AA:01", 10))
        assertEquals(11, state("AA:01").level)
    }

    @Test fun appliesSceneAndIgnoresARemovedOne() = test {
        commands.run(LampCommand.Apply("AA:01", 3)) // Night
        assertEquals(LampState(true, 5, 2700), state("AA:01"))
        bedroom.writes.clear()
        commands.run(LampCommand.Apply(null, 99))
        assertTrue(bedroom.writes.isEmpty())
    }

    @Test fun serviceWaitsUntilTheLampIsFreeForOtherPhones() = test {
        commands.run(LampCommand.Toggle("AA:01"))
        assertTrue(bedroom.connected)
        val start = currentTime
        repository.awaitDisconnected()
        assertFalse(bedroom.connected || office.connected)
        assertTrue(currentTime - start <= IDLE_DISCONNECT_MS + 200)
    }
}
