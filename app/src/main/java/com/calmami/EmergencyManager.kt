package com.calmami

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource

/**
 * Procedura di emergenza: posizione -> SMS con link a Google Maps al contatto -> chiamata.
 * Se "modalita' prova" e' attiva registra l'evento ma non invia SMS e non chiama.
 */
object EmergencyManager {
    private const val TAG = "Emergency"
    const val CH_ALERT = "calmami_alert"
    const val CH_SERVICE = "calmami_service"
    private const val NOTIF_ALERT = 2001
    private const val DEBOUNCE_MS = 60_000L
    private var lastTrigger = 0L
    private val main = Handler(Looper.getMainLooper())

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_SERVICE, "Connessione al dispositivo", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Emergenze", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun has(ctx: Context, perm: String) =
        ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED

    fun trigger(ctx: Context, simulated: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (lastTrigger != 0L && now - lastTrigger < DEBOUNCE_MS) return   // il dispositivo ripete l'evento finche' non e' consegnato
        lastTrigger = now

        val test = AppSettings.testMode(ctx) || simulated
        val number = AppSettings.contactNumber(ctx).trim()
        val db = CalmDb.get(ctx)
        val ts = System.currentTimeMillis()

        if (number.isEmpty()) {
            db.addEvent(ts, EventType.EMERGENCY, note = "Nessun numero di emergenza impostato")
            notifyUser(ctx, "Emergenza: numero mancante", "Imposta il contatto di emergenza nelle Impostazioni.", null)
            return
        }
        keepAwake(ctx)                                     // a schermo spento la CPU si addormenterebbe durante l'attesa della posizione
        val allowed = has(ctx, Manifest.permission.ACCESS_FINE_LOCATION) || has(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)
        val wanted = AppSettings.sendLocation(ctx)
        val next: (Location?) -> Unit = { loc ->
            if (test) {
                // la prova controlla anche la posizione: e' il punto che a schermo spento puo' non funzionare
                val where = when {
                    !wanted -> "posizione disattivata"
                    !allowed -> "posizione NON disponibile (manca il permesso)"
                    loc == null -> "posizione NON disponibile"
                    else -> "posizione trovata (precisione ${loc.accuracy.toInt()} m${if (age(loc) > OLD_MS) ", di ${age(loc) / 60_000} minuti fa" else ""})"
                }
                db.addEvent(ts, EventType.EMERGENCY, note = "PROVA, $where: nessun SMS e nessuna chiamata (contatto $number)")
                notifyUser(ctx, "Emergenza (prova)", "Avrei scritto e chiamato $number: $where.", null)
            } else proceed(ctx, number, loc, ts)
        }
        if (wanted && allowed) getLocation(ctx, next) else next(null)
    }

    private const val OLD_MS = 5 * 60_000L
    private fun age(l: Location): Long = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000

    private fun keepAwake(ctx: Context) {
        try {
            ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "calmami:emergenza").acquire(30_000L)
        } catch (e: Exception) { Log.w(TAG, "Wake lock non disponibile: $e") }
    }

    @SuppressLint("MissingPermission")
    private fun getLocation(ctx: Context, cb: (Location?) -> Unit) {
        val client = LocationServices.getFusedLocationProviderClient(ctx)
        var done = false
        fun finish(l: Location?) { if (!done) { done = true; main.post { cb(l) } } }
        val cts = CancellationTokenSource()
        main.postDelayed({ finish(null) }, 11_000)          // comunque vada, SMS e chiamata partono
        main.postDelayed({ cts.cancel(); if (!done) client.lastLocation.addOnSuccessListener { finish(it) }.addOnFailureListener { finish(null) } }, 8000)
        try {
            client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                .addOnSuccessListener { l ->
                    if (l != null) finish(l)
                    else client.lastLocation.addOnSuccessListener { finish(it) }.addOnFailureListener { finish(null) }
                }
                .addOnFailureListener { finish(null) }
        } catch (e: Exception) { finish(null) }
    }

    private fun proceed(ctx: Context, number: String, loc: Location?, ts: Long) {
        val name = AppSettings.userName(ctx).ifBlank { "un utente di Calmami" }
        val sb = StringBuilder("EMERGENZA: $name ha chiesto aiuto durante un attacco di panico.")
        if (loc != null) {
            val old = age(loc) > OLD_MS
            if (old) sb.append(" Ultima posizione nota (${age(loc) / 60_000} minuti fa):") else sb.append(" Posizione:")
            sb.append(" https://maps.google.com/?q=${loc.latitude},${loc.longitude}")
        }
        else sb.append(" Posizione non disponibile.")
        var smsOk = false
        if (has(ctx, Manifest.permission.SEND_SMS)) {
            try {
                val sms = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else @Suppress("DEPRECATION") SmsManager.getDefault()
                sms.sendMultipartTextMessage(number, null, sms.divideMessage(sb.toString()), null, null)
                smsOk = true
            } catch (e: Exception) { Log.e(TAG, "SMS fallito", e) }
        }
        var callOk = false
        if (has(ctx, Manifest.permission.CALL_PHONE)) {
            try {
                ctx.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), null)
                callOk = true
            } catch (e: Exception) { Log.e(TAG, "Chiamata fallita", e) }
        }
        val note = "SMS: ${if (smsOk) "inviato" else "NON inviato"}, posizione: ${if (loc != null) "si" else "no"}, chiamata: ${if (callOk) "avviata" else "NON avviata"}"
        CalmDb.get(ctx).addEvent(ts, EventType.EMERGENCY, note = note)
        // Notifica con tocco per chiamare a mano se il sistema ha bloccato la chiamata in background.
        val dial = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        notifyUser(ctx, "Emergenza inviata", "$note. Tocca per chiamare $number.", dial)
    }

    private fun notifyUser(ctx: Context, title: String, text: String, tap: Intent?) {
        if (Build.VERSION.SDK_INT >= 33 && !has(ctx, Manifest.permission.POST_NOTIFICATIONS)) return
        val b = NotificationCompat.Builder(ctx, CH_ALERT)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true)
        if (tap != null) {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            b.setContentIntent(PendingIntent.getActivity(ctx, 0, tap, flags))
        }
        ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_ALERT, b.build())
    }
}
