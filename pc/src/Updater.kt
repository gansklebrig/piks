package de.gansklebrig.piks.pc

import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/** Sucht selbst nach einer neuen Fassung, lädt sie im Hintergrund (abgebrochene Downloads laufen weiter), prüft sie und installiert sie auf Knopfdruck oder beim Beenden. */
object Updater {
    class Fassung(val name: String, val neu: String, val adresse: String, val sha: String, val groesse: Long)
    private const val HAUS = "https://github.com/gansklebrig/piks/releases/download/"
    /** Nur der Selbsttest stellt das um, und nur auf den eigenen Rechner */
    private val quelle get() = System.getProperty("piks.update")?.takeIf { it.startsWith("http://127.0.0.1:") } ?: (HAUS + "pc-aktuell/version-pc.json")
    private val erlaubt get() = if (quelle.startsWith("http:")) quelle.substringBeforeLast('/') + "/" else HAUS
    private val ordner = File(Orte.daten, "update").apply { mkdirs() }
    val version: String by lazy { runCatching { File(Orte.programm, "version.txt").readText().trim() }.getOrDefault("0.0.0") }
    @Volatile var bereit: Fassung? = null; private set
    @Volatile var stand = ""; private set
    @Volatile var zuletzt = 0L; private set
    fun neuer(a: String, b: String): Boolean { val x = a.split('.').map { it.toIntOrNull() ?: 0 }; val y = b.split('.').map { it.toIntOrNull() ?: 0 }; for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }; return false }
    private fun auf(u: String, ab: Long = 0) = (URI(u).toURL().openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = true; setRequestProperty("User-Agent", "Piks"); setRequestProperty("Cache-Control", "no-cache"); if (ab > 0) setRequestProperty("Range", "bytes=$ab-") }
    private fun datei(f: Fassung) = File(ordner, "Piks-${f.name}.msi")
    private fun sha(x: File): String { val d = MessageDigest.getInstance("SHA-256"); x.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }; return d.digest().joinToString("") { "%02x".format(it) } }

    /** Alte Installationsdateien und Reste weg; Teile einer noch neueren Fassung bleiben zum Weiterladen */
    fun aufraeumen() { ordner.listFiles()?.forEach { f -> val v = Regex("Piks-([0-9.]+)\\.(msi|teil)").matchEntire(f.name)?.groupValues?.get(1); if (v == null || !neuer(v, version)) f.delete() } }
    /** Eine geladene Fassung vom letzten Mal gilt weiter, auch ohne Netz */
    fun vorhanden() { runCatching { Merk.hole<Map<String, Any?>?>("update", null)?.let { val j = J(it); val f = Fassung(j.s("name"), j.s("neu"), j.s("adresse"), j.s("sha"), j.l("groesse")); if (neuer(f.name, version) && datei(f).length() == f.groesse && sha(datei(f)) == f.sha) bereit = f } } }
    fun suchen(): Fassung? { val v = auf(quelle); val t = try { if (v.responseCode == 404) { zuletzt = System.currentTimeMillis(); return null }; if (v.responseCode != 200) throw IllegalStateException("Antwort ${v.responseCode}"); v.inputStream.use { it.readNBytes(200_000) }.toString(Charsets.UTF_8) } finally { v.disconnect() }
        val j = J(Js.lies(t)); zuletzt = System.currentTimeMillis(); val f = Fassung(j.s("version"), j.s("notes"), j.s("msi"), j.s("sha256").lowercase(), j.l("size")); if (!Regex("\\d+(\\.\\d+){1,3}").matches(f.name) || !neuer(f.name, version)) return null
        if (!f.adresse.startsWith(erlaubt) || f.sha.length != 64 || f.groesse <= 0) throw IllegalStateException("Angaben zum Update unvollständig"); return f }
    @Synchronized fun laden(f: Fassung) {
        val z = datei(f); if (z.length() == f.groesse && sha(z) == f.sha) { fertig(f); return }; val t = File(ordner, "Piks-${f.name}.teil"); ordner.listFiles()?.forEach { if (it != t) it.delete() }
        for (versuch in 0..1) { if (t.length() > f.groesse) t.delete(); val schon = t.length()
            if (schon < f.groesse) { val v = auf(f.adresse, schon); try { val c = v.responseCode; if (c != 200 && c != 206) throw IllegalStateException("Antwort $c"); val ab = if (c == 206) schon else 0L; RandomAccessFile(t, "rw").use { r -> r.setLength(ab); r.seek(ab); var n = ab; val b = ByteArray(1 shl 16); v.inputStream.use { i -> while (true) { val m = i.read(b); if (m < 0) break; r.write(b, 0, m); n += m; stand = "Update wird geladen, ${n * 100 / f.groesse} %"; if (n > f.groesse) break } } } } finally { v.disconnect(); stand = "" } }
            if (t.length() < f.groesse) throw java.io.IOException("Download unterbrochen")
            if (t.length() == f.groesse && sha(t) == f.sha) { z.delete(); if (!t.renameTo(z)) throw IllegalStateException("umbenennen"); fertig(f); return }; t.delete() }
        throw IllegalStateException("Prüfsumme stimmt nicht") }
    private fun fertig(f: Fassung) { Merk.setze("update", mapOf("name" to f.name, "neu" to f.neu, "adresse" to f.adresse, "sha" to f.sha, "groesse" to f.groesse)); bereit = f }
    /** Läuft im Hintergrund: beim Start, danach alle sechs Stunden; nach einem Abbruch schon nach wenigen Minuten wieder */
    fun waechter() { Thread({ aufraeumen(); vorhanden(); var pause = 20_000L; while (true) { try { Thread.sleep(pause) } catch (e: InterruptedException) { return@Thread }; pause = try { if (Merk.hole("updateAn", true)) suchen()?.let { if (it.name != bereit?.name) laden(it) }; 6 * 3600_000L } catch (e: Throwable) { protokoll("Update: ${e.message}"); 5 * 60_000L } } }, "update").apply { isDaemon = true }.start() }

    /** Startet das Installieren, sobald dieses Programm zu Ende ist. [neustart] = danach Piks wieder öffnen */
    fun installieren(neustart: Boolean): Boolean { val f = bereit ?: return false; val z = datei(f); if (z.length() != f.groesse || sha(z) != f.sha) { bereit = null; z.delete(); return false }; if (!windows) { File(ordner, "installiert.txt").writeText(z.name); return true }
        val exe = File(Orte.programm.parentFile, "Piks.exe"); val s = File(ordner, "einspielen.cmd")
        s.writeText(listOf("@echo off", "chcp 65001 >nul", ":warten", "tasklist /FI \"PID eq %PIKS_PID%\" 2>nul | find \"%PIKS_PID%\" >nul && (ping -n 2 127.0.0.1 >nul & goto warten)", "ping -n 2 127.0.0.1 >nul", "msiexec /i \"%PIKS_MSI%\" %PIKS_ART% /norestart /l* \"%PIKS_LOG%\"", "if \"%PIKS_NEU%\"==\"1\" start \"\" \"%PIKS_EXE%\"", "").joinToString("\r\n"))
        val b = ProcessBuilder("cmd.exe", "/c", "start", "\"Piks\"", "/min", "cmd.exe", "/c", s.path); b.environment().apply { put("PIKS_PID", ProcessHandle.current().pid().toString()); put("PIKS_MSI", z.path); put("PIKS_ART", if (neustart) "/passive" else "/qn"); put("PIKS_LOG", File(Orte.daten, "installation.txt").path); put("PIKS_NEU", if (neustart) "1" else "0"); put("PIKS_EXE", exe.path) }
        b.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start(); return true }
}
