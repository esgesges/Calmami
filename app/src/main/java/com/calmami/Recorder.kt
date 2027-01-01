package com.calmami

import android.content.Context
import android.os.SystemClock

/**
 * Ascolta il dispositivo per tutta la vita del processo e salva nel database:
 *  - le sessioni concluse (meditazioni, attacchi di panico/ansia);
 *  - una misura BPM/SpO2 ogni N secondi (impostazione del telefono);
 * e avvia la procedura di emergenza quando il dispositivo la segnala.
 */
object Recorder : BleManager.Listener {
    private lateinit var app: Context
    private var lastSampleAt = 0L
    private var retried = false                            // mascotte gia' inviata, in attesa di conferma
    private var retriedPixel = false                       // idem per lo stile

    fun init(context: Context) {
        if (this::app.isInitialized) return
        app = context.applicationContext
        BleManager.addListener(this)
        CalmDb.get(app).pruneSamples(System.currentTimeMillis() - 90L * 24 * 3600 * 1000)   // tiene 90 giorni di misure
    }

    override fun onLive(bpm: Int, spo2: Int) {
        if (!this::app.isInitialized || bpm <= 0) return
        val now = SystemClock.elapsedRealtime()
        if (lastSampleAt != 0L && now - lastSampleAt < AppSettings.sampleIntervalSec(app) * 1000L) return
        lastSampleAt = now
        CalmDb.get(app).addSample(System.currentTimeMillis(), bpm, spo2)
    }

    override fun onSessionRecord(record: BleManager.SessionRecord) {
        if (!this::app.isInitialized) return
        val type = when (record.context) {
            1 -> EventType.PANIC
            2 -> EventType.ANXIETY
            else -> EventType.MEDITATION
        }
        val note = buildString {
            if (record.emergency) append("Emergenza attivata durante l'esercizio")
        }
        CalmDb.get(app).addEvent(
            ts = record.endedAtMs - record.durationSec * 1000L, type = type, technique = record.technique,
            durationSec = record.durationSec, startBpm = record.startBpm, endBpm = record.endBpm,
            spo2 = record.spo2, note = note
        )
    }

    /** Mascotte e stile: vince la scelta del dispositivo, tranne quando dal telefono ne e' stato scelto uno non ancora inviato. */
    override fun onDeviceConfig(config: BleManager.DeviceConfig) {
        if (!this::app.isInitialized || config.mascot < 0) return
        val mine = AppSettings.mascot(app); val theirs = Mascots.indexOf(config.mascot)
        var send = config
        when {
            theirs == mine -> { retried = false; if (AppSettings.mascotPending(app)) AppSettings.setMascot(app, mine, false) }
            AppSettings.mascotPending(app) ->
                if (!retried) { retried = true; send = send.copy(mascot = Mascots.id(mine)) }
                else { retried = false; AppSettings.setMascot(app, mine, false) }      // firmware precedente alla 5.3: non la conosce, non insistere
            theirs >= 0 -> AppSettings.setMascot(app, theirs, false)
        }
        val pix = AppSettings.pixel(app)
        when {
            config.pixel < 0 -> {}                                                 // firmware precedente alla 5.8: lo stile vale solo nell'app
            (config.pixel == 1) == pix -> { retriedPixel = false; if (AppSettings.pixelPending(app)) AppSettings.setPixel(app, pix, false) }
            AppSettings.pixelPending(app) && !retriedPixel -> { retriedPixel = true; send = send.copy(pixel = if (pix) 1 else 0) }
            else -> { retriedPixel = false; AppSettings.setPixel(app, config.pixel == 1, false) }
        }
        if (send != config) BleManager.writeConfig(send)
    }

    override fun onConnectionChanged(state: BleManager.ConnState) {
        if (this::app.isInitialized && state == BleManager.ConnState.CONNECTED && BleManager.firmwareVersion.isNotEmpty()) {
            AppSettings.setLastFirmware(app, BleManager.firmwareVersion)
            UpdateNotifier.show(app)                       // toglie l'avviso se l'aggiornamento e' appena riuscito
        }
    }

    override fun onEmergency() {
        if (!this::app.isInitialized) return
        EmergencyManager.trigger(app)
    }
}
