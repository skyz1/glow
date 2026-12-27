package app.glow

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Upsert
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach

/** A light setting to apply with one tap. [room] limits where it is offered; null means everywhere. */
@Entity(tableName = "scenes")
data class Scene(
    val name: String,
    val room: String?,
    val brightness: Int,
    val cct: Int,
    /** 0 for a scene that is not saved yet. */
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
) {
    val change get() = LampChange(power = true, brightness = brightness, cct = cct)
}

/** Saved on first use; from then on they are like any other scene. */
val STARTER_SCENES = listOf(
    Scene("Relax", null, brightness = 40, cct = 2700),
    Scene("Focus", null, brightness = 100, cct = 5000),
    Scene("Night", null, brightness = 5, cct = 2700),
)

/** Scenes to offer in [room], or for the whole home if it is null. */
fun List<Scene>.offeredIn(room: String?) = filter { it.room == null || it.room == room }

@Dao
interface SceneDao {
    @Query("SELECT * FROM scenes ORDER BY id")
    fun all(): Flow<List<Scene>>

    @Upsert
    suspend fun save(scene: Scene)

    @Query("DELETE FROM scenes WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE scenes SET room = :to WHERE room = :from")
    suspend fun moveRoom(from: String, to: String)
}

/** All saved scenes, for every surface that offers them. */
@Singleton
class Scenes @Inject constructor(private val dao: SceneDao, private val settings: Settings) {
    /** The latest [all], so that a new screen can draw at once. */
    var latest = emptyList<Scene>()
        private set

    val all: Flow<List<Scene>> = flow {
        settings.once("starter_scenes") { STARTER_SCENES.forEach { dao.save(it) } }
        emitAll(dao.all())
    }.onEach { latest = it }
}
