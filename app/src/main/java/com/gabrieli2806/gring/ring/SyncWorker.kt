package com.gabrieli2806.gring.ring

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.gabrieli2806.gring.GRingApp
import com.gabrieli2806.gring.MainActivity
import com.gabrieli2806.gring.R
import com.gabrieli2806.gring.settings.Language
import java.util.concurrent.TimeUnit

/** Every sync runs here, so a long first download goes on after the person leaves the app. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val n = notification()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else ForegroundInfo(ID, n)
    }

    override suspend fun doWork(): Result {
        val app = applicationContext as GRingApp
        if (!app.ring.state.value.known) return Result.success()
        // A notice only for what the person asked for or may take long. The usual one ends in seconds, and Android gives
        // it ten minutes without a notice. It may also refuse one from the background; every batch is kept all the same.
        val away = System.currentTimeMillis() / 1000 - app.ring.state.value.lastSync
        if ((inputData.getBoolean(MANUAL, false) || away > 86_400) && BleLink.missing(app).isEmpty()) runCatching { setForeground(getForegroundInfo()) }
        if (app.ring.sync(if (inputData.getBoolean(MANUAL, false)) 3 else 2)) { app.afterSync(); return Result.success() }
        // Only the periodic one. While the other waited for its next try, "Sync now" would do nothing.
        return if (inputData.getBoolean(PERIODIC, false) && worthRetrying(app.ring.state.value.problem, runAttemptCount)) Result.retry() else Result.failure()
    }

    private fun notification(): Notification {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        val text = Language.wrap(applicationContext)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, text.getString(R.string.channel_sync), NotificationManager.IMPORTANCE_LOW))
        return NotificationCompat.Builder(applicationContext, CHANNEL).setSmallIcon(R.drawable.ic_ring).setContentTitle(text.getString(R.string.syncing)).setOngoing(true).setContentIntent(open(applicationContext)).setProgress(0, 0, true).build()
    }

    companion object {
        private const val ID = 1
        private const val CHANNEL = "sync"
        private const val MANUAL = "manual"
        private const val PERIODIC = "periodic"
        /** Goes up when the periodic sync changes, so that phones that already have it take the new one. */
        private const val PLAN = 2

        fun now(context: Context, manual: Boolean) = WorkManager.getInstance(context).enqueueUniqueWork(
            "sync", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<SyncWorker>().setInputData(workDataOf(MANUAL to manual)).setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build(),
        )

        fun schedule(context: Context, on: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!on) { wm.cancelUniqueWork("sync-periodic"); return }
            val prefs = context.getSharedPreferences("sync_plan", Context.MODE_PRIVATE)
            val work = PeriodicWorkRequestBuilder<SyncWorker>(4, TimeUnit.HOURS, 1, TimeUnit.HOURS).setInitialDelay(3, TimeUnit.HOURS)
                .setInputData(workDataOf(PERIODIC to true)).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES).build()
            wm.enqueueUniquePeriodicWork("sync-periodic", if (prefs.getInt("plan", 1) == PLAN) ExistingPeriodicWorkPolicy.KEEP else ExistingPeriodicWorkPolicy.UPDATE, work)
            prefs.edit { putInt("plan", PLAN) }
        }

        private fun open(context: Context, page: String? = null): PendingIntent = PendingIntent.getActivity(
            context, page.hashCode(), Intent(context, MainActivity::class.java).putExtra(MainActivity.PAGE, page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun alertPattern(context: Context) { val c = Language.wrap(context); alert(context, 2, "pattern", c.getString(R.string.channel_pattern), c.getString(R.string.pattern_changed_title), c.getString(R.string.pattern_changed), "PRESSURE") }

        /** False when Android does not let GRing say it. */
        fun alertBattery(context: Context, percent: Int): Boolean { val c = Language.wrap(context); return alert(context, 4, "battery", c.getString(R.string.channel_battery), c.getString(R.string.battery_low_title), c.getString(R.string.battery_low, percent), "RING") }

        private fun alert(context: Context, id: Int, channel: String, name: String, title: String, text: String, page: String): Boolean {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(channel, name, NotificationManager.IMPORTANCE_DEFAULT))
            nm.notify(id, NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_ring).setContentTitle(title).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentIntent(open(context, page)).build())
            return true
        }
    }
}
