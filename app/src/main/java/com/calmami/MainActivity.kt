package com.calmami

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var heart: ImageView
    private lateinit var bpmText: TextView
    private lateinit var statusText: TextView
    private lateinit var titleText: TextView

    // ---- Mascotte ----
    private lateinit var mascot: MascotView
    private lateinit var bubble: TextView
    private val ui = Handler(Looper.getMainLooper())
    private var contact = false
    private var situation = ""                 // ultima cosa detta sullo stato attuale
    private var chat = 0
    private val chatter = object : Runnable {  // ogni tanto alterna una frase sua e una sulla situazione
        override fun run() {
            chat++
            val s = Mascots.SAY[mascot.mascot]
            say(if (chat % 2 == 1) s[(chat / 2) % s.size] else describe())
            ui.postDelayed(this, CHATTER_MS)
        }
    }

    private var heartAnim: AnimatorSet? = null
    private var heartPeriodMs = DEFAULT_HEART_PERIOD_MS

    // ---- Bluetooth permissions / enabling ----
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (grants.values.all { it }) connectFlow()
            else statusText.setText(R.string.ble_permission_denied)
        }

    private val enableBluetoothLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (BleManager.isBluetoothOn()) BleManager.start()
            else statusText.setText(R.string.ble_bluetooth_off)
        }

    // ---- Updates coming from the device ----
    private val bleListener = object : BleManager.Listener {
        override fun onConnectionChanged(state: BleManager.ConnState) {
            statusText.setText(
                when (state) {
                    BleManager.ConnState.DISCONNECTED -> R.string.ble_tap_to_connect
                    BleManager.ConnState.SCANNING -> R.string.ble_searching
                    BleManager.ConnState.CONNECTING -> R.string.ble_connecting
                    BleManager.ConnState.CONNECTED -> R.string.ble_connected
                }
            )
            updateSpeech()
        }

        override fun onHeartRate(bpm: Int, contact: Boolean) {
            this@MainActivity.contact = contact
            if (bpm > 0) {
                bpmText.text = bpm.toString()
                // One scale cycle per beat (cosmetic: not phase-locked to the real beat)
                setHeartPeriod((60000L / bpm).coerceIn(MIN_HEART_PERIOD_MS, DEFAULT_HEART_PERIOD_MS))
            } else {
                bpmText.setText(R.string.bpm_placeholder)
                setHeartPeriod(DEFAULT_HEART_PERIOD_MS)
            }
            updateSpeech()
        }

        override fun onDeviceStatus(inSession: Boolean, technique: Int) = updateSpeech()

        override fun onSessionRecord(record: BleManager.SessionRecord) {
            if (System.currentTimeMillis() - record.endedAtMs < 15_000) sayNow("Sessione finita. Ottimo lavoro!")
        }

        override fun onDeviceConfig(config: BleManager.DeviceConfig) {
            // Recorder ha gia' salvato la scelta fatta sul dispositivo
            if (mascot.mascot != AppSettings.mascot(this@MainActivity)) showMascot()
        }
    }

    /** Frase adatta al momento: copre le attese (ricerca, dito da appoggiare, misura in corso). */
    private fun describe(): String = when {
        BleManager.connState == BleManager.ConnState.DISCONNECTED -> "Non trovo il dispositivo. Toccami per riprovare"
        BleManager.connState != BleManager.ConnState.CONNECTED -> "Cerco il dispositivo, un attimo…"
        BleManager.inSession -> "Segui il respiro sul dispositivo"
        BleManager.bpm > 0 -> "Sento il tuo battito"
        contact -> "Ti ascolto, tieni fermo il dito…"
        else -> "Appoggia il dito sul sensore"
    }

    private fun say(text: String) { bubble.text = text; mascot.talk(text) }

    private fun sayNow(text: String) {
        say(text)
        ui.removeCallbacks(chatter); ui.postDelayed(chatter, CHATTER_MS)
    }

    private fun updateSpeech() {
        mascot.mood = if (BleManager.bpm in 1..99) 0.2f else 0.45f
        val d = describe()
        if (d != situation) { situation = d; chat = 0; sayNow(d) }
    }

    private fun showMascot() {
        mascot.mascot = AppSettings.mascot(this)
        titleText.text = Mascots.SAY[mascot.mascot].random()
        // entrata in scena
        mascot.scaleX = 0.3f; mascot.scaleY = 0.3f
        mascot.animate().scaleX(1f).scaleY(1f).setDuration(500).setInterpolator(OvershootInterpolator()).start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        BleManager.init(applicationContext)

        heart = findViewById(R.id.heart)
        bpmText = findViewById(R.id.bpmText)
        statusText = findViewById(R.id.statusText)
        titleText = findViewById(R.id.title)
        mascot = findViewById(R.id.mascot)
        bubble = findViewById(R.id.bubble)
        mascot.setOnClickListener {
            if (BleManager.connState == BleManager.ConnState.DISCONNECTED) { sayNow("Riprovo a cercare…"); connectFlow() }
            else sayNow(Mascots.SAY[mascot.mascot].random())
        }

        // Tap the status line to retry when the device is not connected
        statusText.setOnClickListener {
            if (BleManager.connState == BleManager.ConnState.DISCONNECTED) connectFlow()
        }

        // Navigation setup
        val nextBtn = findViewById<FrameLayout>(R.id.nextBtn)
        nextBtn.setOnClickListener {
            val fadeOptions = ActivityOptions.makeCustomAnimation(this, R.anim.fade_in, R.anim.fade_out)
            val nextPage = Intent(this, DataActivity::class.java)
            startActivity(nextPage, fadeOptions.toBundle())
        }

        val settingsBtn = findViewById<FrameLayout>(R.id.settingsBtn)
        settingsBtn.setOnClickListener {
            val fadeOptions = ActivityOptions.makeCustomAnimation(this, R.anim.fade_in, R.anim.fade_out)
            val nextPage = Intent(this, SettingsActivity::class.java)
            startActivity(nextPage, fadeOptions.toBundle())
        }
    }

    override fun onStart() {
        super.onStart()
        showMascot()
        situation = ""
        BleManager.addListener(bleListener)     // immediately receives the current state (and starts the heart)
        connectFlow()
    }

    override fun onStop() {
        super.onStop()
        BleManager.removeListener(bleListener)  // the connection itself stays alive for the other screens
        ui.removeCallbacks(chatter)
        heartAnim?.cancel()
        heartAnim = null
    }

    // ---- Connection flow: permissions -> Bluetooth on -> connect ----
    private fun connectFlow() {
        if (!BleManager.hasPermissions()) {
            permissionLauncher.launch(BleManager.requiredPermissions())
            return
        }
        if (!BleManager.isBluetoothOn()) {
            enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            return
        }
        BleManager.start()
        CalmService.start(this)                 // mantiene il collegamento (e le emergenze) anche a schermo spento
    }

    // ---- Heart animation (same double-scale pulse as before, now with a variable period) ----
    private fun setHeartPeriod(periodMs: Long) {
        if (heartAnim != null && abs(periodMs - heartPeriodMs) < 80) return   // ignore small jitter
        startHeart(periodMs)
    }

    private fun startHeart(periodMs: Long) {
        heartPeriodMs = periodMs
        heartAnim?.cancel()
        heart.scaleX = 1f
        heart.scaleY = 1f

        val scaleX = ObjectAnimator.ofFloat(heart, View.SCALE_X, 1.0f, 1.08f, 1.0f).apply {
            duration = periodMs
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val scaleY = ObjectAnimator.ofFloat(heart, View.SCALE_Y, 1.0f, 1.08f, 1.0f).apply {
            duration = periodMs
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        heartAnim = AnimatorSet().apply {
            playTogether(scaleX, scaleY)
            start()
        }
    }

    companion object {
        private const val CHATTER_MS = 12_000L
        private const val DEFAULT_HEART_PERIOD_MS = 2000L   // ~30 BPM look when there is no reading
        private const val MIN_HEART_PERIOD_MS = 350L        // cap the pulse speed (~170 BPM)
    }
}
