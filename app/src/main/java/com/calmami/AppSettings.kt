package com.calmami

import android.content.Context

/** Impostazioni del telefono (SharedPreferences). */
object AppSettings {
    private const val PREFS = "calmami_settings"
    private fun p(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun userName(c: Context): String = p(c).getString("user_name", "") ?: ""
    fun contactName(c: Context): String = p(c).getString("contact_name", "") ?: ""
    fun contactNumber(c: Context): String = p(c).getString("contact_number", "") ?: ""
    fun sendLocation(c: Context): Boolean = p(c).getBoolean("send_location", true)
    /** Modalita' prova: l'emergenza viene registrata ma NON invia SMS e NON chiama. */
    fun testMode(c: Context): Boolean = p(c).getBoolean("test_mode", false)
    /** Ogni quanti secondi salvare una misura BPM/SpO2 (valori: 10, 30, 60, 300). */
    fun sampleIntervalSec(c: Context): Int = p(c).getInt("sample_interval", 30)

    /** Mascotte scelta (indice in Mascots.NAMES). Nel telefono si salva il codice fisso; se quella mascotte non c'e' piu', la prima. */
    fun mascot(c: Context): Int = Mascots.indexOf(p(c).getInt("mascot", Mascots.id(0))).coerceAtLeast(0)
    /** True se la scelta fatta dal telefono non e' ancora stata confermata dal dispositivo. */
    fun mascotPending(c: Context): Boolean = p(c).getBoolean("mascot_pending", false)
    fun setMascot(c: Context, v: Int, pending: Boolean) =
        p(c).edit().putInt("mascot", Mascots.id(v)).putBoolean("mascot_pending", pending).apply()

    /** Stile delle mascotte: true = a quadretti (pixel), false = liscio. */
    fun pixel(c: Context): Boolean = p(c).getBoolean("pixel", false)
    /** True se lo stile scelto dal telefono non e' ancora stato confermato dal dispositivo. */
    fun pixelPending(c: Context): Boolean = p(c).getBoolean("pixel_pending", false)
    fun setPixel(c: Context, v: Boolean, pending: Boolean) =
        p(c).edit().putBoolean("pixel", v).putBoolean("pixel_pending", pending).apply()

    /** Configurazione iniziale completata. */
    fun onboarded(c: Context): Boolean = p(c).getBoolean("onboarded", false)
    fun setOnboarded(c: Context) = p(c).edit().putBoolean("onboarded", true).apply()
    /** Ultima versione del firmware letta dal dispositivo: serve anche quando e' scollegato. */
    fun lastFirmware(c: Context): String = p(c).getString("last_firmware", "") ?: ""
    fun setLastFirmware(c: Context, v: String) = p(c).edit().putString("last_firmware", v).apply()

    /** Gli avvisi sono gia' stati proposti una volta. */
    fun askedNotifications(c: Context): Boolean = p(c).getBoolean("asked_notifications", false)
    fun setAskedNotifications(c: Context) = p(c).edit().putBoolean("asked_notifications", true).apply()

    fun setUserName(c: Context, v: String) = p(c).edit().putString("user_name", v).apply()
    fun setContactName(c: Context, v: String) = p(c).edit().putString("contact_name", v).apply()
    fun setContactNumber(c: Context, v: String) = p(c).edit().putString("contact_number", v).apply()
    fun setSendLocation(c: Context, v: Boolean) = p(c).edit().putBoolean("send_location", v).apply()
    fun setTestMode(c: Context, v: Boolean) = p(c).edit().putBoolean("test_mode", v).apply()
    fun setSampleIntervalSec(c: Context, v: Int) = p(c).edit().putInt("sample_interval", v).apply()
}
