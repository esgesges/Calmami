package com.calmami

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/** Impostazioni del dispositivo (via BLE) e del telefono (contatto di emergenza, dati). */
class SettingsActivity : AppCompatActivity() {
    private lateinit var picker: MascotPicker
    private lateinit var controls: DeviceControls
    private lateinit var update: UpdatePanel
    private lateinit var appUpdate: AppUpdatePanel
    private lateinit var notifButton: Button
    private lateinit var emergency: EmergencyFields
    private lateinit var hideNotif: Button
    private lateinit var linkCard: LinearLayout
    private lateinit var linkText: TextView
    private lateinit var linkButton: Button
    private lateinit var linkRemove: Button
    private var linkBusy = false
    private val linkRefresher: () -> Unit = { refreshLink() }

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        toast(if (r.values.all { it }) "Permessi concessi" else "Alcuni permessi mancano: l'emergenza potrebbe non funzionare del tutto")
        refreshNotif(); refreshLink()
        if (BleManager.hasPermissions()) CalmService.start(this)       // il servizio deve sapere che ora puo' usare la posizione
    }

    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) UpdateNotifier.show(this)
        refreshNotif()
    }

    // ---- App associata al dispositivo ----
    private val linkLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        linkBusy = false
        if (r.resultCode == RESULT_OK && CompanionLink.associated(this)) { CompanionLink.observe(this); toast("Dispositivo associato") }
        reconnect()
    }
    private val backgroundLocation = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) toast("Serve \"Consenti sempre\"")
        reconnect()
    }

    // Scelta manuale del file .bin; si legge fuori dal thread principale (puo' stare su Drive)
    private val pickFirmware = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        Thread {
            val data = try { contentResolver.openInputStream(uri)?.use { it.readBytes() } } catch (_: Exception) { null }
            runOnUiThread { if (!isDestroyed) sendFile(data) }
        }.start()
    }

    private val bleListener = object : BleManager.Listener {
        override fun onConnectionChanged(state: BleManager.ConnState) { controls.refresh(); update.refresh() }
        override fun onDeviceConfig(config: BleManager.DeviceConfig) { controls.refresh(); picker.refresh() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = Ui.screen(this, Ui.TAB_SETTINGS)
        root.addView(Ui.title(this, "Impostazioni").apply { setPadding(0, 0, 0, Ui.dp(context, 14)) })

        update = UpdatePanel(this, always = true)

        root.addView(Ui.card(this).apply {
            addView(Ui.sectionTitle(context, "Mascotte"))
            picker = MascotPicker(context); addView(picker)
        })

        root.addView(Ui.card(this).apply {
            addView(Ui.sectionTitle(context, "Dispositivo"))
            controls = DeviceControls(context); addView(controls)
            addView(Ui.button(context, "Azzera \"make it yours\"") {
                confirm("Azzerare la cronologia?", "Il dispositivo dimentica quali tecniche ti hanno aiutato di più e riparte da zero.", "Azzera") {
                    toast(if (BleManager.resetAdaptive()) "Cronologia azzerata" else "Dispositivo non collegato")
                }
            })
        })

        linkCard = Ui.card(this).apply {
            addView(Ui.sectionTitle(context, "Senza notifica fissa"))
            linkText = Ui.label(context, "", 14f, Ui.MUTED); addView(linkText)
            linkButton = Ui.button(context, "") { linkAction() }; addView(linkButton)
            linkRemove = Ui.textButton(context, "Rimuovi associazione") {
                confirm("Rimuovere l'associazione?", "Tornerà la notifica fissa, che tiene attive le emergenze.", "Rimuovi") { CompanionLink.remove(context); refreshLink() }
            }
            addView(linkRemove)
        }
        root.addView(linkCard)

        root.addView(update)
        update.addView(Ui.textButton(this, "Scegli un file .bin") {
            when {
                FirmwareUpdater.busy || UpdateChecker.downloading != null -> toast("Aggiornamento già in corso")
                !BleManager.supportsBleUpdate() -> toast("Collega prima il dispositivo")
                else -> { FirmwareUpdater.dismiss(); pickFirmware.launch(arrayOf("*/*")) }
            }
        })

        appUpdate = AppUpdatePanel(this, always = true)
        notifButton = Ui.textButton(this, "Attiva gli avvisi sugli aggiornamenti") { enableNotifications() }
        appUpdate.addView(notifButton)
        root.addView(appUpdate)

        root.addView(Ui.card(this).apply {
            addView(Ui.sectionTitle(context, "Emergenza"))
            emergency = EmergencyFields(context); addView(emergency)
            addView(Ui.switchRow(context, "Modalità prova (niente SMS né chiamata)", AppSettings.testMode(context)) { AppSettings.setTestMode(context, it) })
            addView(Ui.button(context, "Concedi i permessi") { permLauncher.launch(EmergencyFields.permissions(notifications = true)) })
            addView(Ui.button(context, "Simula un'emergenza") { simulate() })
            // Si spegne solo il canale del servizio: gli avvisi di emergenza usano un canale separato
            hideNotif = Ui.textButton(context, "Nascondi la notifica fissa") { openChannel() }
            addView(hideNotif)
        })

        root.addView(Ui.card(this).apply {
            addView(Ui.sectionTitle(context, "Dati"))
            addView(SamplingChoice(context))
            addView(Ui.button(context, "Cancella tutti i dati salvati") {
                confirm("Cancellare i dati?", "Sessioni, emergenze, battito e ossigenazione salvati sul telefono verranno eliminati.", "Cancella") {
                    CalmDb.get(context).clearAll(); toast("Dati cancellati")
                }
            })
        })

        root.addView(Ui.card(this).apply {
            addView(Ui.sectionTitle(context, "Aiuto"))
            addView(Ui.button(context, "Rivedi la guida") { startActivity(Intent(context, OnboardingActivity::class.java).putExtra(OnboardingActivity.REVIEW, true)) })
        })
    }

    override fun onStart() {
        super.onStart()
        emergency.load()                                   // possono essere cambiati nella guida
        picker.refresh(); refreshNotif()
        BleManager.addListener(bleListener); controls.refresh()
        CompanionLink.listeners.add(linkRefresher); refreshLink()
        update.start(); appUpdate.start()
    }
    override fun onStop() { super.onStop(); BleManager.removeListener(bleListener); CompanionLink.listeners.remove(linkRefresher); update.stop(); appUpdate.stop() }

    // ------------------------------------------------------------------ app associata al dispositivo

    private fun refreshLink() {
        val supported = CompanionLink.supported(this)
        linkCard.visibility = if (supported) View.VISIBLE else View.GONE
        if (!supported) return
        val linked = CompanionLink.associated(this)
        val location = CompanionLink.locationReady(this)
        linkText.text = when {
            linkBusy -> "Cerco il dispositivo…"
            !linked -> "Associa Calmami come si fa con uno smartwatch: Android tiene attiva l'app quando il dispositivo è vicino, senza notifica fissa."
            !location -> "Manca un passo: consenti la posizione \"sempre\". Serve per inviarla in un'emergenza a schermo spento. Fino ad allora la notifica resta."
            CompanionLink.bound -> "Attivo: Android tiene d'occhio il dispositivo e la notifica fissa non serve."
            else -> "Associato, ma Android non sta ancora seguendo il dispositivo. Finché non succede la notifica resta, così le emergenze funzionano."
        }
        linkButton.visibility = if (!linkBusy && (!linked || !location)) View.VISIBLE else View.GONE
        linkButton.text = if (!linked) "Associa il dispositivo" else "Consenti la posizione"
        linkRemove.visibility = if (linked && !linkBusy) View.VISIBLE else View.GONE
    }

    private fun linkAction() {
        if (CompanionLink.associated(this)) { askBackgroundLocation(); return }
        if (FirmwareUpdater.busy) { toast("Aggiornamento in corso: riprova dopo"); return }
        if (!BleManager.hasPermissions() || !BleManager.isBluetoothOn()) { toast("Apri prima la Home e collega il dispositivo"); return }
        linkBusy = true; refreshLink()
        BleManager.stop()                                  // da collegato non si annuncia, e Android non lo troverebbe
        linkCard.postDelayed({
            if (isFinishing || isDestroyed) { BleManager.start(); return@postDelayed }
            CompanionLink.associate(this, launch = { linkLauncher.launch(IntentSenderRequest.Builder(it).build()) }, failed = { why ->
                runOnUiThread { linkBusy = false; toast(why); reconnect() }
            })
        }, 1500)
    }

    /** Android la concede solo dopo quella normale, e da una pagina sua. */
    private fun askBackgroundLocation() {
        val fine = Manifest.permission.ACCESS_FINE_LOCATION
        if (checkSelfPermission(fine) != PackageManager.PERMISSION_GRANTED) { permLauncher.launch(EmergencyFields.permissions(notifications = false)); return }
        confirm("Posizione in emergenza", "Nella pagina che si apre scegli \"Consenti sempre\". Calmami legge la posizione solo quando attivi un'emergenza.", "Apri") {
            backgroundLocation.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    private fun reconnect() { BleManager.start(); CalmService.start(this); refreshLink() }

    private fun simulate() {
        if (AppSettings.contactNumber(this).isBlank()) { toast("Inserisci prima il numero di emergenza"); return }
        val test = AppSettings.testMode(this)
        confirm("Simulare un'emergenza?", if (test) "La modalità prova è accesa: nessun SMS e nessuna chiamata. Controllo solo se la posizione si trova, e vedrai l'avviso."
            else "Attenzione: partiranno un SMS e una chiamata veri verso ${AppSettings.contactNumber(this)}.", "Simula") {
            EmergencyManager.trigger(this, simulated = test)
        }
    }

    private fun sendFile(data: ByteArray?) {
        if (data == null) { toast("Non riesco a leggere il file"); return }
        val bad = FirmwareUpdater.check(data)
        if (bad != null) { AlertDialog.Builder(this).setTitle("File non valido").setMessage(bad).setPositiveButton("Ok", null).show(); return }
        confirm("Inviare il firmware?", "${data.size / 1024} KB via Bluetooth. Tieni il telefono vicino e il dispositivo carico almeno al 20%, poi conferma tenendo premuto il pulsante.", "Invia") {
            if (!BleManager.updateFirmware(data)) toast("Dispositivo non collegato")
        }
    }

    // ------------------------------------------------------------------ notifica fissa del servizio

    private fun refreshNotif() {
        hideNotif.visibility = if (fixedNotificationShown()) View.VISIBLE else View.GONE
        notifButton.visibility = if (UpdateNotifier.enabled(this)) View.GONE else View.VISIBLE
    }

    /** Se il permesso e' gia' stato negato Android non lo chiede piu': si apre la pagina delle notifiche. */
    private fun enableNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !AppSettings.askedNotifications(this)) {
            AppSettings.setAskedNotifications(this)
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        try {
            startActivity(if (Build.VERSION.SDK_INT >= 26) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } catch (_: Exception) { toast("Apri le notifiche di Calmami dalle impostazioni del telefono") }
    }

    /** True se la notifica del servizio si vede: permesso dato e canale acceso. */
    private fun fixedNotificationShown(): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        val nm = getSystemService(NotificationManager::class.java)
        val ch = nm.getNotificationChannel(EmergencyManager.CH_SERVICE)
        return nm.areNotificationsEnabled() && ch != null && ch.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun openChannel() = confirm("Nascondere la notifica fissa?", "Si apre una pagina di Android: spegni \"Connessione al dispositivo\". " +
        "Le emergenze continuano a funzionare. Lascia accese le notifiche \"Emergenze\".", "Apri") {
        try {
            startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, EmergencyManager.CH_SERVICE))
        } catch (_: Exception) { toast("Apri le notifiche di Calmami dalle impostazioni del telefono") }
    }

    private fun confirm(title: String, msg: String, yes: String, ok: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton(yes) { _, _ -> ok() }.setNegativeButton("Annulla", null).show()
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
