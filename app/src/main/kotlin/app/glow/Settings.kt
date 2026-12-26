package app.glow

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

@Singleton
class Settings @Inject constructor(private val store: DataStore<Preferences>) {
    private fun key(address: String) = stringPreferencesKey("pin_$address")

    suspend fun pin(address: String): String = store.data.first()[key(address)] ?: LampProtocol.DEFAULT_PIN

    suspend fun setPin(address: String, pin: String) {
        require(LampProtocol.isValidPin(pin)) { "PIN must be 4 ASCII characters" }
        store.edit { it[key(address)] = pin }
    }
}
