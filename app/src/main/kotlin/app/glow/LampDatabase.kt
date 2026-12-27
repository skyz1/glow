package app.glow

import androidx.room3.AutoMigration
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

data class LampState(val power: Boolean, val brightness: Int, val cct: Int) {
    /** What the user sees: off is 0 %, and a lamp switched on at 0 % is off to them. */
    val level get() = if (power) brightness else 0
    val on get() = level > 0
}

/** A lamp the user added, with the state it last confirmed. */
@Entity(tableName = "lamps")
data class SavedLamp(
    @PrimaryKey val address: String,
    val name: String,
    val room: String,
    @Embedded val state: LampState? = null,
    val confirmedAt: Long? = null,
    /** Brightness to switch on with, if dimming to 0 left the lamp at a uselessly low one. */
    val resume: Int? = null,
)

@Dao
interface LampDao {
    @Query("SELECT * FROM lamps ORDER BY room, name")
    fun all(): Flow<List<SavedLamp>>

    @Query("SELECT * FROM lamps WHERE address = :address")
    suspend fun get(address: String): SavedLamp?

    @Upsert
    suspend fun save(lamp: SavedLamp)

    @Query(
        "UPDATE lamps SET power = :power, brightness = :brightness, cct = :cct, confirmedAt = :at " +
            "WHERE address = :address",
    )
    suspend fun saveState(address: String, power: Boolean, brightness: Int, cct: Int, at: Long)

    @Query("UPDATE lamps SET resume = :brightness WHERE address = :address")
    suspend fun setResume(address: String, brightness: Int?)

    @Query("DELETE FROM lamps WHERE address = :address")
    suspend fun delete(address: String)
}

@Database(
    entities = [SavedLamp::class, Scene::class],
    version = 3,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
abstract class LampDatabase : RoomDatabase() {
    abstract fun lamps(): LampDao
    abstract fun scenes(): SceneDao
}
