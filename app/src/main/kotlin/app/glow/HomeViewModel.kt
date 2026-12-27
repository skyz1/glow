package app.glow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The lamps of one room, shown and controlled together. */
data class LampRoom(val name: String, val lamps: List<Lamp>) {
    val on get() = lamps.any { it.state?.on == true }

    /** The setting to show: that of the first lamp that is on, else of the first known one. */
    val state get() = (lamps.firstOrNull { it.state?.on == true } ?: lamps.firstOrNull { it.state != null })?.state
    val pending get() = lamps.any { it.pending }
    val error get() = lamps.firstNotNullOfOrNull { it.error }

    /** The oldest confirmation, or null if a lamp was never read. */
    val confirmedAt: Long? get() = lamps.map { it.confirmedAt ?: return null }.minOrNull()
}

/**
 * Whether "all off" has something to do. Lamps out of reach do not count, or one last seen on in
 * another place would block "all on" for good.
 */
fun List<LampRoom>.anyOn() = filter { it.error == null }.ifEmpty { this }.any { it.on }

fun List<Lamp>.toRooms() = groupBy { it.room }.map { (name, lamps) -> LampRoom(name, lamps) }

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val repository: LampRepository,
    allScenes: Scenes,
    private val sceneDao: SceneDao,
    private val settings: Settings,
) : ViewModel() {
    /** Null while loading. */
    val rooms = repository.lamps.map { it.toRooms() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), repository.latestLamps.value?.toRooms())

    val scenes = allScenes.all
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), allScenes.latest)

    /** Reads every lamp, because another phone may have changed it. */
    fun refresh() = rooms.value.orEmpty().forEach { change(it, LampChange()) }

    fun change(room: LampRoom, change: LampChange) = room.lamps.forEach { repository.set(it.address, change) }

    fun changeAll(change: LampChange) = rooms.value.orEmpty().forEach { change(it, change) }

    fun saveScene(scene: Scene) {
        viewModelScope.launch { sceneDao.save(scene) }
    }

    fun deleteScene(scene: Scene) {
        viewModelScope.launch { sceneDao.delete(scene.id) }
    }

    suspend fun pin(lamp: Lamp) = settings.pin(lamp.address)

    fun saveLamp(lamp: Lamp, name: String, room: String, pin: String) {
        viewModelScope.launch {
            val lastInRoom = rooms.value.orEmpty().find { it.name == lamp.room }?.lamps?.size == 1
            if (room != lamp.room && lastInRoom) sceneDao.moveRoom(lamp.room, room)
            repository.save(lamp.address, name, room)
            if (pin != settings.pin(lamp.address)) {
                settings.setPin(lamp.address, pin)
                repository.refresh(lamp.address)
            }
        }
    }

    fun removeLamp(lamp: Lamp) {
        viewModelScope.launch { repository.remove(lamp.address) }
    }
}
