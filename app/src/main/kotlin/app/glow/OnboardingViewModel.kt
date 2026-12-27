package app.glow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class OnboardingState(
    val scanning: Boolean = false,
    /** Whether a scan has finished, so that an empty list means something. */
    val scanned: Boolean = false,
    /** Nearby devices that are not added yet, likely lamps first. */
    val found: List<Advert> = emptyList(),
    val error: LampError? = null,
    /** Address of the lamp being set up. */
    val picked: String? = null,
    val lamp: LiveLamp = LiveLamp(),
    /** Whether the picked lamp has been added. */
    val saved: Boolean = false,
)

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val repository: LampRepository,
    private val transport: LampTransport,
    private val settings: Settings,
) : ViewModel() {
    private val mutableState = MutableStateFlow(OnboardingState())
    val state = mutableState.asStateFlow()

    private var scanJob: Job? = null
    private var lampJob: Job? = null

    /** Keeps the list for coming back from a lamp. */
    fun stopScan() {
        scanJob?.cancel()
        mutableState.update { it.copy(scanning = false, scanned = true) }
    }

    /** Back to the start, for the first or the next lamp. */
    fun restart() {
        scanJob?.cancel()
        lampJob?.cancel()
        mutableState.value = OnboardingState()
    }

    fun blocked(error: LampError) = mutableState.update { it.copy(error = error) }

    fun scan() {
        scanJob?.cancel()
        mutableState.update { it.copy(scanning = true, scanned = false, found = emptyList(), error = null) }
        scanJob = viewModelScope.launch {
            val added = repository.lamps.first().map { it.address }
            var error: LampError? = null
            try {
                withTimeoutOrNull(SCAN_MS) {
                    transport.scan().collect { advert -> if (advert.address !in added) show(advert) }
                }
            } catch (e: LampException) {
                error = e.error
            }
            mutableState.update { it.copy(scanning = false, scanned = true, error = error) }
        }
    }

    private fun show(advert: Advert) = mutableState.update { state ->
        val old = state.found.find { it.address == advert.address }
        when {
            old == null -> state.copy(found = (state.found + advert).sortedByDescending { it.likelyLamp })
            // Names and services can arrive in a later packet. Rows stay put otherwise, so that
            // the list does not move under the user's finger.
            !old.likelyLamp && advert.likelyLamp || old.name == null && advert.name != null ->
                state.copy(found = (state.found - old + advert).sortedByDescending { it.likelyLamp })
            else -> state
        }
    }

    /** Connects right away with the known PINs. */
    fun pick(address: String) {
        if (state.value.picked == address) return
        scanJob?.cancel()
        mutableState.update {
            it.copy(
                scanning = false, scanned = true, picked = address, lamp = LiveLamp(pending = true), saved = false,
            )
        }
        repository.refresh(address)
        lampJob?.cancel()
        lampJob = viewModelScope.launch {
            repository.observe(address).collect { lamp -> mutableState.update { it.copy(lamp = lamp) } }
        }
    }

    fun retry() {
        state.value.picked?.let(repository::refresh)
    }

    fun retryWithPin(pin: String) {
        val address = state.value.picked ?: return
        viewModelScope.launch {
            settings.setPin(address, pin)
            repository.refresh(address)
        }
    }

    fun blink() {
        state.value.picked?.let(repository::blink)
    }

    fun save(name: String, room: String) {
        val address = state.value.picked ?: return
        viewModelScope.launch {
            repository.save(address, name.trim(), room.trim())
            repository.refresh(address) // Stores the state, which needs the saved lamp.
            lampJob?.cancel()
            mutableState.update { it.copy(saved = true) }
        }
    }

    private companion object {
        const val SCAN_MS = 15_000L
    }
}
