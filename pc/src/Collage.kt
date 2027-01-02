package de.gansklebrig.piks.pc

import de.gansklebrig.piks.AutoSchnitt
import de.gansklebrig.piks.Felder
import de.gansklebrig.piks.Takt
import de.gansklebrig.piks.Wirkung
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/** Geteiltes Bild oder kleines Fenster. Jedes Feld ist ein eigener [Plan] mit allem, was ein Film kann; Musik, Länge und Rand gelten für alle. Dieselbe Rechnung wie `FeldPlan` am Handy. */
class Collage {
    var art = 5; var format = 0; /** 0 ohne Rand, 1 schwarz, 2 Gold */ var rand = 1; var rund = false; var weich = true
    /** VR-Raum statt flachem Bild: so viele Leinwände rundum (siehe [Vr]), 0 = keiner; [format] ist dann die Form der Leinwände */ var vr = 0; /** echte Tiefe im VR-Raum: 0 flach, 1 natürlich, 2 stark */ var tiefe = 0
    val felder = arrayOfNulls<Plan>(HOECHSTENS); var musik: Ding? = null; var musikAb = 0L; var musikLaut = .8f; /** wie laut der Originalton jedes Felds ist */ val laut = FloatArray(HOECHSTENS); var lang = 15_000L
    /** Kleines Fenster: Mitte, Größe, Form (0 wie das Video, 1 Quadrat, 2 Kreis), sichtbar von/bis (ms, bis 0 = Ende) */
    var px = .78f; var py = .76f; var pb = .32f; var form = 0; var pAb = 0L; var pBis = 0L
    val zahl get() = if (vr > 0) vr else Felder.zahl(art); val fenster get() = vr == 0 && art == Felder.FENSTER; fun waende() = Plan().also { it.format = format }.masse(1920).let { (a, b) -> Vr.waende(vr, a.toDouble() / b) }
    private val imTakt get() = (0 until zahl).firstNotNullOfOrNull { i -> felder[i]?.takeIf { it.getaktet } }
    val dauer get() = imTakt?.let { it.grenzen().last() / 1000 } ?: lang
    val musikStart get() = imTakt?.let { it.musikAbUs / 1000 } ?: musikAb
    /** Im Takt geschnitten läuft das kleine Fenster mit der Musik, sonst beginnt es, wenn es erscheint (ms) */
    val schub get() = if (fenster && felder[1]?.getaktet != true) pAb else 0L
    /** Etwas darin kommt aus dem Tresor, siehe [Plan.geheim] */
    val geheim: Boolean get() = felder.any { it?.geheim == true } || musik?.geheim == true
    fun masse(kante: Int) = if (vr > 0) kante to (if (Vr.halb(vr)) kante else kante / 2) else Plan().also { it.format = format }.masse(kante)
    private fun fensterForm(): Float = if (form > 0) 1f else felder[1]?.l?.firstOrNull()?.d?.let { if (it.breite > 0 && it.hoehe > 0) (it.breite.toFloat() / it.hoehe).coerceIn(.45f, 2.2f) else 1f } ?: 1f
    /** links, oben, Breite, Höhe je Feld */
    fun orte(w: Int, h: Int): List<IntArray> = if (vr > 0) waende().map { Vr.punkte(it, w * 3, Vr.halb(vr)).let { p -> intArrayOf(0, 0, p[0], p[1]) } } else if (fenster) listOf(intArrayOf(0, 0, w, h), Felder.fenster(w, h, px, py, pb, fensterForm())) else Felder.punkte(art, w, h, if (rand == 0) 0 else max(2, min(w, h) / (if (rand == 2) 160 else 90)))
    /** Der Film des Felds, genau [dauer] lang: zu Kurzes fängt von vorn an, zu Langes hört früher auf */
    fun film(i: Int): Plan? {
        val p = felder[i]?.kopie() ?: return null; if (p.l.isEmpty()) return null; p.weich = false; val ziel = dauer
        if (p.getaktet) { val per = 60000 / p.takt!!.bpm; val soll = max(1, Math.round(ziel / per).toInt()); var da = p.l.sumOf { max(1, it.schlaege) }; val s = p.l.map { it.kopie() }; var k = 0
            while (da < soll) { val n = s[k++ % s.size].kopie(); n.drop = false; n.schlaege = min(max(1, n.schlaege), soll - da); p.l += n; da += n.schlaege }
            while (da > soll) { val l = p.l.last(); val weg = min(da - soll, max(1, l.schlaege)); if (weg >= l.schlaege && p.l.size > 1) p.l.removeAt(p.l.size - 1) else l.schlaege -= weg; da -= weg } }
        else { p.l.singleOrNull()?.let { if (it.video) it.bis = min(it.d.dauer, it.von + max(500, (ziel * it.mittel(0)).toLong())) }   // ein einzelnes Video läuft einfach weiter, solange es reicht
            val s = p.l.map { it.kopie() }; var da = p.l.sumOf { it.frei }; var k = 0; while (da < ziel && p.l.size < Plan.HOECHSTENS) { val n = s[k++ % s.size].kopie(); if (n.frei <= 0) break; p.l += n; da += n.frei }
            while (da > ziel) { val l = p.l.last(); if (da - l.frei >= ziel && p.l.size > 1) { da -= l.frei; p.l.removeAt(p.l.size - 1); continue }; val rest = ziel - (da - l.frei); if (l.video) l.bis = l.von + max(40L, (rest * l.mittel(0)).toLong()) else l.bis = max(40L, rest); break } }
        return p
    }
    fun json(): Map<String, Any?> = mapOf("collage" to 1, "vr" to vr, "tiefe" to tiefe, "art" to art, "format" to format, "rand" to rand, "rund" to rund, "weich" to weich, "musik" to musik?.id, "musikAb" to musikAb, "musikLaut" to musikLaut, "laut" to laut.toList(), "lang" to lang, "px" to px, "py" to py, "pb" to pb, "form" to form, "pAb" to pAb, "pBis" to pBis, "felder" to felder.map { it?.json() })
    companion object {
        const val HOECHSTENS = 12
        fun ist(j: J) = j.i("collage") == 1
        fun lies(j: J): Collage { val c = Collage(); c.art = j.i("art", 5).coerceIn(Felder.ARTEN.indices); c.vr = j.i("vr").takeIf { it in Vr.ZAHLEN || it in Vr.HALB } ?: 0; c.tiefe = j.i("tiefe").coerceIn(0, 2); c.format = j.i("format").coerceIn(0, 5); c.rand = j.i("rand", 1).coerceIn(0, 2); c.rund = j.b("rund"); c.weich = j.b("weich", true); c.musik = Bestand.nach[j.s("musik")]; c.musikAb = j.l("musikAb").coerceAtLeast(0); c.musikLaut = j.f("musikLaut", .8f).coerceIn(0f, 2f)
            j.a("laut").forEachIndexed { i, v -> if (i < HOECHSTENS) c.laut[i] = ((v as? Number)?.toFloat() ?: 0f).coerceIn(0f, 2f) }; c.lang = j.l("lang", 15000).coerceIn(1000, 21_600_000); c.px = j.f("px", .78f).coerceIn(0f, 1f); c.py = j.f("py", .76f).coerceIn(0f, 1f); c.pb = j.f("pb", .32f).coerceIn(.12f, .7f); c.form = j.i("form").coerceIn(0, 2); c.pAb = j.l("pAb").coerceAtLeast(0); c.pBis = j.l("pBis").coerceAtLeast(0)
            j.a("felder").forEachIndexed { i, v -> if (i < HOECHSTENS && v != null) c.felder[i] = Plan.lies(J(v)).takeIf { it.l.isNotEmpty() } }; return c }
    }

    /** Füllt alle Felder mit den besten Stellen, auf das Lied geschnitten */
    fun fuellen(alle: List<Ding>, stil: Int, sek: Double, anzahl: Int, lupe: Int, mischen: Boolean, versetzt: Boolean, ton: Float, saat: Long, momente: Map<String, List<AutoSchnitt.Moment>>, melde: (String, Float) -> Unit, ab: () -> Boolean) {
        val mu = musik ?: throw Grund("Wähle zuerst ein Lied."); if (alle.isEmpty()) throw Grund("Es sind keine Videos oder Bilder da."); val quellen = Doppelt.einmal(alle, momente.keys, ab)
        melde("Piks hört sich das Lied an", -1f); val h = Lied.hoeren(mu); val t = h.takt ?: throw Grund("In diesem Lied ist kein Takt zu hören."); val q = Auge.quellen(quellen, momente, melde, ab); melde("Der Schnitt entsteht", -1f); val belegt = ArrayList<LongArray>(); var grund = 0
        val neu = (0 until zahl).map { i ->
            // Entweder schöpft jedes Feld aus allem (aber nie zweimal dieselbe Stelle), oder es bekommt eigene Videos. Markierte Momente kommen genau einmal vor.
            val nr = quellen.indices.filter { mischen || it % zahl == i }.ifEmpty { listOf(i % quellen.size) }; var zaehler = 0
            val eigen = nr.map { n -> val x = q[n]; if (!mischen) x else AutoSchnitt.Quelle(x.video, x.von, x.bis, x.zeiten, x.wert, x.momente.filter { m -> if (m.drop) i == 0 else zaehler++ % zahl == i }, x.ruhig, x.spitzen, x.staerke) }
            val soll = if (anzahl > 0) anzahl + 1 else if (i > 0 && versetzt) grund else 0; val versatz = if (versetzt && i > 0) intArrayOf(0, 2, -1, 4)[i % 4] else 0
            val r = AutoSchnitt.machen(h.h, t, h.drops, eigen, stil, min(sek, mu.dauer / 1000.0), true, null, Plan.HOECHSTENS, saat, if (soll == 0) 0 else max(2, soll + versatz), lupe, belegt.mapNotNull { b -> nr.indexOf(b[0].toInt()).takeIf { it >= 0 }?.let { longArrayOf(it.toLong(), b[1], b[2], b[3], b[4]) } }) ?: throw Grund("Das hat hier nicht geklappt. Nimm ein längeres Lied oder andere Aufnahmen."); if (i == 0) grund = r.teile.size
            for (s in r.teile) belegt += longArrayOf(nr[s.quelle].toLong(), s.von, s.bis, (s.platz.von * 1000).toLong(), (s.platz.bis * 1000).toLong())
            Plan().also { f -> f.fuellen = true; f.weich = false; f.fxWo = Wirkung.JE_TAKT; f.kraft = if (stil == AutoSchnitt.WILD) .6f else .4f; f.musik = mu; f.takt = t.kopie(); f.imTakt = true; f.quellen = nr.map { quellen[it].id }; f.musikAb = Math.round(r.start * 1000); f.drop = if (r.drop >= 0) r.drop * 1000 else -1.0
                for (s in r.teile) f.l += Stueck(quellen[nr[s.quelle]]).also { k -> k.von = s.von; k.bis = if (k.video) max(s.bis, s.von + 100) else max(200, s.bis); k.schlaege = max(1, s.platz.schlaege); k.ueber = s.platz.ueber; k.fx = s.platz.fx; if (k.video) { k.rampe = s.platz.rampe; k.tempo = s.platz.tempo }; k.drop = s.platz.drop } } }
        neu.forEachIndexed { i, f -> felder[i] = f }; /* rundum blitzen und rütteln wäre in der Brille zu viel: Effekte nur vorn und sanfter */ if (vr > 0) neu.forEachIndexed { i, f -> f.kraft *= .5f; if (i > 0) f.l.forEach { it.fx = 0 } }; for (i in zahl until HOECHSTENS) felder[i] = null; laut.fill(0f); laut[0] = ton; lang = dauer; musikAb = musikStart
    }
}

/** Rechnet jedes Feld als kleinen Film (mit denselben Übergängen und Effekten wie sonst) und setzt sie dann zusammen */
object CollageBau {
    private const val RATE = 48000
    private val GOLD = Color(201, 162, 74); private val SCHWARZ = Color(8, 8, 8)
    /** Alle Spuren zusammen: Musik einmal, dazu der Originalton jedes Felds in seiner Lautstärke */
    fun ton(c: Collage, filme: List<Plan?>, gesamt: Long, ziel: Ablage, ab: () -> Boolean): Boolean {
        class Stimme(val f: Ablage, val spaeter: Long, val von: Long, val bis: Long); val l = ArrayList<Stimme>(); val n = gesamt * RATE / 1_000_000
        try {
            for ((i, p) in filme.withIndex()) { if (p == null || c.laut[i] * p.tonLaut <= .005f) continue; val q = p.kopie(); q.musik = null; q.takt = p.takt; q.tonLaut = p.tonLaut * c.laut[i]; val f = Kammer.zwischen(c.geheim, "feld", ".wav"); val fe = c.fenster && i == 1
                if (FilmBau.ton(q, p.grenzen(), f, ab)) l += Stimme(f, if (fe) c.schub * RATE / 1000 else 0, if (fe) c.pAb * RATE / 1000 else 0, if (fe && c.pBis > 0) c.pBis * RATE / 1000 else Long.MAX_VALUE) else f.weg() }
            val mu = c.musik; if (mu != null && c.musikLaut > .005f) { val q = Plan(); q.musik = mu; q.musikLaut = c.musikLaut; q.musikAb = c.musikStart; q.tonLaut = 0f; filme.firstOrNull { it?.getaktet == true }?.let { t -> q.l += t.l.map { k -> k.kopie().also { it.haupt = 1f } }; q.takt = t.takt; q.imTakt = true; q.drop = t.drop; q.musikAb = t.musikAb }; if (q.l.isEmpty()) q.l += Stueck(Bestand.ding(Bestand.KARTE)!!); val f = Kammer.zwischen(c.geheim, "musik", ".wav"); if (FilmBau.ton(q, if (q.getaktet) q.grenzen() else longArrayOf(0, gesamt), f, ab)) l += Stimme(f, 0, 0, Long.MAX_VALUE) else f.weg() }
            if (l.isEmpty()) return false
            val ein = l.map { BufferedInputStream(it.f.ein(), 1 shl 16).also { e -> e.skipNBytes(44) } }; val rest = LongArray(l.size) { (l[it].f.laenge - 44) / 4 }; val block = 2048; val b = ByteArray(block * 4); val sum = FloatArray(block * 2); val z = ByteArray(block * 4); val grenz = l.size > 1; var k = 0L
            try { BufferedOutputStream(ziel.aus(), 1 shl 16).use { o -> o.write(FilmBau.wavKopf(n, RATE, 2))
                while (k < n) { if (ab()) throw InterruptedException("abgebrochen"); val m = min(block.toLong(), n - k).toInt(); java.util.Arrays.fill(sum, 0f)
                    for ((s, e) in ein.withIndex()) { val v = l[s]; val vorn = (v.spaeter - k).coerceIn(0, m.toLong()).toInt(); val da = min((m - vorn).toLong(), rest[s]).toInt(); if (da <= 0) continue; e.voll(b, da * 4); rest[s] -= da.toLong()
                        for (i in 0 until da) { val q = k + vorn + i; if (q < v.von || q >= v.bis) continue; val g = min(1f, min(q - v.von + (if (v.von == 0L) 1000 else 0), v.bis - q) / 960f); for (x in 0..1) sum[(vorn + i) * 2 + x] += ((b[i * 4 + x * 2].toInt() and 255) or (b[i * 4 + x * 2 + 1].toInt() shl 8)).toShort() * g } }
                    for (i in 0 until m * 2) { var v = sum[i]; if (grenz) { val e = Math.abs(v) / 32767f; if (e > .8f) v = Math.signum(v) * 32767f * (.8f + .2f * Math.tanh(((e - .8f) / .2f).toDouble()).toFloat()) }; val r = Math.round(v).coerceIn(-32768, 32767); z[i * 2] = r.toByte(); z[i * 2 + 1] = (r shr 8).toByte() }
                    o.write(z, 0, m * 4); k += m } } } finally { ein.forEach { it.close() } }
            return true
        } finally { l.forEach { it.f.weg() } }
    }
    private fun maske(b: Int, h: Int, r: Double, f: File, farbe: Color? = null) { val m = BufferedImage(b, h, if (farbe == null) BufferedImage.TYPE_BYTE_GRAY else BufferedImage.TYPE_INT_ARGB); val g = m.createGraphics(); g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); g.color = farbe ?: Color.WHITE; g.fill(RoundRectangle2D.Double(0.0, 0.0, b.toDouble(), h.toDouble(), r * 2, r * 2)); g.dispose(); javax.imageio.ImageIO.write(m, "png", f) }

    fun schreiben(c: Collage, ziel: File, kante: Int, klein: Boolean, genau: Boolean, fps: Int, melde: (String, Float) -> Unit, ab: () -> Boolean) { if (c.geheim) throw IllegalStateException("Aufnahmen aus dem Tresor nie offen schreiben"); schreiben(c, Platte(ziel), kante, klein, genau, fps, melde, ab) }
    fun schreiben(c: Collage, ziel: Ablage, kante: Int, klein: Boolean, genau: Boolean, fps: Int, melde: (String, Float) -> Unit, ab: () -> Boolean) {
        val filme = (0 until c.zahl).map { c.film(it) }; if (filme.all { it == null }) throw Grund("In den Feldern ist noch nichts.")
        val (w, h) = c.masse(kante); val orte = c.orte(w, h); val gesamt = c.dauer * 1000; val teile = ArrayList<File>(); val faecher = ArrayList<Ablage>(); val n = c.zahl + 1f; val offen = (ziel as? Platte)?.f; val mitte = offen?.let { File(it.absoluteFile.parentFile, it.name + ".teil.mp4") }; val wav = Kammer.zwischen(c.geheim, "ton", ".wav"); faecher += wav; val log = File.createTempFile("ffm", ".txt", Orte.temp); teile += log
        fun neu(e: String) = File.createTempFile("feld", e, Orte.temp).also { teile += it }
        try {
            val a = ArrayList<String>(); val f = StringBuilder(); var ein = 1; val sek = dez(gesamt / 1e6, 6); val rand = c.rand; val grund = if (!c.fenster && rand == 2) GOLD else if (rand == 1 || c.fenster) SCHWARZ else Color.BLACK
            a += listOf("-f", "lavfi", "-i", "color=0x%06X:s=${w}x$h:r=$fps:d=$sek".format(grund.rgb and 0xFFFFFF)); var letzt = "[0:v]format=gbrp[g];"; f.append(letzt); var bild = "g"
            for ((i, o) in orte.withIndex()) { val p = filme[i] ?: continue; p.feldB = o[2]; p.feldH = o[3]; val v = Kammer.zwischen(c.geheim, "feld", ".mp4"); faecher += v; (v as? Platte)?.f?.delete(); FilmBau.schreiben(p, v, kante, false, genau, ab, fps, stumm = true) { _, x -> melde("Feld ${i + 1} von ${c.zahl}", (i + max(0f, x)) / n) }
                a += listOf("-i", v.lesen); val nr = ein++; val fe = c.fenster && i == 1; val r = if (fe && c.form == 2) min(o[2], o[3]) / 2.0 else if (c.rund && !(c.fenster && i == 0)) min(o[2], o[3]) / (if (fe) 9.0 else 100.0).let { if (fe) it else min(o[2], o[3]) / (min(w, h) / 40.0) } else 0.0
                val von = if (fe) c.pAb / 1000.0 else 0.0; val bis = if (fe && c.pBis in 1 until c.dauer) c.pBis / 1000.0 else gesamt / 1e6
                // Weich erscheinen und verschwinden, je eine Viertelsekunde
                val blende = (if (fe && c.pAb > 0) ",fade=t=in:st=${dez(von)}:d=0.25:alpha=1" else "") + (if (fe && bis < gesamt / 1e6) ",fade=t=out:st=${dez(bis - .25)}:d=0.25:alpha=1" else "")
                val zeit = if (fe && c.schub > 0) "tpad=start_duration=${dez(c.schub / 1000.0)}:start_mode=clone," else ""; val wann = if (fe && (von > 0 || bis < gesamt / 1e6)) ":enable='between(t,${dez(von)},${dez(bis)})'" else ""
                if (fe && rand > 0) { val dick = max(2, min(w, h) / 180); val m = neu(".png"); maske(o[2] + 2 * dick, o[3] + 2 * dick, if (r > 0) r + dick else 0.0, m, if (rand == 2) GOLD else SCHWARZ); a += listOf("-loop", "1", "-framerate", "$fps", "-t", sek, "-i", m.path); f.append("[${ein++}:v]format=gbrap$blende[r];[$bild][r]overlay=${o[0] - dick}:${o[1] - dick}:format=gbrp:shortest=0$wann[x];"); bild = "x" }
                val farbe = "scale=in_color_matrix=bt709:in_range=tv,format=gbr" + if (r > 0 || blende.isNotEmpty()) "ap" else "p"
                if (r > 0) { val m = neu(".png"); maske(o[2], o[3], r, m); a += listOf("-loop", "1", "-framerate", "$fps", "-t", sek, "-i", m.path); f.append("[${ein++}:v]format=gray[m$i];[$nr:v]${zeit}scale=in_color_matrix=bt709:in_range=tv,format=gbrp[v$i];[v$i][m$i]alphamerge,format=gbrap$blende[f$i];") } else f.append("[$nr:v]$zeit$farbe$blende[f$i];")
                f.append("[$bild][f$i]overlay=${o[0]}:${o[1]}:format=gbrp:eof_action=repeat$wann[b$i];"); bild = "b$i" }
            melde("Der Ton wird gemischt", -1f); val mitTon = ton(c, filme, gesamt, wav, ab); if (mitTon) a += listOf("-i", wav.lesen)
            f.append("[$bild]${if (c.weich) "fade=t=in:st=0:d=0.3,fade=t=out:st=${dez(gesamt / 1e6 - .5)}:d=0.5," else ""}scale=out_color_matrix=bt709:out_range=tv,${Ff.FARBMARKE},format=yuv420p[aus]")
            a += listOf("-filter_complex", f.toString(), "-map", "[aus]"); if (mitTon) a += listOf("-map", "$ein:a", "-c:a", "aac", "-b:a", "192k")
            var karte = if (genau) Karte.fuer(w, h, klein) else null; val h265 = klein && genau
            while (true) { val b = a + (karte ?: if (h265) listOf("-c:v", "libx265", "-preset", "fast", "-crf", "22", "-tag:v", "hvc1", "-x265-params", "log-level=error") else listOf("-c:v", "libx264", "-preset", if (genau) "medium" else "ultrafast", "-crf", if (genau) "18" else "25", "-profile:v", "high")) + listOf("-t", sek, "-r", "$fps", "-progress", "pipe:1") + if (mitte != null) listOf("-movflags", "+faststart", mitte.path) else Kammer.MP4 + ziel.schreiben; melde("Die Felder werden zusammengesetzt", c.zahl / n)
                val p = Ff.start("-y", *b.toTypedArray(), fehlerNach = log); p.outputStream.close(); val leser = Thread { runCatching { p.inputStream.bufferedReader().forEachLine { z -> if (z.startsWith("out_time_us=")) z.substring(12).toLongOrNull()?.let { melde("Die Felder werden zusammengesetzt", (c.zahl + (it / gesamt.toFloat()).coerceIn(0f, 1f)) / n) } } } }.apply { isDaemon = true; start() }
                while (!p.waitFor(100, TimeUnit.MILLISECONDS)) if (ab()) { p.destroyForcibly().waitFor(); throw InterruptedException("abgebrochen") }; leser.join(1000)
                if (p.exitValue() == 0) break; val t = log.readText().take(1500); if (karte == null) throw IllegalStateException("Collage: $t"); protokoll("Collage, Grafikkarte: $t"); Karte.weg(w, h, klein); karte = null }
            if (mitte != null) { offen.delete(); if (!mitte.renameTo(offen)) throw Grund("Die Collage ließ sich nicht speichern.") } else (ziel as? Kammer.Fach)?.angekommen()
        } finally { teile.forEach { it.delete() }; faecher.forEach { it.weg() }; mitte?.delete() }
    }
    /** Jedes Feld als eigenes Video, alle mit der Musik */
    fun einzeln(c: Collage, ordner: File, stamm: String, fps: Int, melde: (String, Float) -> Unit, ab: () -> Boolean): List<Ding> { val o = ArrayList<Ding>(); einzeln(c, melde) { p, i, fort -> val z = Foto.frei(ordner, "$stamm Feld ${i + 1}", "mp4"); FilmBau.schreiben(p, z, 1920, false, true, ab, fps, melde = fort); o += Bestand.dazu(z) }; return o }
    /** [tun] speichert den Film des Felds */
    fun einzeln(c: Collage, melde: (String, Float) -> Unit, tun: (Plan, Int, (String, Float) -> Unit) -> Unit) { val (w, h) = c.masse(1920); val orte = c.orte(w, h)
        for (i in 0 until c.zahl) { val p = c.film(i) ?: continue; val v = orte[i][2].toFloat() / orte[i][3]; val kurz = if (v > 1.9f || v < .53f) 1920 * min(v, 1 / v) else 1080f; p.feldB = Math.round((if (v >= 1) kurz * v else kurz) / 2) * 2; p.feldH = Math.round((if (v >= 1) kurz else kurz / v) / 2) * 2; val start = c.musikStart; if (p.musik?.id != c.musik?.id) p.imTakt = false; p.musik = c.musik; if (!p.getaktet) p.musikAb = start; p.musikLaut = c.musikLaut; p.tonLaut *= c.laut[i]; p.weich = c.weich
            tun(p, i) { _, x -> melde("Video ${i + 1} von ${c.zahl}", (i + max(0f, x)) / c.zahl) } } }
}
