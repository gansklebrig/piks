package de.gansklebrig.piks.pc

import de.gansklebrig.piks.RandWirkung
import de.gansklebrig.piks.Faecher
import de.gansklebrig.piks.LiedReihe
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import de.gansklebrig.piks.AutoSchnitt
import de.gansklebrig.piks.Ausschnitt
import de.gansklebrig.piks.Farbe
import de.gansklebrig.piks.Safe
import de.gansklebrig.piks.Wirkung
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Kleiner Webdienst nur für das eigene Fenster: nur 127.0.0.1, zufälliger Port, Geheimwort in jeder Anfrage, Host- und Origin-Prüfung.
 * Dateien gibt es nur über Kennungen aus dem Bestand, nie über freie Pfade.
 */
class Dienst(port: Int = 0, val geheim: String = Safe.zufall(24).joinToString("") { "%02x".format(it) }) {
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port), 50)
    val port: Int get() = server.address.port
    val adresse get() = "http://127.0.0.1:$port/?g=$geheim"
    /** offene Fenster; ohne Fenster und ohne Arbeit endet das Programm */
    val fenster = AtomicInteger(); @Volatile var letztes = System.currentTimeMillis(); @Volatile var schluss = false
    private val vorschau = File(Orte.temp, "genau.mp4")

    fun start() { server.executor = Executors.newCachedThreadPool { r -> Thread(r, "dienst").apply { isDaemon = true } }; server.createContext("/") { x -> try { annehmen(x) } catch (e: java.io.IOException) { } catch (e: Throwable) { protokoll("Anfrage ${x.requestURI.path}", e); runCatching { antwort(x, 500, "text/plain", "Fehler".toByteArray()) } } finally { x.close() } }; server.start(); Kammer.port = port; Kammer.geheim = geheim }
    fun halt() = server.stop(0)

    private fun gleich(a: String?, b: String) = a != null && java.security.MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
    private fun antwort(x: HttpExchange, code: Int, art: String, d: ByteArray, merken: Boolean = false) { kopf(x, art, merken); x.sendResponseHeaders(code, if (d.isEmpty()) -1 else d.size.toLong()); if (d.isNotEmpty()) x.responseBody.use { it.write(d) } }
    private fun kopf(x: HttpExchange, art: String, merken: Boolean) = x.responseHeaders.apply { set("Content-Type", art); set("Cache-Control", if (merken) "private, max-age=86400" else "no-store"); set("X-Content-Type-Options", "nosniff"); set("Referrer-Policy", "no-referrer"); set("Cross-Origin-Resource-Policy", "same-origin"); set("X-Frame-Options", "DENY")
        set("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' blob: data:; media-src 'self' blob:; connect-src 'self'; font-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'") }
    private fun frage(x: HttpExchange): Map<String, String> = (x.requestURI.rawQuery ?: "").split('&').filter { it.contains('=') }.associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }

    private fun annehmen(x: HttpExchange) {
        val q = frage(x); val pfad = x.requestURI.path; val origin = x.requestHeaders.getFirst("Origin")
        // Host prüfen: Sonst könnte eine fremde Webseite über einen umgebogenen Namen hierher greifen
        if (x.requestHeaders.getFirst("Host") != "127.0.0.1:$port" || (origin != null && origin != "http://127.0.0.1:$port")) { antwort(x, 403, "text/plain", "Nein".toByteArray()); return }
        if (!gleich(x.requestHeaders.getFirst("X-Piks") ?: q["g"], geheim)) { antwort(x, 403, "text/plain", "Nein".toByteArray()); return }
        if (x.requestMethod == "POST" && pfad.startsWith("/api/")) { api(x, pfad.substring(5)); return }
        if (x.requestMethod != "GET") { antwort(x, 405, "text/plain", ByteArray(0)); return }
        try { when (pfad) {
            "/" -> antwort(x, 200, "text/html; charset=utf-8", oberflaeche("ui.html").readText().replace("GEHEIM", geheim).toByteArray())
            "/ui.css", "/symbole.js", "/ui.js", "/galerie.js", "/betrachter.js", "/foto.js", "/schau.js", "/profile.js", "/tonband.js", "/film.js", "/collage.js", "/vr.js", "/extra.js", "/musik.js", "/mosaik.js", "/personen.js", "/handy.js", "/tresor.js", "/doppelt.js", "/start.js" -> antwort(x, 200, if (pfad.endsWith("css")) "text/css; charset=utf-8" else "text/javascript; charset=utf-8", oberflaeche(pfad.substring(1)).let { f -> if (pfad.endsWith("css")) f.readText().replace("GEHEIM", geheim).toByteArray() else f.readBytes() })
            "/InstrumentSans.ttf", "/Marcellus.ttf" -> antwort(x, 200, "font/ttf", File(Orte.programm, pfad.substring(1)).readBytes(), true)
            "/strom" -> strom(x)
            "/klein" -> if (q["id"]!!.startsWith("t:")) antwort(x, 200, "image/jpeg", Titelbilder.datei(q["id"]!!).readBytes(), true) else kleines(x, q, pfad)
            "/bildchen" -> kleines(x, q, pfad)
            "/huelle" -> antwort(x, 200, "image/jpeg", Bandcamp.huelle(q["c"]?.toLongOrNull()?.takeIf { it > 0 } ?: throw Grund("Keine Hülle")), true)
            "/bild" -> { val d = nah(ding(q)); val k = (q["k"]?.toIntOrNull() ?: 0).coerceIn(0, 8000); if (d.geheim) antwort(x, 200, "image/jpeg", Kammer.bild(d, 0, if (k == 0) 4000 else k)) else if (k == 0 && d.datei.extension.lowercase() in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")) datei(x, d.datei, mime(d.datei)) else antwort(x, 200, "image/jpeg", java.io.ByteArrayOutputStream().also { Bilder.jpeg(Bilder.lesen(d.datei, k), .9f, it) }.toByteArray(), true) }
            "/video" -> { val d = nah(ding(q)); if (d.geheim) { val f = if (q["leicht"] == "1") Kammer.leicht[d.id]?.takeIf { it.fertig } else null; if (d.id.startsWith("u:")) fach(x, Kammer.umgekehrt(d.id), HAPPEN) else if (f != null) fach(x, f, HAPPEN) else kammer(x, d, HAPPEN); return }; val l = if (q["leicht"] == "1") Leicht.da(d) else null; datei(x, l ?: d.datei, if (l != null) "video/mp4" else mime(d.datei)) }
            "/genau" -> Kammer.genau?.let { fach(x, it, HAPPEN) } ?: datei(x, vorschau, "video/mp4")
            // nur für ffmpeg: Aufnahmen aus dem Tresor und verschlüsselte Zwischenstände, ohne Häppchen
            "/kammer" -> kammer(x, ding(q), Long.MAX_VALUE)
            "/fach" -> fach(x, Kammer.fach(q["n"] ?: "") ?: throw Grund("Nicht mehr da"), Long.MAX_VALUE)
            "/gesicht" -> antwort(x, 200, "image/jpeg", Erkennen.portraet(q["id"]?.toIntOrNull() ?: 0), true)
            "/spur" -> antwort(x, 200, "image/jpeg", spurKlein ?: throw Grund("Die Lichtspur ist noch nicht fertig."))
            "/ton" -> musik(x, nah(ding(q)), (q["ab"]?.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0), (q["lang"]?.toDoubleOrNull() ?: 0.0).coerceIn(100.0, 3_600_000.0))
            "/tabelle" -> { val t = FilmBau.tabelle((q["f"]?.toIntOrNull() ?: 0).coerceIn(Farbe.FILTER.indices), floatArrayOf(1f, 1f, 1f))!!; val b = ByteArray(t.size * 4); for (i in t.indices) { b[i * 4] = (t[i] shr 16).toByte(); b[i * 4 + 1] = (t[i] shr 8).toByte(); b[i * 4 + 2] = t[i].toByte(); b[i * 4 + 3] = -1 }; antwort(x, 200, "application/octet-stream", b, true) }
            "/tresor/bild" -> antwort(x, 200, "image/jpeg", TresorPc.bild(q["id"]!!, (q["k"]?.toIntOrNull() ?: 420).coerceIn(100, 4000), "http://127.0.0.1:$port/tresor/roh?id=${q["id"]}&g=$geheim"))
            "/tresor/roh" -> TresorPc.offenFuer(q["id"]!!).use { o -> teil(x, o.laenge, TresorPc.inhalt(q["id"]!!).mime.takeIf { Regex("(image|video)/[a-z0-9.+-]+").matches(it) } ?: "application/octet-stream") { ab, n, aus -> val b = ByteArray(1 shl 16); var p = ab; var r = n; while (r > 0) { val m = o.lies(p, b, 0, minOf(r, b.size.toLong()).toInt()); if (m <= 0) break; aus.write(b, 0, m); p += m; r -= m } } }
            else -> antwort(x, 404, "text/plain", "Nicht da".toByteArray())
        } } catch (e: Grund) { antwort(x, 409, "text/plain; charset=utf-8", (e.message ?: "").toByteArray()) } catch (e: NullPointerException) { antwort(x, 404, "text/plain", "Nicht da".toByteArray()) }
    }
    private fun kleines(x: HttpExchange, q: Map<String, String>, pfad: String) { if (Kammer.ist(Umkehr.herkunft(q["id"] ?: ""))) antwort(x, 200, "image/jpeg", Kammer.bild(ding(q), if (pfad == "/klein") minOf(1000L, ding(q).dauer / 3) else (q["ms"]?.toLongOrNull() ?: 0).coerceAtLeast(0), if (pfad == "/klein") 420 else 200)) else if (pfad == "/bildchen") antwort(x, 200, "image/jpeg", Bildchen.von(ding(q), (q["ms"]?.toLongOrNull() ?: 0).coerceAtLeast(0)).readBytes(), true) else antwort(x, 200, "image/jpeg", (if (q["id"]!!.startsWith("u:")) Bildchen.von(ding(q), 0) else Bilder.klein(ding(q))).readBytes(), true) }
    private fun oberflaeche(n: String) = File(Orte.programm, "ui/$n").takeIf { it.exists() } ?: File(Orte.programm, n)
    private fun ding(q: Map<String, String>) = Bestand.ding(q["id"] ?: "") ?: throw Grund("Diese Datei gibt es nicht mehr.")
    @Volatile private var tresorZiel: java.io.File? = null   // nur ein Ordner, den der Nutzer selbst gewählt hat
    private fun nah(d: Ding): Ding { if (d.fern) throw Grund("Diese Datei liegt nur in OneDrive."); return d }
    private fun mime(f: File) = when (f.extension.lowercase()) { "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "gif" -> "image/gif"; "webp" -> "image/webp"; "bmp" -> "image/bmp"; "webm" -> "video/webm"; "mkv" -> "video/x-matroska"; "mp4", "m4v", "mov", "3gp" -> "video/mp4"; "mp3" -> "audio/mpeg"; "wav" -> "audio/wav"; "m4a" -> "audio/mp4"; "flac" -> "audio/flac"; "ogg", "opus" -> "audio/ogg"; "aac" -> "audio/aac"; else -> "application/octet-stream" }

    /** Range-Anfragen in Häppchen: So hält ein wartendes Video keine der wenigen Verbindungen fest */
    private fun kammer(x: HttpExchange, d: Ding, happen: Long) = Kammer.offen(d.id).use { o -> teil(x, o.laenge, mime(File(d.name)), happen) { ab, n, aus -> val b = ByteArray(1 shl 17); var p = ab; var r = n; while (r > 0) { val m = o.lies(p, b, 0, minOf(r, b.size.toLong()).toInt()); if (m <= 0) break; aus.write(b, 0, m); p += m; r -= m } } }
    private fun fach(x: HttpExchange, f: Kammer.Fach, happen: Long) = teil(x, f.laenge, "video/mp4", happen) { ab, n, aus -> val b = ByteArray(1 shl 18); var p = ab; var r = n; while (r > 0) { val m = f.raus(p, b, 0, minOf(r, b.size.toLong()).toInt()); if (m <= 0) break; aus.write(b, 0, m); p += m; r -= m } }
    private fun teil(x: HttpExchange, laenge: Long, art: String, happen: Long = HAPPEN, schreib: (Long, Long, OutputStream) -> Unit) {
        val r = Regex("bytes=(\\d+)-(\\d*)").matchEntire(x.requestHeaders.getFirst("Range") ?: ""); kopf(x, art, false); x.responseHeaders.set("Accept-Ranges", "bytes")
        if (r == null) { x.sendResponseHeaders(200, if (laenge == 0L) -1 else laenge); if (laenge > 0) x.responseBody.use { schreib(0, laenge, it) }; return }
        val ab = r.groupValues[1].toLong(); if (ab >= laenge) { x.responseHeaders.set("Content-Range", "bytes */$laenge"); x.sendResponseHeaders(416, -1); return }
        val bis = minOf(laenge - 1, r.groupValues[2].toLongOrNull() ?: Long.MAX_VALUE, if (happen == Long.MAX_VALUE) laenge - 1 else ab + happen - 1); x.responseHeaders.set("Content-Range", "bytes $ab-$bis/$laenge"); x.sendResponseHeaders(206, bis - ab + 1); x.responseBody.use { schreib(ab, bis - ab + 1, it) }
    }
    private fun datei(x: HttpExchange, f: File, art: String) { if (!f.isFile) throw Grund("Diese Datei gibt es nicht mehr."); RandomAccessFile(f, "r").use { q -> teil(x, q.length(), art) { ab, n, aus -> q.seek(ab); val b = ByteArray(1 shl 17); var r = n; while (r > 0) { val m = q.read(b, 0, minOf(r, b.size.toLong()).toInt()); if (m < 0) break; aus.write(b, 0, m); r -= m } } } }
    /** Ein Stück Musik als WAV: Das Fenster spielt es auf den Abtastwert genau, MP3-Marken wären ungenau */
    private fun musik(x: HttpExchange, d: Ding, ab: Double, lang: Double) { val rate = if (lang <= 300_000) 48000 else 24000; val n = (lang / 1000 * rate).toLong(); kopf(x, "audio/wav", false); x.sendResponseHeaders(200, 44 + n * 4); val p = Ff.start("-ss", dez(ab / 1000, 6), "-i", d.ein, "-vn", "-sn", "-map", "0:a:0", *(if (Spur.von(d).mono) arrayOf("-af", Ff.MONO) else arrayOf("-ac", "2")), "-ar", "$rate", "-t", dez(lang / 1000 + .1), "-f", "s16le", "-"); p.outputStream.close()
        try { x.responseBody.use { o -> o.write(FilmBau.wavKopf(n, rate, 2)); var rest = n * 4; val b = ByteArray(1 shl 16); p.inputStream.use { i -> while (rest > 0) { val m = i.read(b, 0, minOf(b.size.toLong(), rest).toInt()); if (m < 0) break; o.write(b, 0, m); rest -= m } }; Ff.stille(rest, o) } } finally { p.destroyForcibly() } }

    /** Dauerleitung zum Fenster: meldet Fortschritt und Änderungen. Reißt sie ab, ist das Fenster zu. */
    private fun strom(x: HttpExchange) { fenster.incrementAndGet(); letztes = System.currentTimeMillis()
        try { kopf(x, "text/event-stream; charset=utf-8", false); x.sendResponseHeaders(200, 0); val o = x.responseBody; var alt = ""; var ping = 0L; while (!schluss) { val t = Js.text(stand()); val jetzt = System.currentTimeMillis(); if (t != alt) { o.write("data: $t\n\n".toByteArray()); o.flush(); alt = t; ping = jetzt } else if (jetzt - ping > 2500) { o.write(": da\n\n".toByteArray()); o.flush(); ping = jetzt }; Thread.sleep(150) } } finally { fenster.decrementAndGet(); letztes = System.currentTimeMillis() } }
    private fun stand(): Map<String, Any?> = mapOf("arbeit" to Arbeit.stand(), "schlange" to Schlange.stand(), "bestand" to Bestand.fassung, "lesen" to Bestand.stand, "tresor" to TresorPc.stand(), "leicht" to Leicht.stand, "update" to Updater.bereit?.let { mapOf("name" to it.name, "neu" to it.neu) }, "updateStand" to Updater.stand, "erkannt" to Erkennen.stand(), "handy" to Handy.stand(), "handyNeu" to Handy.meldungen())
    private fun neuLesen() = Bestand.lesen(Merk.quellen()) { Erkennen.los() }

    private fun api(x: HttpExchange, was: String) {
        val roh = x.requestBody.readNBytes(20_000_000); val t = roh.toString(Charsets.UTF_8)
        try {
            val j = J(if (t.isBlank()) null else Js.lies(t)); val a = tun(was, j)
            if (a is ByteArray) antwort(x, 200, "image/jpeg", a) else antwort(x, 200, "application/json; charset=utf-8", Js.text(a ?: mapOf("ok" to true)).toByteArray())
        } catch (e: Grund) { antwort(x, 409, "text/plain; charset=utf-8", (e.message ?: "").toByteArray()) }
        catch (e: java.io.IOException) { throw e }
        catch (e: Throwable) { protokoll("Aufruf $was", e); antwort(x, 500, "text/plain; charset=utf-8", "Das hat nicht geklappt. Einzelheiten stehen im Protokoll.".toByteArray()) }
    }
    private fun ids(j: J) = j.a("ids").filterIsInstance<String>()
    private fun dinge(j: J) = ids(j).mapNotNull { Bestand.nach[it] }
    /** Auch Aufnahmen aus dem Tresor; nur für Wege, die nichts offen ablegen */
    private fun medien(j: J) = ids(j).mapNotNull { Bestand.ding(it) }
    /** Rechnet mit Aufnahmen aus dem Tresor: Der Schlüssel bleibt, bis die Arbeit fertig ist */
    private fun <T> gehalten(geheim: Boolean, tun: () -> T): T = if (geheim) Kammer.Pfand().use { tun() } else tun()
    private fun ding(j: J) = Bestand.ding(j.s("id")) ?: throw Grund("Diese Datei gibt es nicht mehr.")
    private fun arbeit(t: String, tun: ((String, Float) -> Unit, () -> Boolean) -> String): Map<String, Any?> { if (!Arbeit.start(t, tun)) throw Grund("Piks rechnet gerade noch etwas anderes. Bitte kurz warten oder dort abbrechen."); return mapOf("nr" to Arbeit.nr) }
    private fun tonquelle(id: String) = Bestand.nach[id]?.takeIf { it.art == AUDIO } ?: throw Grund("Dieses Lied gibt es nicht mehr.")
    private fun lied(j: J) = nah(Bestand.nach[j.s("lied")] ?: throw Grund("Diese Aufnahme gibt es nicht mehr."))
    private fun fund(j: J) = de.gansklebrig.piks.Abgleich.Fund(j.d("stelle"), 1.0, true, j.d("gang", 1.0).coerceIn(.999, 1.001))
    private fun mosaik(j: J): List<Mosaik.Teil> { val l = j.a("l").map { J(it) }.map { Mosaik.Teil(nah(ding(it)), it.d("x").coerceIn(-1.0, 1.0), it.d("y").coerceIn(-1.0, 1.0), it.d("zoom", 1.0).coerceIn(1.0, 5.0)) }; if (l.size !in 2..Mosaik.MAX) throw Grund("Für eine Fotocollage brauchst du 2 bis ${Mosaik.MAX} Bilder."); return l }
    private fun ordnerStand() = mapOf("ordner" to Merk.ordner().map { it.path }, "musik" to Merk.musik())
    /** Einen Ordner zur reinen Musikquelle machen oder wieder ganz zeigen. Die Bilder daraus verschwinden sofort, die Dateien bleiben, wie sie sind. */
    private fun musikquelle(o: String, an: Boolean) { val p = o.trimEnd('/', '\\').ifEmpty { o }; val l = Merk.musik().filter { it != p && it != o }; if (an && p.length < 4) throw Grund("Ein ganzes Laufwerk geht nicht als Musikquelle. Nimm den Ordner mit deiner Musik."); if (an && Merk.filme().path.let { it == p || it.startsWith(p + File.separator) }) throw Grund("In diesem Ordner landen deine fertigen Filme. Nimm einen Ordner, in dem nur Musik liegt.")
        Merk.setze("musikOrdner", if (an) l + p else l); if (an) { val n = Merk.nurMusik(); Bestand.weg(Bestand.alle().filter { n(it.datei.path) }.map { it.id }) } else if (Merk.ordner().none { p == it.path || p.startsWith(it.path.trimEnd('/', '\\') + File.separator) }) Merk.setze("ordner", Merk.ordner().map { it.path } + p); neuLesen() }
    private fun film(j: J) = nah(ding(j)).also { if (it.art != VIDEO) throw Grund("Das geht nur mit Videos.") }
    private fun clip(j: J, d: Ding) = Clipplan.lies(j, d, if (j.s("lied").isEmpty()) null else lied(j))
    private fun teil(j: J, d: Ding): Pair<Long, Long> { if (d.art != VIDEO) throw Grund("Das geht nur mit Videos."); val v = j.l("von").coerceIn(0, maxOf(0, d.dauer - 200)); return v to j.l("bis", d.dauer).coerceIn(v + 200, maxOf(v + 200, d.dauer)) }
    private fun stamm(j: J, sonst: String) = j.s("name").replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().trimEnd('.').ifEmpty { "$sonst " + java.time.LocalDate.now() }.take(100)
    private fun filmOrdner(): File { val o = Merk.filme(); if (!o.isDirectory && !o.mkdirs()) throw Grund("Der Ordner für Filme lässt sich nicht anlegen. Wähle in den Einstellungen einen anderen."); return o }
    @Volatile private var spurBild: java.awt.image.BufferedImage? = null; @Volatile private var spurKlein: ByteArray? = null
    /** Vorschau einer Rechnung: aus dem Tresor verschlüsselt, sonst als Datei */
    private fun vorschauen(geheim: Boolean, tun: (Ablage) -> Unit) { if (geheim) gehalten(true) { val f = Kammer.Fach(); try { tun(f); Kammer.genau?.weg(); Kammer.genau = f; f.fertig = true } finally { if (!f.fertig) f.weg() } } else { Kammer.genau?.weg(); Kammer.genau = null; tun(Platte(vorschau)) }; Arbeit.daten = mapOf("genau" to true) }
    private fun passwort(j: J, k: String = "passwort") = j.s(k).toCharArray()
    private fun momente(): Map<String, List<AutoSchnitt.Moment>> = (Merk.hole<Map<String, Any?>>("momente", emptyMap()) + TresorPc.momente().mapKeys { Kammer.VOR + it.key }).mapValues { (_, l) -> (l as? List<*> ?: emptyList<Any>()).map { J(it) }.map { AutoSchnitt.Moment(it.l("zeit"), it.i("art").coerceIn(0, 3), it.b("drop"), it.i("wo").coerceIn(0, 2)) } }

    private fun tun(was: String, j: J): Any? {
        when (was) {
            "start" -> return mapOf("version" to Updater.version, "ordner" to Merk.ordner().map { it.path }, "fav" to Merk.hole("fav", emptyList<String>()), "alben" to Merk.alben(), "momente" to Merk.hole<Any?>("momente", null), "profile" to Profile.alle(), "einst" to Merk.hole<Any?>("einst", null), "updateAn" to Merk.hole("updateAn", true), "musik" to Merk.musik(), "filmOrdner" to Merk.filme().path, "tresor" to TresorPc.stand(),
                "filter" to Farbe.FILTER.map { it.first }, "licht" to Farbe.LICHT, "ton" to Farbe.TON, "farben" to Farbe.FARBEN, "je" to Farbe.JE, "ueber" to Wirkung.NAMEN, "randFx" to RandWirkung.NAMEN, "randGlsl" to RandWirkung.GLSL, "effekte" to Wirkung.EFFEKTE.map { listOf(it.first, it.second) }, "fahrten" to Ausschnitt.NAMEN, "arten" to de.gansklebrig.piks.Felder.ARTEN.map { listOf(it.first, it.second) })
            "bestand" -> { val o = LinkedHashMap<String, Int>(); val l = Bestand.alle(); val z = l.map { d -> listOf(d.id, d.art, d.name, o.getOrPut(d.ordner) { o.size }, d.datum, d.breite, d.hoehe, d.dauer, d.groesse, if (d.fern) 1 else 0, d.geaendert) }; return mapOf("fassung" to Bestand.fassung, "ordner" to o.keys.toList(), "l" to z, "lieder" to Bestand.lieder().map { listOf(it.id, it.name, it.dauer, if (it.fern) 1 else 0, it.ordner, it.datum, it.groesse) }) }
            "ding" -> return ding(j).kurz()
            "neulesen" -> { neuLesen(); return null }
            "ordner/musik" -> { val o = j.s("ordner"); if (!File(o).isDirectory) throw Grund("Diesen Ordner gibt es gerade nicht."); musikquelle(o, j.b("an")); return ordnerStand() }
            "ordner/dazu" -> { val f = Fenster.ordnerWahl(if (j.b("musik")) "In welchem Ordner liegt deine Musik?" else "Welchen Ordner soll Piks zeigen?") ?: return mapOf("ordner" to null); if (j.b("musik")) { musikquelle(f.path, true); return ordnerStand() }; val l = Merk.ordner().map { it.path }; if (l.none { File(it).canonicalPath.equals(f.canonicalPath, true) }) { Merk.setze("ordner", l + f.path); neuLesen() }; return ordnerStand() }
            "ordner/weg" -> { Merk.setze("ordner", Merk.ordner().map { it.path } - j.s("ordner")); Merk.setze("musikOrdner", Merk.musik() - j.s("ordner")); neuLesen(); return ordnerStand() }
            "ordner/filme" -> { val f = Fenster.ordnerWahl("Wohin sollen fertige Filme?") ?: return mapOf("ordner" to Merk.filme().path); Merk.setze("filmOrdner", f.path); return mapOf("ordner" to f.path) }
            "fav" -> { Merk.favorit(ids(j), j.b("an")); return null }
            "profil" -> { val id = Profile.setze(j); return mapOf("id" to id, "profile" to Profile.alle()) }
            "album" -> { val n = j.s("name").trim().take(80); if (n.isEmpty()) throw Grund("Gib dem Album einen Namen."); Merk.album(n, if (j.hat("ids")) ids(j).distinct() else null); return mapOf("alben" to Merk.alben()) }
            "album/name" -> { val a = Merk.alben(); val n = j.s("neu").trim().take(80); if (n.isEmpty()) throw Grund("Gib dem Album einen Namen."); if (n in a) throw Grund("Dieses Album gibt es schon."); val l = a[j.s("alt")] ?: throw Grund("Dieses Album gibt es nicht mehr."); Merk.album(n, l); Merk.album(j.s("alt"), null); return mapOf("alben" to Merk.alben()) }
            "momente" -> { if (Kammer.ist(j.s("id"))) { TresorPc.moment(j.s("id").removePrefix(Kammer.VOR), j.a("l")); return null }; val m = LinkedHashMap(Merk.hole<Map<String, Any?>>("momente", emptyMap())); if (j.a("l").isEmpty()) m.remove(j.s("id")) else m[j.s("id")] = j.a("l"); Merk.setze("momente", m); return null }
            "einst" -> { Merk.setze("einst", LinkedHashMap(Merk.hole<Map<String, Any?>>("einst", emptyMap())).also { it[j.s("k").take(40)] = j.m["v"] }); return null }
            "zeigen" -> { Fenster.imExplorer(ding(j).datei); return null }
            "ordnerZeigen" -> { val f = if (j.s("was") == "filme") Merk.filme().apply { mkdirs() } else if (j.s("was") == "handy") Handy.ordner().apply { mkdirs() } else Orte.daten; Fenster.imExplorer(f); return null }
            "doppelt/suchen" -> { val l = dinge(j); val neu = j.b("neu"); return arbeit("Doppelte suchen") { m, ab -> if (neu) Doppelt.vergessen(); val (g, f, n) = Doppelt.alle(l, m, ab); Arbeit.daten = mapOf("gleich" to g.map { x -> x.map { it.id } }, "fassung" to f.map { x -> x.map { it.id } }, "aehnlich" to n.map { x -> x.map { it.id } }); if (g.isEmpty() && f.isEmpty() && n.isEmpty()) "Nichts Doppeltes gefunden." else "" } }
            "reihen/suchen" -> { val l = dinge(j); return arbeit("Fast gleiche Fotos suchen") { m, ab -> val (r, u) = Reihen.suchen(l, m, ab); Arbeit.daten = mapOf("reihen" to r.map { x -> x.map { it.id } }, "unscharf" to u.map { it.id }); "" } }
            "doppelt/loeschen" -> { val (weg, grund) = Doppelt.loeschen(ids(j).toList(), j.b("ganz")); return mapOf("weg" to weg, "grund" to grund, "fav" to Merk.hole("fav", emptyList<String>()), "alben" to Merk.alben()) }
            "loeschen" -> { val l = dinge(j); val weg = ArrayList<String>(); var grund = ""; for (d in l) try { Fenster.papierkorb(d.datei); weg += d.id } catch (e: Grund) { grund = e.message ?: "" }; Bestand.weg(weg); weg.forEach { Bestand.spurenWeg(it) }; return mapOf("weg" to weg, "grund" to grund) }
            "holen" -> { val l = dinge(j).filter { it.fern }; return arbeit("Aus OneDrive holen") { m, ab -> val g = l.sumOf { it.groesse }.coerceAtLeast(1); var n = 0L; for (d in l) { d.datei.inputStream().use { i -> val b = ByteArray(1 shl 18); while (true) { if (ab()) throw InterruptedException("abgebrochen"); val k = i.read(b); if (k < 0) break; n += k; m(d.name, n.toFloat() / g) } }; Bestand.dazu(d.datei) }; if (l.size == 1) "Die Datei liegt jetzt auf dem PC." else "${l.size} Dateien liegen jetzt auf dem PC." } }
            "leicht" -> { val d = ding(j); if (d.fern) throw Grund("Diese Datei liegt nur in OneDrive."); if (d.art != VIDEO) return mapOf("noetig" to false, "da" to false); val n = j.b("sicher") || Leicht.noetig(d); if (n) Leicht.bestellen(d, j.b("eilig")); return mapOf("noetig" to n, "da" to Leicht.bereit(d), "kaputt" to Leicht.misslungen(d)) }
            "karte" -> return Karte.stand()
            "schlange/alle" -> { Schlange.alleAb(); return null }
            "schlange/ab" -> { Schlange.ab(j.i("nr")); return null }
            "arbeit/ab" -> { Arbeit.abbrechen(); return null }

            // ---------- Foto ----------
            "foto/vorschau" -> return Foto.vorschau(nah(ding(j)), Rezept.lies(j.j("rezept")), j.b("ganz"), j.i("kante", 1500).coerceIn(300, 2600), j.l("ms"))
            "foto/strich" -> return Malen.strich(nah(ding(j)), Rezept.lies(j.j("rezept")), j.j("strich")).json()
            "foto/weg" -> { val d = nah(ding(j)); val r = Rezept.lies(j.j("rezept")); return mapOf("fleck" to Malen.weg(Foto.klein(d, 1600), r, Malen.strich(d, r, j.j("strich"))).text) }
            "foto/gesichter" -> return mapOf("striche" to Malen.gesichter(Foto.klein(nah(ding(j)), 1600)).map { it.json() })
            "foto/zauber" -> { val r = Rezept.lies(j.j("rezept")); return Malen.zauber(r.form(VideoWerk.grund(nah(ding(j)), j.l("ms"), 1600), false)) }
            "foto/filter" -> return Foto.filterBild(nah(ding(j)), j.i("filter").coerceIn(Farbe.FILTER.indices))
            "foto/sichern" -> { val d = nah(ding(j)); if (d.geheim) { val r = Rezept.lies(j.j("rezept")); return gehalten(true) { mapOf("tresor" to Foto.imTresor(d, r)) } }; val n = Foto.sichern(d, Rezept.lies(j.j("rezept"))); return n.kurz() }
            "foto/viele" -> { val l = dinge(j).filter { it.art == BILD && !it.fern }; if (l.isEmpty()) throw Grund("Wähle Fotos aus."); val r = Rezept(farbe = Rezept.farbe(j.j("farbe"))); return arbeit("Farben auf Fotos anwenden") { m, ab -> val neu = ArrayList<String>(); l.forEachIndexed { i, d -> if (ab()) throw InterruptedException("abgebrochen"); m("Foto ${i + 1} von ${l.size}", i / l.size.toFloat()); neu += Foto.sichern(d, r).id }; Arbeit.neu = neu; if (neu.size == 1) "Ein neues Foto ist gespeichert." else "${neu.size} neue Fotos sind gespeichert." } }

            // ---------- Film ----------
            "film/ansicht" -> { val p = Plan.lies(j); val gr = p.grenzen(); val rand = p.raender(gr).map { it.d }; val (fw, fh) = p.masse(1920); val wand = if (p.randFx == 0) null else p.l.indices.map { i -> p.randFlaechen(i, fw, fh)?.let { f -> mapOf("art" to RandWirkung.art(p.randFx, i, p.balkenSaat, p.randMix), "f" to f.map { q -> listOf(q[0] / fw.toDouble(), q[1] / fh.toDouble(), q[2] / fw.toDouble(), q[3] / fh.toDouble()) }, "s" to p.schlaegeIn(i, gr).toList(), "drop" to p.l[i].drop) } }; return mapOf("fehlt" to (j.a("l").size - p.l.size), "ansicht" to p.ansicht() + ("wand" to wand), "dinge" to (p.l.map { it.d } + rand + p.tonband.map { it.d }).distinctBy { it.id }.map { it.kurz() }) }
            "film/auto" -> { val p = Plan.lies(j.j("plan")); val l = medien(j).filter { it.art != AUDIO && !it.fern }; return arbeit("Autoschnitt") { m, ab -> gehalten(p.geheim || l.any { it.geheim }) { Auto.schneiden(p, l, j.i("stil", 1).coerceIn(0, 2), j.d("sekunden", 30.0).coerceIn(4.0, 21_600.0), j.i("schnitte").coerceIn(0, 2000), j.i("zeitlupe", 1).coerceIn(0, 2), j.b("drop", true), j.l("saat", 1), if (j.b("momente", true)) momente() else emptyMap(), j.b("einstieg"), j.b("ausklang"), m, ab, j.i("selbst", 1).coerceIn(0, 2), j.b("jede"), j.d("abstand", 1.0).coerceIn(.2, 20.0)) }; Arbeit.daten = p.json(); "Der Film ist geschnitten." } }
            "film/passend" -> { val p = Plan.lies(j.j("plan")); Auto.passend(p, j.i("stil", 1).coerceIn(0, 2), j.l("saat", 1)); p.hand = false; return p.json() }
            "film/schnipsel" -> { val d = nah(ding(j)); if (d.art != VIDEO) throw Grund("Das geht nur mit Videos."); val (von, bis) = teil(j, d); val n = j.i("n", 5).coerceIn(2, 40); if ((bis - von) / n < 400) throw Grund("Für so viele Teile ist das Stück zu kurz."); return arbeit("Schnipsel") { m, ab -> val b = gehalten(d.geheim) { Auge.sehen(d, ab) { m("Piks sieht sich das Video an", it) } }
                Arbeit.daten = de.gansklebrig.piks.Schnipsel.auto(von, bis, n, 2000, b.zeiten, FloatArray(b.zeiten.size) { b.werte[it][0] }).an.map { listOf(it.von, it.bis) }; "" } }
            "film/zufall" -> { val p = Plan.lies(j); val nur = (j.m["nur"] as? List<*>).orEmpty().mapNotNull { (it as? Number)?.toLong() }.filter { it in 1..64 }; p.zufall(erlaubt = nur.toLongArray().takeIf { it.isNotEmpty() }); return p.json() }
            "film/strecken" -> { val p = Plan.lies(j.j("plan")); p.strecken(j.i("art").coerceIn(0, 2), j.b("ganz"), j.l("bis").coerceIn(0, 6 * 3_600_000L)); return p.json() }
            "film/halten" -> { val p = Plan.lies(j.j("plan")); p.halten(Plan.lies(j.j("alt")), j.l("bis").coerceIn(0, 6 * 3_600_000L)); return p.json() }
            "film/wuerfeln" -> { val p = Plan.lies(j); p.wuerfeln(); return p.json() }
            "film/hatton" -> return j.a("ids").filterIsInstance<String>().distinct().filter { i -> Bestand.ding(i)?.let { it.art != BILD && Spur.von(it).ton } == true }
            "film/platz" -> { val p = Plan.lies(j); return mapOf("schritt" to de.gansklebrig.piks.Vortritt.SCHRITT * 1000, "l" to (FilmBau.platzKurve(p)?.map { Math.round(it * 100) / 100.0 } ?: emptyList<Double>())) }
            "film/umkehr" -> { val d = nah(ding(j)); val h = Bestand.ding(Umkehr.herkunft(d.id)) ?: throw Grund("Die Aufnahme gibt es nicht mehr."); return arbeit(if (j.i("art") == Umkehr.BUMERANG) "Bumerang" else "Rückwärts") { m, ab -> gehalten(h.geheim) { Arbeit.daten = Umkehr.machen(h, j.l("von").coerceIn(0, h.dauer), j.l("bis").coerceIn(0, h.dauer), j.i("art").coerceIn(1, 2), m, ab).kurz() }; "Fertig" } }
            "film/umgedreht" -> { val p = Plan.lies(j.j("plan")); return arbeit("Umgedrehte Stücke") { m, ab -> gehalten(p.geheim) { Umkehr.sicherstellen(p, m, ab) }; "" } }
            "film/genau" -> { val p = Plan.lies(j.j("plan")); return arbeit("Genaue Vorschau") { m, ab -> vorschauen(p.geheim) { f -> Umkehr.sicherstellen(p, m, ab); FilmBau.schreiben(p, f, 960, false, false, ab) { t, a -> m(t, a) } }; "Die Vorschau ist fertig." } }
            "film/sichern" -> { val p = Plan.lies(j.j("plan")); val kante = j.i("kante", 1920).coerceIn(640, 3840); val fps = if (j.i("fps", 30) == 60) 60 else 30; val stamm = stamm(j, "Film")
                if (p.geheim) { val pfand = Kammer.Pfand(); val wohin = TresorPc.ordnerVon((p.l.map { it.herkunft } + listOfNotNull(p.musik?.id) + p.tonband.map { it.d.id }).filter(Kammer::ist).map { it.removePrefix(Kammer.VOR) }); val klein = j.b("klein")
                    return Schlange.dazu(stamm, { pfand.close() }) { m, ab -> pfand.use { Umkehr.sicherstellen(p, m, ab); val f = Kammer.Fach(); try { FilmBau.schreiben(p, f, kante, klein, true, ab, fps) { t, a -> m(t, a) }; val (b, h) = p.masse(kante); Kammer.ablegen(f, "$stamm.mp4", wohin, b, h, p.grenzen().last() / 1000, ab) { a -> m("Der Film kommt in den Tresor", a) }; "„$stamm“ liegt jetzt im Tresor." to emptyList() } finally { f.weg() } } } }
                return Schlange.dazu(stamm) { m, ab -> Umkehr.sicherstellen(p, m, ab); val o = filmOrdner(); val z = Foto.frei(o, stamm, "mp4"); val t0 = System.currentTimeMillis(); FilmBau.schreiben(p, z, kante, j.b("klein"), true, ab, fps) { t, a -> m(t, a) }; protokoll("Film gerechnet in ${(System.currentTimeMillis() - t0) / 1000} s"); "„${z.name}“ ist gespeichert." to listOf(Bestand.dazu(z).id) } }
            "momente/suchen" -> { val d = nah(ding(j)); if (d.art != VIDEO) throw Grund("Das geht nur mit Videos."); return arbeit("Gute Stellen suchen") { m, ab -> val l = gehalten(d.geheim) { Auge.vorschlaege(d, m, ab) }; Arbeit.daten = l; if (l.isEmpty()) "Piks hat keine Stelle gefunden, die heraussticht." else "" } }
            "lied/reihe" -> { val l = j.a("ids").filterIsInstance<String>().map { nah(tonquelle(it)) }; if (l.size !in 2..LiedReihe.HOECHSTENS) throw Grund("Nimm zwei bis ${LiedReihe.HOECHSTENS} Lieder."); return arbeit("Lieder verbinden") { m, ab -> val d = LiederBau.reihe(l, m, ab); Arbeit.daten = d.id; "Die Lieder sind verbunden." } }
            "lied" -> { val d = nah(ding(j)); val h = Lied.hoeren(d); return mapOf("bpm" to h.takt?.bpm, "drops" to h.drops.map { h.takt!!.zeit(it) * 1000 }, "welle" to Lied.welle(d, j.i("n", 600).coerceIn(50, 60_000)).map { Math.round(it * 1000) / 1000.0 }, "dauer" to d.dauer) }
            "entwurf/liste" -> return Entwuerfe.liste()
            "entwurf/lesen" -> return TresorPc.filmLesen(j.s("name")) ?: Entwuerfe.lesen(j.s("name"))
            "entwurf/sichern" -> { if (Js.text(j.m["plan"]).let { "\"${Kammer.VOR}" in it || Regex("\"u:\\d+:\\d+:\\d+:${Kammer.VOR}").containsMatchIn(it) }) { TresorPc.filmSichern(j.s("name"), j.s("titel").take(100), j.m["plan"]); Entwuerfe.weg(j.s("name")); return null }; Entwuerfe.sichern(j.s("name"), j.s("titel").take(100), j.m["plan"]); return null }
            "entwurf/weg" -> { if (!TresorPc.filmWeg(j.s("name"))) Entwuerfe.weg(j.s("name")); return null }

            // ---------- Handy ----------
            "merk" -> return mapOf("fav" to Merk.hole("fav", emptyList<String>()), "alben" to Merk.alben(), "momente" to Merk.hole<Any?>("momente", null), "profile" to Profile.alle())
            "handy/koppeln" -> return arbeit("Handy verbinden") { m, ab -> Handy.koppeln(j.s("code"), j.s("adresse"), m, ab) }
            "handy/trennen" -> { Handy.trennen(); return null }
            "handy/jetzt" -> { Handy.jetzt(); return null }
            "handy/senden" -> return mapOf("zahl" to Handy.senden(j.a("ids").filterIsInstance<String>()))
            "handy/stopp" -> { Handy.nichtMehrSenden(); return null }
            "handy/antwort" -> { Handy.antwort(j.l("a"), j.l("b"), j.s("name").ifEmpty { null }); return null }

            // ---------- Personen und Dinge ----------
            "erkannt" -> return Erkennen.uebersicht()
            "erkannt/an" -> { Erkennen.an = j.b("an"); return Erkennen.uebersicht() }
            "erkannt/vergessen" -> { Erkennen.vergessen(); return Erkennen.uebersicht() }
            "person/name" -> return mapOf("id" to Erkennen.benennen(j.i("id"), j.s("name")))
            "person/weg" -> { Erkennen.ausblenden(j.i("id"), j.b("weg", true)); return null }
            "person/nicht" -> { Erkennen.nicht(j.i("id"), j.a("ids").filterIsInstance<String>()); return null }

            // ---------- Guter Ton ----------
            "ton/finden" -> { val d = nah(ding(j)); val a = lied(j); return arbeit("Guter Ton") { m, ab -> val l = gehalten(d.geheim) { GuterTon.finden(d, a, m, ab) }; if (l.isEmpty()) throw Grund("Piks findet keine Stelle, die zu diesem Video passt."); Arbeit.daten = l.map { mapOf("stelle" to it.stelle, "gang" to it.gang, "guete" to it.guete, "sicher" to it.sicher) }; "" } }
            "ton/probe" -> { val d = nah(ding(j)); val a = lied(j); return arbeit("Hörprobe") { m, ab -> m("Die Hörprobe wird gebaut", -1f); vorschauen(d.geheim) { GuterTon.probe(d, a, fund(j), j.l("ab").coerceIn(0, maxOf(0, d.dauer - 500)), j.f("handy").coerceIn(0f, 1f), j.f("versatz").coerceIn(-1500f, 1500f), j.b("nur"), it, ab) }; "" } }
            "ton/sichern" -> { val d = nah(ding(j)); val a = lied(j); val f = fund(j); if (d.geheim) return arbeit("Guter Ton") { m, ab -> val n = gehalten(true) { GuterTon.imTresor(d, a, f.stelle, f.gang, j.f("handy").coerceIn(0f, 1f), j.f("versatz").coerceIn(-1500f, 1500f), { m("Das Video bekommt den guten Ton", it) }, ab) }; "„$n“ liegt jetzt im Tresor. Das Original bleibt, wie es war." }; return arbeit("Guter Ton") { m, ab -> val n = GuterTon.sichern(d, a, f.stelle, f.gang, j.f("handy").coerceIn(0f, 1f), j.f("versatz").coerceIn(-1500f, 1500f), { m("Das Video bekommt den guten Ton", it) }, ab); Arbeit.neu = listOf(n.id); "„${n.name}“ ist gespeichert. Das Original bleibt, wie es war." } }
            "ton/viele" -> { val l = medien(j).filter { it.art == VIDEO && !it.fern }; val a = lied(j); return arbeit("Guter Ton") { m, ab -> val (n, fehlt) = gehalten(l.any { it.geheim }) { GuterTon.viele(l, a, m, ab) }; val z = n.size + GuterTon.imTresor; if (z == 0) throw Grund("Kein Video passte sicher zu dieser Aufnahme. Einzeln kannst du die Stelle selbst wählen."); Arbeit.neu = n.map { it.id }; (if (z == 1) "Ein Video hat" else "$z Videos haben") + " jetzt den guten Ton, als Kopie." + if (fehlt > 0) " $fehlt passten nicht sicher." else "" } }

            // ---------- Lichtspur ----------
            "spur/bild" -> { val d = nah(ding(j)); val (von, bis) = teil(j, d); return arbeit("Lichtspur") { m, ab -> val b = gehalten(d.geheim) { Lichtspur.machen(d, von, bis, j.i("stufe").coerceIn(0, 2), m, ab) }; spurBild = b; spurKlein = java.io.ByteArrayOutputStream().also { Bilder.jpeg(Bilder.masse(b, maxOf(1, (b.width * minOf(1.0, 1800.0 / maxOf(b.width, b.height))).toInt()), maxOf(1, (b.height * minOf(1.0, 1800.0 / maxOf(b.width, b.height))).toInt())), .92f, it) }.toByteArray(); Arbeit.daten = mapOf("spur" to true); "" } }
            "spur/sichern" -> { val d = nah(ding(j)); val b = spurBild ?: throw Grund("Die Lichtspur ist noch nicht fertig."); if (d.geheim) return gehalten(true) { val n = d.name.substringBeforeLast('.') + "_Lichtspur.jpg"; Kammer.fotoAblegen(b, n, d); mapOf("tresor" to n) }; val z = Foto.frei(d.datei.absoluteFile.parentFile, d.datei.nameWithoutExtension + "_Lichtspur", "jpg"); try { z.outputStream().use { Bilder.jpeg(b, .95f, it) } } catch (e: java.io.IOException) { z.delete(); throw Grund("Das Foto ließ sich nicht speichern.") }; z.setLastModified(d.datum); return Bestand.dazu(z).kurz() }
            "spur/film" -> { val d = nah(ding(j)); val (von, bis) = teil(j, d); if (d.geheim) return arbeit("Lichtspur als Video") { m, ab -> gehalten(true) { val f = Kammer.Fach(); val n = d.name.substringBeforeLast('.') + "_Lichtspur.mp4"; try { Lichtspur.film(d, von, bis, j.i("stufe").coerceIn(0, 2), j.f("schweif").coerceIn(0f, 10f), f, m, ab); val w = Kammer.ordnerVon(listOf(d)); val s = minOf(1.0, 1920.0 / maxOf(d.breite, d.hoehe)); Kammer.ablegen(f, n, w, (d.breite * s / 2).toInt() * 2, (d.hoehe * s / 2).toInt() * 2, bis - von, ab) {} } finally { f.weg() }; "„$n“ liegt jetzt im Tresor." } }; return arbeit("Lichtspur als Video") { m, ab -> val z = Foto.frei(d.datei.absoluteFile.parentFile, d.datei.nameWithoutExtension + "_Lichtspur", "mp4"); Lichtspur.film(d, von, bis, j.i("stufe").coerceIn(0, 2), j.f("schweif").coerceIn(0f, 10f), Platte(z), m, ab); z.setLastModified(d.datum); val n = Bestand.dazu(z); Arbeit.neu = listOf(n.id); "„${n.name}“ ist gespeichert." } }

            // ---------- Titelbilder, Lieder weitergeben, Bandcamp ----------
            "titel/datei" -> { val f = Fenster.dateiWahl("Welches Bild soll das Titelbild sein?") ?: return mapOf("id" to null); return mapOf("id" to Titelbilder.neu(f)) }
            "titel/weg" -> { Titelbilder.weg(j.s("id")); return null }
            "datei/kopieren" -> { Fenster.kopieren(nah(ding(j)).also { if (it.geheim) throw Grund("Hol die Datei zuerst aus dem Tresor.") }.datei); return null }
            "bc/stand" -> return Bandcamp.stand()
            "bc/anmelden" -> return mapOf("an" to Bandcamp.anmelden())
            "bc/abmelden" -> { Bandcamp.abmelden(); return null }
            "bc/neu" -> { Bandcamp.neu(); return Bandcamp.stand() }
            "bc/titel" -> return mapOf("l" to Bandcamp.titel(j.l("kauf")).map { mapOf("id" to it.id, "nr" to it.nr, "t" to it.titel, "k" to it.kuenstler, "d" to it.dauer, "s" to it.seite) })
            "bc/holen" -> { val a = System.nanoTime() + 600_000_000_000L; return mapOf("id" to Bandcamp.holen(j.l("kauf"), j.l("lied"), { System.nanoTime() > a }) {}.id) }

            // ---------- Fotocollage ----------
            "mosaik/ansicht" -> { val n = j.i("n", 2).coerceIn(2, Mosaik.MAX); val f = j.i("format").coerceIn(Mosaik.FORMATE.indices); val v = Mosaik.FORMATE[f].second.toDouble(); return mapOf("plaene" to Mosaik.plaene(n).size, "v" to v, "felder" to Mosaik.felder(n, j.i("plan"), j.i("stil").coerceIn(0, 3), v, 1.0).map { listOf(it.x / v, it.y, it.width / v, it.height) }) }
            "mosaik/bild" -> { val o = java.io.ByteArrayOutputStream(); Bilder.jpeg(Mosaik.malen(mosaik(j), j.i("plan"), j.i("format"), j.i("stil"), j.i("kante", 1000).coerceIn(300, 1400)), .9f, o); return o.toByteArray() }
            "mosaik/sichern" -> { val l = mosaik(j); val g = l.firstOrNull { it.d.geheim }; val t = java.text.SimpleDateFormat("yyyy-MM-dd HH-mm").format(java.util.Date()); return gehalten(g != null) { val b = Mosaik.malen(l, j.i("plan"), j.i("format"), j.i("stil"), 2700); if (g != null) { Kammer.fotoAblegen(b, "Fotocollage $t.jpg", g.d); mapOf("tresor" to true) } else { val o = l.map { it.d.datei.absoluteFile.parentFile }.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key; val z = Foto.frei(o, "Fotocollage $t", "jpg"); try { z.outputStream().buffered().use { Bilder.jpeg(b, .95f, it) } } catch (e: java.io.IOException) { z.delete(); throw Grund("Das Foto ließ sich nicht speichern.") }; Bestand.dazu(z).kurz() } } }

            // ---------- Ein Video bearbeiten ----------
            "clip/genau" -> { val d = film(j); val c = clip(j, d); return arbeit("Vorschau") { m, ab -> vorschauen(d.geheim || c.lied?.geheim == true) { VideoWerk.schreiben(d, c, it, 960, false, "mp4", m, ab) }; "" } }
            "clip/sichern" -> { val d = film(j); val c = clip(j, d); return arbeit("Video bearbeiten") { m, ab -> val n = gehalten(d.geheim) { VideoWerk.sichern(d, c, j.i("kante", 3840).coerceIn(640, 3840), m, ab) }; if (n == null) "Das neue Video liegt jetzt im Tresor. Das Original bleibt, wie es war." else { Arbeit.neu = listOf(n.id); "„${n.name}“ ist gespeichert. Das Original bleibt, wie es war." } } }
            "clip/bild" -> { val d = film(j); val n = gehalten(d.geheim) { VideoWerk.einzelbild(d, Rezept.lies(j.j("rezept")), j.l("ms")) }; return n?.kurz() ?: mapOf("tresor" to true) }

            // ---------- Collage ----------
            "collage/ansicht" -> { val c = Collage.lies(j); var (w, h) = c.masse(1920); var orte = c.orte(w, h); val masse = orte.map { listOf(it[2], it[3]) }; if (c.vr > 0) { val s = Plan().also { it.format = c.format }.masse(1920).let { (a, b) -> Vr.schau(c.vr, a.toDouble() / b) }; w = s.first; h = s.second; orte = s.third }; return mapOf("masse" to masse, "dauer" to c.dauer, "musikStart" to c.musikStart, "b" to w, "h" to h, "orte" to orte.map { it.toList() }, "felder" to (0 until c.zahl).map { i -> c.felder[i]?.let { p -> val q = p.quelle(0, p.grenzen()); mapOf("stuecke" to p.l.size, "takt" to p.getaktet, "von" to q.first, "ding" to p.l[0].d.kurz()) } }) }
            "collage/fuellen" -> { val c = Collage.lies(j.j("plan")); val l = medien(j).filter { it.art != AUDIO && !it.fern }.take(if (c.vr > 0) 300 else 120); return arbeit("Collage füllen") { m, ab -> gehalten(c.geheim || l.any { it.geheim }) { c.fuellen(l, j.i("stil", 1).coerceIn(0, 2), j.d("sekunden", 20.0).coerceIn(4.0, 21_600.0), j.i("schnitte").coerceIn(0, 60), j.i("zeitlupe", 1).coerceIn(0, 2), j.b("mischen", true), j.b("versetzt", true), j.f("ton").coerceIn(0f, 2f), j.l("saat", 1), if (j.b("momente", true)) momente() else emptyMap(), m, ab) }; Arbeit.daten = c.json(); "" } }
            "collage/loesen" -> { val c = Collage.lies(j); return mapOf("dauer" to c.dauer, "musikStart" to c.musikStart, "felder" to c.felder.map { p -> if (p == null) null else { if (p.getaktet) { val g = p.grenzen(); val q = p.l.indices.map { p.quelle(it, g) }; p.l.forEachIndexed { i, k -> if (k.video) { k.von = q[i].first; k.bis = q[i].second } else k.bis = (g[i + 1] - g[i]) / 1000; k.drop = false }; p.imTakt = false; p.drop = -1.0 }; p.musik = null; p.json() } }) }
            "collage/genau" -> { val c = Collage.lies(j.j("plan")); c.tiefe = 0 /* am Bildschirm sieht man nur ein Auge */; return arbeit("Vorschau der Collage") { m, ab -> vorschauen(c.geheim) { f -> c.felder.filterNotNull().forEach { Umkehr.sicherstellen(it, m, ab) }; if (c.vr > 0) Vr.schreiben(c, (f as? Platte)?.f ?: throw Grund("VR-Filme gehen nicht mit Aufnahmen aus dem Tresor. Hol sie vorher heraus."), if (Vr.halb(c.vr)) 1472 else 2048, false, 30, m, ab) else CollageBau.schreiben(c, f, 960, false, false, 30, m, ab) }; "" } }
            "collage/sichern" -> { val c = Collage.lies(j.j("plan")); val kante = j.i("kante", 1920).coerceIn(640, 3840); val fps = if (j.i("fps", 30) == 60) 60 else 30; val stamm = stamm(j, if (c.vr > 0) "VR-Raum" else "Collage")
                if (c.vr > 0 && !j.b("einzeln")) { if (c.geheim) throw Grund("VR-Filme gehen nicht mit Aufnahmen aus dem Tresor, weil die Brille eine offene Datei braucht. Hol sie vorher heraus."); val gr = j.i("kante", 5760).coerceIn(2048, Vr.hoechstens(c)); return Schlange.dazu(stamm) { m, ab -> c.felder.filterNotNull().forEach { Umkehr.sicherstellen(it, m, ab) }; /* am Ende des Namens erkennen die VR-Spieler die Art */ val z = Foto.frei(filmOrdner(), "${stamm}_${Vr.kennung(c)}", "mp4"); Vr.schreiben(c, z, gr, true, fps, m, ab); "„${z.name}“ ist gespeichert." to listOf(Bestand.dazu(z).id) } }
                if (c.geheim) { val pfand = Kammer.Pfand(); val wohin = Kammer.ordnerVon(c.felder.filterNotNull().flatMap { p -> p.l.map { it.d } } + c.musik); val klein = j.b("klein"); val einzeln = j.b("einzeln")
                    return Schlange.dazu(stamm, { pfand.close() }) { m, ab -> pfand.use { c.felder.filterNotNull().forEach { Umkehr.sicherstellen(it, m, ab) }; var n = 0
                        if (einzeln) { CollageBau.einzeln(c, m) { p, i, fort -> val f = Kammer.Fach(); try { FilmBau.schreiben(p, f, 1920, false, true, ab, fps, melde = fort); Kammer.ablegen(f, "$stamm Feld ${i + 1}.mp4", wohin, p.feldB, p.feldH, p.grenzen().last() / 1000, ab) {}; n++ } finally { f.weg() } }; "$n einzelne Videos liegen jetzt im Tresor." to emptyList() }
                        else { val f = Kammer.Fach(); try { CollageBau.schreiben(c, f, kante, klein, true, fps, m, ab); val (b, h) = c.masse(kante); Kammer.ablegen(f, "$stamm.mp4", wohin, b, h, c.dauer, ab) { a -> m("Die Collage kommt in den Tresor", a) }; "„$stamm“ liegt jetzt im Tresor." to emptyList() } finally { f.weg() } } } } }
                return Schlange.dazu(stamm) { m, ab -> c.felder.filterNotNull().forEach { Umkehr.sicherstellen(it, m, ab) }; val o = filmOrdner(); if (j.b("einzeln")) { val l = CollageBau.einzeln(c, o, stamm, fps, m, ab); "${l.size} einzelne Videos sind gespeichert." to l.map { it.id } } else { val z = Foto.frei(o, stamm, "mp4"); CollageBau.schreiben(c, z, kante, j.b("klein"), true, fps, m, ab); "„${z.name}“ ist gespeichert." to listOf(Bestand.dazu(z).id) } } }

            // ---------- Tresor ----------
            "tresor/anlegen" -> { val p = passwort(j); try { TresorPc.anlegen(p) } finally { p.fill('0') }; return TresorPc.stand() }
            "tresor/auf" -> { val p = passwort(j); try { TresorPc.oeffnen(p, j.s("ort").takeIf { it.isNotEmpty() }?.let { o -> (TresorPc.sicherungen() + listOfNotNull(gewaehlt)).firstOrNull { it.path == o } ?: throw Grund("Diese Sicherung gibt es nicht mehr.") }) } finally { p.fill('0') }; return TresorPc.stand() }
            "tresor/zu" -> { TresorPc.zu(); spurBild = null; spurKlein = null; return TresorPc.stand() }
            "tresor/wach" -> { TresorPc.genutzt(); return null }
            "tresor/passwort" -> { val p = passwort(j, "alt"); val n = passwort(j, "neu"); try { TresorPc.neuesPasswort(p, n) } finally { p.fill('0'); n.fill('0') }; return null }
            "tresor/liste" -> { val f = TresorPc.faecher(); return mapOf("momente" to TresorPc.momente(), "filme" to TresorPc.filmListe(), "faecher" to f.ordner.toList(), "titel" to f.ordner.mapNotNull { p -> f.titelVon(p)?.let { p to it } }.toMap(), "l" to TresorPc.liste().map { mapOf("o" to f.lage(it.id), "id" to it.id, "a" to it.art, "n" to it.name, "d" to it.datum, "b" to it.breite, "h" to it.hoehe, "l" to it.dauer, "g" to it.groesse) }) }
            "tresor/fach" -> { val p = Faecher.sauberPfad(j.s("fach")); return mapOf("fach" to when (j.s("tun")) { "neu" -> TresorPc.fachNeu(p, j.s("name")); "name" -> TresorPc.fachName(p, j.s("name")); "legen" -> { val i = ids(j).toList(); i.forEach { TresorPc.inhalt(it) }; TresorPc.ordnen { it.legen(i, p) }; p }; "bild" -> { val i = j.s("id"); if (i.isNotEmpty()) TresorPc.inhalt(i); TresorPc.ordnen { if (i.isEmpty()) it.titel -= p else it.titel[p] = i }; p }; "aufloesen" -> { TresorPc.ordnen { it.aufloesen(p) }; Faecher.drueber(p) }; else -> throw Grund("Unbekannt") }) }
            "tresor/platz" -> { val z = TresorPc.alterPlatz(j.s("fach")) ?: return mapOf("ziel" to null); tresorZiel = z.parentFile; return mapOf("ziel" to z.parentFile.path, "ort" to z.path, "online" to TresorPc.inOneDrive(z)) }
            "tresor/sicherungen" -> return (TresorPc.sicherungen() + listOfNotNull(gewaehlt)).distinct().map { TresorPc.beschreiben(it) }
            "tresor/waehlen" -> { val f = Fenster.ordnerWahl("Wo liegt die Sicherung des Tresors?") ?: return mapOf("ok" to false); val z = if (TresorPc.istSicherung(f)) f else f.listFiles { x -> x.isDirectory }?.firstOrNull { TresorPc.istSicherung(it) } ?: throw Grund("In diesem Ordner liegt keine Sicherung des Tresors."); gewaehlt = z; return TresorPc.beschreiben(z) }
            "tresor/hinein" -> { val l = dinge(j); return arbeit("In den Tresor legen") { m, ab -> val b = j.s("basis"); val na = Faecher.sauber(j.s("name").ifEmpty { b.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\') }); val orte = j.a("ids").map { it.toString() }.zip(j.a("orte").map { it.toString() }).toMap(); TresorPc.hinein(l, m, ab) { d -> orte[d.id]?.let { return@hinein Faecher.sauberPfad(it) }; if (b.isNotEmpty() && d.ordner.startsWith(b)) Faecher.sauberPfad(na + "/" + d.ordner.substring(b.length)) else na } } }
            "tresor/einsortieren" -> return arbeit("Tresor") { m, ab -> val n = TresorPc.einsortieren(m, ab); if (n > 0) "${if (n == 1) "Eine Datei ließ" else "$n Dateien ließen"} sich nicht einsortieren." else "" }
            "tresor/ziel" -> { val z = Fenster.ordnerWahl("Wohin sollen die Dateien?") ?: return mapOf("ziel" to null); tresorZiel = z; return mapOf("ziel" to z.path, "online" to TresorPc.inOneDrive(z)) }
            "tresor/heraus" -> { val l = ids(j); val z = tresorZiel?.takeIf { it.path == j.s("ziel") } ?: throw Grund("Wähle zuerst einen Ordner."); return arbeit("Aus dem Tresor holen") { m, ab -> val fa = j.s("fach").takeIf { it.isNotEmpty() }; val n = TresorPc.heraus(l, z, m, ab, fa); Arbeit.neu = n.map { it.id }; if (fa != null) "„${fa.substringAfterLast('/')}“ ist wieder da, ${n.size} Dateien in „${File(z, fa.substringAfterLast('/')).path}“." else "${n.size} von ${l.size} Dateien liegen jetzt in „${z.name}“." } }
            "tresor/loeschen" -> { TresorPc.loeschen(ids(j)); return null }

            // ---------- Update ----------
            "update/an" -> { Merk.setze("updateAn", j.b("an")); return null }
            "update/suchen" -> { val f = try { Updater.suchen() } catch (e: Throwable) { protokoll("Update: ${e.message}"); throw Grund("Piks konnte nicht nachsehen. Bist du mit dem Internet verbunden?") }; if (f != null && f.name != Updater.bereit?.name) Thread({ runCatching { Updater.laden(f) }.onFailure { protokoll("Update: ${it.message}") } }, "laden").start(); return mapOf("neu" to f?.name) }
            "update/jetzt" -> { if (Arbeit.laeuft) throw Grund("Piks rechnet gerade noch. Installiere das Update danach."); if (Updater.bereit == null || !Updater.installieren(true)) throw Grund("Das Update ist noch nicht fertig geladen."); eingespielt = true; schluss = true; return null }
            "fenster" -> { Fenster.oeffnen(adresse); return null }
            else -> throw Grund("Das kennt Piks nicht.")
        }
    }
    private var gewaehlt: File? = null; @Volatile var eingespielt = false
    companion object { const val HAPPEN = 3L shl 20 }
}

/** Angefangene Filme, jeder eine kleine Datei */
object Entwuerfe {
    private val ordner = File(Orte.daten, "filme").apply { mkdirs() }; private fun f(n: String): File { if (!Regex("[a-z0-9]{4,40}").matches(n)) throw Grund("Diesen Film gibt es nicht."); return File(ordner, "$n.json") }
    fun liste() = (ordner.listFiles { x -> x.name.endsWith(".json") } ?: emptyArray()).sortedByDescending { it.lastModified() }.mapNotNull { x -> runCatching { val j = J(Js.lies(x.readText())); val p = j.j("plan"); mapOf("name" to x.nameWithoutExtension, "titel" to j.s("titel"), "zeit" to x.lastModified(), "collage" to (p.i("collage") == 1), "vr" to p.i("vr"), "stuecke" to if (p.i("collage") == 1) p.a("felder").count { it != null } else p.a("l").size, "bild" to (if (p.i("collage") == 1) p.a("felder").firstOrNull { it != null }?.let { J(it).a("l") } else p.a("l"))?.firstOrNull()?.let { J(it).s("id") }) }.getOrNull() }
    fun lesen(n: String): Any? = Js.lies(f(n).readText())
    @Synchronized fun sichern(n: String, titel: String, plan: Any?) = f(n).sicherSchreiben(Js.text(mapOf("titel" to titel, "plan" to plan)))
    fun weg(n: String) { f(n).delete() }
}
