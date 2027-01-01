package com.calmami

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/** Servizio in primo piano: tiene viva la connessione BLE cosi' l'emergenza funziona anche a schermo spento. */
class CalmService : Service() {

    override fun onCreate() {
        super.onCreate()
        EmergencyManager.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = build()
        if (Build.VERSION.SDK_INT >= 29) {
            val ble = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            // Con il tipo "location" la posizione in emergenza funziona anche a schermo spento. Android lo concede se il
            // servizio parte con l'app aperta; quando lo riavvia da solo puo' rifiutarlo: allora resta almeno il Bluetooth.
            try { startForeground(1, n, if (locationAllowed()) ble or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else ble) }
            catch (e: SecurityException) { Log.w("CalmService", "Tipo location rifiutato: $e"); startForeground(1, n, ble) }
        } else startForeground(1, n)
        BleManager.start()
        return START_STICKY
    }

    private fun locationAllowed() = AppSettings.sendLocation(this) &&
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            .any { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    // Android obbliga i servizi in primo piano ad avere una notifica, e solo l'utente puo' spegnerla: toccandola si
    // apre proprio l'interruttore. Non viene mai aggiornata, cosi' se la si scorre via non ricompare a ogni collegamento.
    private fun build(): Notification {
        val hide = Build.VERSION.SDK_INT >= 26
        val target = if (hide) channelSettings(this) else Intent(this, MainActivity::class.java)
        val open = PendingIntent.getActivity(this, 1, target, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, EmergencyManager.CH_SERVICE)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(if (hide) "Tocca per nascondere questa notifica" else "Calmami")
            .setContentText(if (hide) "Spegni \"Connessione al dispositivo\"" else "Attivo per le emergenze")
            .setContentIntent(open).build()
    }

    override fun onBind(i: Intent?): IBinder? = null

    companion object {
        /** Pagina di Android con l'interruttore della sola notifica fissa (Android 8 o successivo). */
        fun channelSettings(ctx: Context): Intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, EmergencyManager.CH_SERVICE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        private val main = Handler(Looper.getMainLooper())

        /**
         * Tiene viva l'app. Se il dispositivo e' associato (CompanionLink) aspetta prima che si agganci Android: cosi' la
         * notifica non compare nemmeno per un attimo. Se non succede entro WAIT_MS, parte il servizio.
         * Richiamarlo dopo aver concesso la posizione aggiorna i permessi del servizio gia' attivo.
         */
        fun start(ctx: Context, wait: Boolean = true) {
            val app = ctx.applicationContext
            when {
                CompanionLink.covers(app) -> stop(app)
                wait && CompanionLink.prepared(app) -> { main.removeCallbacksAndMessages(null); main.postDelayed({ if (!CompanionLink.covers(app)) launch(app) }, WAIT_MS) }
                else -> launch(app)
            }
        }
        fun stop(ctx: Context) { main.removeCallbacksAndMessages(null); ctx.stopService(Intent(ctx, CalmService::class.java)) }

        private const val WAIT_MS = 8000L
        private fun launch(ctx: Context) {
            try { ContextCompat.startForegroundService(ctx, Intent(ctx, CalmService::class.java)) }
            catch (e: Exception) { Log.w("CalmService", "Servizio non avviato: $e") }
        }
    }
}
