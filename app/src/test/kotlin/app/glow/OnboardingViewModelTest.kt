package app.glow

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.glow.OnboardingState.Step
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelTest {
    @get:Rule val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val first = FakeLamp("A")
    private val second = FakeLamp("B")
    private val transport = FakeLampTransport(first, second)
    private lateinit var repository: LampRepository
    private lateinit var model: OnboardingViewModel

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun test(body: suspend TestScope.() -> Unit) = runTest(dispatcher) {
        val settings = Settings(
            PreferenceDataStoreFactory.create(scope = backgroundScope) { folder.root.resolve("s.preferences_pb") },
        )
        repository = LampRepository(FakeDao(), transport, settings, backgroundScope, testScheduler.timeSource)
        model = OnboardingViewModel(repository, transport, settings)
        body()
    }

    private suspend fun await(condition: (OnboardingState) -> Boolean) = model.state.first(condition)

    private suspend fun findAndPick(address: String): OnboardingState {
        model.scan()
        model.pick(await { state -> state.found.any { it.address == address } }.found.first { it.address == address })
        return await { !it.lamp.pending }
    }

    @Test fun addsBothLampsWithoutAskingForAPin() = test {
        findAndPick("A")
        model.save(" Lamp ", "Bedroom")
        await { it.step == Step.ADDED }

        model.restart()
        model.scan()
        assertEquals("added lamps are not offered again", listOf("B"), await { it.scanned }.found.map { it.address })
        findAndPick("B")
        model.save("Lamp", "Office")
        await { it.step == Step.ADDED }

        assertEquals(listOf("Lamp" to "Bedroom", "Lamp" to "Office"), repository.lamps.first().map { it.name to it.room })
        assertTrue("took $currentTime ms", currentTime < 20_000)
    }

    @Test fun blinkLeavesTheLampAsItWas() = test {
        findAndPick("A")
        model.blink()
        delay(5_000)
        assertEquals(6, first.writes.size)
        assertEquals(LampState(true, 10, 2700), await { !it.lamp.pending }.lamp.confirmed)
        assertTrue(second.writes.isEmpty())
    }

    @Test fun asksForThePinOnlyWhenTheKnownOnesFail() = test {
        first.pin = "9999"
        assertEquals(LampError.WRONG_PIN, findAndPick("A").lamp.error)
        model.retryWithPin("9999")
        assertNull(await { it.lamp.confirmed != null }.lamp.error)
    }

    @Test fun reportsWhyScanningFailed() = test {
        transport.blocked = LampError.BLUETOOTH_OFF
        model.scan()
        assertEquals(LampError.BLUETOOTH_OFF, await { it.scanned }.error)
        transport.blocked = null
        model.scan()
        assertNull(await { it.scanned }.error)
    }

    @Test fun unreachableLampCanBeRetried() = test {
        model.scan()
        val advert = await { it.found.isNotEmpty() }.found.first()
        first.nearby = false
        model.pick(advert)
        assertEquals(LampError.OUT_OF_RANGE, await { it.lamp.error != null }.lamp.error)
        first.nearby = true
        model.retry()
        await { it.lamp.confirmed != null }
    }
}
