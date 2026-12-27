package app.glow

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.time.measureTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Keeps the app alive for one tap outside it: from the command until the lamp is free again, usually
 * a few seconds. Android shows the notification only if it takes longer than about 10 s.
 */
@AndroidEntryPoint
class LampService : Service() {
    @Inject lateinit var commands: LampCommands
    @Inject lateinit var repository: LampRepository
    @Inject lateinit var scope: CoroutineScope
    private var running = 0

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        running++
        scope.launch {
            try {
                command(intent)?.let { command ->
                    val time = measureTime { commands.run(command) }
                    Log.d("Glow", "Tap outside the app confirmed or failed after ${time.inWholeMilliseconds} ms")
                }
                repository.awaitDisconnected()
            } finally {
                if (--running == 0) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun command(intent: Intent?): LampCommand? {
        val command = LampCommand.decode(intent?.action)
        return if (command is LampCommand.Slide) command.withValue(intent?.getStringExtra(EXTRA_SLIDER_VALUE)) else command
    }

    private fun goForeground() {
        val channel = NotificationChannel("lamps", "Lamp control", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = Notification.Builder(this, channel.id)
            .setSmallIcon(R.drawable.ic_light)
            .setContentTitle("Talking to your lamps")
            .build()
        // Without the Bluetooth permission Android refuses connectedDevice. The command then still has
        // to run, to show that the permission is missing.
        val type = if (hasBluetoothPermissions() || Build.VERSION.SDK_INT < 34) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
        }
        startForeground(1, notification, type)
    }

    override fun onTimeout(startId: Int) = stopSelf()

    companion object {
        fun intent(context: Context, command: LampCommand): Intent =
            Intent(context, LampService::class.java).setAction(command.encode())
    }
}
