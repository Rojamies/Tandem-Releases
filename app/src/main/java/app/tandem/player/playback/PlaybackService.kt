package app.tandem.player.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import app.tandem.player.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps the app running for background play, and shows the controls in the notifications and on the lock screen. */
class PlaybackService : Service() {
    private var scope: CoroutineScope? = null
    private lateinit var wake: PowerManager.WakeLock
    private lateinit var wifi: WifiManager.WifiLock

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Tandem:playback")
        @Suppress("DEPRECATION")
        wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Tandem:playback")
        wake.setReferenceCounted(false)
        wifi.setReferenceCounted(false)
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val info = NowPlaying.info.value
        if (info == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        show(info)
        when (intent?.action) {
            TOGGLE -> NowPlaying.toggle()
            STOP -> end()
        }
        if (scope == null) scope = MainScope().also { s ->
            s.launch(Dispatchers.Main.immediate) { NowPlaying.info.collect { if (it == null) stopSelf() else show(it) } }
        }
        return START_NOT_STICKY
    }

    private fun end() {
        NowPlaying.pause()
        stopSelf()
    }

    private fun action(name: String) = PendingIntent.getService(this, name.hashCode(), Intent(this, PlaybackService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)

    private fun show(info: NowPlaying.Info) {
        MediaButtons.show(this, info)
        MediaButtons.listen(true)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        @Suppress("DEPRECATION")
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(info.title).setContentText(info.subtitle).setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setOnlyAlertOnce(true).setOngoing(info.playing)
            .addAction(Notification.Action.Builder(if (info.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, if (info.playing) "Pause" else "Play", action(TOGGLE)).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Stop", action(STOP)).build())
            .setStyle(Notification.MediaStyle().setMediaSession(MediaButtons.session(this).sessionToken).setShowActionsInCompactView(0, 1))
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(1, notification)
        // The screen may be off, and the stream still has to arrive.
        if (info.playing) { wake.acquire(); wifi.acquire() } else { wake.release(); wifi.release() }
    }

    override fun onTaskRemoved(rootIntent: Intent?) = end()

    override fun onDestroy() {
        scope?.cancel()
        wake.release()
        wifi.release()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "playback"
        const val TOGGLE = "toggle"
        const val STOP = "stop"
    }
}
