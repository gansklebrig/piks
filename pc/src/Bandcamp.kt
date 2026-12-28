package de.gansklebrig.piks.pc

import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Die eigene Bandcamp-Sammlung: Käufe ansehen, Lieder daraus für Filme holen, den Link zur Bandcamp-Seite teilen. Nur Gekauftes, nie etwas anderes.
 * Bandcamp hat keine offizielle Schnittstelle; benutzt werden dieselben Wege wie in Mukke (`Bandcamp.kt` in `gansklebrig/mukke`). Ändert Bandcamp seine Seite, kann das brechen.
 * Angemeldet wird im echten Browserfenster auf bandcamp.com. Piks sieht weder Passwort noch Anmeldeschlüssel: Beides bleibt im Browser, der dafür einen eigenen Ordner hat.
 */
object Bandcamp {
    class Kauf(val id: Long, val kuenstler: String, val titel: String, val album: Boolean, val seite: String, val cover: Long, val gekauft: String)
    class Lied(val id: Long, val nr: Int, val titel: String, val kuenstler: String, val dauer: Long, val strom: String, val seite: String)
    private val basis get() = System.getProperty("piks.bandcamp") ?: "https://bandcamp.com"; private val probe get() = basis != "https://bandcamp.com"   // jedes Mal fragen: Der Selbsttest setzt die Adresse erst später
    val ordner = File(Orte.daten, "Bandcamp"); private val merk = File(Orte.daten, "bandcamp.json"); private val huellen = File(Orte.daten, "bandcampbild").apply { mkdirs() }
    @Volatile private var name = ""; @Volatile private var an = false; @Volatile private var kaeufe: List<Kauf> = emptyList(); private val lieder = ConcurrentHashMap<Long, List<Lied>>(); private val netz = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL).build()

    fun laden() { runCatching { if (!merk.exists()) return; val j = J(Js.lies(merk.readText())); name = j.s("name"); an = j.b("an"); kaeufe = j.a("kaeufe").map { J(it) }.map { Kauf(it.l("id"), it.s("k"), it.s("t"), it.b("a"), it.s("s"), it.l("c"), it.s("g")) }
        for ((k, v) in j.j("lieder").m) lieder[k.toLong()] = (v as? List<*> ?: emptyList<Any?>()).map { J(it) }.map { Lied(it.l("id"), it.i("nr"), it.s("t"), it.s("k"), it.l("d"), "", it.s("s")) } }.onFailure { protokoll("Bandcamp lesen", it) } }
    /** Adressen zum Abspielen gelten nur Stunden und kommen nie auf die Platte */
    @Synchronized private fun sichern() = merk.sicherSchreiben(Js.text(mapOf("name" to name, "an" to an, "kaeufe" to kaeufe.map(::kurz), "lieder" to lieder.entries.associate { (k, l) -> k.toString() to l.map(::kurz) })))
    private fun kurz(k: Kauf) = mapOf("id" to k.id, "k" to k.kuenstler, "t" to k.titel, "a" to k.album, "s" to k.seite, "c" to k.cover, "g" to k.gekauft)
    private fun kurz(l: Lied) = mapOf("id" to l.id, "nr" to l.nr, "t" to l.titel, "k" to l.kuenstler, "d" to l.dauer, "s" to l.seite)
    fun stand() = mapOf("an" to an, "name" to name, "l" to kaeufe.map(::kurz), "da" to geholt())
    /** Geholte Lieder: Kennung der Datei → Nummer und Seite bei Bandcamp */
    fun geholt(): Map<String, Any?> = Merk.hole("bcDa", emptyMap())

    // ---------- Anmelden ----------
    fun anmelden(): Boolean { synchronized(Browser) { Browser.zu(); val b = Browser.auf("$basis/login", true)
            try { val ende = System.nanoTime() + 900_000_000_000L; while (!b.angemeldet(basis)) { if (!b.lebt || System.nanoTime() > ende) return false; Thread.sleep(700) }; Thread.sleep(500) } catch (e: java.io.IOException) { return false } finally { b.schliessen() } }
        an = true; sichern(); neu(); return true }
    fun abmelden() { synchronized(Browser) { Browser.zu(); Browser.ordner.deleteRecursively() }; an = false; name = ""; kaeufe = emptyList(); lieder.clear(); sichern() }

    // ---------- Sammlung ----------
    private fun objekt(t: String?): J = J(try { Js.lies(t ?: throw Grund("Bandcamp ist nicht erreichbar. Ist das Internet da?")) } catch (e: IllegalArgumentException) { throw Grund("Bandcamp antwortet anders als erwartet. Versuch es später noch einmal.") })
    /** Holt die Liste der Käufe neu */
    fun neu() { if (!an) throw Grund("Melde dich zuerst bei Bandcamp an."); synchronized(Browser) { val s = objekt(Browser.api("$basis/api/fan/2/collection_summary", null, basis)); val fan = s.l("fan_id"); if (fan <= 0) { an = false; sichern(); throw Grund("Die Anmeldung bei Bandcamp ist abgelaufen. Melde dich bitte neu an.") }
        val l = ArrayList<Kauf>(); val da = HashSet<Long>(); fun hol(wo: String) { var marke = "${System.currentTimeMillis() / 1000}::a::"
            for (seite in 0 until 200) { val d = objekt(Browser.api("$basis/api/fancollection/1/$wo", Js.text(mapOf("fan_id" to fan, "older_than_token" to marke, "count" to 100)), basis)); val st = d.a("items").map { J(it) }; if (st.isEmpty()) break; val vor = marke
                for (x in st) { marke = x.s("token", marke); val id = x.l("item_id"); if (id == 0L || x.s("item_title").isEmpty() || !da.add(id)) continue; val art = x.s("item_type").ifEmpty { x.s("tralbum_type") }; l += Kauf(id, x.s("band_name"), x.s("item_title"), art != "track" && art != "t", x.s("item_url"), x.l("item_art_id"), x.s("purchased").ifEmpty { x.s("added") }) }
                if (marke == vor || d.m["more_available"] == false) break } }
        hol("collection_items"); runCatching { hol("hidden_items") }; kaeufe = l; name = s.j("collection_summary").s("username"); lieder.keys.retainAll(l.map { it.id }.toSet()); sichern() } }

    private fun entschluesselt(s: String): String = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|quot|amp|lt|gt|apos|nbsp);").replace(s) { when (val e = it.groupValues[1]) { "quot" -> "\""; "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "apos" -> "'"; "nbsp" -> "\u00a0"; else -> String(Character.toChars(if (e.startsWith("#x")) e.substring(2).toInt(16) else e.substring(1).toInt())) } }
    /** Lieder eines Kaufs. Schon Bekanntes kommt ohne Netz, außer [frisch] ist gesetzt */
    fun titel(kauf: Long, frisch: Boolean = false): List<Lied> { if (!frisch) lieder[kauf]?.let { return it }; val k = kaeufe.firstOrNull { it.id == kauf } ?: throw Grund("Diesen Kauf gibt es nicht mehr."); if (!darf(k.seite)) throw Grund("Zu diesem Kauf gibt es keine Seite bei Bandcamp.")
        return synchronized(Browser) { val html = Browser.seite(k.seite) ?: throw Grund("Die Seite bei Bandcamp ließ sich nicht öffnen."); lesen(html, k).also { if (it.isEmpty()) throw Grund("Auf der Seite dieses Kaufs stehen keine Lieder."); lieder[kauf] = it; sichern() } } }
    internal fun lesen(html: String, k: Kauf): List<Lied> { val roh = Regex("data-tralbum=([\"'])(.*?)\\1", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(2) ?: throw Grund("Die Seite bei Bandcamp ließ sich nicht lesen."); val d = J(Js.lies(entschluesselt(roh))); val haus = Regex("^https?://[^/]+").find(k.seite)?.value ?: ""
        return d.a("trackinfo").map { J(it) }.mapIndexed { i, t -> val f = t.j("file"); val s = f.s("mp3-v0").ifEmpty { f.s("mp3-128") }.let { if (it.startsWith("//")) "https:$it" else it }; val link = t.s("title_link"); Lied(t.l("track_id").let { if (it == 0L) t.l("id") else it }, t.i("track_num").let { if (it == 0) i + 1 else it }, t.s("title", "Titel ${i + 1}"), t.s("artist").ifEmpty { d.s("artist").ifEmpty { k.kuenstler } }, Math.round(t.d("duration") * 1000), s, if (link.startsWith("/")) haus + link else k.seite) } }
    private fun darf(u: String) = u.startsWith("https://") || probe && u.startsWith("http://127.0.0.1:")

    // ---------- Holen ----------
    private fun laden(u: String, ziel: File, ab: () -> Boolean, fort: (Float) -> Unit) { val h = runCatching { URI(u) }.getOrNull(); if (h == null || !(h.scheme == "https" && (h.host ?: "").let { it == "bcbits.com" || it.endsWith(".bcbits.com") } || probe && h.host == "127.0.0.1")) throw Grund("Dieses Lied gibt Bandcamp nicht zum Anhören frei.")
        val r = netz.send(HttpRequest.newBuilder(h).timeout(java.time.Duration.ofMinutes(5)).build(), HttpResponse.BodyHandlers.ofInputStream()); r.body().use { e -> if (r.statusCode() != 200) throw java.io.IOException("Antwort ${r.statusCode()}"); val ganz = r.headers().firstValueAsLong("Content-Length").orElse(0); ziel.outputStream().use { a -> val b = ByteArray(1 shl 16); var n = 0L; while (true) { if (ab()) throw InterruptedException("abgebrochen"); val m = e.read(b); if (m < 0) break; a.write(b, 0, m); n += m; if (ganz > 0) fort(n.toFloat() / ganz) }; if (ganz > 0 && n != ganz) throw java.io.IOException("unvollständig") } } }
    private val holt = Any()
    /** Das Lied als Datei, wie jede andere Musik */
    fun holen(kauf: Long, id: Long, ab: () -> Boolean, fort: (Float) -> Unit): Ding = synchronized(holt) {
        geholt().entries.firstOrNull { J(it.value).l("t") == id }?.let { e -> Bestand.ding(e.key)?.takeIf { it.datei.isFile }?.let { return it } }
        fun hol(frisch: Boolean) = titel(kauf, frisch).firstOrNull { it.id == id } ?: throw Grund("Dieses Lied gehört nicht mehr zu dem Kauf.")
        var l = hol(false); var neu = false; if (l.strom.isEmpty()) { l = hol(true); neu = true }; if (l.strom.isEmpty()) throw Grund("Dieses Lied gibt Bandcamp nicht zum Anhören frei.")
        ordner.mkdirs(); val t = File(ordner, "lied.teil"); try { try { laden(l.strom, t, ab, fort) } catch (e: java.io.IOException) { if (neu) throw Grund("Das Lied kam nicht vollständig an. Ist das Internet da?"); l = hol(true); try { laden(l.strom, t, ab, fort) } catch (e: java.io.IOException) { throw Grund("Das Lied kam nicht vollständig an. Ist das Internet da?") } }   // die Adresse war abgelaufen
            val n = "${l.kuenstler} - ${l.titel}".replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex(" +"), " ").trim(' ', '-', '.').take(120).ifEmpty { "Lied $id" }; val z = Foto.frei(ordner, n, "mp3"); if (!t.renameTo(z)) throw Grund("Das Lied ließ sich nicht speichern."); val d = Bestand.dazu(z); if (d.dauer <= 0) { z.delete(); Bestand.weg(listOf(d.id)); throw Grund("Dieses Lied lässt sich nicht lesen.") }
            synchronized(Merk) { Merk.setze("bcDa", LinkedHashMap(geholt()).also { it[d.id] = mapOf("t" to l.id, "s" to l.seite, "n" to "${l.kuenstler} – ${l.titel}") }) }; return d } finally { t.delete() } }
    /** Plattenhülle, einmal geladen und dann von der Platte */
    fun huelle(c: Long): ByteArray { val f = File(huellen, "$c.jpg"); if (!f.exists()) { val t = File(huellen, "$c.${Thread.currentThread().threadId()}.teil"); try { laden(if (probe) "$basis/img/$c" else "https://f4.bcbits.com/img/a%010d_9.jpg".format(c), t, { false }) {}; t.renameTo(f) } catch (e: java.io.IOException) { throw Grund("Keine Hülle") } finally { t.delete() } }; return f.readBytes() }

    /**
     * Ein Edge oder Chrome mit eigenem Ordner, gesteuert über die Entwicklerschnittstelle auf 127.0.0.1. Unsichtbar für die Abfragen, sichtbar zum Anmelden
     * und wenn Bandcamp prüfen will, ob ein Mensch davorsitzt: Das erledigt dann der Nutzer selbst. Läuft nur, solange etwas gebraucht wird.
     */
    private class Browser(private val p: Process, port: Int, haupt: String) {
        private val nr = AtomicInteger(); private val offen = ConcurrentHashMap<Int, CompletableFuture<J>>(); private val http = HttpClient.newHttpClient()
        private val ganz = ws("ws://127.0.0.1:$port$haupt"); private val seite: WebSocket
        init { var u = ""; for (i in 0 until 60) { u = runCatching { (Js.lies(http.send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port/json/list")).build(), HttpResponse.BodyHandlers.ofString()).body()) as List<*>).map { J(it) }.first { it.s("type") == "page" }.s("webSocketDebuggerUrl") }.getOrDefault(""); if (u.isNotEmpty()) break; Thread.sleep(200) }; if (u.isEmpty()) { p.destroy(); throw Grund("Der Browser für Bandcamp ließ sich nicht öffnen.") }; seite = ws(u) }
        val lebt get() = p.isAlive && !ganz.isInputClosed
        private fun ws(u: String): WebSocket { val s = StringBuilder(); return http.newWebSocketBuilder().buildAsync(URI(u), object : WebSocket.Listener { override fun onText(w: WebSocket, t: CharSequence, ende: Boolean): java.util.concurrent.CompletionStage<*>? { s.append(t); if (ende) { val j = runCatching { J(Js.lies(s.toString())) }.getOrNull(); s.setLength(0); if (j != null && j.hat("id")) offen.remove(j.i("id"))?.complete(j) }; w.request(1); return null }
            override fun onClose(w: WebSocket, c: Int, g: String): java.util.concurrent.CompletionStage<*>? { alleAb(); return null }; override fun onError(w: WebSocket, e: Throwable) = alleAb() }).get(15, TimeUnit.SECONDS) }
        private fun alleAb() { offen.values.forEach { it.completeExceptionally(java.io.IOException("Browser zu")) }; offen.clear() }
        private fun ruf(w: WebSocket, was: String, mit: Map<String, Any?> = emptyMap(), sek: Long = 20): J { val n = nr.incrementAndGet(); val f = CompletableFuture<J>(); offen[n] = f; synchronized(w) { w.sendText(Js.text(mapOf("id" to n, "method" to was, "params" to mit)), true).get(15, TimeUnit.SECONDS) }
            return try { f.get(sek, TimeUnit.SECONDS).let { if (it.hat("error")) throw java.io.IOException(it.j("error").s("message")); it.j("result") } } catch (e: java.util.concurrent.ExecutionException) { throw java.io.IOException("Browser zu") } catch (e: java.util.concurrent.TimeoutException) { throw java.io.IOException("keine Antwort") } finally { offen.remove(n) } }
        private fun js(was: String, sek: Long = 20): Any? = ruf(seite, "Runtime.evaluate", mapOf("expression" to was, "awaitPromise" to true, "returnByValue" to true), sek).j("result").m["value"]
        /** Nur ob es die Anmeldung gibt; ihr Inhalt wird nicht angesehen */
        fun angemeldet(basis: String): Boolean = ruf(ganz, "Storage.getCookies").a("cookies").map { J(it) }.any { it.s("name") == "identity" && it.s("domain").trimStart('.').let { d -> d == URI(basis).host } }
        fun schliessen() { runCatching { ruf(ganz, "Browser.close", sek = 5) }; if (!p.waitFor(10, TimeUnit.SECONDS)) { p.descendants().forEach { it.destroy() }; p.destroy(); p.waitFor(5, TimeUnit.SECONDS) } }
        /** null = Bandcamp prüft noch, ob ein Mensch davorsitzt */
        fun html(u: String, sek: Int): String? { js("window.__alt=1"); ruf(seite, "Page.navigate", mapOf("url" to u)); val ende = System.nanoTime() + sek * 1_000_000_000L; var da = false
            while (System.nanoTime() < ende) { Thread.sleep(250); val h = runCatching { js("(function(){if(window.__alt||document.readyState!=='complete')return null;var h=document.documentElement.outerHTML;return h.indexOf('Client Challenge')>=0&&h.indexOf('_fs-ch-')>=0?'':h})()") }.getOrNull() as? String ?: continue; if (h.isNotEmpty()) return h; da = true }
            if (!da) throw java.io.IOException("Seite kam nicht"); return null }
        fun api(u: String, json: String?, basis: String): String? { if (js("location.origin") != basis) html("$basis/robots.txt", 30) ?: return null
            return js("fetch(${Js.text(u)},${if (json != null) "{method:'POST',credentials:'include',headers:{'Content-Type':'application/json'},body:${Js.text(json)}}" else "{credentials:'include'}"}).then(r=>r.text())", 60) as? String }

        companion object {
            val ordner = File(Orte.daten, "bandcamp-browser"); private var jetzt: Browser? = null; @Volatile private var zuletzt = 0L
            fun auf(u: String, sichtbar: Boolean): Browser { val b = Fenster.browser() ?: throw Grund("Dafür braucht Piks Microsoft Edge oder Google Chrome."); ordner.mkdirs(); val merk = File(ordner, "DevToolsActivePort"); merk.delete()
                val p = ProcessBuilder(listOf(b) + (if (sichtbar && (windows || System.getenv("DISPLAY") != null)) listOf("--app=$u", "--window-size=560,860") else listOf("--headless=new", "--blink-settings=imagesEnabled=false", "--mute-audio", u.ifEmpty { "about:blank" })) + listOf("--remote-debugging-port=0", "--user-data-dir=${ordner.path}", "--no-first-run", "--no-default-browser-check", "--disable-sync", "--disable-extensions", "--disable-background-mode", "--disk-cache-size=30000000") + if (windows) emptyList() else listOf("--no-sandbox")).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start(); Ff.merken(p)
                for (i in 0 until 150) { val z = runCatching { merk.readLines() }.getOrNull(); if (z != null && z.size >= 2) return Browser(p, z[0].toInt(), z[1]); if (!p.isAlive) break; Thread.sleep(200) }; p.destroy(); throw Grund("Der Browser für Bandcamp ließ sich nicht öffnen.") }
            fun zu() = synchronized(this) { jetzt?.schliessen(); jetzt = null }
            private fun still(): Browser { zuletzt = System.nanoTime(); jetzt?.takeIf { it.lebt }?.let { return it }; zu(); return auf("", false).also { b -> jetzt = b; Thread({ while (System.nanoTime() - zuletzt < 60_000_000_000L) Thread.sleep(2000); synchronized(this) { if (jetzt === b && System.nanoTime() - zuletzt > 60_000_000_000L) zu() } }, "bandcamp").apply { isDaemon = true; start() } } }
            private fun <T> mit(tun: (Browser) -> T): T = try { tun(still()) } catch (e: java.io.IOException) { protokoll("Bandcamp-Browser: ${e.message}"); zu(); try { tun(still()) } catch (e: java.io.IOException) { throw Grund("Bandcamp ist nicht erreichbar. Ist das Internet da?") } }
            fun api(u: String, json: String?, basis: String): String? = mit { it.api(u, json, basis) } ?: selbst("$basis/robots.txt").let { mit { it.api(u, json, basis) } }
            fun seite(u: String): String? = mit { it.html(u, 25) } ?: selbst(u)
            /** Bandcamp will einen Menschen sehen: Fenster zeigen und warten, bis der Nutzer durch ist */
            private fun selbst(u: String): String { zu(); val b = auf(u, true); try { val ende = System.nanoTime() + 180_000_000_000L; while (b.lebt && System.nanoTime() < ende) b.html(u, 60)?.let { return it } } catch (e: java.io.IOException) { } finally { b.schliessen() }; throw Grund("Bandcamp hat die Anfrage nicht durchgelassen. Versuch es später noch einmal.") }
        }
    }
    fun ende() = synchronized(Browser) { Browser.zu() }
}
