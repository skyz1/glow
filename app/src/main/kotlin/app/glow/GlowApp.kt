package app.glow

import android.app.Application
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

@HiltAndroidApp
class GlowApp : Application() {
    @Inject lateinit var surfaces: Surfaces

    override fun onCreate() {
        super.onCreate()
        surfaces.keepUpToDate()
    }
}

private val Context.dataStore by preferencesDataStore("settings")

@Module
@InstallIn(SingletonComponent::class)
abstract class AppModule {
    @Binds
    abstract fun transport(bluetooth: BluetoothLampTransport): LampTransport

    companion object {
        @Provides
        @Singleton
        fun dataStore(@ApplicationContext context: Context): DataStore<Preferences> = context.dataStore

        @Provides
        @Singleton
        fun database(@ApplicationContext context: Context): LampDatabase =
            Room.databaseBuilder<LampDatabase>(context, "glow.db").setDriver(AndroidSQLiteDriver()).build()

        @Provides
        fun lampDao(database: LampDatabase): LampDao = database.lamps()

        @Provides
        fun sceneDao(database: LampDatabase): SceneDao = database.scenes()

        @Provides
        @Singleton
        fun scope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        @Provides
        fun clock(): TimeSource = TimeSource.Monotonic
    }
}
