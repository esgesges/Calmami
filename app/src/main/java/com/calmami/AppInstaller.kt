package com.calmami

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/** Installazione dell'app scaricata. L'ultima parola e' sempre di Android, che chiede conferma e verifica la firma. */
object AppInstaller {
    private fun dir(c: Context) = File(c.cacheDir, "update")
    fun file(c: Context, r: UpdateChecker.Release) = File(dir(c), "calmami-${r.version.filter { it.isDigit() || it == '.' }}.apk")

    /** Gia' scaricata per intero (per esempio prima di concedere il permesso). */
    fun ready(c: Context, r: UpdateChecker.Release): Boolean = file(c, r).let { it.exists() && r.size > 0 && it.length() == r.size.toLong() }

    /** Elimina i file di versioni gia' installate. */
    fun cleanUp(c: Context) {
        if (UpdateChecker.downloading == null && UpdateChecker.available(c, UpdateSource.APP) == null) dir(c).deleteRecursively()
    }

    @Suppress("DEPRECATION")
    private fun code(p: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()

    /** Problemi che Android segnalerebbe solo con un generico "App non installata". Vuoto se va bene. */
    fun check(c: Context, f: File): String {
        val pm = c.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else 0
        val new = pm.getPackageArchiveInfo(f.path, flags) ?: return "Il file scaricato non è un'app valida."
        val mine = pm.getPackageInfo(c.packageName, flags)
        if (new.packageName != c.packageName) return "Il file scaricato non è Calmami."
        if (code(new) <= code(mine)) return "Questa versione non si può installare: il suo versionCode (${code(new)}) non è maggiore di quello installato (${code(mine)})."
        if (Build.VERSION.SDK_INT >= 28) {
            val a = new.signingInfo?.apkContentsSigners; val b = mine.signingInfo?.apkContentsSigners
            if (a != null && b != null && a.toSet() != b.toSet())
                return "Questa versione è firmata con una chiave diversa: Android non può installarla sopra quella attuale."
        }
        return ""
    }

    fun allowed(c: Context): Boolean = Build.VERSION.SDK_INT < 26 || c.packageManager.canRequestPackageInstalls()

    /** Apre la pagina del permesso "Installa app sconosciute". Ritorna il problema, o vuoto. */
    fun askPermission(a: Activity): String = try {
        a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}"))); ""
    } catch (_: Exception) { "Autorizza Calmami dalle impostazioni del telefono: Installa app sconosciute." }

    fun open(a: Activity, f: File): String = try {
        val uri = FileProvider.getUriForFile(a, "${a.packageName}.files", f)
        a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); ""
    } catch (_: Exception) { "Non riesco ad aprire l'installazione." }
}
