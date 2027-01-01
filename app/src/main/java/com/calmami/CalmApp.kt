package com.calmami

import android.app.Application

/** Inizializza il collegamento BLE e la registrazione dei dati appena parte il processo. */
class CalmApp : Application() {
    override fun onCreate() {
        super.onCreate()
        BleManager.init(this)
        EmergencyManager.ensureChannels(this)
        Recorder.init(this)
        UpdateJob.schedule(this)
        CompanionLink.observe(this)
    }
}
