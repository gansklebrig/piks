package de.gansklebrig.piks

import android.app.DownloadManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.MediaStore
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class Fassung(val code: Long, val name: String, val neu: String, val url: String, val sha: String, val groesse: Long)

/**
 * Update: Die fertigen Fassungen hängen an den Releases von github.com/gansklebrig/piks. Die App sucht selbst, lädt vorab,
 * setzt abgebrochene Downloads fort, räumt alte Installationsdateien weg und legt die neue Fassung in „Downloads“.
 * Installiert wird vom System mit einem Tipp – die App selbst darf und soll nichts installieren (siehe tools/erlaubnis-pruefen.py).
 */
object Updater {
    private const val BASIS = "https://github.com/gansklebrig/piks/releases/latest/download/"
    @Volatile private var laedt = false

    fun installiert(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode
    fun name(c: Context): String = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "?"
    private fun ordner(c: Context) = File(c.filesDir, "update").apply { mkdirs() }

    /** null = nichts Neues; Fehler als Exception */
    fun suchen(c: Context): Fassung? {
        val v = auf(BASIS + "version.json", 0); val t = try { if (v.responseCode == 404) return null; if (v.responseCode != 200) throw IllegalStateException("Antwort ${v.responseCode}"); v.inputStream.use { it.readBytes().toString(Charsets.UTF_8) } } finally { v.disconnect() }
        val o = JSONObject(t); val f = Fassung(o.getLong("versionCode"), o.getString("versionName"), o.optString("notes"), o.getString("apk"), o.optString("sha256"), o.optLong("size"))
        Einst.p(c).edit().putLong("update_gesucht", System.currentTimeMillis()).apply()
        return if (f.code > installiert(c)) f else null
    }

    private fun datei(c: Context, f: Fassung) = File(ordner(c), "piks-${f.code}.apk")
    private fun ganz(c: Context, x: File, f: Fassung): Boolean {
        if (!x.exists() || (f.groesse > 0 && x.length() != f.groesse)) return false
        if (f.sha.isNotEmpty()) { val d = MessageDigest.getInstance("SHA-256"); x.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }; if (d.digest().joinToString("") { "%02x".format(it) } != f.sha) return false }
        val p = c.packageManager.getPackageArchiveInfo(x.path, 0) ?: return false
        return p.packageName == c.packageName && p.longVersionCode == f.code && vonUns(c, x)
    }
    /** Nur eine Datei mit derselben Signatur wie die laufende App kommt in „Downloads“ */
    private fun vonUns(c: Context, x: File): Boolean { val art = PackageManager.GET_SIGNING_CERTIFICATES; val a = c.packageManager.getPackageInfo(c.packageName, art).signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet(); val b = c.packageManager.getPackageArchiveInfo(x.path, art)?.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet(); return !a.isNullOrEmpty() && a == b }

    /** Beim Start: alles löschen, was nicht neuer ist als die laufende Fassung – auch die Datei in „Downloads“. */
    fun aufraeumen(c: Context) {
        val da = installiert(c)
        ordner(c).listFiles()?.forEach { x -> val n = Regex("""piks-(\d+)\.""").find(x.name)?.groupValues?.get(1)?.toLongOrNull(); if (n == null || n <= da) x.delete() }
        if (Einst.p(c).getLong("update_bereit", 0) in 1..da) { downloadsLeeren(c); Einst.p(c).edit().remove("update_bereit").apply() }
    }

    /** Lädt oder setzt einen abgebrochenen Download fort. Hintergrund-Thread. */
    fun laden(c: Context, f: Fassung, fortschritt: (Int) -> Unit = {}): File {
        synchronized(this) { if (laedt) throw IllegalStateException("Der Download läuft schon"); laedt = true }
        try {
            val ziel = datei(c, f); if (ganz(c, ziel, f)) { fortschritt(100); return ziel }
            ordner(c).listFiles()?.forEach { if (it.name != "piks-${f.code}.teil") it.delete() }
            val teil = File(ordner(c), "piks-${f.code}.teil")
            for (versuch in 0..1) {
                val schon = teil.length(); val v = auf(f.url, schon)
                try {
                    val code = v.responseCode
                    if (code == 416) { if (schon == f.groesse) { /* schon vollständig */ } else { teil.delete(); continue } }
                    else {
                        if (code != 200 && code != 206) throw IllegalStateException("Antwort $code")
                        val ab = if (code == 206) schon else 0L; val alles = ab + v.contentLengthLong
                        RandomAccessFile(teil, "rw").use { r -> r.setLength(ab); r.seek(ab); var n = ab; var lp = -1; val b = ByteArray(1 shl 16)
                            v.inputStream.use { i -> while (true) { val k = i.read(b); if (k < 0) break; r.write(b, 0, k); n += k; if (alles > 0) { val p = (n * 100 / alles).toInt(); if (p != lp) { lp = p; fortschritt(p) } } } }
                            if (v.contentLengthLong > 0 && n != alles) throw IllegalStateException("Verbindung abgebrochen – beim nächsten Mal geht es an dieser Stelle weiter") }
                    }
                } finally { v.disconnect() }
                ziel.delete(); if (!teil.renameTo(ziel)) throw IllegalStateException("Datei ließ sich nicht ablegen")
                if (ganz(c, ziel, f)) return ziel
                ziel.delete()      // beschädigt: einmal ganz von vorn
            }
            throw IllegalStateException("Die geladene Datei ist beschädigt")
        } finally { laedt = false }
    }

    /** Legt die neue Fassung als Piks.apk in „Downloads“. */
    fun bereitlegen(c: Context, apk: File, f: Fassung) {
        val cr = c.contentResolver; downloadsLeeren(c)
        val u = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, "Piks.apk"); put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive"); put(MediaStore.MediaColumns.IS_PENDING, 1) }) ?: throw IllegalStateException("In „Downloads“ ließ sich nichts anlegen")
        try { cr.openOutputStream(u)!!.use { o -> apk.inputStream().use { it.copyTo(o) } }; cr.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) } catch (e: Exception) { cr.delete(u, null, null); throw e }
        Einst.p(c).edit().putLong("update_bereit", f.code).apply()
    }
    private fun downloadsLeeren(c: Context) { runCatching {
        c.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns._ID), MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?", arrayOf("Piks%.apk"), null)?.use { while (it.moveToNext()) runCatching { c.contentResolver.delete(ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, it.getLong(0)), null, null) } } } }
    fun downloadsZeigen(c: Context) { runCatching { c.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

    private fun auf(u: String, ab: Long) = (URL(u).openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 30000; useCaches = false; if (ab > 0) setRequestProperty("Range", "bytes=$ab-") }

    // ---------- Ablauf für den Nutzer ----------
    /** Still beim Start: höchstens alle sechs Stunden suchen, vorab laden, dann einmal Bescheid geben. */
    fun automatisch(a: MainActivity) {
        if (!Einst.an(a, "update_auto", true) || System.currentTimeMillis() - Einst.p(a).getLong("update_gesucht", 0) < 6 * 3600_000L) return
        Thread { runCatching { val f = suchen(a) ?: return@Thread; val x = laden(a, f); bereitlegen(a, x, f); haupt.post { if (!a.isDestroyed) Meldung.zeigen(a, "Piks ${f.name} ist da", "Ansehen", 9000) { fertigBlatt(a, f) } } } }.start()
    }
    fun vonHand(a: MainActivity) {
        Meldung.zeigen(a, "Suche nach Update …", ms = 20000)
        Thread {
            val r = runCatching { val f = suchen(a); if (f != null) { val x = laden(a, f) { p -> haupt.post { Meldung.zeigen(a, "Piks ${f.name} wird geladen: $p %", ms = 60000) } }; bereitlegen(a, x, f) }; f }
            haupt.post { if (a.isDestroyed) return@post; r.onSuccess { if (it == null) Meldung.zeigen(a, "Du hast die neueste Fassung (${name(a)}).") else { Meldung.zeigen(a, "Fertig geladen", ms = 1500); fertigBlatt(a, it) } }.onFailure { Meldung.zeigen(a, if (it is java.io.IOException) "Keine Verbindung. Später nochmal versuchen." else "Update ging nicht: ${it.message}") } }
        }.start()
    }
    private fun fertigBlatt(a: MainActivity, f: Fassung) = Blatt(a).titel("Piks ${f.name} ist bereit", (if (f.neu.isNotEmpty()) f.neu + "\n\n" else "") + "Die neue Fassung liegt in „Downloads“. Tippe dort auf Piks.apk, dann auf „Aktualisieren“. Deine Alben und Einstellungen bleiben.").knoepfe("Downloads öffnen", "Später") { downloadsZeigen(a) }.zeigen()
}
