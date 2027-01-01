package com.calmami

import android.app.Activity
import android.content.res.ColorStateList
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.appcompat.app.AlertDialog

/** Aspetto comune dei riquadri di aggiornamento. In Home (always = false) si vedono solo se c'e' qualcosa da dire. */
abstract class UpdateCard(protected val a: Activity, protected val always: Boolean, name: String) : LinearLayout(a) {
    protected val head = Ui.sectionTitle(a, name)
    protected val text = Ui.label(a, "", 14f, Ui.MUTED)
    protected val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100; progressTintList = ColorStateList.valueOf(Ui.ROSE); indeterminateTintList = ColorStateList.valueOf(Ui.ROSE)
    }
    protected val main = Ui.primary(a, "") { act() }
    protected val second = Ui.textButton(a, "Cosa cambia") { news() }
    private val refresher: () -> Unit = { refresh() }
    protected var problem = ""

    init {
        orientation = VERTICAL
        background = Ui.shape(a, Ui.CARD, 24, Ui.LINE)
        val p = Ui.dp(a, 20); setPadding(p, p, p, p)
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.dp(a, 14) }
        addView(head); addView(text)
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = Ui.dp(a, 10) })
        addView(main); addView(second)
    }

    abstract val source: UpdateSource
    protected abstract fun act()
    abstract fun refresh()

    open fun start() {
        UpdateChecker.listeners.add(refresher); FirmwareUpdater.listeners.add(refresher)
        UpdateChecker.check(a); refresh()
    }
    fun stop() {
        UpdateChecker.listeners.remove(refresher); FirmwareUpdater.listeners.remove(refresher)
        a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun news() {
        val r = UpdateChecker.available(a, source) ?: return
        AlertDialog.Builder(a).setTitle("Novità della versione ${r.version}")
            .setMessage(r.notes.ifBlank { "Nessuna descrizione per questa versione." }).setPositiveButton("Chiudi", null).show()
    }

    /** Frase quando non c'e' nulla da installare. */
    protected fun idleText(state: String): String = when {
        UpdateChecker.checking -> "$state Cerco aggiornamenti…"
        UpdateChecker.error(source).isNotEmpty() -> "$state ${UpdateChecker.error(source)}"
        else -> "$state È la più recente."
    }

    /** Lo schermo resta acceso durante scaricamento e invio, qualunque riquadro li abbia avviati. */
    protected fun keepScreenOn() {
        if (FirmwareUpdater.busy || UpdateChecker.downloading != null) a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

/** Firmware: lo scarica e lo invia al dispositivo via Bluetooth. */
class UpdatePanel(a: Activity, always: Boolean) : UpdateCard(a, always, "Firmware") {
    override val source get() = UpdateSource.FIRMWARE

    override fun act() {
        val r = UpdateChecker.available(a, source)
        when {
            FirmwareUpdater.busy -> FirmwareUpdater.cancel()
            FirmwareUpdater.phase == FirmwareUpdater.Phase.DONE -> FirmwareUpdater.dismiss()
            r != null -> confirm(r)
            else -> UpdateChecker.check(a, force = true)
        }
    }

    private fun confirm(r: UpdateChecker.Release) {
        problem = ""
        if (UpdateChecker.downloading != null) { problem = "Aspetta che finisca l'altro scaricamento."; refresh(); return }
        if (!BleManager.supportsBleUpdate()) { problem = "Collega prima il dispositivo, poi riprova."; refresh(); return }
        AlertDialog.Builder(a).setTitle("Installare la versione ${r.version}?")
            .setMessage("Può richiedere un paio di minuti. Tieni il telefono vicino e il dispositivo carico almeno al 20%. Quando la mascotte lo chiede, tieni premuto il pulsante per confermare.")
            .setPositiveButton("Installa") { _, _ ->
                FirmwareUpdater.dismiss()
                UpdateChecker.downloadFirmware(r) { data, why ->
                    problem = when {
                        data == null -> why
                        !BleManager.updateFirmware(data) -> "Il dispositivo si è scollegato. Riprova."
                        else -> ""
                    }
                    refresh()
                }
            }.setNegativeButton("Non ora", null).show()
    }

    override fun refresh() {
        val u = FirmwareUpdater
        val r = UpdateChecker.available(a, source)
        val installed = AppSettings.lastFirmware(a)
        val loading = UpdateChecker.downloading == source
        val busy = u.busy || loading
        val outcome = u.phase == FirmwareUpdater.Phase.DONE || u.phase == FirmwareUpdater.Phase.ERROR
        visibility = if (always || busy || outcome || r != null) View.VISIBLE else View.GONE

        head.text = when {
            busy -> "Aggiornamento in corso"
            u.phase == FirmwareUpdater.Phase.DONE -> "Aggiornamento riuscito"
            r != null -> "Nuovo firmware ${r.version}"
            else -> "Firmware"
        }
        val state = if (installed.isEmpty()) "Collega il dispositivo per leggere la versione installata." else "Versione installata: $installed."
        text.text = when {
            loading -> "Scarico il file… ${UpdateChecker.percent}%"
            u.phase == FirmwareUpdater.Phase.SENDING -> "${u.message} (${u.percent}%)"
            u.busy || outcome -> u.message
            problem.isNotEmpty() -> problem
            r != null -> "C'è una versione più recente per il tuo dispositivo. $state"
            installed.isEmpty() -> state
            else -> idleText(state)
        }
        text.setTextColor(if (u.phase == FirmwareUpdater.Phase.ERROR || (problem.isNotEmpty() && !busy)) Ui.ROSE else Ui.MUTED)
        bar.visibility = if (busy) View.VISIBLE else View.GONE
        bar.isIndeterminate = u.busy && u.phase != FirmwareUpdater.Phase.SENDING
        bar.progress = if (loading) UpdateChecker.percent else u.percent
        main.visibility = if (loading) View.GONE else View.VISIBLE
        main.text = when {
            u.busy -> "Annulla"
            u.phase == FirmwareUpdater.Phase.DONE -> "Ok"
            r != null -> if (u.phase == FirmwareUpdater.Phase.ERROR || problem.isNotEmpty()) "Riprova" else "Installa"
            else -> "Controlla ora"
        }
        second.visibility = if (r != null && !busy && !outcome) View.VISIBLE else View.GONE
        keepScreenOn()
    }
}

/** App: scarica l'APK e lo passa all'installatore di Android, che chiede sempre conferma. */
class AppUpdatePanel(a: Activity, always: Boolean) : UpdateCard(a, always, "App") {
    override val source get() = UpdateSource.APP

    override fun start() { AppInstaller.cleanUp(a); super.start() }

    override fun act() {
        val r = UpdateChecker.available(a, source)
        problem = ""
        when {
            r == null -> UpdateChecker.check(a, force = true)
            FirmwareUpdater.busy || UpdateChecker.downloading != null -> { problem = "Aspetta che finisca l'altro aggiornamento."; refresh() }
            AppInstaller.ready(a, r) -> install(r)
            else -> UpdateChecker.downloadApp(r, AppInstaller.file(a, r)) { why ->
                problem = why
                if (why.isEmpty() && !a.isFinishing && !a.isDestroyed) install(r)
                refresh()
            }
        }
    }

    private fun install(r: UpdateChecker.Release) {
        problem = AppInstaller.check(a, AppInstaller.file(a, r))
        if (problem.isNotEmpty()) { AppInstaller.file(a, r).delete(); refresh(); return }
        if (AppInstaller.allowed(a)) { problem = AppInstaller.open(a, AppInstaller.file(a, r)); refresh(); return }
        AlertDialog.Builder(a).setTitle("Serve un permesso")
            .setMessage("Android chiede di autorizzare Calmami a installare app. Attiva l'interruttore nella pagina che si apre, torna qui e premi di nuovo Installa.")
            .setPositiveButton("Apri") { _, _ -> problem = AppInstaller.askPermission(a); refresh() }
            .setNegativeButton("Non ora", null).show()
    }

    override fun refresh() {
        val r = UpdateChecker.available(a, source)
        val loading = UpdateChecker.downloading == source
        visibility = if (always || loading || r != null) View.VISIBLE else View.GONE
        head.text = if (r != null) "Nuova versione dell'app: ${r.version}" else "App"
        val state = "Versione installata: ${UpdateChecker.installed(a, source)}."
        text.text = when {
            loading -> "Scarico l'app… ${UpdateChecker.percent}%"
            problem.isNotEmpty() -> problem
            r != null -> "$state I tuoi dati e le impostazioni restano."
            else -> idleText(state)
        }
        text.setTextColor(if (problem.isNotEmpty() && !loading) Ui.ROSE else Ui.MUTED)
        bar.visibility = if (loading) View.VISIBLE else View.GONE
        bar.progress = UpdateChecker.percent
        main.visibility = if (loading) View.GONE else View.VISIBLE
        main.text = if (r != null) "Installa" else "Controlla ora"
        second.visibility = if (r != null && !loading) View.VISIBLE else View.GONE
        keepScreenOn()
    }
}
