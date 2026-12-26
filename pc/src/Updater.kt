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
    /** Umleitungen geht Piks selbst nach, damit jede Station geprüft ist: nur https und nur GitHub (im Selbsttest nur der eigene Rechner) */
    private fun darf(u: URI) = if (quelle.startsWith("http:")) u.toString().startsWith(erlaubt) else u.scheme == "https" && u.userInfo == null && u.port in setOf(-1, 443) && (u.host ?: "").lowercase().let { it == "github.com" || it.endsWith(".githubusercontent.com") }
    private fun auf(adresse: String, ab: Long = 0): HttpURLConnection {
        var u = URI(adresse)
        for (station in 0..5) {
            if (!darf(u)) throw Unsicher("Umleitung zu einer fremden Adresse abgelehnt: ${u.scheme}://${u.host}")
            val v = (u.toURL().openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = false; setRequestProperty("User-Agent", "Piks"); setRequestProperty("Cache-Control", "no-cache"); if (ab > 0) setRequestProperty("Range", "bytes=$ab-") }
            val c = try { v.responseCode } catch (e: Throwable) { v.disconnect(); throw e }
            if (c !in setOf(301, 302, 303, 307, 308)) return v
            val ziel = v.getHeaderField("Location"); v.disconnect(); u = u.resolve(ziel ?: throw IllegalStateException("Umleitung ohne Ziel"))
        }
        throw IllegalStateException("Zu viele Umleitungen")
    }
    /** Hier hilft kein baldiger neuer Versuch: falsche Prüfsumme oder fremde Adresse */
    private class Unsicher(s: String) : Exception(s)
    private fun datei(f: Fassung) = File(ordner, "Piks-${f.name}.msi")
    private fun sha(x: File): String { val d = MessageDigest.getInstance("SHA-256"); x.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }; return d.digest().joinToString("") { "%02x".format(it) } }

    /** Alte Installationsdateien und Reste weg; Teile einer noch neueren Fassung bleiben zum Weiterladen */
    fun aufraeumen() { if (wirdEingespielt()) return; ordner.listFiles()?.forEach { f -> if (f == ergebnis) return@forEach; val v = Regex("Piks-([0-9.]+)\\.(msi|teil)").matchEntire(f.name)?.groupValues?.get(1); if (v == null || !neuer(v, version)) f.delete() } }
    /** Eine geladene Fassung vom letzten Mal gilt weiter, auch ohne Netz */
    fun vorhanden() { runCatching { Merk.hole<Map<String, Any?>?>("update", null)?.let { val j = J(it); val f = Fassung(j.s("name"), j.s("neu"), j.s("adresse"), j.s("sha"), j.l("groesse")); if (neuer(f.name, version) && datei(f).length() == f.groesse && sha(datei(f)) == f.sha) bereit = f } } }
    fun suchen(): Fassung? { val v = auf(quelle); val t = try { if (v.responseCode == 404) { zuletzt = System.currentTimeMillis(); return null }; if (v.responseCode != 200) throw IllegalStateException("Antwort ${v.responseCode}"); v.inputStream.use { it.readNBytes(200_000) }.toString(Charsets.UTF_8) } finally { v.disconnect() }
        val j = J(Js.lies(t)); zuletzt = System.currentTimeMillis(); val f = Fassung(j.s("version"), j.s("notes"), j.s("msi"), j.s("sha256").lowercase(), j.l("size")); if (!Regex("\\d+(\\.\\d+){1,3}").matches(f.name) || !neuer(f.name, version)) return null
        if (!f.adresse.startsWith(erlaubt) || f.sha.length != 64 || f.groesse <= 0) throw IllegalStateException("Angaben zum Update unvollständig"); return f }
    @Synchronized fun laden(f: Fassung) {
        val z = datei(f); if (z.length() == f.groesse && sha(z) == f.sha) { fertig(f); return }; val t = File(ordner, "Piks-${f.name}.teil"); ordner.listFiles()?.forEach { if (it != t) it.delete() }
        for (versuch in 0..1) { if (t.length() > f.groesse) t.delete(); val schon = t.length()
            if (schon < f.groesse) { val v = auf(f.adresse, schon); try { val c = v.responseCode; if (c == 416) { t.delete(); continue }; if (c != 200 && c != 206) throw IllegalStateException("Antwort $c"); val ab = if (c == 206) schon else 0L; if (c == 206 && v.getHeaderField("Content-Range")?.startsWith("bytes $schon-") == false) { t.delete(); continue }; RandomAccessFile(t, "rw").use { r -> r.setLength(ab); r.seek(ab); var n = ab; val b = ByteArray(1 shl 16); v.inputStream.use { i -> while (true) { val m = i.read(b); if (m < 0) break; r.write(b, 0, m); n += m; stand = "Update wird geladen, ${n * 100 / f.groesse} %"; if (n > f.groesse) break } } } } finally { v.disconnect(); stand = "" } }
            if (t.length() < f.groesse) throw java.io.IOException("Download unterbrochen")
            if (t.length() == f.groesse && sha(t) == f.sha) { z.delete(); if (!t.renameTo(z)) throw IllegalStateException("umbenennen"); fertig(f); return }; t.delete() }
        throw Unsicher("Prüfsumme stimmt nicht, die geladene Datei ist gelöscht") }
    private fun fertig(f: Fassung) { Merk.setze("update", mapOf("name" to f.name, "neu" to f.neu, "adresse" to f.adresse, "sha" to f.sha, "groesse" to f.groesse)); bereit = f }
    /** Läuft im Hintergrund: beim Start, danach alle sechs Stunden; nach einem Abbruch schon nach wenigen Minuten wieder, dann in wachsenden Abständen */
    fun waechter() { Thread({ aufraeumen(); vorhanden(); nachsehen(); var pause = 20_000L; var pech = 0
        while (true) { try { Thread.sleep(pause) } catch (e: InterruptedException) { return@Thread }
            pause = try { if (Merk.hole("updateAn", true)) suchen()?.let { if (it.name != bereit?.name) laden(it) }; pech = 0; 6 * 3600_000L } catch (e: Unsicher) { protokoll("Update: ${e.message}"); 6 * 3600_000L } catch (e: Throwable) { protokoll("Update: ${e.message}"); minOf(5L shl pech++.coerceAtMost(5), 120L) * 60_000L } } }, "update").apply { isDaemon = true }.start() }

    // ---------- Einspielen ----------
    /** Vor jedem Einspielen gemerkt. Steht es beim nächsten Start noch da und die Fassung ist die alte, wurde das Update unterbrochen. */
    private val laeuft = File(ordner, "laeuft.txt"); private val danach = File(ordner, "danach-starten.txt"); private val ergebnis = File(ordner, "ergebnis.txt")
    private fun versuche(name: String) = Merk.hole<Map<String, Any?>?>("updateVersuch", null)?.let { J(it) }?.takeIf { it.s("name") == name }?.i("anzahl") ?: 0
    /** War das letzte Einspielen erfolgreich? Sonst bleibt die geprüfte Datei liegen und kommt beim nächsten Beenden noch einmal dran. */
    private fun nachsehen() { val j = Merk.hole<Map<String, Any?>?>("updateVersuch", null)?.let { J(it) } ?: return; if (!neuer(j.s("name"), version)) { Merk.setze("updateVersuch", null); protokoll("Update auf $version ist eingespielt"); return }
        if (!wirdEingespielt()) protokoll("Update auf ${j.s("name")} wurde unterbrochen (Versuch ${j.i("anzahl")}, Windows meldet ${runCatching { ergebnis.readText().trim() }.getOrDefault("nichts")}). Bereit zum Weitermachen: ${bereit != null}") }
    /** Wird gerade eingespielt, soll Piks nicht dazwischen starten; mit [merken] öffnet es sich danach von selbst. Älteres als zehn Minuten gilt als abgebrochen. */
    fun wirdEingespielt(merken: Boolean = false): Boolean { val ja = laeuft.exists() && System.currentTimeMillis() - laeuft.lastModified() < 600_000; if (ja && merken) runCatching { danach.writeText("ja") }; return ja }

    /** Alle Pfade kommen als Umgebungswerte: So stören weder Umlaute noch Leer- oder Sonderzeichen im Benutzernamen. Vor dem Start prüft auch das Skript die Summe noch einmal. */
    private val SKRIPT = """
        @echo off
        chcp 65001 >nul
        set "S=%SystemRoot%\System32"
        set "_JPACKAGE_LAUNCHER="
        set /a n=0
        :warten
        set /a n+=1
        if %n% gtr 90 goto ende
        "%S%\tasklist.exe" /NH /FI "PID eq %PIKS_PID%" 2>nul | "%S%\find.exe" "%PIKS_PID%" >nul && ("%S%\ping.exe" -n 2 127.0.0.1 >nul & goto warten)
        "%S%\ping.exe" -n 3 127.0.0.1 >nul
        "%S%\certutil.exe" -hashfile "%PIKS_MSI%" SHA256 | "%S%\findstr.exe" /i /x "%PIKS_SHA%" >nul
        if errorlevel 1 (
          >"%PIKS_ERG%" echo Pruefsumme
          goto ende
        )
        set /a n=0
        :los
        set /a n+=1
        "%S%\msiexec.exe" /i "%PIKS_MSI%" %PIKS_ART% /norestart /l* "%PIKS_LOG%"
        set "C=%ERRORLEVEL%"
        >"%PIKS_ERG%" echo %C%
        if "%C%"=="1618" if %n% lss 20 ("%S%\ping.exe" -n 11 127.0.0.1 >nul & goto los)
        :ende
        del "%PIKS_LAEUFT%" >nul 2>nul
        if exist "%PIKS_DANACH%" set "PIKS_NEU=1"
        del "%PIKS_DANACH%" >nul 2>nul
        if "%PIKS_NEU%"=="1" (if exist "%PIKS_EXE%" start "" /d "%USERPROFILE%" "%PIKS_EXE%") & exit
    """.trimIndent().lines().joinToString("\r\n") + "\r\n"

    /** Startet das Installieren, sobald dieses Programm zu Ende ist. [neustart] = danach Piks wieder öffnen. Von allein höchstens dreimal je Fassung, auf Knopfdruck immer. */
    @Synchronized fun installieren(neustart: Boolean): Boolean { val f = bereit ?: return false; val z = datei(f); if (z.length() != f.groesse || sha(z) != f.sha) { bereit = null; z.delete(); return false }; if (!windows) { File(ordner, "installiert.txt").writeText(z.name); return true }
        val n = versuche(f.name); if (!neustart && n >= 3) { protokoll("Update auf ${f.name} ging dreimal nicht, nur noch auf Knopfdruck"); return false }
        Merk.setze("updateVersuch", mapOf("name" to f.name, "anzahl" to n + 1)); ergebnis.delete(); danach.delete(); val s = File(ordner, "einspielen.cmd"); s.writeText(SKRIPT); laeuft.writeText(f.name)
        // Über den Arbeitsordner gestartet, damit kein Pfad auf der Befehlszeile steht
        val b = ProcessBuilder(File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32\\cmd.exe").path, "/d", "/c", s.name).directory(ordner)
        b.environment().apply { put("PIKS_PID", ProcessHandle.current().pid().toString()); put("PIKS_MSI", z.path); put("PIKS_SHA", f.sha); put("PIKS_ART", if (neustart) "/passive" else "/qn"); put("PIKS_LOG", File(Orte.daten, "installation.txt").path); put("PIKS_ERG", ergebnis.path); put("PIKS_LAEUFT", laeuft.path); put("PIKS_DANACH", danach.path); put("PIKS_NEU", if (neustart) "1" else "0"); put("PIKS_EXE", File(Orte.programm.parentFile, "Piks.exe").path) }
        try { b.redirectInput(ProcessBuilder.Redirect.from(File("NUL"))).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() } catch (e: Throwable) { laeuft.delete(); throw e }; return true }
}
