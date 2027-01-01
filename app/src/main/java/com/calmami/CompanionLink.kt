package com.calmami

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.le.ScanFilter
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/**
 * App associata al dispositivo, come per gli smartwatch (Android 12 o successivo): quando il dispositivo e' vicino o collegato
 * Android si aggancia a CompanionService e tiene viva l'app, senza notifica fissa.
 *
 * Regola di sicurezza: CalmService (con la notifica) si ferma SOLO mentre Android e' davvero agganciato (bound) e la posizione
 * in emergenza e' utilizzabile. Se l'aggancio cade con il dispositivo ancora collegato, CalmService riparte da solo.
 */
object CompanionLink {
    private const val TAG = "CompanionLink"
    private val main = Handler(Looper.getMainLooper())

    /** True mentre Android tiene agganciata l'app. */
    var bound = false
        private set
    val listeners = LinkedHashSet<() -> Unit>()
    private fun changed() = listeners.toList().forEach { it() }

    fun supported(c: Context) = Build.VERSION.SDK_INT >= 31 && c.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)

    @RequiresApi(31)
    private fun manager(c: Context) = c.getSystemService(CompanionDeviceManager::class.java)

    /** Indirizzi dei dispositivi associati a Calmami. */
    @Suppress("DEPRECATION")
    private fun addresses(c: Context): List<String> {
        if (!supported(c)) return emptyList()
        return try {
            if (Build.VERSION.SDK_INT >= 33) manager(c).myAssociations.mapNotNull { it.deviceMacAddress?.toString() }
            else manager(c).associations
        } catch (e: Exception) { Log.w(TAG, "Associazioni non leggibili: $e"); emptyList() }
    }

    fun associated(c: Context): Boolean = addresses(c).isNotEmpty()

    /** Senza "Consenti sempre" la posizione in emergenza funziona solo con il servizio in primo piano. */
    fun locationReady(c: Context): Boolean = !AppSettings.sendLocation(c) || Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Tutto predisposto: manca solo che Android si agganci. */
    fun prepared(c: Context): Boolean = associated(c) && locationReady(c)

    /** La notifica fissa in questo momento non serve. */
    fun covers(c: Context): Boolean = bound && prepared(c)

    /**
     * Avvia l'associazione. Il dispositivo deve essere scollegato, altrimenti non si annuncia e Android non lo trova.
     * launch apre la finestra di conferma di Android; failed riceve il motivo.
     */
    @SuppressLint("MissingPermission")
    fun associate(c: Context, launch: (IntentSender) -> Unit, failed: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < 31) return
        val filter = BluetoothLeDeviceFilter.Builder()
            .setScanFilter(ScanFilter.Builder().setServiceUuid(ParcelUuid(BleManager.SERVICE_UUID)).build()).build()
        val request = AssociationRequest.Builder().addDeviceFilter(filter).setSingleDevice(true).build()
        try {
            manager(c).associate(request, object : CompanionDeviceManager.Callback() {
                // Android 13 e successivi chiamano onAssociationPending, i precedenti onDeviceFound
                override fun onAssociationPending(intentSender: IntentSender) = launch(intentSender)
                @Deprecated("Android 12") override fun onDeviceFound(intentSender: IntentSender) = launch(intentSender)
                override fun onFailure(error: CharSequence?) { Log.w(TAG, "Associazione fallita: $error"); failed(FAIL) }
            }, null)
        } catch (e: Exception) { Log.w(TAG, "Associazione non avviata: $e"); failed(FAIL) }
    }
    private const val FAIL = "Dispositivo non trovato. Tienilo acceso e vicino, attiva la localizzazione del telefono e riprova."

    /** Chiede ad Android di agganciarsi quando il dispositivo e' presente. Ripeterlo non fa danni: si fa a ogni avvio. */
    @Suppress("DEPRECATION")
    fun observe(c: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        addresses(c).forEach {
            try { manager(c).startObservingDevicePresence(it) } catch (e: Exception) { Log.w(TAG, "Presenza non osservabile: $e") }
        }
    }

    @Suppress("DEPRECATION")
    fun remove(c: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        addresses(c).forEach { a ->
            try { manager(c).stopObservingDevicePresence(a) } catch (e: Exception) { Log.w(TAG, "$e") }
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) manager(c).myAssociations.forEach { manager(c).disassociate(it.id) }
            else manager(c).associations.forEach { manager(c).disassociate(it) }
        } catch (e: Exception) { Log.w(TAG, "Associazione non rimossa: $e") }
        bound = false
        CalmService.start(c); changed()
    }

    // ------------------------------------------------------------------ chiamate da CompanionService

    internal fun onBound(c: Context) {
        bound = true
        BleManager.start()                                 // il processo puo' essere appena stato svegliato da Android
        if (covers(c)) CalmService.stop(c)
        changed()
    }

    internal fun onGone(c: Context) {
        bound = false; changed()
        // Ancora collegato ma non piu' protetto: il servizio con la notifica torna subito, prima che Android sospenda l'app
        main.postDelayed({ if (!bound && BleManager.connState == BleManager.ConnState.CONNECTED) CalmService.start(c, wait = false) }, 500)
    }
}

/** Lo crea Android quando il dispositivo associato e' vicino o collegato, e lo distrugge quando si allontana. */
@RequiresApi(31)
class CompanionService : CompanionDeviceService() {
    override fun onCreate() { super.onCreate(); CompanionLink.onBound(applicationContext) }
    override fun onDestroy() { CompanionLink.onGone(applicationContext); super.onDestroy() }

    // Obbligatori su Android 12. Conta l'aggancio (onCreate/onDestroy), uguale in tutte le versioni; qui si ritenta il collegamento.
    @Deprecated("Android 12") override fun onDeviceAppeared(address: String) { BleManager.start() }
    @Deprecated("Android 12") override fun onDeviceDisappeared(address: String) {}
}
