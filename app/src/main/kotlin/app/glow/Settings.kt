package app.glow

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class Settings @Inject constructor(private val store: DataStore<Preferences>) {
    private val onceLock = Mutex()

    /** Runs [block] a single time in the life of the installation. */
    suspend fun once(name: String, block: suspend () -> Unit) = onceLock.withLock {
        val done = booleanPreferencesKey("done_$name")
        if (store.data.first()[done] != true) {
            block()
            store.edit { it[done] = true }
        }
    }

    private fun key(address: String) = stringPreferencesKey("pin_$address")

    suspend fun pin(address: String): String = store.data.first()[key(address)] ?: LampProtocol.DEFAULT_PIN

    suspend fun setPin(address: String, pin: String) {
        require(LampProtocol.isValidPin(pin)) { "PIN must be 4 ASCII characters" }
        store.edit { it[key(address)] = pin }
    }
}
