package com.calmami

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.DigestOutputStream
import java.security.MessageDigest

/** Cosa si puo' aggiornare: ognuno ha il suo repository. */
enum class UpdateSource(val repo: String, val extension: String, val excluded: List<String>, val key: String) {
    FIRMWARE("esgesges/Calmami-Firmware", ".bin", listOf("merged", "bootloader", "partitions", "boot_app"), "fw"),
    APP("esgesges/Calmami-App", ".apk", listOf("unsigned", "androidtest"), "app")
}

/**
 * Cerca su GitHub versioni piu' recenti del firmware e dell'app.
 * Regole per le release: tag = versione (es. v4.5), con allegato calm_device.ino.bin (firmware) o un .apk (app).
 * Bozze e pre-release sono ignorate.
 */
object UpdateChecker {
    private const val INTERVAL_MS = 3600_000L        // GitHub accetta 60 richieste l'ora per indirizzo
    private const val MAX_FIRMWARE = 8 * 1024 * 1024
    private const val MAX_APK = 150 * 1024 * 1024

    data class Release(val version: String, val url: String, val size: Int, val sha256: String, val notes: String)

    /** Cosa si sta scaricando, o null. */
    var downloading: UpdateSource? = null
        private set
    var percent = 0
        private set
    private val errors = HashMap<UpdateSource, String>()
    /** Esito dell'ultimo controllo, vuoto se e' andato bene. */
    fun error(src: UpdateSource): String = errors[src] ?: ""
    var checking = false
        private set
    /** Chi vuole sapere dei cambiamenti (sul thread principale). Un insieme: due schermate si sovrappongono durante il passaggio. */
    val listeners = LinkedHashSet<() -> Unit>()
    private fun changed() = listeners.toList().forEach { it() }

    private val main = Handler(Looper.getMainLooper())

    // ------------------------------------------------------------------ logica (senza Android)

    /** Confronta "4.10" e "v4.9" numero per numero. */
    fun isNewer(candidate: String, installed: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").removePrefix("V").split('.', '-', '_').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val a = parts(candidate); val b = parts(installed)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** La release piu' recente con il file giusto allegato, o null. */
    fun pick(json: String, src: UpdateSource): Release? {
        val list = JSONArray(json)
        var best: Release? = null
        for (i in 0 until list.length()) {
            val r = list.getJSONObject(i)
            if (r.optBoolean("draft") || r.optBoolean("prerelease")) continue
            val tag = r.optString("tag_name")
            if (!Regex("^[vV]?\\d+(\\.\\d+)*$").matches(tag)) continue
            val assets = r.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val f = assets.getJSONObject(j)
                val name = f.optString("name").lowercase()
                if (!name.endsWith(src.extension) || src.excluded.any { it in name }) continue
                val url = f.optString("browser_download_url")
                if (!url.startsWith("https://github.com/${src.repo}/", ignoreCase = true)) continue
                val rel = Release(tag.removePrefix("v").removePrefix("V"), url, f.optInt("size"), f.optString("digest").removePrefix("sha256:").takeIf { it.length == 64 } ?: "", if (r.isNull("body")) "" else r.optString("body").trim())
                if (best == null || isNewer(rel.version, best.version)) best = rel
                break
            }
        }
        return best
    }

    // ------------------------------------------------------------------ stato

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("calmami_update", Context.MODE_PRIVATE)

    private fun latest(c: Context, src: UpdateSource): Release? {
        val p = prefs(c); val k = src.key
        val v = p.getString("${k}_version", "") ?: ""
        if (v.isEmpty()) return null
        return Release(v, p.getString("${k}_url", "") ?: "", p.getInt("${k}_size", 0), p.getString("${k}_sha", "") ?: "", p.getString("${k}_notes", "") ?: "")
    }

    /** Versione installata: del telefono per l'app, l'ultima letta dal dispositivo per il firmware (vuota se mai collegato). */
    fun installed(c: Context, src: UpdateSource): String = when (src) {
        UpdateSource.FIRMWARE -> AppSettings.lastFirmware(c)
        UpdateSource.APP -> try { c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "" } catch (_: Exception) { "" }
    }

    /** Aggiornamento da proporre, o null. */
    fun available(c: Context, src: UpdateSource): Release? {
        val have = installed(c, src)
        if (have.isEmpty()) return null
        return latest(c, src)?.takeIf { isNewer(it.version, have) }
    }

    /** Controlla firmware e app se e' passata almeno un'ora dall'ultima volta, oppure subito con force. done arriva sempre, sul thread principale. */
    fun check(c: Context, force: Boolean = false, done: () -> Unit = {}) {
        val app = c.applicationContext
        val now = System.currentTimeMillis()
        val last = prefs(app).getLong("checked", 0L)
        if (checking || (!force && now - last in 0 until INTERVAL_MS)) { main.post { done() }; return }
        checking = true; changed()
        Thread {
            val why = HashMap<UpdateSource, String>()
            UpdateSource.values().forEach { src ->               // se uno dei due fallisce, l'altro viene controllato lo stesso
                try {
                    val out = ByteArrayOutputStream()
                    get("https://api.github.com/repos/${src.repo}/releases?per_page=20", 2 * 1024 * 1024, out) {}
                    save(app, src, pick(String(out.toByteArray(), Charsets.UTF_8), src))
                } catch (e: Exception) {
                    Log.w("UpdateChecker", "Controllo ${src.repo} non riuscito: $e")
                    why[src] = if (e is HttpError) e.message ?: "" else "Nessuna connessione a Internet."
                }
            }
            if (why.isEmpty()) prefs(app).edit().putLong("checked", now).apply()
            main.post {
                checking = false; errors.clear(); errors.putAll(why)
                UpdateNotifier.show(app)
                changed(); done()
            }
        }.start()
    }

    private fun save(c: Context, src: UpdateSource, r: Release?) {
        val k = src.key
        prefs(c).edit().putString("${k}_version", r?.version ?: "").putString("${k}_url", r?.url ?: "").putInt("${k}_size", r?.size ?: 0)
            .putString("${k}_sha", r?.sha256 ?: "").putString("${k}_notes", r?.notes ?: "").apply()
    }

    /** Scarica il firmware e lo passa a done sul thread principale (null + motivo se fallisce). */
    fun downloadFirmware(r: Release, done: (ByteArray?, String) -> Unit) {
        val out = ByteArrayOutputStream()
        fetch(UpdateSource.FIRMWARE, r, MAX_FIRMWARE, { out }) { why ->
            val bad = why.ifEmpty { FirmwareUpdater.check(out.toByteArray()) ?: "" }
            done(if (bad.isEmpty()) out.toByteArray() else null, bad)
        }
    }

    /** Scarica l'app in un file. */
    fun downloadApp(r: Release, file: File, done: (String) -> Unit) =
        fetch(UpdateSource.APP, r, MAX_APK, { file.parentFile?.mkdirs(); FileOutputStream(file) }) { why ->
            if (why.isNotEmpty()) file.delete()
            done(why)
        }

    private fun fetch(src: UpdateSource, r: Release, max: Int, open: () -> OutputStream, done: (String) -> Unit) {
        if (downloading != null) return
        downloading = src; percent = 0; changed()
        Thread {
            val why = try {
                val sha = MessageDigest.getInstance("SHA-256")
                val n = open().use { file ->
                    get(r.url, max, DigestOutputStream(file, sha)) { n ->
                        val p = if (r.size > 0) (n.toLong() * 100 / r.size).toInt().coerceIn(0, 100) else 0
                        main.post { if (p != percent) { percent = p; changed() } }
                    }
                }
                val hex = sha.digest().joinToString("") { "%02x".format(it) }
                when {
                    r.size > 0 && n != r.size -> "Scaricamento incompleto. Riprova."
                    r.sha256.isNotEmpty() && !hex.equals(r.sha256, ignoreCase = true) -> "Il file scaricato è danneggiato. Riprova."
                    else -> ""
                }
            } catch (e: Exception) {
                Log.w("UpdateChecker", "Download non riuscito: $e")
                if (e is HttpError) e.message ?: "" else "Scaricamento non riuscito. Controlla la connessione."
            }
            main.post { downloading = null; done(why); changed() }
        }.start()
    }

    // ------------------------------------------------------------------ rete

    private class HttpError(m: String) : IOException(m)

    private fun get(url: String, max: Int, out: OutputStream, progress: (Int) -> Unit): Int {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", "Calmami-Android")
            if (url.startsWith("https://api.github.com/")) c.setRequestProperty("Accept", "application/vnd.github+json")
            when (val code = c.responseCode) {
                200 -> {}
                403, 429 -> throw HttpError("GitHub ha ricevuto troppe richieste. Riprova tra un'ora.")
                404 -> throw HttpError("Pagina delle release non trovata: il repository è pubblico?")
                else -> throw HttpError("GitHub non risponde (errore $code).")
            }
            var total = 0; val buf = ByteArray(32 * 1024)
            c.inputStream.use { s ->
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    total += n
                    if (total > max) throw HttpError("File troppo grande.")
                    progress(total)
                }
            }
            return total
        } finally { c.disconnect() }
    }
}
