package app.glow

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

class FakeDao : LampDao {
    private val rows = MutableStateFlow(emptyMap<String, SavedLamp>())
    override fun all(): Flow<List<SavedLamp>> = rows.map { it.values.toList() }
    override suspend fun get(address: String) = rows.value[address]
    override suspend fun save(lamp: SavedLamp) = rows.update { it + (lamp.address to lamp) }
    override suspend fun delete(address: String) = rows.update { it - address }
    override suspend fun saveState(address: String, power: Boolean, brightness: Int, cct: Int, at: Long) =
        rows.update { all ->
            val row = all[address] ?: return@update all
            all + (address to row.copy(state = LampState(power, brightness, cct), confirmedAt = at))
        }
}
