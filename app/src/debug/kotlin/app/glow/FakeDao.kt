package app.glow

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class FakeDao : LampDao {
    private val rows = MutableStateFlow(emptyMap<String, SavedLamp>())
    override fun all(): Flow<List<SavedLamp>> = rows.map { it.values.toList() }
    override suspend fun get(address: String) = rows.value[address]
    override suspend fun save(lamp: SavedLamp) = rows.update { it + (lamp.address to lamp) }
    override suspend fun delete(address: String) = rows.update { it - address }
    override suspend fun setResume(address: String, brightness: Int?) = rows.update { all ->
        val row = all[address] ?: return@update all
        all + (address to row.copy(resume = brightness))
    }
    override suspend fun saveState(address: String, power: Boolean, brightness: Int, cct: Int, at: Long) =
        rows.update { all ->
            val row = all[address] ?: return@update all
            all + (address to row.copy(state = LampState(power, brightness, cct), confirmedAt = at))
        }
}

class FakeSceneDao : SceneDao {
    val rows = MutableStateFlow(emptyList<Scene>())
    override fun all(): Flow<List<Scene>> = rows
    override suspend fun save(scene: Scene) = rows.update { all ->
        if (scene.id != 0L) all.map { if (it.id == scene.id) scene else it }
        else all + scene.copy(id = (all.maxOfOrNull { it.id } ?: 0) + 1)
    }
    override suspend fun delete(id: Long) = rows.update { all -> all.filter { it.id != id } }
    override suspend fun moveRoom(from: String, to: String) =
        rows.update { all -> all.map { if (it.room == from) it.copy(room = to) else it } }
}

class FakeDataStore : DataStore<Preferences> {
    private val mutex = Mutex()
    override val data = MutableStateFlow(emptyPreferences())
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) =
        mutex.withLock { transform(data.value).also { data.value = it } }
}
