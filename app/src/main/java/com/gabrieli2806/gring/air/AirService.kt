package com.gabrieli2806.gring.air

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.gabrieli2806.gring.GRingApp
import com.gabrieli2806.gring.MainActivity
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.settings.Language
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Keeps the ring's movement coming while another app or the PC is in front. The notification can always stop it. */
class AirService : Service() {
    private var job: Job? = null
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as GRingApp
        val mode = intent?.getStringExtra("mode")?.let { AirMode.valueOf(it) }
        if (mode == null || job != null) { if (mode == null) stopSelf(); return START_NOT_STICKY }
        val c = Language.wrap(this)
        val title = c.getString(when (mode) { AirMode.PC -> R.string.air_title; AirMode.SCROLL -> R.string.scroll_title; else -> R.string.shutter_title })
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.air_channel), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 5, Intent(this, MainActivity::class.java).putExtra(MainActivity.PAGE, when (mode) { AirMode.PC -> "AIR"; AirMode.SCROLL -> "SCROLL"; else -> "SHUTTER" }).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 6, Intent(this, AirService::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_ring).setContentTitle(title).setContentText(c.getString(R.string.air_on)).setContentIntent(open).addAction(0, c.getString(R.string.stop), stop).setOngoing(true).build()
        try { ServiceCompat.startForeground(this, 5, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0) } catch (_: RuntimeException) { app.air.closed(); stopSelf(); return START_NOT_STICKY }
        awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "gring:air").apply { setReferenceCounted(false); acquire(4 * 3_600_000L) }
        job = app.scope.launch { app.air.run(mode); stopSelf() }
        return START_NOT_STICKY
    }

    override fun onDestroy() { job?.cancel(); awake?.release(); super.onDestroy() }

    private companion object { const val CHANNEL = "air" }
}
