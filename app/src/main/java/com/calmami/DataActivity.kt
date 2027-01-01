package com.calmami

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Storico (sessioni, attacchi, emergenze, battito, ossigenazione) ed esportazione in PDF. */
class DataActivity : AppCompatActivity() {
    private lateinit var body: LinearLayout
    private lateinit var mascot: MascotView
    private lateinit var bubble: TextView
    private var choice = 0
    private val ui = Handler(Looper.getMainLooper())
    private val hour = SimpleDateFormat("HH:mm", Locale.ITALY)
    private val dayName = SimpleDateFormat("EEEE d MMMM", Locale.ITALY)
    private var pdf: ByteArray? = null                  // report pronto, in attesa che si scelga dove salvarlo

    private val saveLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri: Uri? ->
        val data = pdf
        pdf = null
        if (uri == null) return@registerForActivityResult
        if (data == null) { toast("Il report non è più disponibile: riprova"); return@registerForActivityResult }
        Thread {
            val ok = try { contentResolver.openOutputStream(uri)?.use { it.write(data); true } ?: false } catch (_: Exception) { false }
            runOnUiThread { toast(if (ok) "Report salvato" else "Salvataggio non riuscito") }
        }.start()
    }

    private val bleListener = object : BleManager.Listener {
        override fun onSessionRecord(record: BleManager.SessionRecord) { ui.postDelayed({ render() }, 300) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        choice = savedInstanceState?.getInt("choice") ?: 0
        val root = Ui.screen(this, Ui.TAB_DATA)
        root.addView(Ui.title(this, "I tuoi dati").apply { setPadding(0, 0, 0, Ui.dp(this@DataActivity, 14)) })
        mascot = MascotView(this).apply { mood = 0.2f }
        bubble = Ui.strong(this, "")
        root.addView(Ui.mascotSays(this, mascot, bubble, 84))
        body = Ui.column(this)
        root.addView(body, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putInt("choice", choice) }
    override fun onStart() { super.onStart(); mascot.mascot = AppSettings.mascot(this); mascot.pixel = AppSettings.pixel(this); BleManager.addListener(bleListener); render() }
    override fun onStop() { super.onStop(); BleManager.removeListener(bleListener); ui.removeCallbacksAndMessages(null) }

    private fun period() = when (choice) { 0 -> Period.today(); 1 -> Period.week(); else -> Period.month() }

    private fun render() {
        val db = CalmDb.get(this)
        val p = period()
        val st = db.stats(p.from, p.to)
        body.removeAllViews()

        val words = when (st.sessions) {
            0 -> "Qui è ancora vuoto. Quando fai un esercizio lo ritrovi qui."
            1 -> "Una sessione in questo periodo. Un passo alla volta."
            else -> "${st.sessions} sessioni in questo periodo. Ecco com'è andata."
        }
        if (bubble.text.toString() != words) { bubble.text = words; mascot.talk(words) }

        body.addView(Ui.segmented(this, listOf("Oggi", "7 giorni", "30 giorni"), choice) { choice = it; render() }, gap())
        body.addView(Ui.grid(this, listOf(
            Ui.tile(this, "${st.sessions}", if (st.sessions == 1) "sessione" else "sessioni"),
            Ui.tile(this, if (st.totalSec > 0) "${(st.totalSec + 30) / 60} min" else "–", "di esercizi"),
            Ui.tile(this, "${st.panic}", "attacchi di panico"),
            Ui.tile(this, "${st.anxiety}", "attacchi d'ansia"),
            Ui.tile(this, if (st.avgBpm > 0) "${st.avgBpm}" else "–", "BPM medio", Ui.ROSE),
            Ui.tile(this, if (st.avgSpo2 > 0) "${st.avgSpo2}%" else "–", "SpO₂ media (indicativa)", Ui.BLUE)
        )))
        if (st.emergencies > 0) body.addView(Ui.card(this, Ui.ROSE_SOFT).apply {
            addView(Ui.strong(this@DataActivity, if (st.emergencies == 1) "1 emergenza in questo periodo" else "${st.emergencies} emergenze in questo periodo", 15f, Ui.ROSE))
        })

        body.addView(Ui.card(this).apply {
            addView(Ui.sectionTitle(this@DataActivity, "Battito"))
            addView(MiniChartView(this@DataActivity).apply { setData("Battito", db.series(p.from, p.to, p.bucketMs, false), p, Ui.ROSE, 20f) })
        })
        body.addView(Ui.card(this).apply {
            addView(Ui.sectionTitle(this@DataActivity, "Ossigenazione"))
            addView(MiniChartView(this@DataActivity).apply { setData("Ossigenazione", db.series(p.from, p.to, p.bucketMs, true), p, Ui.BLUE, 4f, 100f) })
        })

        body.addView(Ui.primary(this, "Esporta in PDF") { askPeriod() }.apply { layoutParams = gap() })

        body.addView(Ui.card(this).apply {
            addView(Ui.sectionTitle(this@DataActivity, "Eventi"))
            val ev = db.events(p.from, p.to, 200)
            if (ev.isEmpty()) addView(Ui.label(this@DataActivity, "Nessun evento in questo periodo.", 15f, Ui.MUTED))
            var day = ""
            ev.forEach { e ->
                val d = dayName.format(Date(e.ts)).replaceFirstChar { it.uppercase(Locale.ITALY) }
                if (d != day) { day = d; addView(Ui.strong(this@DataActivity, d, 13f, Ui.MUTED).apply { setPadding(0, Ui.dp(context, 10), 0, 0) }) }
                addView(eventRow(e))
            }
        })
    }

    private fun eventRow(e: EventRow): View {
        val r = Ui.row(this).apply { setPadding(0, Ui.dp(context, 10), 0, Ui.dp(context, 10)) }
        val color = when (e.type) { EventType.EMERGENCY, EventType.PANIC -> Ui.ROSE; EventType.ANXIETY -> 0xFFC98A1B.toInt(); else -> Ui.GREEN }
        r.addView(View(this).apply { background = Ui.shape(context, color, 5) }, LinearLayout.LayoutParams(Ui.dp(this, 10), Ui.dp(this, 10)).apply { marginEnd = Ui.dp(this@DataActivity, 12) })
        val texts = Ui.column(this)
        texts.addView(Ui.strong(this, EventType.label(e.type)))
        val details = ArrayList<String>()
        if (e.technique in 1..10) details.add(EventType.technique(e.technique))
        if (e.durationSec > 0) details.add("%d:%02d min".format(e.durationSec / 60, e.durationSec % 60))
        if (e.startBpm > 0 && e.endBpm > 0) details.add("${e.startBpm} → ${e.endBpm} BPM")
        if (details.isNotEmpty()) texts.addView(Ui.label(this, details.joinToString(" · "), 13f, Ui.MUTED))
        if (e.note.isNotBlank()) texts.addView(Ui.label(this, e.note, 13f, Ui.MUTED))
        r.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))
        r.addView(Ui.label(this, hour.format(Date(e.ts)), 13f, Ui.MUTED))
        return r
    }

    // ------------------------------------------------------------------ PDF

    private fun askPeriod() {
        val list = listOf(Period.today(), Period.yesterday(), Period.week(), Period.month())
        AlertDialog.Builder(this).setTitle("Quali dati vuoi esportare?")
            .setItems(list.map { it.name }.toTypedArray()) { _, i -> build(list[i]) }
            .setNegativeButton("Annulla", null).show()
    }

    private fun build(p: Period) {
        val app = applicationContext
        Thread {
            val data = try {
                val out = ByteArrayOutputStream()
                PdfReport.write(PdfReport.load(CalmDb.get(app), AppSettings.userName(app), p), out)
                out.toByteArray()
            } catch (_: Exception) { null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (data == null) toast("Non riesco a creare il report") else askWhere(data, PdfReport.fileName(p))
            }
        }.start()
    }

    private fun askWhere(data: ByteArray, name: String) {
        AlertDialog.Builder(this).setTitle("Report pronto")
            .setMessage("Contiene dati personali sulla tua salute: condividilo solo con chi vuoi tu.")
            .setPositiveButton("Condividi") { _, _ -> share(data, name) }
            .setNeutralButton("Salva sul telefono") { _, _ ->
                pdf = data
                try { saveLauncher.launch(name) } catch (_: ActivityNotFoundException) { pdf = null; toast("Nessuna app per salvare i file") }
            }
            .setNegativeButton("Annulla", null).show()
    }

    private fun share(data: ByteArray, name: String) {
        try {
            val dir = File(cacheDir, "report")
            dir.deleteRecursively(); dir.mkdirs()                 // non lasciare in giro i report vecchi
            val f = File(dir, name).apply { writeBytes(data) }
            val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Condividi il report"))
        } catch (_: Exception) { toast("Condivisione non riuscita") }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun gap() = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = Ui.dp(this@DataActivity, 14) }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
