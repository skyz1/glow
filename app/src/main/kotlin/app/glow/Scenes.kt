package app.glow

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

/** A light setting to apply with one tap. [room] limits where it is offered; null means everywhere. */
@Entity(tableName = "scenes")
data class Scene(
    val name: String,
    val room: String?,
    val brightness: Int,
    val cct: Int,
    /** 0 for the built-in scenes. */
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
) {
    val change get() = LampChange(power = true, brightness = brightness, cct = cct)
}

val BUILT_IN_SCENES = listOf(
    Scene("Relax", null, brightness = 40, cct = 2700),
    Scene("Focus", null, brightness = 100, cct = 5000),
    Scene("Night", null, brightness = 5, cct = 2700),
)

/** Scenes to offer in [room], or for the whole home if it is null. */
fun List<Scene>.offeredIn(room: String?) = filter { it.room == null || it.room == room }

@Dao
interface SceneDao {
    @Query("SELECT * FROM scenes ORDER BY name")
    fun all(): Flow<List<Scene>>

    @Insert
    suspend fun add(scene: Scene)

    @Query("DELETE FROM scenes WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE scenes SET room = :to WHERE room = :from")
    suspend fun moveRoom(from: String, to: String)
}
