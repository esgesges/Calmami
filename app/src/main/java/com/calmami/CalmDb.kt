package com.calmami

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Tipi di evento salvati. */
object EventType {
    const val MEDITATION = "MEDITATION"   // esercizio fatto dal dispositivo (Stress o avviato manualmente)
    const val PANIC = "PANIC"             // esercizio "attacco di panico"
    const val ANXIETY = "ANXIETY"         // esercizio "attacco d'ansia"
    const val EMERGENCY = "EMERGENCY"     // emergenza: SMS con la posizione + chiamata al contatto

    private val TECH = arrayOf("Respiro quadrato", "Respiro 4-7-8", "Sospiro fisiologico", "Respiro risonante", "Espirazione lunga",
        "Grounding 5-4-3-2-1", "Rilassamento muscolare", "Scansione del corpo", "Conta i respiri", "Luogo sicuro")
    fun technique(id: Int) = TECH.getOrElse(id - 1) { "" }

    fun label(t: String) = when (t) {
        MEDITATION -> "Meditazione"
        PANIC -> "Attacco di panico"
        ANXIETY -> "Attacco d'ansia"
        EMERGENCY -> "Emergenza"
        else -> t
    }
}

data class EventRow(
    val id: Long, val ts: Long, val type: String, val technique: Int, val durationSec: Int,
    val startBpm: Int, val endBpm: Int, val spo2: Int, val note: String
)

data class Stats(
    val sessions: Int, val panic: Int, val anxiety: Int, val emergencies: Int,
    val avgBpm: Int, val avgSpo2: Int, val minBpm: Int = 0, val maxBpm: Int = 0, val totalSec: Int = 0
)

data class ChartPoint(val ts: Long, val value: Float)

/**
 * Database locale (SQLite di Android, nessuna libreria esterna).
 * events  = sessioni, attacchi, emergenze.   samples = valori BPM e SpO2 nel tempo.
 */
class CalmDb private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "calmami.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE events(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, type TEXT NOT NULL, " +
                "technique INTEGER NOT NULL, duration INTEGER NOT NULL, start_bpm INTEGER NOT NULL, " +
                "end_bpm INTEGER NOT NULL, spo2 INTEGER NOT NULL, note TEXT NOT NULL)"
        )
        db.execSQL("CREATE TABLE samples(ts INTEGER NOT NULL, bpm INTEGER NOT NULL, spo2 INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX idx_events_ts ON events(ts)")
        db.execSQL("CREATE INDEX idx_samples_ts ON samples(ts)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    @Synchronized
    fun addEvent(
        ts: Long, type: String, technique: Int = 0, durationSec: Int = 0,
        startBpm: Int = 0, endBpm: Int = 0, spo2: Int = 0, note: String = ""
    ): Long {
        val v = ContentValues().apply {
            put("ts", ts); put("type", type); put("technique", technique); put("duration", durationSec)
            put("start_bpm", startBpm); put("end_bpm", endBpm); put("spo2", spo2); put("note", note)
        }
        return writableDatabase.insert("events", null, v)
    }

    @Synchronized
    fun addSample(ts: Long, bpm: Int, spo2: Int) {
        val v = ContentValues().apply { put("ts", ts); put("bpm", bpm); put("spo2", spo2) }
        writableDatabase.insert("samples", null, v)
    }

    @Synchronized
    fun events(from: Long, to: Long, limit: Int): List<EventRow> {
        val out = ArrayList<EventRow>()
        readableDatabase.rawQuery(
            "SELECT id, ts, type, technique, duration, start_bpm, end_bpm, spo2, note FROM events " +
                "WHERE ts >= ? AND ts < ? ORDER BY ts DESC LIMIT ?",
            arrayOf(from.toString(), to.toString(), limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    EventRow(
                        c.getLong(0), c.getLong(1), c.getString(2), c.getInt(3), c.getInt(4),
                        c.getInt(5), c.getInt(6), c.getInt(7), c.getString(8)
                    )
                )
            }
        }
        return out
    }

    @Synchronized
    fun stats(from: Long, to: Long): Stats {
        val range = arrayOf(from.toString(), to.toString())
        var total = 0; var minBpm = 0; var maxBpm = 0; var sessions = 0; var panic = 0; var anxiety = 0; var emergencies = 0
        val db = readableDatabase
        db.rawQuery("SELECT type, COUNT(*), SUM(duration) FROM events WHERE ts >= ? AND ts < ? GROUP BY type", range).use { c ->
            while (c.moveToNext()) {
                val n = c.getInt(1)
                total += c.getInt(2)
                when (c.getString(0)) {
                    EventType.PANIC -> { panic = n; sessions += n }
                    EventType.ANXIETY -> { anxiety = n; sessions += n }
                    EventType.MEDITATION -> sessions += n
                    EventType.EMERGENCY -> emergencies = n
                }
            }
        }
        var avgBpm = 0; var avgSpo2 = 0
        db.rawQuery(
            "SELECT AVG(CASE WHEN bpm > 0 THEN bpm END), AVG(CASE WHEN spo2 > 0 THEN spo2 END), " +
                "MIN(CASE WHEN bpm > 0 THEN bpm END), MAX(bpm) FROM samples WHERE ts >= ? AND ts < ?",
            range
        ).use { c ->
            if (c.moveToFirst()) {
                avgBpm = if (c.isNull(0)) 0 else Math.round(c.getDouble(0)).toInt()
                avgSpo2 = if (c.isNull(1)) 0 else Math.round(c.getDouble(1)).toInt()
                minBpm = if (c.isNull(2)) 0 else c.getInt(2); maxBpm = if (c.isNull(3)) 0 else c.getInt(3)
            }
        }
        return Stats(sessions, panic, anxiety, emergencies, avgBpm, avgSpo2, minBpm, maxBpm, total)
    }

    /** Media per intervalli di bucketMs. spo2 = true -> ossigenazione, false -> BPM. */
    @Synchronized
    fun series(from: Long, to: Long, bucketMs: Long, spo2: Boolean): List<ChartPoint> {
        val col = if (spo2) "spo2" else "bpm"
        val out = ArrayList<ChartPoint>()
        readableDatabase.rawQuery(
            "SELECT ? + ((ts - ?) / ?) * ? + ? AS t, AVG($col) FROM samples WHERE ts >= ? AND ts < ? AND $col > 0 GROUP BY t ORDER BY t",
            arrayOf(from, from, bucketMs, bucketMs, bucketMs / 2, from, to).map { it.toString() }.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) out.add(ChartPoint(c.getLong(0), c.getDouble(1).toFloat()))
        }
        return out
    }

    @Synchronized
    fun pruneSamples(olderThan: Long) {
        writableDatabase.delete("samples", "ts < ?", arrayOf(olderThan.toString()))
    }

    @Synchronized
    fun clearAll() {
        writableDatabase.delete("events", null, null)
        writableDatabase.delete("samples", null, null)
    }

    companion object {
        @Volatile private var inst: CalmDb? = null
        fun get(ctx: Context): CalmDb =
            inst ?: synchronized(this) { inst ?: CalmDb(ctx.applicationContext).also { inst = it } }
    }
}
