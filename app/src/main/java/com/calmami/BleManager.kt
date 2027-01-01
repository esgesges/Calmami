package com.calmami

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.UUID

/**
 * BLE link to the CalmDevice (ESP32-S3).
 *
 * - One shared instance for the whole app: the connection survives activity changes.
 * - Everything runs on the main thread (GATT callbacks are re-posted), so listeners can touch the UI.
 * - Auto-reconnect: remembers the device address, falls back to a scan by service UUID.
 *
 * Usage:   BleManager.init(applicationContext)   once (e.g. MainActivity.onCreate)
 *          BleManager.addListener(l) / removeListener(l)   in onStart / onStop
 *          BleManager.start()                      after permissions + Bluetooth are OK
 *          BleManager.startTechnique(1..10), stopSession(), enterUpdateMode()
 */
@SuppressLint("MissingPermission")   // every entry point checks hasPermissions() first
object BleManager {
    private const val TAG = "BleManager"
    private const val PREFS = "calmami_ble"
    private const val KEY_ADDR = "device_address"

    // ---- Must match the firmware ----
    val SERVICE_UUID: UUID = UUID.fromString("7a1c0001-5b2e-4f6a-9c3d-2e8f1a4b6c01")
    val STATUS_UUID: UUID = UUID.fromString("7a1c0002-5b2e-4f6a-9c3d-2e8f1a4b6c01")   // read / notify  [state, technique]
    val COMMAND_UUID: UUID = UUID.fromString("7a1c0003-5b2e-4f6a-9c3d-2e8f1a4b6c01")  // write          [cmd, param]
    val EVENT_UUID: UUID = UUID.fromString("7a1c0004-5b2e-4f6a-9c3d-2e8f1a4b6c01")    // notify  eventi (fine sessione, emergenza, misure live)
    val CONFIG_UUID: UUID = UUID.fromString("7a1c0005-5b2e-4f6a-9c3d-2e8f1a4b6c01")   // r/w/notify [luminosita 0-4, volume 0-3, tema 0/1, codice mascotte, stile 0 liscio/1 pixel]
    // Aggiornamento firmware via BLE (4.3 o successivo): vedi FirmwareUpdater
    private val OTA_SERVICE_UUID: UUID = UUID.fromString("7a1c0010-5b2e-4f6a-9c3d-2e8f1a4b6c01")
    private val OTA_CTRL_UUID: UUID = UUID.fromString("7a1c0011-5b2e-4f6a-9c3d-2e8f1a4b6c01")
    private val OTA_DATA_UUID: UUID = UUID.fromString("7a1c0012-5b2e-4f6a-9c3d-2e8f1a4b6c01")
    private val OTA_VERSION_UUID: UUID = UUID.fromString("7a1c0013-5b2e-4f6a-9c3d-2e8f1a4b6c01")
    private val HR_SERVICE_UUID: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
    private val HR_MEASUREMENT_UUID: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
    private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private const val CMD_START = 0x01
    private const val CMD_STOP = 0x02
    private const val CMD_ADAPTIVE = 0x03
    private const val CMD_OTA = 0x10
    private const val CMD_RESET_ADAPTIVE = 0x20

    private const val SCAN_TIMEOUT_MS = 15_000L
    private const val CONNECT_TIMEOUT_MS = 12_000L

    enum class ConnState { DISCONNECTED, SCANNING, CONNECTING, CONNECTED }

    /** Impostazioni del dispositivo. luminosita: indice 0-4 (15/30/50/75/100 %), volume: 0-3 (spento/basso/medio/alto). */
    data class DeviceConfig(
        val brightness: Int, val volume: Int, val dark: Boolean,
        /** Codice della mascotte (Mascots.id); -1 se il firmware non la supporta (precedente alla 4.2). */
        val mascot: Int = -1,
        /** Stile delle mascotte: 0 liscio, 1 pixel; -1 se il firmware non lo supporta (precedente alla 5.8). Scrivendo -1 resta com'e'. */
        val pixel: Int = -1
    ) {
        companion object {
            val BRIGHTNESS_PERCENT = intArrayOf(15, 30, 50, 75, 100)
            val VOLUME_NAMES = arrayOf("Spento", "Basso", "Medio", "Alto")
        }
    }

    /** Fine di una sessione sul dispositivo. context: 0 manuale (Stress/app), 1 attacco di panico, 2 attacco d'ansia. */
    data class SessionRecord(
        val technique: Int, val context: Int, val reason: Int, val emergency: Boolean,
        val durationSec: Int, val startBpm: Int, val endBpm: Int, val spo2: Int,
        /** Istante di fine sessione (ora del telefono, ricostruita dall'eta' inviata dal dispositivo). */
        val endedAtMs: Long
    )

    interface Listener {
        fun onConnectionChanged(state: ConnState) {}
        /** bpm = 0 means "no valid reading"; contact = a finger is on the sensor. */
        fun onHeartRate(bpm: Int, contact: Boolean) {}
        /** The device started or ended a session (from its own button or from the app). */
        fun onDeviceStatus(inSession: Boolean, technique: Int) {}
        /** Misura live (1 al secondo): bpm e spo2 = 0 se non disponibili. */
        fun onLive(bpm: Int, spo2: Int) {}
        fun onSessionRecord(record: SessionRecord) {}
        /** Il dispositivo segnala un'emergenza (4 pressioni durante l'esercizio "attacco di panico"). */
        fun onEmergency() {}
        fun onDeviceConfig(config: DeviceConfig) {}
    }

    // ---- Live values (read them from the main thread) ----
    var connState: ConnState = ConnState.DISCONNECTED
        private set
    var bpm: Int = 0
        private set
    var contact: Boolean = false
        private set
    var inSession: Boolean = false
        private set
    var technique: Int = 0
        private set
    var spo2: Int = 0
        private set
    var config: DeviceConfig? = null
        private set
    /** Versione del firmware, vuota se precedente alla 4.3. */
    var firmwareVersion: String = ""
        private set

    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<Listener>()
    private lateinit var appContext: Context
    private var adapter: BluetoothAdapter? = null

    private var wantConnected = false
    private var gatt: BluetoothGatt? = null
    private var statusChar: BluetoothGattCharacteristic? = null
    private var commandChar: BluetoothGattCharacteristic? = null
    private var eventChar: BluetoothGattCharacteristic? = null
    private var configChar: BluetoothGattCharacteristic? = null
    private var otaCtrlChar: BluetoothGattCharacteristic? = null
    private var otaDataChar: BluetoothGattCharacteristic? = null
    private var otaVersionChar: BluetoothGattCharacteristic? = null
    private var onMtu: ((Int) -> Unit)? = null
    private var scanCb: ScanCallback? = null

    private val notifyQueue = ArrayDeque<BluetoothGattCharacteristic>()
    private val writeQueue = ArrayDeque<Pair<BluetoothGattCharacteristic, ByteArray>>()
    private var writing = false

    // ------------------------------------------------------------------ setup / permissions

    fun init(context: Context) {
        if (this::appContext.isInitialized) return
        appContext = context.applicationContext
        adapter = (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    }

    fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasPermissions(): Boolean = requiredPermissions().all {
        ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED
    }

    fun isBluetoothOn(): Boolean = adapter?.isEnabled == true

    // ------------------------------------------------------------------ listeners (main thread)

    fun addListener(l: Listener) {
        listeners.add(l)
        l.onConnectionChanged(connState)            // immediate snapshot for the new listener
        l.onHeartRate(bpm, contact)
        l.onDeviceStatus(inSession, technique)
        l.onLive(bpm, spo2)
        config?.let { l.onDeviceConfig(it) }
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    private fun forEachListener(block: (Listener) -> Unit) = listeners.toList().forEach(block)

    // ------------------------------------------------------------------ connect / disconnect

    /** Idempotent: does nothing if already scanning, connecting or connected. */
    fun start() {
        if (!this::appContext.isInitialized) return
        wantConnected = true
        if (connState != ConnState.DISCONNECTED) return
        if (!hasPermissions() || !isBluetoothOn()) return

        val saved = prefs().getString(KEY_ADDR, null)
        if (saved != null) {
            try {
                connectTo(adapter!!.getRemoteDevice(saved))
                return
            } catch (e: IllegalArgumentException) {
                prefs().edit().remove(KEY_ADDR).apply()
            }
        }
        startScan()
    }

    /** Disconnects and stops reconnecting. */
    fun stop() {
        wantConnected = false
        main.removeCallbacks(retry)
        stopScan()
        closeGatt()
        resetLiveValues()
        setState(ConnState.DISCONNECTED)
    }

    private val retry = Runnable { if (wantConnected && connState == ConnState.DISCONNECTED) start() }

    private fun scheduleRetry(delayMs: Long) {
        main.removeCallbacks(retry)
        if (wantConnected) main.postDelayed(retry, delayMs)
    }

    private fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ------------------------------------------------------------------ scanning

    private val scanTimeout = Runnable {
        if (connState == ConnState.SCANNING) {
            stopScan()
            setState(ConnState.DISCONNECTED)
            scheduleRetry(3000)
        }
    }

    private fun startScan() {
        val scanner = adapter?.bluetoothLeScanner ?: return
        setState(ConnState.SCANNING)
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (scanCb !== this) return
                stopScan()
                if (wantConnected) connectTo(result.device)
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "Scan failed: $errorCode")
                stopScan()
                setState(ConnState.DISCONNECTED)
                scheduleRetry(5000)
            }
        }
        scanCb = cb
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE_UUID)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(listOf(filter), settings, cb)
        main.postDelayed(scanTimeout, SCAN_TIMEOUT_MS)
    }

    private fun stopScan() {
        main.removeCallbacks(scanTimeout)
        scanCb?.let { adapter?.bluetoothLeScanner?.stopScan(it) }
        scanCb = null
    }

    // ------------------------------------------------------------------ GATT

    private val connectTimeout = Runnable {
        if (connState == ConnState.CONNECTING) {
            Log.w(TAG, "Connect timeout")
            closeGatt()
            setState(ConnState.DISCONNECTED)
            prefs().edit().remove(KEY_ADDR).apply()      // saved address may be stale: next time, scan
            scheduleRetry(1000)
        }
    }

    private fun connectTo(device: BluetoothDevice) {
        closeGatt()
        setState(ConnState.CONNECTING)
        gatt = device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        main.postDelayed(connectTimeout, CONNECT_TIMEOUT_MS)
    }

    private fun closeGatt() {
        main.removeCallbacks(connectTimeout)
        gatt?.let {
            try { it.disconnect() } catch (e: Exception) { Log.w(TAG, "disconnect failed: $e") }
            it.close()
        }
        gatt = null
        statusChar = null
        commandChar = null
        eventChar = null
        configChar = null
        otaCtrlChar = null
        otaDataChar = null
        otaVersionChar = null
        onMtu = null
        firmwareVersion = ""
        notifyQueue.clear()
        writeQueue.clear()
        writing = false
        FirmwareUpdater.onDisconnected()
    }

    private fun handleDisconnected() {
        closeGatt()
        resetLiveValues()
        setState(ConnState.DISCONNECTED)
        scheduleRetry(2000)
    }

    private val gattCallback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            main.post {
                if (g !== gatt) { g.close(); return@post }           // stale callback from an old connection
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    refreshServiceCache(g)
                    g.discoverServices()
                } else {
                    Log.w(TAG, "Disconnected (status=$status)")
                    handleDisconnected()
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post {
                if (g !== gatt) return@post
                val hr = g.getService(HR_SERVICE_UUID)?.getCharacteristic(HR_MEASUREMENT_UUID)
                val svc = g.getService(SERVICE_UUID)
                statusChar = svc?.getCharacteristic(STATUS_UUID)
                commandChar = svc?.getCharacteristic(COMMAND_UUID)
                eventChar = svc?.getCharacteristic(EVENT_UUID)       // assenti sui firmware < 4.1: opzionali
                configChar = svc?.getCharacteristic(CONFIG_UUID)
                val ota = g.getService(OTA_SERVICE_UUID)             // assente sui firmware < 4.3
                otaCtrlChar = ota?.getCharacteristic(OTA_CTRL_UUID)
                otaDataChar = ota?.getCharacteristic(OTA_DATA_UUID)
                otaVersionChar = ota?.getCharacteristic(OTA_VERSION_UUID)
                if (status != BluetoothGatt.GATT_SUCCESS || hr == null || statusChar == null || commandChar == null) {
                    Log.w(TAG, "Required characteristics not found (status=$status)")
                    closeGatt()
                    setState(ConnState.DISCONNECTED)
                    scheduleRetry(5000)
                    return@post
                }
                notifyQueue.clear()
                notifyQueue.addLast(hr)
                notifyQueue.addLast(statusChar!!)
                eventChar?.let { notifyQueue.addLast(it) }
                configChar?.let { notifyQueue.addLast(it) }
                otaCtrlChar?.let { notifyQueue.addLast(it) }
                enableNextNotification()
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            main.post {
                if (g !== gatt) return@post
                val cb = onMtu
                onMtu = null
                cb?.invoke(if (status == BluetoothGatt.GATT_SUCCESS) mtu else 23)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            main.post { if (g === gatt) enableNextNotification() }
        }

        // API 33+
        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            main.post { if (g === gatt) onStatusRead(ch, value, status) }
        }

        // API < 33
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            val v = ch.value ?: ByteArray(0)
            main.post { if (g === gatt) onStatusRead(ch, v, status) }
        }

        // API 33+
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            main.post { if (g === gatt) handleNotification(ch.uuid, value) }
        }

        // API < 33
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            val v = ch.value ?: ByteArray(0)
            main.post { if (g === gatt) handleNotification(ch.uuid, v) }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            main.post {
                if (g !== gatt) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) Log.w(TAG, "Command write failed: $status")
                writing = false
                pumpWrites()
                FirmwareUpdater.onWritten()
            }
        }
    }

    // ---- setup sequence: enable notifications (one descriptor write at a time) -> read status -> CONNECTED ----

    @Suppress("DEPRECATION")
    private fun enableNextNotification() {
        val g = gatt ?: return
        val ch = notifyQueue.removeFirstOrNull()
        if (ch == null) {
            val sc = statusChar
            if (sc == null || !g.readCharacteristic(sc)) finishSetup()   // read the device state, then finish
            return
        }
        g.setCharacteristicNotification(ch, true)
        val cccd = ch.getDescriptor(CCCD_UUID)
        val ok = if (cccd == null) false
        else if (Build.VERSION.SDK_INT >= 33)
            g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == 0   // 0 = SUCCESS
        else {
            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            g.writeDescriptor(cccd)
        }
        if (!ok) {
            Log.w(TAG, "Could not enable notifications on ${ch.uuid}")
            enableNextNotification()
        }
    }

    @Suppress("DEPRECATION")
    private fun onStatusRead(ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
        if (ch.uuid == STATUS_UUID) {
            if (status == BluetoothGatt.GATT_SUCCESS) handleStatus(value)
            val cc = configChar
            if (cc != null && gatt?.readCharacteristic(cc) == true) return     // poi leggi le impostazioni
        } else if (ch.uuid == CONFIG_UUID && status == BluetoothGatt.GATT_SUCCESS) {
            handleConfig(value)
        } else if (ch.uuid == OTA_VERSION_UUID && status == BluetoothGatt.GATT_SUCCESS) {
            firmwareVersion = String(value, Charsets.UTF_8)
        }
        val vc = otaVersionChar
        if (vc != null && ch.uuid != OTA_VERSION_UUID && gatt?.readCharacteristic(vc) == true) return    // infine la versione
        finishSetup()
    }

    private fun finishSetup() {
        main.removeCallbacks(connectTimeout)
        gatt?.device?.address?.let { prefs().edit().putString(KEY_ADDR, it).apply() }
        setState(ConnState.CONNECTED)
    }

    // ------------------------------------------------------------------ incoming data

    private fun handleNotification(uuid: UUID, v: ByteArray) {
        when (uuid) {
            HR_MEASUREMENT_UUID -> parseHeartRate(v)
            STATUS_UUID -> handleStatus(v)
            EVENT_UUID -> parseEvent(v)
            CONFIG_UUID -> handleConfig(v)
            OTA_CTRL_UUID -> FirmwareUpdater.onNotify(v)
        }
    }

    // Heart Rate Measurement: flags, then BPM (8 or 16 bit). Flags bits 1-2 = sensor contact.
    private fun parseHeartRate(v: ByteArray) {
        if (v.size < 2) return
        val flags = v[0].toInt() and 0xFF
        val is16 = (flags and 0x01) != 0
        val value = if (is16 && v.size >= 3)
            ((v[2].toInt() and 0xFF) shl 8) or (v[1].toInt() and 0xFF)
        else
            v[1].toInt() and 0xFF
        val contactBits = (flags shr 1) and 0x03
        bpm = value
        contact = if (contactBits >= 2) contactBits == 3 else value > 0
        forEachListener { it.onHeartRate(bpm, contact) }
    }

    // Status: [state (0 idle, 1 session), technique id]
    private fun handleStatus(v: ByteArray) {
        if (v.size < 2) return
        inSession = v[0].toInt() == 1
        technique = v[1].toInt() and 0xFF
        forEachListener { it.onDeviceStatus(inSession, technique) }
    }

    // Impostazioni: [luminosita, volume, tema, mascotte, stile]
    private fun handleConfig(v: ByteArray) {
        if (v.size < 3) return
        val c = DeviceConfig(v[0].toInt() and 0xFF, v[1].toInt() and 0xFF, v[2].toInt() == 1,
            if (v.size >= 4) v[3].toInt() and 0xFF else -1, if (v.size >= 5) v[4].toInt() and 0xFF else -1)
        config = c
        forEachListener { it.onDeviceConfig(c) }
    }

    // Eventi: 0x01 fine sessione (11 byte), 0x02 emergenza, 0x04 misura live [bpm, spo2]
    private fun parseEvent(v: ByteArray) {
        if (v.isEmpty()) return
        fun u8(i: Int) = v[i].toInt() and 0xFF
        when (u8(0)) {
            0x01 -> if (v.size >= 11) {
                val age = u8(9) or (u8(10) shl 8)
                val rec = SessionRecord(
                    technique = u8(1), context = u8(2), reason = u8(3) and 0x7F, emergency = (u8(3) and 0x80) != 0,
                    durationSec = u8(4) or (u8(5) shl 8), startBpm = u8(6), endBpm = u8(7), spo2 = u8(8),
                    endedAtMs = System.currentTimeMillis() - age * 1000L
                )
                forEachListener { it.onSessionRecord(rec) }
            }
            0x02 -> forEachListener { it.onEmergency() }
            0x04 -> if (v.size >= 3) {
                bpm = u8(1); spo2 = u8(2)
                forEachListener { it.onLive(bpm, spo2) }
            }
        }
    }

    // ------------------------------------------------------------------ commands (main thread)

    /** Technique ids: 1 box, 2 4-7-8, 3 sigh, 4 resonance, 5 long exhale, 6 grounding,
     *  7 muscle relaxation, 8 body scan, 9 counting breaths, 10 safe place. */
    fun startTechnique(id: Int): Boolean = sendCommand(byteArrayOf(CMD_START.toByte(), id.toByte()))

    fun stopSession(): Boolean = sendCommand(byteArrayOf(CMD_STOP.toByte()))

    /** Mostra sul dispositivo le istruzioni di aggiornamento (dal menu principale). L'invio vero e' updateFirmware(). */
    fun enterUpdateMode(): Boolean = sendCommand(byteArrayOf(CMD_OTA.toByte()))

    /** Avvia l'esercizio scelto dal dispositivo: 1 = attacco di panico, 2 = attacco d'ansia. */
    fun startAdaptive(mode: Int): Boolean = sendCommand(byteArrayOf(CMD_ADAPTIVE.toByte(), mode.toByte()))

    /** Cancella la cronologia "make it yours" salvata sul dispositivo. */
    fun resetAdaptive(): Boolean = sendCommand(byteArrayOf(CMD_RESET_ADAPTIVE.toByte()))

    /** Scrive le impostazioni sul dispositivo (il dispositivo risponde con una notifica con i valori applicati). */
    fun writeConfig(c: DeviceConfig): Boolean {
        val ch = configChar ?: return false
        if (connState != ConnState.CONNECTED) return false
        val base = byteArrayOf(c.brightness.toByte(), c.volume.toByte(), (if (c.dark) 1 else 0).toByte())
        writeQueue.addLast(ch to when {
            c.mascot < 0 -> base
            c.pixel < 0 -> base + c.mascot.toByte()
            else -> base + c.mascot.toByte() + c.pixel.toByte()
        })
        pumpWrites()
        return true
    }

    /** True se il firmware supporta eventi e impostazioni (v4.1 o successivo). */
    fun supportsConfig(): Boolean = configChar != null && eventChar != null

    // ---- Aggiornamento firmware via BLE ----

    /** True se il dispositivo collegato accetta l'aggiornamento via BLE (firmware 4.3 o successivo). */
    fun supportsBleUpdate(): Boolean = connState == ConnState.CONNECTED && otaCtrlChar != null && otaDataChar != null

    /** Invia il firmware al dispositivo. L'avanzamento si legge da FirmwareUpdater. */
    fun updateFirmware(file: ByteArray): Boolean {
        if (!supportsBleUpdate()) return false
        FirmwareUpdater.start(otaLink, file)
        return true
    }

    private val otaLink = object : FirmwareUpdater.Link {
        override fun prepare(done: (mtu: Int) -> Unit) {
            val g = gatt ?: return
            g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            if (Build.VERSION.SDK_INT >= 26)
                g.setPreferredPhy(BluetoothDevice.PHY_LE_2M_MASK, BluetoothDevice.PHY_LE_2M_MASK, BluetoothDevice.PHY_OPTION_NO_PREFERRED)
            onMtu = done
            // la richiesta puo' essere rifiutata se un'altra operazione e' in corso: un secondo tentativo
            if (!g.requestMtu(517)) main.postDelayed({ if (g === gatt && onMtu === done && !g.requestMtu(517)) { onMtu = null; done(23) } }, 500)
        }
        override fun writeCtrl(data: ByteArray): Boolean = otaCtrlChar?.let { writeNow(it, data) } ?: false
        override fun writeData(data: ByteArray): Boolean = otaDataChar?.let { writeNow(it, data) } ?: false
        override fun release() { gatt?.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED) }
        override fun later(delayMs: Long, action: () -> Unit) { main.postDelayed(action, delayMs) }
        override fun now(): Long = SystemClock.elapsedRealtime()
    }

    /** Scrive subito, senza passare dalla coda. False se un'altra scrittura e' in corso o il telefono la rifiuta. */
    private fun writeNow(ch: BluetoothGattCharacteristic, data: ByteArray): Boolean {
        val g = gatt
        if (writing || g == null) return false
        writing = true
        val ok = rawWrite(g, ch, data)
        if (!ok) writing = false
        return ok
    }

    /** Android ricorda i servizi del dispositivo anche dopo un aggiornamento: senza svuotare la cache quelli nuovi non si vedono. */
    private fun refreshServiceCache(g: BluetoothGatt) {
        try { g.javaClass.getMethod("refresh").invoke(g) } catch (e: Exception) { Log.w(TAG, "GATT refresh non disponibile: $e") }
    }

    /** Returns false if not connected. Commands are queued: one GATT write at a time. */
    fun sendCommand(data: ByteArray): Boolean {
        val ch = commandChar
        if (connState != ConnState.CONNECTED || ch == null) return false
        writeQueue.addLast(ch to data)
        pumpWrites()
        return true
    }

    private fun pumpWrites() {
        if (writing) return
        val g = gatt ?: return
        val (ch, data) = writeQueue.removeFirstOrNull() ?: return
        writing = true
        if (!rawWrite(g, ch, data)) {
            Log.w(TAG, "writeCharacteristic rejected")
            writing = false
            writeQueue.clear()
        }
    }

    @Suppress("DEPRECATION")
    private fun rawWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, data: ByteArray): Boolean {
        // i blocchi del firmware vanno senza risposta (molto piu' veloce): le conferme arrivano dal protocollo
        val type = if (ch.uuid == OTA_DATA_UUID) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                   else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(ch, data, type) == 0
        else {
            ch.writeType = type
            ch.value = data
            g.writeCharacteristic(ch)
        }
    }

    // ------------------------------------------------------------------ state helpers

    private fun resetLiveValues() {
        val changed = bpm != 0 || contact
        bpm = 0
        contact = false
        inSession = false
        technique = 0
        spo2 = 0
        if (changed) forEachListener { it.onHeartRate(0, false) }
        forEachListener { it.onDeviceStatus(false, 0) }
    }

    private fun setState(s: ConnState) {
        if (connState == s) return
        connState = s
        forEachListener { it.onConnectionChanged(s) }
    }
}
