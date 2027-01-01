package com.calmami

import java.util.Calendar

/** Intervallo di tempo [from, to) con il passo dei grafici. */
data class Period(val from: Long, val to: Long, val bucketMs: Long, val name: String) {
    companion object {
        private const val HOUR = 3600_000L

        /** Mezzanotte di oggi piu' o meno alcuni giorni (il calendario tiene conto dell'ora legale). */
        private fun midnight(now: Long, plusDays: Int): Long = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_MONTH, plusDays)
        }.timeInMillis

        fun today(now: Long = System.currentTimeMillis()) = Period(midnight(now, 0), midnight(now, 1), HOUR / 4, "Oggi")
        fun yesterday(now: Long = System.currentTimeMillis()) = Period(midnight(now, -1), midnight(now, 0), HOUR / 4, "Ieri")
        fun week(now: Long = System.currentTimeMillis()) = Period(midnight(now, -6), midnight(now, 1), 3 * HOUR, "Ultimi 7 giorni")
        fun month(now: Long = System.currentTimeMillis()) = Period(midnight(now, -29), midnight(now, 1), 24 * HOUR, "Ultimi 30 giorni")
    }
}
