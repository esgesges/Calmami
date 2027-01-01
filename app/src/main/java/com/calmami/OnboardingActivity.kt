package com.calmami

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

/** Primo avvio: guida al dispositivo e preferenze. Si puo' rivedere dalle Impostazioni (REVIEW). */
class OnboardingActivity : AppCompatActivity() {
    private lateinit var root: LinearLayout
    private var step = 0
    private var review = false

    // pezzi della pagina attuale che reagiscono al BLE
    private var controls: DeviceControls? = null
    private var picker: MascotPicker? = null
    private var linkText: TextView? = null
    private var linkButton: View? = null

    private class Page(val title: String, val intro: String, val fill: (LinearLayout) -> Unit)

    private val pages = listOf(
        Page("Ciao, sono Calmami", "Ti aiuto a ritrovare la calma con il respiro. In due minuti ti spiego come funziono e mi preparo per te.") { welcome(it) },
        Page("Chi ti fa compagnia?", "Scegli la mascotte: respira con te sul dispositivo e la ritrovi nell'app.") { box ->
            box.addView(card { val m = MascotPicker(this); picker = m; it.addView(m) })
        },
        Page("Un solo pulsante", "Sul dispositivo fai tutto con un tasto.") { box ->
            box.addView(card {
                it.addView(point("Premi", "Passa alla voce successiva o al passo seguente."))
                it.addView(point("Tieni premuto", "Conferma la voce scelta. Durante un esercizio lo ferma."))
                it.addView(point("All'accensione", "Dopo 3 secondi parte da solo l'esercizio per il panico, così non devi cercarlo. Premi una volta per annullare."))
                it.addView(point("Premi 4 volte di fila", "Solo durante l'esercizio per il panico: avvisa il tuo contatto di emergenza."))
            })
        },
        Page("Quattro modalità", "Le trovi nel menu del dispositivo.") { box ->
            box.addView(card {
                it.addView(point("Attacco di panico", "Un esercizio di respiro parte subito e si adatta a te."))
                it.addView(point("Attacco d'ansia", "Più lento, con respiro o attenzione ai sensi."))
                it.addView(point("Stress", "Scegli tu tra 10 esercizi."))
                it.addView(point("Battito", "Misura battito e ossigenazione."))
            })
            box.addView(card(Ui.ROSE_SOFT) { it.addView(point("Impara da te", "Nelle prime due modalità il dispositivo osserva come cambia il battito e, con il tempo, propone più spesso quello che ti aiuta di più.")) })
        },
        Page("Durante un esercizio", "Segui la mascotte: quando si gonfia inspira, quando si sgonfia espira.") { box ->
            box.addView(card {
                it.addView(point("Appoggia il dito", "Sul sensore, senza premere forte. Il battito appare dopo circa 5 secondi."))
                it.addView(point("Resta comodo", "Se una tecnica ti dà fastidio o ti gira la testa, fermati e respira normalmente."))
                it.addView(point("Non è un dispositivo medico", "Le misure sono indicative. Se stai male o hai dolore al petto, chiama il 112."))
            })
        },
        Page("Collega il dispositivo", "Accendilo e tienilo vicino al telefono. Puoi farlo anche dopo.") { device(it) },
        Page("Contatto di emergenza", "Chi vuoi che venga avvisato? È facoltativo e puoi cambiarlo quando vuoi.") { box ->
            box.addView(card {
                it.addView(EmergencyFields(this))
                it.addView(Ui.button(this, "Concedi SMS, chiamate e posizione") { emergencyPerm.launch(EmergencyFields.permissions(notifications = false)) })
            })
        },
        Page("I tuoi dati", "Restano sul telefono. Puoi vederli nella scheda Dati ed esportarli in PDF.") { box ->
            box.addView(card { it.addView(SamplingChoice(this)) })
            val m = MascotView(this).apply { mood = 0.1f }
            val t = Ui.strong(this, "È tutto pronto. Quando hai bisogno, accendi il dispositivo: al resto penso io.", 16f)
            box.addView(Ui.mascotSays(this, m, t)); m.talk(t.text.toString())
        }
    )

    private val emergencyPerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        Toast.makeText(this, if (r.values.all { it }) "Permessi concessi" else "Puoi concederli dopo, dalle Impostazioni", Toast.LENGTH_SHORT).show()
    }
    private val blePerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) connect() else refreshLink()
    }
    private val bleOn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (BleManager.isBluetoothOn()) connect() else refreshLink()
    }

    private val bleListener = object : BleManager.Listener {
        override fun onConnectionChanged(state: BleManager.ConnState) { refreshLink() }
        override fun onDeviceConfig(config: BleManager.DeviceConfig) { controls?.refresh(); picker?.refresh() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BleManager.init(applicationContext)
        review = intent.getBooleanExtra(REVIEW, false)
        step = (savedInstanceState?.getInt("step") ?: 0).coerceIn(0, pages.size - 1)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (step > 0) go(step - 1) else finish() }
        })
        show()
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putInt("step", step) }
    override fun onStart() { super.onStart(); BleManager.addListener(bleListener) }
    override fun onStop() { super.onStop(); BleManager.removeListener(bleListener) }

    private fun go(to: Int) {
        (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(root.windowToken, 0)
        if (to >= pages.size) { done(); return }
        step = to; show()
    }

    private fun done() {
        AppSettings.setOnboarded(this)
        if (!review) startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun show() {
        controls = null; picker = null; linkText = null; linkButton = null
        root = Ui.screen(this, null)
        val page = pages[step]

        // avanzamento e uscita
        val top = Ui.row(this)
        val dots = Ui.row(this).apply { contentDescription = "Pagina ${step + 1} di ${pages.size}" }
        pages.indices.forEach { i ->
            dots.addView(View(this).apply { background = Ui.shape(context, if (i <= step) Ui.ROSE else 0xFFF3C6D3.toInt(), 4) },
                LinearLayout.LayoutParams(Ui.dp(this, if (i == step) 22 else 8), Ui.dp(this, 8)).apply { marginEnd = Ui.dp(this@OnboardingActivity, 6) })
        }
        top.addView(dots, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (step < pages.size - 1) top.addView(Ui.textButton(this, if (review) "Chiudi" else "Salta") { done() }.apply { layoutParams = LinearLayout.LayoutParams(WRAP, WRAP) })
        root.addView(top, LinearLayout.LayoutParams(MATCH, Ui.dp(this, 52)).apply { bottomMargin = Ui.dp(this@OnboardingActivity, 12) })

        root.addView(Ui.title(this, page.title))
        root.addView(Ui.label(this, page.intro, 16f, Ui.MUTED).apply { setPadding(0, Ui.dp(context, 6), 0, Ui.dp(context, 18)) })
        page.fill(root)

        root.addView(View(this), LinearLayout.LayoutParams(MATCH, 0, 1f))           // spinge i pulsanti in fondo
        root.addView(Ui.primary(this, if (step == pages.size - 1) (if (review) "Fine" else "Inizia") else "Avanti") { go(step + 1) })
        root.addView(Ui.textButton(this, "Indietro") { go(step - 1) }.apply { if (step == 0) visibility = View.INVISIBLE })     // lo spazio resta: "Avanti" non si sposta
    }

    // ------------------------------------------------------------------ pagine

    private fun welcome(box: LinearLayout) {
        val m = MascotView(this).apply { mood = 0.1f }
        box.addView(m, LinearLayout.LayoutParams(MATCH, Ui.dp(this, 200)).apply { bottomMargin = Ui.dp(this@OnboardingActivity, 14) })
        m.talk("Ciao, sono Calmami. Ti aiuto a ritrovare la calma.")
        box.addView(card { it.addView(Ui.field(this, "Come ti chiami?", AppSettings.userName(this), android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS) { n -> AppSettings.setUserName(this, n) }) })
    }

    private fun device(box: LinearLayout) {
        box.addView(card {
            val t = Ui.strong(this, "", 16f); linkText = t; it.addView(t)
            val b = Ui.button(this, "Cerca il dispositivo") { connect() }; linkButton = b; it.addView(b)
            val c = DeviceControls(this); controls = c
            it.addView(c, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = Ui.dp(this@OnboardingActivity, 14) })
        })
        refreshLink()
    }

    private fun connect() {
        when {
            !BleManager.hasPermissions() -> blePerm.launch(BleManager.requiredPermissions())
            !BleManager.isBluetoothOn() -> bleOn.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            else -> { BleManager.start(); CalmService.start(this); refreshLink() }
        }
    }

    private fun refreshLink() {
        controls?.refresh()
        val t = linkText ?: return
        val s = BleManager.connState
        t.text = when {
            s == BleManager.ConnState.CONNECTED -> "● Collegato"
            s != BleManager.ConnState.DISCONNECTED -> "Cerco il dispositivo…"
            !BleManager.hasPermissions() -> "Serve il permesso di usare il Bluetooth."
            !BleManager.isBluetoothOn() -> "Il Bluetooth è spento."
            else -> "Dispositivo non collegato"
        }
        t.setTextColor(if (s == BleManager.ConnState.CONNECTED) Ui.GREEN else Ui.INK)
        linkButton?.visibility = if (s == BleManager.ConnState.DISCONNECTED) View.VISIBLE else View.GONE
    }

    private fun card(color: Int = Ui.CARD, fill: (LinearLayout) -> Unit): LinearLayout = Ui.card(this, color).also(fill)

    private fun point(name: String, text: String): View = Ui.column(this).apply {
        setPadding(0, Ui.dp(context, 6), 0, Ui.dp(context, 6)); gravity = Gravity.START
        addView(Ui.strong(context, name, 16f, Ui.ROSE)); addView(Ui.label(context, text, 15f))
    }

    companion object {
        const val REVIEW = "review"
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
