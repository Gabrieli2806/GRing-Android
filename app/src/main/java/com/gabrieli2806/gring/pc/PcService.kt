package com.gabrieli2806.gring.pc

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

/** Keeps the ring and the PC in touch with the screen off. The notification can always stop it. */
class PcService : Service() {
    private var job: Job? = null
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ip = intent?.getStringExtra("ip")
        if (ip == null) { stopSelf(); return START_NOT_STICKY }
        val pc = Pc(intent.getStringExtra("name") ?: ip, ip, intent.getIntExtra("port", 0))
        val c = Language.wrap(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.pc_title), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java).putExtra(MainActivity.PAGE, "PC").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 4, Intent(this, PcService::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_ring).setContentTitle(c.getString(R.string.pc_notification, pc.name)).setContentIntent(open).addAction(0, c.getString(R.string.stop), stop).setOngoing(true).build()
        try { ServiceCompat.startForeground(this, 3, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0) } catch (_: RuntimeException) { stopSelf(); return START_NOT_STICKY }
        if (awake == null) awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "gring:pc").apply { setReferenceCounted(false); acquire(12 * 3_600_000L) }
        val app = application as GRingApp
        val before = job
        job = app.scope.launch { before?.cancel(); before?.join(); app.gpulse.run(pc); stopSelf() }
        return START_NOT_STICKY
    }

    override fun onDestroy() { job?.cancel(); awake?.release(); super.onDestroy() }

    private companion object { const val CHANNEL = "gpulse" }
}
