package com.calmami

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import kotlin.math.abs

/** Home: battito in diretta, mascotte, riepilogo di oggi e avviso di nuovo firmware. */
class MainActivity : AppCompatActivity() {

    private lateinit var hello: TextView
    private lateinit var chip: TextView
    private lateinit var heart: ImageView
    private lateinit var bpmText: TextView
    private lateinit var bpmName: TextView
    private lateinit var spo2Text: TextView
    private lateinit var mascot: MascotView
    private lateinit var bubble: TextView
    private lateinit var today: FrameLayout
    private lateinit var update: UpdatePanel
    private lateinit var appUpdate: AppUpdatePanel

    private val ui = Handler(Looper.getMainLooper())
    private var contact = false
    private var situation = ""                 // ultima cosa detta sullo stato attuale
    private var chat = 0
    private var blocked = ""                   // perche' non ci si puo' collegare (permesso negato, Bluetooth spento)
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

    // ---- Permessi e accensione del Bluetooth ----
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            if (grants.values.all { it }) connectFlow() else { blocked = "Permesso Bluetooth negato"; showConnection() }
        }
    private val enableBluetoothLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (BleManager.isBluetoothOn()) connectFlow() else { blocked = "Bluetooth spento"; showConnection() }
        }

    private val notificationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) UpdateNotifier.show(this) }

    /** Una volta sola, e non insieme alla richiesta del Bluetooth. Poi si puo' cambiare idea dalle Impostazioni. */
    private fun askNotifications() {
        if (Build.VERSION.SDK_INT < 33 || AppSettings.askedNotifications(this) || !BleManager.hasPermissions() || UpdateNotifier.enabled(this)) return
        AppSettings.setAskedNotifications(this)
        AlertDialog.Builder(this).setTitle("Vuoi gli avvisi?")
            .setMessage("Ti avviso quando esce un aggiornamento e se la chiamata di emergenza viene bloccata. Se compare anche la notifica fissa del collegamento, puoi nasconderla da Impostazioni, Emergenza.")
            .setPositiveButton("Sì") { _, _ -> notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            .setNegativeButton("No", null).show()
    }

    private val bleListener = object : BleManager.Listener {
        override fun onConnectionChanged(state: BleManager.ConnState) { showConnection(); updateSpeech(); update.refresh() }

        override fun onHeartRate(bpm: Int, contact: Boolean) {
            this@MainActivity.contact = contact
            bpmText.text = if (bpm > 0) "$bpm" else "––"
            setHeartPeriod(if (bpm > 0) (60000L / bpm).coerceIn(MIN_HEART_PERIOD_MS, DEFAULT_HEART_PERIOD_MS) else DEFAULT_HEART_PERIOD_MS)
            updateSpeech()
        }

        override fun onLive(bpm: Int, spo2: Int) {
            spo2Text.text = if (spo2 > 0) "SpO₂ $spo2% (indicativa)" else ""
        }

        override fun onDeviceStatus(inSession: Boolean, technique: Int) = updateSpeech()

        override fun onSessionRecord(record: BleManager.SessionRecord) {
            if (System.currentTimeMillis() - record.endedAtMs < 15_000) sayNow("Sessione finita. Ottimo lavoro!")
            ui.postDelayed({ showToday() }, 300)
        }

        override fun onDeviceConfig(config: BleManager.DeviceConfig) {
            // Recorder ha gia' salvato la scelta fatta sul dispositivo
            if (mascot.mascot != AppSettings.mascot(this@MainActivity) || mascot.pixel != AppSettings.pixel(this@MainActivity)) showMascot()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        super.onCreate(savedInstanceState)
        BleManager.init(applicationContext)
        if (!AppSettings.onboarded(this)) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }
        val root = Ui.screen(this, Ui.TAB_HOME)

        // saluto e stato del collegamento
        hello = Ui.title(this, "")
        chip = Ui.strong(this, "", 13f).apply {
            setPadding(Ui.dp(context, 14), 0, Ui.dp(context, 14), 0); gravity = Gravity.CENTER; minimumHeight = Ui.dp(context, 40); isClickable = true
            setOnClickListener { if (BleManager.connState == BleManager.ConnState.DISCONNECTED) connectFlow() }
        }
        val top = Ui.row(this)
        top.addView(hello, LinearLayout.LayoutParams(0, WRAP, 1f)); top.addView(chip, LinearLayout.LayoutParams(WRAP, WRAP))
        root.addView(top, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = Ui.dp(this@MainActivity, 14) })

        update = UpdatePanel(this, always = false)
        root.addView(update)
        appUpdate = AppUpdatePanel(this, always = false)
        root.addView(appUpdate)

        // cuore con il battito
        val hero = Ui.card(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val box = FrameLayout(this)
        heart = ImageView(this).apply { setImageResource(R.drawable.tdheart); scaleType = ImageView.ScaleType.FIT_CENTER }
        box.addView(heart, FrameLayout.LayoutParams(MATCH, MATCH))
        bpmText = TextView(this).apply {
            text = "––"; textSize = 68f; setTextColor(0xFF2A0D16.toInt()); typeface = Ui.font(context); gravity = Gravity.CENTER; includeFontPadding = false
        }
        bpmName = Ui.strong(this, "BPM", 16f, 0xFF2A0D16.toInt()).apply { gravity = Gravity.CENTER }
        val numbers = Ui.column(this).apply { gravity = Gravity.CENTER; addView(bpmText); addView(bpmName) }
        box.addView(numbers, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER).apply { bottomMargin = Ui.dp(this@MainActivity, 14) })
        hero.addView(box, LinearLayout.LayoutParams(Ui.dp(this, 250), Ui.dp(this, 230)))
        spo2Text = Ui.strong(this, "", 14f, Ui.BLUE).apply { gravity = Gravity.CENTER }
        hero.addView(spo2Text, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(hero)

        // mascotte
        mascot = MascotView(this)
        bubble = Ui.strong(this, "", 16f)
        mascot.setOnClickListener {
            if (BleManager.connState == BleManager.ConnState.DISCONNECTED) { sayNow("Riprovo a cercare…"); connectFlow() }
            else sayNow(Mascots.SAY[mascot.mascot].random())
        }
        root.addView(Ui.mascotSays(this, mascot, bubble))

        // oggi
        root.addView(Ui.sectionTitle(this, "Oggi"))
        today = FrameLayout(this)
        root.addView(today, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    override fun onStart() {
        super.onStart()
        if (!::hello.isInitialized) return                 // si sta aprendo la configurazione iniziale
        val name = AppSettings.userName(this)
        hello.text = if (name.isBlank()) "Ciao!" else "Ciao $name!"
        showMascot(); showToday()
        situation = ""
        BleManager.addListener(bleListener)                // riceve subito lo stato attuale (e avvia il cuore)
        update.start(); appUpdate.start()
        connectFlow()
        askNotifications()
    }

    override fun onStop() {
        super.onStop()
        if (!::hello.isInitialized) return
        BleManager.removeListener(bleListener)             // il collegamento resta attivo per le altre schermate
        update.stop(); appUpdate.stop()
        ui.removeCallbacks(chatter)
        heartAnim?.cancel(); heartAnim = null
    }

    private fun showConnection() {
        val on = BleManager.connState == BleManager.ConnState.CONNECTED
        if (on) blocked = ""
        chip.text = when (BleManager.connState) {
            BleManager.ConnState.CONNECTED -> "● Collegato"
            BleManager.ConnState.DISCONNECTED -> blocked.ifEmpty { "Riprova" }
            else -> "Cerco…"
        }
        chip.contentDescription = if (on) "Dispositivo collegato" else if (BleManager.connState == BleManager.ConnState.DISCONNECTED) "Dispositivo non collegato. Tocca per riprovare" else "Ricerca del dispositivo"
        chip.setTextColor(if (on) Ui.GREEN else Ui.ROSE)
        chip.background = Ui.shape(this, if (on) 0xFFE3F5EC.toInt() else Ui.CARD, 20, if (on) null else Ui.LINE)
    }

    private fun showToday() {
        val p = Period.today()
        val s = CalmDb.get(this).stats(p.from, p.to)
        today.removeAllViews()
        today.addView(Ui.grid(this, listOf(
            Ui.tile(this, "${s.sessions}", if (s.sessions == 1) "sessione" else "sessioni"),
            Ui.tile(this, if (s.avgBpm > 0) "${s.avgBpm}" else "–", "BPM medio", Ui.ROSE)
        )), ViewGroup.LayoutParams(MATCH, WRAP))
    }

    // ------------------------------------------------------------------ mascotte

    /** Frase adatta al momento: copre le attese (ricerca, dito da appoggiare, misura in corso). */
    private fun describe(): String = when {
        blocked.isNotEmpty() -> "$blocked. Toccami per riprovare"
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
        mascot.mascot = AppSettings.mascot(this); mascot.pixel = AppSettings.pixel(this)
        mascot.scaleX = 0.3f; mascot.scaleY = 0.3f         // entrata in scena
        mascot.animate().scaleX(1f).scaleY(1f).setDuration(500).setInterpolator(OvershootInterpolator()).start()
    }

    // ------------------------------------------------------------------ collegamento: permessi -> Bluetooth acceso -> connessione

    private fun connectFlow() {
        if (!BleManager.hasPermissions()) {
            permissionLauncher.launch(BleManager.requiredPermissions())
            return
        }
        if (!BleManager.isBluetoothOn()) { enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); return }
        blocked = ""
        BleManager.start()
        CalmService.start(this)                            // mantiene il collegamento (e le emergenze) anche a schermo spento
    }

    // ------------------------------------------------------------------ cuore: una pulsazione per battito

    private fun setHeartPeriod(periodMs: Long) {
        if (heartAnim != null && abs(periodMs - heartPeriodMs) < heartPeriodMs / 20) return
        heartPeriodMs = periodMs
        heartAnim?.cancel()
        val k = floatArrayOf(1f, 1.08f, 1f)
        fun anim(prop: android.util.Property<View, Float>) = ObjectAnimator.ofFloat(heart as View, prop, *k).apply {
            duration = periodMs; repeatCount = ValueAnimator.INFINITE; interpolator = AccelerateDecelerateInterpolator()
        }
        heartAnim = AnimatorSet().apply { playTogether(anim(View.SCALE_X), anim(View.SCALE_Y)); start() }
    }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val CHATTER_MS = 12_000L
        private const val DEFAULT_HEART_PERIOD_MS = 2000L
        private const val MIN_HEART_PERIOD_MS = 350L
    }
}
