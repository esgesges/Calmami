package com.calmami

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat

/** Notifica quando esce una versione nuova del firmware o dell'app: una sola volta per versione. */
object UpdateNotifier {
    private const val CHANNEL = "calmami_updates"

    private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java)

    private fun ensureChannel(c: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        manager(c).createNotificationChannel(NotificationChannel(CHANNEL, "Aggiornamenti", NotificationManager.IMPORTANCE_DEFAULT))
    }

    /** True se gli avvisi sugli aggiornamenti si possono vedere. */
    fun enabled(c: Context): Boolean {
        val nm = manager(c)
        if (!nm.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT < 26) return true
        ensureChannel(c)
        return nm.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    @SuppressLint("MissingPermission")
    fun show(c: Context) {
        val seen = c.applicationContext.getSharedPreferences("calmami_notified", Context.MODE_PRIVATE)
        UpdateSource.values().forEach { src ->
            val id = 3001 + src.ordinal
            val r = UpdateChecker.available(c, src)
            if (r == null) { manager(c).cancel(id); return@forEach }            // gia' installata: l'avviso non serve piu'
            if (seen.getString(src.key, "") == r.version || !enabled(c)) return@forEach
            val title = if (src == UpdateSource.FIRMWARE) "Nuovo firmware ${r.version}" else "Nuova versione dell'app: ${r.version}"
            val text = if (src == UpdateSource.FIRMWARE) "Tocca per installarlo sul tuo Calmami." else "Tocca per aggiornare l'app."
            val open = PendingIntent.getActivity(c, id, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            manager(c).notify(id, NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title).setContentText(text)
                .setContentIntent(open).setAutoCancel(true).build())
            seen.edit().putString(src.key, r.version).apply()
        }
    }
}

/** Controllo periodico, anche ad app chiusa. Android decide il momento esatto (dopo circa 6 ore, con Internet disponibile). */
class UpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        UpdateChecker.check(this, force = true) { jobFinished(params, false) }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val ID = 41
        fun schedule(c: Context) {
            try {
                val js = c.getSystemService(JobScheduler::class.java)
                if (js.getPendingJob(ID) != null) return
                js.schedule(JobInfo.Builder(ID, ComponentName(c, UpdateJob::class.java))
                    .setPeriodic(6 * 3600_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
            } catch (e: Exception) { Log.w("UpdateJob", "Controllo periodico non programmato: $e") }
        }
    }
}
