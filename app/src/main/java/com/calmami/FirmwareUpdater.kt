package com.calmami

import java.security.MessageDigest
import kotlin.math.min

/**
 * Aggiornamento del firmware via BLE (protocollo descritto in bleota.h, firmware 4.3 o successivo).
 * Vive nel processo, non nella schermata: uscendo dalle Impostazioni l'invio continua.
 * Tutto gira sul thread principale. Il collegamento vero e' in BleManager; qui c'e' solo la logica.
 */
object FirmwareUpdater {
    enum class Phase { IDLE, PREPARING, CONFIRM, SENDING, VERIFYING, DONE, ERROR }

    /** Cio' che serve dal collegamento BLE. */
    interface Link {
        /** Chiede pacchetti grandi e collegamento veloce; done riceve la MTU ottenuta. */
        fun prepare(done: (mtu: Int) -> Unit)
        /** False se in questo momento un'altra scrittura e' in corso: riprovare. */
        fun writeCtrl(data: ByteArray): Boolean
        fun writeData(data: ByteArray): Boolean
        fun release()
        fun later(delayMs: Long, action: () -> Unit)
        fun now(): Long
    }

    private const val WINDOW = 8192              // byte inviati e non confermati (OTA_WINDOW nel firmware)
    private const val MIN_SIZE = 100_000
    private const val MAX_SIZE = 8 * 1024 * 1024

    var phase = Phase.IDLE
        private set
    var percent = 0
        private set
    var message = ""
        private set
    /** Chi vuole sapere dei cambiamenti (sul thread principale). Un insieme: due schermate si sovrappongono durante il passaggio. */
    val listeners = LinkedHashSet<() -> Unit>()
    private fun changed() = listeners.toList().forEach { it() }

    private var link: Link? = null
    private var image = ByteArray(0)
    private var chunk = 20
    private var sent = 0
    private var acked = 0
    private var lastProgress = 0L
    private var run = 0                          // identifica l'invio: i timer di quelli vecchi vengono ignorati

    val busy: Boolean get() = phase == Phase.PREPARING || phase == Phase.CONFIRM || phase == Phase.SENDING || phase == Phase.VERIFYING

    /** Controlla il file. Ritorna null se va bene, altrimenti il motivo. */
    fun check(f: ByteArray): String? {
        if (f.size < MIN_SIZE || f.size > MAX_SIZE || f[0] != 0xE9.toByte()) return "Questo non è un firmware. Serve il file calm_device.ino.bin."
        val app = f[32] == 0x32.toByte() && f[33] == 0x54.toByte() && f[34] == 0xCD.toByte() && f[35] == 0xAB.toByte()
        if (!app) return "File sbagliato: è il \"merged\" o il bootloader. Serve calm_device.ino.bin."
        if (f[12].toInt() != 9 || f[13].toInt() != 0) return "Questo firmware non è per ESP32‑S3."
        return null
    }

    fun start(l: Link, file: ByteArray) {
        if (busy) return
        val bad = check(file)
        link = l; image = file; sent = 0; acked = 0; percent = 0; run++
        if (bad != null) { fail(bad); return }
        val id = run
        lastProgress = l.now()
        set(Phase.PREPARING, "Preparo il collegamento…")
        l.prepare { mtu ->
            if (id != run || phase != Phase.PREPARING) return@prepare
            // la richiesta e' di 37 byte: con la MTU minima (23) non passerebbe
            if (mtu < 40) { fail("Il telefono non supporta pacchetti abbastanza grandi (MTU $mtu)."); return@prepare }
            chunk = min(mtu - 3, 512) - 4
            val hash = MessageDigest.getInstance("SHA-256").digest(image)
            set(Phase.CONFIRM, "Tieni premuto il pulsante sul dispositivo per confermare")
            ctrl(byteArrayOf(0x01) + le32(image.size) + hash)
        }
        watchdog(id)
    }

    fun cancel() {
        if (!busy) return
        link?.writeCtrl(byteArrayOf(0x03))       // se non parte, il dispositivo si ferma comunque da solo
        fail("Annullato")
    }

    /** Chiude il risultato mostrato (riuscito o errore). */
    fun dismiss() { if (!busy) set(Phase.IDLE, "") }

    /** Notifica dal dispositivo: [stato, codice, byte scritti u32 LE]. */
    fun onNotify(v: ByteArray) {
        if (!busy || v.size < 6) return
        val l = link ?: return
        val n = u8(v, 2) or (u8(v, 3) shl 8) or (u8(v, 4) shl 16) or (u8(v, 5) shl 24)
        lastProgress = l.now()
        when (u8(v, 0)) {
            2 -> if (phase == Phase.CONFIRM) { set(Phase.SENDING, "Invio in corso: tieni il telefono vicino"); pump() }
            3 -> if (phase == Phase.SENDING) {
                if (n > acked) acked = n
                val p = (acked.toLong() * 100 / image.size).toInt()
                if (p != percent) { percent = p; changed() }
                if (acked >= image.size) { set(Phase.VERIFYING, "Controllo il file…"); ctrl(byteArrayOf(0x02)) } else pump()
            }
            4 -> { percent = 100; finish(Phase.DONE, "Aggiornamento riuscito. Il dispositivo si riavvia.") }
            5 -> fail(errorText(u8(v, 1)))
        }
    }

    /** La scrittura precedente e' stata consegnata allo stack Bluetooth. */
    fun onWritten() { if (phase == Phase.SENDING) pump() }

    fun onDisconnected() {
        if (!busy) return
        fail(if (phase == Phase.VERIFYING) "Collegamento perso alla fine: controlla la versione quando il dispositivo si ricollega."
             else "Collegamento perso. Il dispositivo ha ancora il firmware precedente.")
    }

    private var pumpWaiting = false
    private fun pump() {
        val l = link ?: return
        while (phase == Phase.SENDING && sent < image.size && sent - acked < WINDOW) {
            val n = min(min(chunk, image.size - sent), WINDOW - (sent - acked))
            if (!l.writeData(le32(sent) + image.copyOfRange(sent, sent + n))) {
                // scrittura in corso: riparte da onWritten; il timer copre il caso in cui il telefono la rifiuti
                if (!pumpWaiting) { pumpWaiting = true; l.later(20) { pumpWaiting = false; pump() } }
                return
            }
            sent += n
        }
    }

    /** Scrive un comando, riprovando se il collegamento e' occupato. */
    private fun ctrl(data: ByteArray, tries: Int = 100) {
        val l = link ?: return
        val id = run
        if (l.writeCtrl(data)) return
        if (tries == 0) { fail("Il dispositivo non risponde."); return }
        l.later(20) { if (id == run && busy) ctrl(data, tries - 1) }
    }

    private fun watchdog(id: Int) {
        link?.later(1000) {
            if (id != run || !busy) return@later
            val limit = if (phase == Phase.CONFIRM) 35_000 else 15_000
            if ((link?.now() ?: 0L) - lastProgress > limit) fail("Il dispositivo non risponde. Ha ancora il firmware precedente.")
            else watchdog(id)
        }
    }

    private fun fail(why: String) = finish(Phase.ERROR, why)
    private fun finish(p: Phase, text: String) {
        link?.release(); link = null; image = ByteArray(0); run++
        set(p, text)
    }
    private fun set(p: Phase, text: String) { phase = p; message = text; changed() }

    private fun errorText(code: Int) = when (code) {
        1 -> "Il dispositivo è occupato: chiudi l'esercizio o torna al menu."
        2 -> "Batteria del dispositivo sotto il 20%: mettilo in carica e riprova."
        3 -> "Annullato dal dispositivo."
        4 -> "Il dispositivo ha rifiutato il file: serve calm_device.ino.bin per ESP32‑S3."
        5 -> "Il firmware non entra nella memoria del dispositivo."
        6 -> "Scrittura fallita sul dispositivo."
        7 -> "Il file è arrivato danneggiato. Riprova."
        8 -> "Dati persi durante l'invio. Riprova tenendo il telefono più vicino."
        9 -> "Tempo scaduto."
        else -> "Aggiornamento interrotto (codice $code)."
    }

    private fun u8(v: ByteArray, i: Int) = v[i].toInt() and 0xFF
    private fun le32(n: Int) = byteArrayOf(n.toByte(), (n shr 8).toByte(), (n shr 16).toByte(), (n shr 24).toByte())
}
