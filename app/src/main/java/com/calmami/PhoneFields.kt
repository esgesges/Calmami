package com.calmami

import android.Manifest
import android.content.Context
import android.os.Build
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout

/** Contatto di emergenza e posizione. Usato nelle Impostazioni e nella configurazione iniziale. */
class EmergencyFields(c: Context) : LinearLayout(c) {
    init { orientation = VERTICAL; load() }

    /** (Ri)crea i campi con i valori salvati. */
    fun load() {
        if (findFocus() is EditText) return                 // non toccare un campo che si sta scrivendo
        removeAllViews()
        val c = context
        addView(Ui.label(c, "Durante l'esercizio per il panico, 4 pressioni del pulsante avvisano questa persona con un SMS e la chiamano.", 14f, Ui.MUTED))
        addView(Ui.field(c, "Il tuo nome", AppSettings.userName(c), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS) { AppSettings.setUserName(c, it) })
        addView(Ui.field(c, "Nome del contatto", AppSettings.contactName(c), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS) { AppSettings.setContactName(c, it) })
        addView(Ui.field(c, "Numero di telefono", AppSettings.contactNumber(c), InputType.TYPE_CLASS_PHONE) { AppSettings.setContactNumber(c, it) })
        addView(Ui.switchRow(c, "Invia anche la mia posizione", AppSettings.sendLocation(c)) { AppSettings.setSendLocation(c, it) })
    }

    companion object {
        fun permissions(notifications: Boolean): Array<String> {
            val p = arrayListOf(Manifest.permission.SEND_SMS, Manifest.permission.CALL_PHONE,
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (notifications && Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
            return p.toTypedArray()
        }
    }
}

/** Ogni quanto salvare battito e ossigenazione. */
class SamplingChoice(c: Context) : LinearLayout(c) {
    private val values = listOf(10, 30, 60, 300)
    init { orientation = VERTICAL; show() }
    private fun show() {
        removeAllViews()
        addView(Ui.strong(context, "Salva battito e ossigenazione ogni").apply { setPadding(0, 0, 0, Ui.dp(context, 8)) })
        val sel = values.indexOf(AppSettings.sampleIntervalSec(context)).coerceAtLeast(0)
        addView(Ui.segmented(context, listOf("10 s", "30 s", "1 min", "5 min"), sel) { AppSettings.setSampleIntervalSec(context, values[it]); show() })
    }
}
