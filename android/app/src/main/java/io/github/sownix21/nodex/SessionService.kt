package io.github.sownix21.nodex

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.*

class NodexApp : Application() {
    val sessions by lazy { SessionStore() }
}

/** The ongoing notification gives the user an explicit way to end every retained connection. */
class SessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sessions
        get() = (application as NodexApp).sessions

    private val manager
        get() = getSystemService(NotificationManager::class.java)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        manager.createNotificationChannel(
            NotificationChannel("ssh", "SSH connections", NotificationManager.IMPORTANCE_LOW)
        )
        manager.createNotificationChannel(
            NotificationChannel("fleet", "Fleet alerts", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun notification(count: Int): Notification {
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val stop =
            PendingIntent.getService(
                this,
                1,
                Intent(this, SessionService::class.java).setAction("disconnect"),
                PendingIntent.FLAG_IMMUTABLE,
            )
        return Notification.Builder(this, "ssh")
            .setSmallIcon(R.drawable.ic_session)
            .setContentTitle("Nodex SSH workspace")
            .setContentText(if (count == 1) "1 active host" else "$count active hosts")
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Disconnect all", stop).build())
            .build()
    }

    private var monitor: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "disconnect") {
            sessions.links.keys.toList().forEach(sessions::close)
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(202, notification(sessions.links.size))
        if (monitor == null)
            monitor =
                scope.launch {
                    snapshotFlow {
                            sessions.links.values.count {
                                it.session != null ||
                                    it.status in listOf("Connecting", "Reconnecting")
                            }
                        }
                        .collect { n ->
                            if (n == 0) stopSelf() else manager.notify(202, notification(n))
                        }
                }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        fun retain(context: Context, enabled: Boolean) {
            val intent = Intent(context, SessionService::class.java)
            if (enabled) context.startForegroundService(intent) else context.stopService(intent)
        }
    }
}
