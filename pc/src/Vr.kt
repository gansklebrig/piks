package de.gansklebrig.piks.pc

import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * VR-Raum: Rund um den Zuschauer hängen flache Leinwände, jede ist ein Feld einer [Collage]. Heraus kommt ein 360°-Video (gleichwinklig, 2:1), das VR-Spieler auf eine Kugel legen.
 * Hinter den Leinwänden ist es dunkel, jede wirft ihr eigenes Licht in den Raum.
 */
object Vr {
    val ZAHLEN = listOf(6, 8, 12); /** 180°: alles vor dem Zuschauer, das Bild ist quadratisch. Die Zahl der Leinwände sagt, welche Art es ist */ val HALB = listOf(5, 7, 9); fun halb(n: Int) = n in HALB; private fun bogen(halb: Boolean) = if (halb) PI else 2 * PI
    /** Blickrichtung zur Mitte (Grad, rechts und oben positiv), Breite und Höhe als Winkel */
    class Wand(val gier: Double, val nick: Double, val breit: Double, val hoch: Double) { val tb = tan(breit * PI / 360); val th = tan(hoch * PI / 360) }
    private fun wand(gier: Double, nick: Double, breit: Double, v: Double, hoechstens: Double = 80.0): Wand { val tb = min(tan(breit * PI / 360), tan(hoechstens * PI / 360) * v); return Wand(gier, nick, atan(tb) * 360 / PI, atan(tb / v) * 360 / PI) }
    /** Nummer 0 hängt vorn und ist die größte, eine hängt immer genau hinten. [v] = Breite durch Höhe einer Leinwand */
    fun waende(n: Int, v: Double): List<Wand> {
        if (halb(n)) { if (v < .9) { val eins = 170 / (n + .35); val r = arrayListOf(wand(0.0, 0.0, eins * 1.35 * .9, v)); for (i in 0 until n / 2) for (s in listOf(-1, 1)) r += wand(s * (eins * 1.35 / 2 + eins * (i + .5)), 0.0, eins * .9, v); return r }
            val q = v < 1.2; val r = arrayListOf(wand(0.0, 0.0, if (q) 52.0 else 76.0, v, 54.0)); for (g in if (q) listOf(-54.0, 54.0) else listOf(-62.0, 62.0)) r += wand(g, 0.0, if (q) 44.0 else 40.0, v, 44.0)
            for (k in if (n == 5) listOf(1) else listOf(1, -1)) { if (n == 9) for (g in listOf(0.0, -52.0, 52.0)) r += wand(g, k * (if (q) 47.0 else 45.0), if (q) 26.0 else 29.0, v, if (v < 1.5) 20.0 else 28.0) else for (g in listOf(-35.0, 35.0)) r += wand(g, k * (if (q) 47.0 else 43.0), if (q) 32.0 else 40.0, v, 28.0) }; return r }
        if (v < 1.2) { val eins = 360 / (n + .35); val r = ArrayList<Wand>(); r += wand(0.0, 0.0, eins * 1.35 * .9, v); var g = eins * 1.35 / 2; for (i in 1 until n) { r += wand(if (g + eins / 2 > 180.01) g + eins / 2 - 360 else g + eins / 2, 0.0, eins * .9, v); g += eins }; return r.take(1) + r.drop(1).sortedBy { abs(it.gier) } }
        val r = arrayListOf(wand(0.0, 0.0, 76.0, v, 56.0)); for (g in listOf(-68.0, 68.0, -121.0, 121.0, 180.0)) r += wand(g, 0.0, 48.0, v, 48.0)
        if (n == 8) for (g in listOf(-40.0, 40.0)) r += wand(g, 43.0, 46.0, v, 30.0)
        if (n == 12) for (k in listOf(43.0, -43.0)) for (g in listOf(0.0, -72.0, 72.0)) r += wand(g, k, 42.0, v, 30.0)
        return r }
    /** Echte Tiefe: jedes Auge bekommt sein eigenes Bild, 360° übereinander, 180° nebeneinander (linkes Auge oben bzw. links). [stufe] 1 natürlich, 2 stark. Abstand in Metern; die Größe einer Leinwand als Winkel bleibt gleich */
    fun abstand(l: List<Wand>, stufe: Int) = l.map { w -> (if (w === l[0]) 1.8 else if (abs(w.nick) > 20) 3.6 else if (abs(w.gier) > 150) 3.2 else 2.5) * (if (stufe == 2) .6 else 1.0) }
    /** Halber Augenabstand in Metern */ const val AUGE = .0315
    /** Art und Anordnung am Ende des Dateinamens, daran erkennen die VR-Spieler sie */
    fun kennung(c: Collage) = (if (c.tiefe == 0) "MONO" else if (halb(c.vr)) "LR" else "TB") + "_" + (if (halb(c.vr)) 180 else 360)
    /** Größer kann heute keine Grafikkarte abspielen */
    fun hoechstens(c: Collage) = if (c.tiefe == 0) (if (halb(c.vr)) 5760 else 7680) else if (halb(c.vr)) 4096 else 5760
    /** Bildpunkte einer Leinwand, so fein wie das 360°-Bild in ihrer Mitte */
    fun punkte(w: Wand, breite: Int, halb: Boolean): IntArray { val je = breite / bogen(halb); fun g(x: Double) = max(64, (x / 2).toInt() * 2)
        return intArrayOf(g(2 * w.tb * je), g(2 * w.th * je)) }
    /** Für die Ansicht beim Bearbeiten: der Raum flach ausgerollt, 10 Punkte je Grad; die hintere Leinwand liegt rechts am Rand. Breite, Höhe, Felder */
    fun schau(n: Int, v: Double): Triple<Int, Int, List<IntArray>> { val l = waende(n, v); fun halb(w: Wand) = w.breit / 2 / cos(w.nick * PI / 180)
        val links = if (halb(n)) -90.0 else -180 + halb(l.first { abs(it.gier) > 179 }) + 3; val oben = l.maxOf { it.nick + it.hoch / 2 } + 4
        return Triple(if (halb(n)) 1800 else 3600, (oben * 20).toInt(), l.map { w -> intArrayOf(((w.gier - halb(w) - links) * 10).toInt(), ((oben - w.nick - w.hoch / 2) * 10).toInt(), (halb(w) * 20).toInt(), (w.hoch * 10).toInt()) }) }

    /** Woher jeder Bildpunkt einer Ebene kommt: [wo] = Platz in der Ebene des Bogens (-1 = Raum), [fx]/[fy] = Anteil des nächsten Punkts, [deck] = wie sehr ihn die Leinwand deckt, [rahmen] = Rahmen statt Bild */
    private class Karte(val w: Int, val h: Int) { val wo = IntArray(w * h) { -1 }; val fx = ByteArray(w * h); val fy = ByteArray(w * h); val deck = ByteArray(w * h); val rahmen = java.util.BitSet(w * h) }
    private fun karte(w: Int, h: Int, teiler: Int, l: List<Wand>, orte: List<IntArray>, bogen: Int, rund: Boolean, gold: Boolean, weit: Double, /** Versatz des Auges nach rechts, in Metern */ auge: Double, fern: List<Double>, lager: java.util.concurrent.ExecutorService): Karte { val k = Karte(w, h); val sp = l.map { s -> val g = s.gier * PI / 180; val n = s.nick * PI / 180; doubleArrayOf(sin(g), cos(g), sin(n), cos(n)) }; val nah = l.indices.sortedBy { fern[it] }; val rahmen = java.util.concurrent.ConcurrentLinkedQueue<Int>(); val sl = DoubleArray(w) { sin(((it + .5) / w - .5) * weit) }; val cl = DoubleArray(w) { cos(((it + .5) / w - .5) * weit) }
        lager.invokeAll((0 until h).map { y -> Callable { val b = (.5 - (y + .5) / h) * PI; val sb = sin(b); val cb = cos(b); val kante = PI / h   // ein Bildpunkt als Winkel
            for (x in 0 until w) { val dx = cb * sl[x]; val dz = cb * cl[x]
                // Die Augen drehen sich mit dem Kopf: in jede Richtung stehen sie quer zum Blick
                val ex = auge * cl[x]; val ez = -auge * sl[x]
                for (i in nah) { val s = sp[i]; val p = l[i]; val a0 = dx * s[1] - dz * s[0]; val t0 = dx * s[0] + dz * s[1]; val z = t0 * s[3] + sb * s[2]; if (z <= .05) continue
                    val ea = ex * s[1] - ez * s[0]; val et = ex * s[0] + ez * s[1]; val weg = (fern[i] - et * s[3]) / z; val u = (ea + weg * a0) / fern[i]; val v = (weg * (sb * s[3] - t0 * s[2]) - et * s[2]) / fern[i]
                    // Abstand zum Rand in der Ebene der Leinwand, innen positiv
                    val ecke = if (rund) min(p.tb, p.th) * .09 else 0.0; val ux = abs(u) - (p.tb - ecke); val vy = abs(v) - (p.th - ecke); val innen = ecke - (if (ux > 0 && vy > 0) hypot(ux, vy) else max(ux, vy)); val fein = kante / z * 1.1; val dick = if (gold) min(p.tb, p.th) * .014 else 0.0; if (innen <= -fein / 2 - dick) continue
                    val q = y * w + x; val o = orte[i]; val pw = o[2] / teiler; val ph = o[3] / teiler; val sx = ((u / p.tb + 1) / 2 * pw - .5).coerceIn(0.0, pw - 1.001); val sy = ((1 - v / p.th) / 2 * ph - .5).coerceIn(0.0, ph - 1.001); val ix = sx.toInt(); val iy = sy.toInt()
                    k.wo[q] = (o[1] / teiler + iy) * bogen + o[0] / teiler + ix; k.fx[q] = ((sx - ix) * 255).toInt().toByte(); k.fy[q] = ((sy - iy) * 255).toInt().toByte(); k.deck[q] = (((innen + dick) / fein + .5).coerceIn(0.0, 1.0) * 255).toInt().toByte(); if (gold && innen < 0) rahmen += q; break } } } }).forEach { it.get() }
        rahmen.forEach { k.rahmen.set(it) }; return k }

    fun schreiben(c: Collage, ziel: File, breite: Int, genau: Boolean, fps: Int, melde: (String, Float) -> Unit, ab: () -> Boolean) {
        if (c.geheim) throw Grund("VR-Filme gehen nicht mit Aufnahmen aus dem Tresor, weil die Brille eine offene Datei braucht. Hol sie vorher heraus."); val filme = (0 until c.zahl).map { c.film(it) }; val da = filme.indices.filter { filme[it] != null }; if (da.isEmpty()) throw Grund("Auf den Leinwänden ist noch nichts.")
        val halb = halb(c.vr); val weit = bogen(halb); val w = breite / 64 * 64; val h = if (halb) w else w / 2; val raum = c.tiefe > 0; val neben = raum && halb; val gw = if (neben) w * 2 else w; val gh = if (raum && !halb) h * 2 else h; val gesamt = c.dauer * 1000; val n = Math.round(gesamt / 1e6 * fps); val alle = c.waende(); val waende = da.map { alle[it] }; val masse = waende.map { punkte(it, w, halb) }; val teile = ArrayList<File>(); fun neu(e: String) = File.createTempFile("raum", e, Orte.temp).also { teile += it }
        val mitte = File(ziel.absoluteFile.parentFile, ziel.name + ".teil.mp4"); val wav = Platte(neu(".wav")); val log = neu(".txt"); val leselog = neu(".txt"); val kerne = Runtime.getRuntime().availableProcessors(); val lager = Executors.newFixedThreadPool(kerne) { r -> Thread(r, "vr").apply { isDaemon = true } }; val anteil = .6f; var lesen: Rohr? = null; var schreiben: Rohr? = null; var ende = false
        try {
            val quellen = da.mapIndexed { k, i -> val p = filme[i]!!; p.feldB = masse[k][0]; p.feldH = masse[k][1]; val f = neu(".mp4"); f.delete(); FilmBau.schreiben(p, f, w, false, genau, ab, fps, stumm = true) { _, x -> melde("Leinwand ${k + 1} von ${da.size}", (k + max(0f, x)) / da.size * anteil) }; f }
            melde("Der Ton wird gemischt", -1f); val mitTon = CollageBau.ton(c, filme, gesamt, wav, ab)
            // Alle Leinwände untereinander auf einem Bogen, den ffmpeg Bild für Bild liefert
            val bb = masse.maxOf { it[0] }; var y = 0; val orte = masse.map { m -> intArrayOf(0, y, m[0], m[1]).also { y += m[1] } }; val bh = y; melde("Der Raum wird aufgebaut", -1f)
            val fern = abstand(alle, c.tiefe).let { l -> da.map { l[it] } }; val augen = (if (raum) listOf(-AUGE, AUGE) else listOf(0.0)).map { x -> karte(w, h, 1, waende, orte, bb, c.rund, c.rand == 2, weit, x, fern, lager) to karte(w / 2, h / 2, 2, waende, orte, bb / 2, c.rund, c.rand == 2, weit, x, fern, lager) }; val licht = Licht(w, h, waende, weit, lager)
            val f = quellen.indices.joinToString("") { "[$it:v]setpts=PTS-STARTPTS,fps=$fps,tpad=stop=-1:stop_mode=clone,format=yuv420p" + (if (quellen.size == 1) "" else ",pad=$bb:${masse[it][1]}") + "[v$it];" } + (if (quellen.size == 1) "[v0]null[a]" else quellen.indices.joinToString("") { "[v$it]" } + "vstack=inputs=${quellen.size}[a]")
            val kodierer = ArrayList<List<String>>(); val h265 = gw > 4096 || genau; if (genau) Karte0.fuer(gw, gh)?.let { kodierer += it + listOf("-pix_fmt", "nv12") }; kodierer += (if (!genau) listOf("-c:v", "libx264", "-preset", "ultrafast", "-crf", "24", "-g", "15") else if (h265) listOf("-c:v", "libx265", "-preset", "fast", "-crf", "20", "-tag:v", "hvc1", "-x265-params", "log-level=error") else listOf("-c:v", "libx264", "-preset", "medium", "-crf", "18")) + listOf("-pix_fmt", "yuv420p")
            for ((versuch, kod) in kodierer.withIndex()) try {
                val sek = gesamt / 1e6; val t0 = System.nanoTime(); val ly = gw * gh; val lc = ly / 4; val gross = ly + 2 * lc; val by = bb * bh; val bc = by / 4; val bogen = by + 2 * bc; ende = false; licht.neu()
                val le = Rohr.auf(leselog) { u -> listOf(Ff.ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-y") + quellen.flatMap { listOf("-i", it.path) } + listOf("-filter_complex", f, "-map", "[a]", "-frames:v", "$n", "-f", "rawvideo", "-pix_fmt", "yuv420p", u) }; lesen = le
                val sc = Rohr.auf(log) { u -> listOf(Ff.ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-f", "rawvideo", "-pix_fmt", "yuv420p", "-color_range", "tv", "-s", "${gw}x$gh", "-r", "$fps", "-i", u) + (if (mitTon) listOf("-i", wav.lesen) else emptyList()) + listOf("-map", "0:v", "-vf", (if (c.weich) "fade=t=in:st=0:d=0.3,fade=t=out:st=${dez(max(0.0, sek - .5))}:d=0.5," else "") + "setparams=range=tv:color_primaries=bt709:color_trc=bt709:colorspace=bt709") + kod + (if (mitTon) listOf("-map", "1:a", "-c:a", "aac", "-b:a", "256k") else emptyList()) + listOf("-r", "$fps", "-video_track_timescale", "${fps * 512}", "-movflags", "-faststart", mitte.path) }; schreiben = sc
                val voll = ArrayBlockingQueue<ByteArray>(2); val leer = ArrayBlockingQueue<ByteArray>(4); repeat(3) { leer += ByteArray(bogen) }; val raus = ArrayBlockingQueue<ByteArray>(2); val frei = ArrayBlockingQueue<ByteArray>(4); repeat(3) { frei += ByteArray(gross) }; val fehler = java.util.concurrent.atomic.AtomicReference<Throwable>()
                fun <T> ArrayBlockingQueue<T>.hol(): T { while (true) { poll(100, TimeUnit.MILLISECONDS)?.let { return it }; fehler.get()?.let { throw it }; if (ende || ab()) throw InterruptedException("abgebrochen") } }; fun <T> ArrayBlockingQueue<T>.gib(x: T) { while (!offer(x, 100, TimeUnit.MILLISECONDS)) { fehler.get()?.let { throw it }; if (ende || ab()) throw InterruptedException("abgebrochen") } }
                val rein = Thread({ try { val roh = Rohr.bilder(bogen); for (i in 0 until n) { val b = leer.hol(); if (!le.lies(roh)) throw IllegalStateException("Leinwände lesen, Bild $i von $n: " + leselog.readText().take(600)); roh.get(b); voll.gib(b) } } catch (e: Throwable) { fehler.compareAndSet(null, e) } }, "vr-lesen").apply { isDaemon = true; start() }
                val weg = Thread({ try { val roh = Rohr.bilder(gross); for (i in 0 until n) { val b = raus.hol(); roh.clear(); roh.put(b); roh.flip(); sc.schreib(roh); frei.gib(b) }; sc.close() } catch (e: Throwable) { fehler.compareAndSet(null, e) } }, "vr-schreiben").apply { isDaemon = true; start() }
                val streifen = max(1, kerne * 2); val gy = farbe(0xC9A24A)
                for (i in 0 until n) { if (ab()) throw InterruptedException("abgebrochen"); val q = voll.hol(); val z = frei.hol(); licht.messen(q, bb, by, bc, orte)
                    lager.invokeAll((0 until streifen).map { s -> Callable { val a = h / 2 * s / streifen; val e = h / 2 * (s + 1) / streifen; for ((nr, k) in augen.withIndex()) { val ab1 = if (nr == 0) 0 else if (neben) w else w * h; val ab2 = if (nr == 0) 0 else if (neben) w / 2 else w * h / 4; malen(k.first, q, 0, bb, z, ab1, gw, a * 2, e * 2, licht.y, licht, 16, gy[0]); malen(k.second, q, by, bb / 2, z, ly + ab2, gw / 2, a, e, licht.u, licht, 128, gy[1]); malen(k.second, q, by + bc, bb / 2, z, ly + lc + ab2, gw / 2, a, e, licht.v, licht, 128, gy[2]) } } }).forEach { it.get() }
                    leer.gib(q); raus.gib(z); if (i % 5 == 0L) { val x = (i + 1f) / n; val s = (System.nanoTime() - t0) / 1e9; val noch = s / x * (1 - x); melde((if (genau) "Der VR-Raum wird gerechnet" + (if (kodierer.size > versuch + 1) ", mit Grafikkarte" else ", ohne Grafikkarte") else "Vorschau wird gerechnet") + if (genau && s > 8 && noch >= 5) ", noch etwa " + (if (noch < 90) "${(noch / 5).toInt() * 5 + 5} Sekunden" else "${Math.round(noch / 60)} Minuten") else "", anteil + (1 - anteil) * x) } }
                while (weg.isAlive) { weg.join(200); fehler.get()?.let { throw it }; if (ab()) throw InterruptedException("abgebrochen") }; fehler.get()?.let { throw it }; while (!sc.p.waitFor(100, TimeUnit.MILLISECONDS)) if (ab()) throw InterruptedException("abgebrochen"); if (sc.p.exitValue() != 0) throw IllegalStateException("VR kodieren: " + log.readText().take(800)); val bilder = Ff.bilder(mitte); if (bilder != n) throw IllegalStateException("VR: $bilder statt $n Bilder. " + log.readText().take(600))
                protokoll("VR ${gw}x$gh, $n Bilder in ${dez((System.nanoTime() - t0) / 1e9, 1)} s, ${if (kodierer.size > versuch + 1) "Grafikkarte" else "Prozessor"}"); break
            } catch (e: InterruptedException) { throw e } catch (e: Throwable) { ende = true; lesen?.let { it.close(); it.p.destroyForcibly().waitFor(5, TimeUnit.SECONDS) }; schreiben?.let { it.close(); it.p.destroyForcibly().waitFor(5, TimeUnit.SECONDS) }; protokoll("VR, Weg ${versuch + 1}: " + log.readText().take(600), e); if (e is OutOfMemoryError) throw Grund("Für diese Größe reicht der Arbeitsspeicher nicht. Nimm eine Stufe kleiner."); if (versuch == kodierer.size - 1) throw e }
            kugel(mitte, if (halb) w else 0, if (!raum) "" else if (neben) "left-right" else "top-bottom"); if (ziel.exists()) ziel.delete(); if (!mitte.renameTo(ziel)) throw Grund("Der VR-Film ließ sich nicht speichern.")
        } finally { ende = true; lesen?.let { it.close(); if (it.p.isAlive) it.p.destroyForcibly() }; schreiben?.let { it.close(); if (it.p.isAlive) it.p.destroyForcibly().waitFor(5, TimeUnit.SECONDS) }; lager.shutdownNow(); teile.forEach { it.delete() }; mitte.delete() }
    }
    /** Für so große Bilder braucht es H.265, und in der Brille sieht man jede Unschärfe: etwas mehr Daten als sonst */
    private object Karte0 { fun fuer(w: Int, h: Int): List<String>? = de.gansklebrig.piks.pc.Karte.fuer(w, h, true)?.let { l -> l.mapIndexed { i, x -> if (i > 0 && l[i - 1] == "-cq") "21" else x } } }
    private fun farbe(rgb: Int): IntArray { val r = rgb shr 16 and 255; val g = rgb shr 8 and 255; val b = rgb and 255; val y = .2126 * r + .7152 * g + .0722 * b; return intArrayOf(Math.round(16 + y * 219 / 255).toInt(), Math.round(128 + (b - y) / 1.8556 * 224 / 255).toInt(), Math.round(128 + (r - y) / 1.5748 * 224 / 255).toInt()) }
    private fun malen(k: Karte, q: ByteArray, qv: Int, bogen: Int, z: ByteArray, zv: Int, zeile: Int, von: Int, bis: Int, raum: FloatArray, li: Licht, null0: Int, rahmen: Int) { val w = k.w; val lb = li.w; val lh = li.h; val fx = lb.toFloat() / w; val fy = lh.toFloat() / k.h; var saat = von * 7919 + 1
        for (y in von until bis) { val gy = ((y + .5f) * fy - .5f).coerceIn(0f, lh - 1.001f); val iy = gy.toInt(); val ay = gy - iy; var p = y * w; val zo = zv + y * zeile - p; for (x in 0 until w) { val deck = k.deck[p].toInt() and 255; var r = 0
                if (deck > 0) { if (k.rahmen.get(p)) r = rahmen else { val o = qv + k.wo[p]; val a = k.fx[p].toInt() and 255; val b = k.fy[p].toInt() and 255; val o1 = (q[o].toInt() and 255) * (255 - a) + (q[o + 1].toInt() and 255) * a; val u = (q[o + bogen].toInt() and 255) * (255 - a) + (q[o + bogen + 1].toInt() and 255) * a; r = (o1 * (255 - b) + u * b + 32512) / 65025 } }
                if (deck < 255) { val gx0 = (x + .5f) * fx - .5f; val gx = if (gx0 >= 0) gx0 else if (li.rund) gx0 + lb else 0f; val ix = gx.toInt().coerceAtMost(lb - 1); val ax = gx - ix; val jx = if (ix + 1 < lb) ix + 1 else if (li.rund) 0 else ix; val m = iy * lb; val t = (raum[m + ix] * (1 - ax) + raum[m + jx] * ax) * (1 - ay) + (raum[m + lb + ix] * (1 - ax) + raum[m + lb + jx] * ax) * ay
                    saat = saat * 1103515245 + 12345; val g = (null0 + t + (saat ushr 16 and 255) / 256f).toInt(); r = if (deck == 0) g else (r * deck + g * (255 - deck) + 127) / 255 }   // feines Rauschen gegen Stufen im Dunkeln
                z[zo + p] = r.toByte(); p++ } } }
    /** Das Licht, das die Leinwände in den Raum werfen: je Leinwand eine gemittelte Farbe, träge, damit harte Schnitte nicht blitzen */
    private class Licht(breite: Int, hoehe: Int, l: List<Wand>, weit: Double, lager: java.util.concurrent.ExecutorService) { val rund = weit > 4; val w = min(256, breite / 16); val h = if (rund) w / 2 else w; val y = FloatArray(w * h); val u = FloatArray(w * h); val v = FloatArray(w * h); private val stark = Array(l.size) { FloatArray(w * h) }; private val mittel = Array(l.size) { FloatArray(3) }; private var erstes = true
        init { lager.invokeAll(l.indices.map { i -> Callable { val s = l[i]; val g = s.gier * PI / 180; val n = s.nick * PI / 180; for (b in 0 until h) { val lat = (.5 - (b + .5) / h) * PI; for (a in 0 until w) { val lon = ((a + .5) / w - .5) * weit; val dx = cos(lat) * sin(lon); val dz = cos(lat) * cos(lon); val dy = sin(lat); val x = dx * cos(g) - dz * sin(g); val t = dx * sin(g) + dz * cos(g); val z = t * cos(n) + dy * sin(n); val o = dy * cos(n) - t * sin(n)
                // Winkel bis zum Rand der Leinwand
                val wx = max(0.0, abs(Math.atan2(x, max(z, hypot(x, z) * .0001).let { if (z < 0) z else it })) * 180 / PI - s.breit / 2); val wy = max(0.0, abs(Math.asin(o.coerceIn(-1.0, 1.0))) * 180 / PI - s.hoch / 2); stark[i][b * w + a] = (.34 * exp(-hypot(wx, wy) / 13)).toFloat() } } } }).forEach { it.get() } }
        fun neu() { erstes = true }
        fun messen(q: ByteArray, bogen: Int, by: Int, bc: Int, orte: List<IntArray>) { for ((i, o) in orte.withIndex()) { val s = LongArray(3); var n = 0; val sx = max(2, o[2] / 24); val sy = max(2, o[3] / 16); var yy = o[1] + sy / 2; while (yy < o[1] + o[3]) { var xx = sx / 2; while (xx < o[2]) { s[0] += (q[yy * bogen + xx].toInt() and 255).toLong(); val c = yy / 2 * (bogen / 2) + xx / 2; s[1] += (q[by + c].toInt() and 255).toLong(); s[2] += (q[by + bc + c].toInt() and 255).toLong(); n++; xx += sx }; yy += sy }
                for (k in 0..2) { val x = s[k].toFloat() / n - (if (k == 0) 16 else 128); mittel[i][k] = if (erstes) x else mittel[i][k] * .82f + x * .18f } }; erstes = false
            java.util.Arrays.fill(y, 2f); java.util.Arrays.fill(u, 0f); java.util.Arrays.fill(v, 0f); for (i in orte.indices) { val t = stark[i]; val m = mittel[i]; for (p in t.indices) { val g = t[p]; y[p] += g * m[0]; u[p] += g * m[1]; v[p] += g * m[2] } } } }

    /** Schreibt in die Bildspur, dass dies ein 360°-Video ist (Spherical Video V1). Das Verzeichnis der Datei muss hinten liegen, dann verschiebt sich nichts. */
    fun kugel(f: File, /** Breite bei 180° */ b: Int = 0, augen: String = "") { val teil = (if (augen.isEmpty()) "" else "<GSpherical:StereoMode>$augen</GSpherical:StereoMode>") + if (b == 0) "" else listOf("CroppedAreaImageWidthPixels" to b, "CroppedAreaImageHeightPixels" to b, "FullPanoWidthPixels" to 2 * b, "FullPanoHeightPixels" to b, "CroppedAreaLeftPixels" to b / 2, "CroppedAreaTopPixels" to 0).joinToString("") { (k, v) -> "<GSpherical:$k>$v</GSpherical:$k>" }; val xml = "<?xml version=\"1.0\"?><rdf:SphericalVideo xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\" xmlns:GSpherical=\"http://ns.google.com/videos/1.0/spherical/\"><GSpherical:Spherical>true</GSpherical:Spherical><GSpherical:Stitched>true</GSpherical:Stitched><GSpherical:StitchingSoftware>Piks</GSpherical:StitchingSoftware><GSpherical:ProjectionType>equirectangular</GSpherical:ProjectionType>$teil</rdf:SphericalVideo>".toByteArray()
        val id = "ffcc8263f8554a938814587a02521fdd".chunked(2).map { it.toInt(16).toByte() }.toByteArray(); val neu = ByteBuffer.allocate(8 + 16 + xml.size).putInt(24 + xml.size).put("uuid".toByteArray()).put(id).put(xml).array()
        java.io.RandomAccessFile(f, "rw").use { r -> var p = 0L; val kopf = ByteArray(8); while (p < r.length()) { r.seek(p); r.readFully(kopf); val b = ByteBuffer.wrap(kopf); var g = b.getInt(0).toLong() and 0xFFFFFFFFL; if (g == 1L) g = r.readLong() else if (g == 0L) g = r.length() - p; val art = String(kopf, 4, 4, Charsets.ISO_8859_1); if (g < 8) return
                if (art == "moov") { if (p + g != r.length()) { protokoll("VR: Verzeichnis liegt nicht hinten"); return }; val m = ByteArray(g.toInt()); r.seek(p); r.readFully(m); val mb = ByteBuffer.wrap(m); var t = 8; while (t + 8 <= m.size) { val l = mb.getInt(t); if (l < 8) return; if (String(m, t + 4, 4, Charsets.ISO_8859_1) == "trak" && String(m, t, l, Charsets.ISO_8859_1).contains("vmhd")) { mb.putInt(0, m.size + neu.size); mb.putInt(t, l + neu.size); r.seek(p); r.write(m, 0, t + l); r.write(neu); r.write(m, t + l, m.size - t - l); return }; t += l }; return }; p += g } } }
}
