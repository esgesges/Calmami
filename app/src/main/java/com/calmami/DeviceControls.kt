package com.calmami

import android.content.Context
import android.content.res.ColorStateList
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.SwitchCompat

/** Luminosita', volume e tema del dispositivo. Usato nelle Impostazioni e nella configurazione iniziale: chiamare refresh() a ogni novita' dal BLE. */
class DeviceControls(c: Context) : LinearLayout(c) {
    private val hint = Ui.label(c, "", 13f, Ui.MUTED)
    private val brightLabel = Ui.strong(c, "")
    private val volLabel = Ui.strong(c, "")
    private val bright = seek(4)
    private val vol = seek(3)
    private var updating = false
    private val dark: SwitchCompat = Ui.switchRow(c, "Tema scuro", true) { if (!updating) push() }

    init {
        orientation = VERTICAL
        addView(hint)
        addView(brightLabel); addView(bright)
        addView(volLabel); addView(vol)
        addView(dark)
        labels()
    }

    private fun seek(m: Int) = SeekBar(context).apply {
        max = m; minimumHeight = Ui.dp(context, 48)
        progressTintList = ColorStateList.valueOf(Ui.ROSE); thumbTintList = ColorStateList.valueOf(Ui.ROSE)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) labels() }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) { push() }
        })
    }

    private fun labels() {
        brightLabel.text = "Luminosità: ${BleManager.DeviceConfig.BRIGHTNESS_PERCENT[bright.progress]}%"
        volLabel.text = "Suoni: ${BleManager.DeviceConfig.VOLUME_NAMES[vol.progress].lowercase()}"
    }

    private fun push() {
        val mascot = if ((BleManager.config?.mascot ?: -1) >= 0) Mascots.id(AppSettings.mascot(context)) else -1
        if (!BleManager.writeConfig(BleManager.DeviceConfig(bright.progress, vol.progress, dark.isChecked, mascot)))
            Toast.makeText(context, "Dispositivo non collegato", Toast.LENGTH_SHORT).show()
    }

    fun refresh() {
        val cfg = BleManager.config
        val ok = BleManager.connState == BleManager.ConnState.CONNECTED && cfg != null && BleManager.supportsConfig()
        hint.visibility = if (ok) GONE else VISIBLE
        hint.text = "Collega il dispositivo per cambiare schermo e suoni."
        listOf(bright, vol, dark, brightLabel, volLabel).forEach { it.isEnabled = ok; it.alpha = if (ok) 1f else 0.45f }
        if (cfg == null) return
        updating = true
        bright.progress = cfg.brightness.coerceIn(0, 4); vol.progress = cfg.volume.coerceIn(0, 3); dark.isChecked = cfg.dark
        updating = false
        labels()
    }
}

/** Scelta della mascotte con le frecce (se ne vede una sola) e del suo stile. */
class MascotPicker(c: Context) : LinearLayout(c) {
    private val view = MascotView(c)
    private val name: TextView = Ui.label(c, "", 18f).apply { gravity = android.view.Gravity.CENTER; typeface = Ui.font(c); setPadding(0, Ui.dp(c, 4), 0, 0) }
    private var updating = false
    private val style: SwitchCompat = Ui.switchRow(c, "Stile pixel", AppSettings.pixel(c)) { if (!updating) { AppSettings.setPixel(context, it, pending = true); send(); refresh() } }

    init {
        orientation = VERTICAL
        val row = Ui.row(c)
        row.addView(arrow("‹", "Mascotte precedente", -1))
        row.addView(view, LayoutParams(0, Ui.dp(c, 160), 1f))
        row.addView(arrow("›", "Mascotte successiva", 1))
        addView(row); addView(name); addView(style)
        refresh()
    }

    private fun arrow(t: String, desc: String, step: Int) = Ui.button(context, t) { choose(step) }.apply {
        contentDescription = desc; textSize = 22f; setPadding(0, 0, 0, 0)
        layoutParams = LayoutParams(Ui.dp(context, 52), Ui.dp(context, 52))
    }

    private fun choose(step: Int) {
        val m = (AppSettings.mascot(context) + step + Mascots.COUNT) % Mascots.COUNT
        AppSettings.setMascot(context, m, pending = true)          // se il dispositivo non c'e', viene inviata al prossimo collegamento
        send(); refresh()
    }

    private fun send() {
        val c = BleManager.config ?: return
        if (c.mascot >= 0) BleManager.writeConfig(c.copy(mascot = Mascots.id(AppSettings.mascot(context)), pixel = if (c.pixel < 0) -1 else if (AppSettings.pixel(context)) 1 else 0))
    }

    fun refresh() {
        val p = AppSettings.pixel(context)
        if (view.pixel != p) view.pixel = p
        if (style.isChecked != p) { updating = true; style.isChecked = p; updating = false }
        val m = AppSettings.mascot(context)
        val hi = "Ciao, sono ${Mascots.NAMES[m]}!"
        if (name.text.toString() == hi) return
        view.mascot = m; name.text = hi; view.talk(hi)
    }
}
