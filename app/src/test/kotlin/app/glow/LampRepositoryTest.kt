package app.glow

import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LampRepositoryTest {
    private val lamp = FakeLamp("A")
    private val transport = FakeLampTransport(lamp)
    private val dao = FakeDao()
    private lateinit var settings: Settings
    private lateinit var repository: LampRepository

    private fun test(body: suspend TestScope.() -> Unit) = runTest {
        settings = Settings(FakeDataStore())
        repository = LampRepository(dao, transport, settings, backgroundScope, testScheduler.timeSource)
        repository.save("A", "Lamp", "Room")
        body()
    }

    private suspend fun shown() = repository.lamps.first().single()
    private fun written(uuid: UUID) = lamp.writes.filter { it.first == uuid }.map { it.second[0].toInt() }

    @Test fun refreshReadsAndSavesTheState() = test {
        assertNull(shown().state)
        repository.refresh("A").join()
        assertEquals(LampState(true, 10, 2700), shown().state)
        assertEquals(LampState(true, 10, 2700), dao.get("A")!!.state)
        assertTrue(lamp.writes.isEmpty())
    }

    @Test fun showsChangesBeforeTheLampConfirmsThem() = test {
        repository.refresh("A").join()
        val job = repository.set("A", LampChange(brightness = 80))
        delay(1)
        assertEquals(80, shown().state!!.brightness)
        assertTrue(shown().pending)
        assertEquals(10, dao.get("A")!!.state!!.brightness)
        job.join()
        assertFalse(shown().pending)
        assertEquals(80, dao.get("A")!!.state!!.brightness)
    }

    @Test fun throttlesSliderAndSendsTheFinalValue() = test {
        repository.refresh("A").join()
        val start = currentTime
        val jobs = (1..100).map { value ->
            delay(10)
            repository.set("A", LampChange(brightness = value))
        }
        val dragged = currentTime - start
        jobs.joinAll()
        val sent = written(LampProtocol.BRIGHTNESS)
        assertEquals(100, sent.last())
        assertTrue("$sent in $dragged ms", sent.size in 5..(dragged / 100 + 2).toInt())
        assertEquals(sent.sorted(), sent)
        assertEquals(100, shown().state!!.brightness)
    }

    @Test fun rollsBackWhenTheLampRefuses() = test {
        repository.refresh("A").join()
        lamp.beforeWrite = { throw LampException("no", LampError.REFUSED) }
        repository.set("A", LampChange(brightness = 80)).join()
        assertEquals(10, shown().state!!.brightness)
        assertEquals(LampError.REFUSED, shown().error)
        assertFalse(shown().pending)

        lamp.beforeWrite = {}
        repository.set("A", LampChange(cct = 4000)).join()
        assertNull(shown().error)
        assertEquals("the refused change must not be sent later", 10, shown().state!!.brightness)
    }

    @Test fun retriesALostConnectionWithTheSameChange() = test {
        var failures = 2
        lamp.beforeWrite = { if (failures-- > 0) throw LampException("lost") }
        repository.set("A", LampChange(power = false)).join()
        assertEquals(LampState(false, 10, 2700), shown().state)
        assertNull(shown().error)
        assertEquals(3, lamp.connections)
    }

    @Test fun showsWhatAnotherPhoneChanged() = test {
        repository.refresh("A").join()
        lamp.values[LampProtocol.CCT] = LampProtocol.encodeCct(6500)
        repository.set("A", LampChange(brightness = 50)).join()
        assertEquals(LampState(true, 50, 6500), shown().state)
    }

    @Test fun setsTheLightBeforeSwitchingOn() = test {
        repository.set("A", LampChange(power = true, brightness = 5, cct = 9000)).join()
        assertEquals(
            listOf(LampProtocol.CCT, LampProtocol.BRIGHTNESS, LampProtocol.POWER),
            lamp.writes.map { it.first },
        )
        assertEquals(6500, shown().state!!.cct)
    }

    @Test fun reusesTheConnectionThenHangsUpWhenIdle() = test {
        repository.refresh("A").join()
        advanceTimeBy(IDLE_DISCONNECT_MS - 1_000)
        repository.refresh("A").join()
        assertEquals(1, lamp.connections)
        advanceTimeBy(IDLE_DISCONNECT_MS - 1_000)
        assertTrue(lamp.connected)
        advanceTimeBy(1_001)
        assertFalse(lamp.connected)
        repository.refresh("A").join()
        assertEquals(2, lamp.connections)
    }

    @Test fun fallsBackToTheFactoryPinAndRemembersIt() = test {
        lamp.pin = LampProtocol.FACTORY_PIN
        repository.refresh("A").join()
        assertNull(shown().error)
        assertEquals(LampProtocol.FACTORY_PIN, settings.pin("A"))
    }

    @Test fun tellsFailuresApart() = test {
        lamp.pin = "9999"
        assertEquals(LampError.WRONG_PIN, errorAfterRefresh())
        lamp.pin = "1234"
        transport.blocked = LampError.BLUETOOTH_OFF
        assertEquals(LampError.BLUETOOTH_OFF, errorAfterRefresh())
        transport.blocked = LampError.PERMISSION_DENIED
        assertEquals(LampError.PERMISSION_DENIED, errorAfterRefresh())
        transport.blocked = null
        lamp.nearby = false
        assertEquals(LampError.OUT_OF_RANGE, errorAfterRefresh())
    }

    @Test fun guessesNoPowerOnlyAfterARecentStrongSignal() = test {
        repository.refresh("A").join()
        advanceTimeBy(IDLE_DISCONNECT_MS + 1)
        lamp.nearby = false
        assertEquals(LampError.NO_POWER, errorAfterRefresh())
        assertEquals("last known state stays visible", 10, shown().state!!.brightness)
        advanceTimeBy(600_000)
        assertEquals(LampError.OUT_OF_RANGE, errorAfterRefresh())
    }

    @Test fun dimmingToZeroSwitchesOffAndLaterResumesTheOldBrightness() = test {
        repository.set("A", LampChange(brightness = 60)).join()
        repository.set("A", LampChange(brightness = 1)).join()
        lamp.writes.clear()
        repository.set("A", LampChange(power = false, brightness = 60)).join()
        assertEquals("only 'off' goes out", listOf(LampProtocol.POWER), lamp.writes.map { it.first })
        assertEquals(0, shown().state!!.level)

        repository.refresh("A").join()
        repository.set("A", LampChange(power = true)).join()
        assertEquals(60, shown().state!!.level)
        assertNull(dao.get("A")!!.resume)
    }

    @Test fun brightnessAloneSwitchesOnAndOff() = test {
        repository.set("A", LampChange(brightness = 0)).join()
        assertFalse(shown().state!!.on)
        repository.set("A", LampChange(brightness = 30)).join()
        assertEquals(LampState(true, 30, 2700), shown().state)
    }

    @Test fun switchesOnVisiblyWhenAnotherAppLeftZeroPercent() = test {
        lamp.values[LampProtocol.BRIGHTNESS] = LampProtocol.encodeBrightness(0)
        repository.refresh("A").join()
        assertFalse(shown().state!!.on)
        repository.set("A", LampChange(power = true)).join()
        assertTrue(shown().state!!.on)
    }

    @Test fun blinksAndRestoresTheOriginalState() = test {
        repository.blink("A").join()
        assertEquals(listOf(0, 1, 0, 1, 0, 1), written(LampProtocol.POWER))
        assertEquals(LampState(true, 10, 2700), shown().state)
        assertFalse(shown().pending)
    }

    @Test fun blinkRestoresTheOriginalStateAfterALostConnection() = test {
        lamp.values[LampProtocol.POWER] = LampProtocol.encodePower(false)
        var writes = 0
        lamp.beforeWrite = { if (++writes == 2) throw LampException("lost") } // Just switched over.
        repository.blink("A").join()
        assertNull(shown().error)
        assertEquals(LampState(false, 10, 2700), shown().state)
    }

    @Test fun changeDuringBlinkIsSentAfterwards() = test {
        val blink = repository.blink("A")
        delay(1_500)
        val change = repository.set("A", LampChange(power = false))
        joinAll(blink, change)
        assertEquals(LampState(false, 10, 2700), shown().state)
        assertEquals(listOf(0, 1, 0, 1, 0, 1, 0), written(LampProtocol.POWER))
    }

    private suspend fun errorAfterRefresh(): LampError? {
        repository.refresh("A").join()
        return shown().error
    }
}
