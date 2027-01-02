package de.gansklebrig.piks.pc

import de.gansklebrig.piks.RandWirkung
import de.gansklebrig.piks.TonTeil
import de.gansklebrig.piks.Tonband
import de.gansklebrig.piks.Angleich
import de.gansklebrig.piks.Ausschnitt
import de.gansklebrig.piks.AutoSchnitt
import de.gansklebrig.piks.Farbe
import de.gansklebrig.piks.Laengen
import de.gansklebrig.piks.Lage
import de.gansklebrig.piks.Rampe
import de.gansklebrig.piks.Sperre
import de.gansklebrig.piks.Takt
import de.gansklebrig.piks.Wirkung
import de.gansklebrig.piks.Wuerfel
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

fun dez(d: Double, stellen: Int = 4): String = "%.${stellen}f".format(Locale.US, d)

/** Ein Stück im Film. Bei „rückwärts“ und „Bumerang“ ist [d] der umgedrehte Zwischenfilm (siehe [Umkehr]). */
class Stueck(val d: Ding) {
    var von = 0L
    /** bei Videos Ende in der Aufnahme, bei Bildern die Standzeit (ms) */
    var bis = if (d.art == VIDEO) maxOf(200L, d.dauer) else 3500L
    var tempo = 1f; var rampe = 0; var schlaege = 4; var ueber = -1; var fx = -1; var laut = 1f; var drop = false; var fest = false
    /** zeigt das Video, von dem der Ton kommt, genau an der Stelle, die gerade zu hören ist; siehe [Plan.zumTon] */ var gleich = false
    /** wie laut an diesem Stück der Ton ist, der durch den ganzen Film läuft; 0 = hier herausgeschnitten */ var haupt = 1f
    var text = ""; var textLage = 2
    var zoom = 1f; var zx = 0f; var zy = 0f; var fahrt = 0

    val video get() = d.art == VIDEO
    val normal get() = tempo == 1f && rampe == 0
    val bewegt get() = zoom > 1.001f || fahrt != 0
    val herkunft get() = Umkehr.herkunft(d.id)
    fun rampe(n: Int) = if (rampe == 0 || !video) null else Rampe(rampe, Rampe.punkt(n))
    fun mittel(n: Int) = rampe(n)?.mittel ?: tempo.toDouble()
    val frei get() = if (video) ((bis - von) / mittel(0)).toLong() else bis

    fun json(): Map<String, Any?> = mapOf("id" to d.id, "von" to von, "bis" to bis, "tempo" to tempo, "rampe" to rampe, "schlaege" to schlaege, "ueber" to ueber, "fx" to fx, "laut" to laut, "drop" to drop, "fest" to fest, "gleich" to gleich, "haupt" to haupt,
        "text" to text, "textLage" to textLage, "zoom" to zoom, "zx" to zx, "zy" to zy, "fahrt" to fahrt)
    fun kopie() = Stueck(d).also { it.nimm(J(json())) }
    private fun nimm(j: J) {
        von = j.l("von").coerceIn(0, maxOf(0, if (video) d.dauer - 100 else 0))
        bis = j.l("bis", bis).let { b -> if (video) b.coerceIn(von + 100, maxOf(von + 100, d.dauer)) else b.coerceIn(200, 600_000) }
        tempo = j.f("tempo", 1f).coerceIn(.25f, 4f); rampe = j.i("rampe").coerceIn(0, 3); schlaege = j.i("schlaege", 4).coerceIn(1, 256)
        ueber = j.i("ueber", -1).coerceIn(-1, 7); fx = j.i("fx", -1).coerceIn(-1, 15); laut = j.f("laut", 1f).coerceIn(0f, 2f)
        drop = j.b("drop"); fest = j.b("fest"); gleich = j.b("gleich") && video; haupt = j.f("haupt", 1f).coerceIn(0f, 1f); text = j.s("text").take(200); textLage = j.i("textLage", 2).coerceIn(0, 2)
        zoom = j.f("zoom", 1f).coerceIn(1f, 4f); zx = j.f("zx").coerceIn(-1f, 1f); zy = j.f("zy").coerceIn(-1f, 1f); fahrt = j.i("fahrt").coerceIn(0, 4)
    }
    companion object {
        /** null = die Aufnahme gibt es nicht mehr */
        fun lies(j: J): Stueck? = Bestand.ding(j.s("id"))?.let { d -> Stueck(d).also { it.nimm(j) } }
    }
}

/** Was in einer freien Fläche neben oder über einem Stück läuft: von [ab] bis [bis] (µs im Film) die Aufnahme [d] ab [von] ms. [ort] = links, oben, Breite, Höhe als Anteil. */
class Rand(val i: Int, val seite: Int, val ab: Long, val bis: Long, val d: Ding, val von: Long, val tempo: Float, val ort: DoubleArray)

/** Ein Stück in der Tonleiste ([Tonband]) samt seiner Quelle: ein Lied oder der Ton eines Videos */
class Tonstueck(val d: Ding) : TonTeil() {
    override val quelle: Any get() = d.id
    fun json(): Map<String, Any?> = mapOf("id" to d.id, "von" to von, "bis" to bis, "ab" to ab, "laut" to laut, "ein" to ein, "aus" to aus, "zeile" to zeile)
    companion object { fun lies(j: J): Tonstueck? { val d = Bestand.ding(j.s("id")) ?: return null; if (d.art == BILD) return null; return Tonstueck(d).also { it.von = j.l("von"); it.bis = j.l("bis"); it.ab = j.l("ab"); it.laut = j.f("laut", 1f); it.ein = j.i("ein"); it.aus = j.i("aus"); it.zeile = j.i("zeile"); it.richten(d.dauer) } } }
}

/** Ein Film: dieselbe Rechnung wie `FilmPlan` am Handy. [grenzen] ist die eine Quelle aller Schnittzeiten, direkt aus dem Raster und nie aufsummiert. */
class Plan {
    val l = ArrayList<Stueck>()
    var format = 0; var fuellen = false; /** Ränder: 0 weich, 1 schwarz, 2 mit anderen Aufnahmen */ var balken = 0; /** andere Zahl, andere Mischung */ var balkenSaat = 1L; /** Bewegung in den Rändern, Nummer aus [RandWirkung] */ var randFx = 0; /** ihre Stärke (1 = normal, bis 2) und bei welchem Anteil der Stücke sie vorkommt */ var randKraft = 1f; var randOft = 1f; /** welche Bewegungen mitspielen, wenn mehrere an sind */ var randMix = RandWirkung.ALLE; /** geladenes Profil, nur zum Anzeigen */ var profil = ""; var weich = true; /** Übergänge oder Effekte sind von Hand gewählt, nicht vom Autoschnitt */ var hand = false
    var ueber = Wirkung.HART; var fx = 0; var fxWo = Wirkung.JE_TAKT; var kraft = .6f; var filter = 0
    /** Feuer-Look 0 (aus) bis 1, [spur] = Lichtspuren in Sekunden ([Feuer]) */
    var feuer = 0f; var spur = 0f
    var musik: Ding? = null; var musikAb = 0L; /** Gewollte Filmlänge aus der gekürzten Musik (ms), 0 = keine; gilt weiter, wenn neu gewürfelt oder geschnitten wird */ var ziel = 0L; /** so lang soll der Film bleiben (ms), egal was neu gewürfelt oder geschnitten wird; 0 = noch nicht festgelegt */ var laenge = 0L; var musikLaut = .8f; var tonLaut = 1f; var ausblenden = true
    /** Musik wird leiser, sobald im Originalton jemand spricht */
    var platz = false
    var angleich = false
    var imTakt = false; var takt: Takt? = null; var dBpm = 0f; var dMs = 0f
    /** Drop in ms der Musik, −1 = keiner; das Stück mit `drop` beginnt genau dort */
    var drop = -1.0
    /** Tonleiste: freie Tonstücke unter dem Film, unabhängig von seinen Schnitten */
    val tonband = ArrayList<Tonstueck>()
    /** Material für den Autoschnitt, auch wenn gerade nichts davon im Film ist */
    var quellen: List<String> = emptyList()

    /** Etwas darin kommt aus dem Tresor: Dann bleibt auch jeder Zwischenstand und der fertige Film verschlüsselt ([Kammer]) */
    val geheim: Boolean get() = l.any { Kammer.ist(it.herkunft) } || musik?.geheim == true || tonband.any { it.d.geheim } || quellen.any(Kammer::ist)
    val getaktet get() = imTakt && musik != null && takt != null
    private val dropStueck get() = if (drop < 0) -1 else l.indexOfFirst { it.drop }
    val erster: Int get() {
        val t = takt!!; val s = dropStueck; if (s < 0) return t.naechster(musikAb / 1000.0)
        var i = t.naechster(drop / 1000) - (0 until s).sumOf { maxOf(1, l[it].schlaege) }; while (t.zeit(i) < -1e-6) i++; return i
    }
    /** false = vor dem Drop ist nicht genug Musik für die Stücke davor */
    val dropPasst: Boolean get() { val s = dropStueck; if (!getaktet || s < 0) return true; val t = takt!!; return t.zeit(t.naechster(drop / 1000) - (0 until s).sumOf { maxOf(1, l[it].schlaege) }) >= -1e-6 }
    val musikAbUs get() = if (getaktet) Math.round(takt!!.zeit(erster) * 1e6) else musikAb * 1000
    fun grenzen(): LongArray {
        val g = LongArray(l.size + 1)
        if (getaktet) { val t = takt!!; val e = erster; val z0 = t.zeit(e); var b = e; l.forEachIndexed { i, k -> b += maxOf(1, k.schlaege); g[i + 1] = Math.round((t.zeit(b) - z0) * 1e6) } }
        else l.forEachIndexed { i, k -> g[i + 1] = g[i] + k.frei * 1000 }
        return g
    }
    /** Das Video, dessen Ton unter dem ganzen Film liegt */
    val tonvideo get() = musik?.takeIf { it.art == VIDEO }
    /** Läuft dieses Stück genau zum Ton? Dann bestimmt der Platz im Film die Stelle, nicht [Stueck.von]. */
    fun zumTon(k: Stueck) = k.gleich && k.normal && k.d.id == musik?.id
    /** Welcher Teil der Aufnahme (ms) läuft? Reicht es hinten nicht, rückt der Anfang nach vorn. */
    fun quelle(i: Int, g: LongArray): Pair<Long, Long> {
        val k = l[i]
        if (zumTon(k)) { val n = (g[i + 1] - g[i]) / 1000; val a = ((musikAbUs + g[i]) / 1000).coerceIn(0, maxOf(0, k.d.dauer - n)); return a to minOf(k.d.dauer, a + n) }
        if (!getaktet || !k.video) return k.von to k.bis
        val n = ((g[i + 1] - g[i]) / 1000 * k.mittel(k.schlaege)).toLong(); val a = if (k.von + n > k.d.dauer) maxOf(0, k.d.dauer - n) else k.von; return a to minOf(k.d.dauer, a + n)
    }
    fun ueberVon(i: Int) = if (i <= 0 || i >= l.size) Wirkung.HART else if (l[i].ueber >= 0) l[i].ueber else ueber
    fun fxVon(i: Int) = if (l[i].d.id == Bestand.KARTE) 0 else if (l[i].fx >= 0) l[i].fx else fx
    fun wirkung(i: Int, g: LongArray): Wirkung.Stueck {
        val k = l[i]; val f = fxVon(i); val z = ArrayList<Double>()
        if (f != 0) { if (!getaktet || fxWo == Wirkung.AM_SCHNITT) z += 0.0 else {
            val t = takt!!; var b = erster; for (j in 0 until i) b += maxOf(1, l[j].schlaege); val z0 = t.zeit(b)
            for (j in 0 until maxOf(1, k.schlaege)) if (fxWo == Wirkung.JE_SCHLAG || t.istEins(b + j) || (j == 0 && k.drop)) z += t.zeit(b + j) - z0 } }
        return Wirkung.Stueck((g[i + 1] - g[i]) / 1e6, ueberVon(i), if (i + 1 < l.size) ueberVon(i + 1) else Wirkung.HART, i, getaktet, f, kraft.toDouble(), z.toDoubleArray(), k.drop)
    }
    fun stand(i: Int, lang: Double): Double = if (!l[i].video) 0.0 else Wirkung.stand(fxVon(i), lang, if (getaktet) 60 / takt!!.bpm else 0.0)

    /** Feld einer Collage: feste Größe statt [format]; 0 = gewöhnlicher Film */
    var feldB = 0; var feldH = 0
    fun kopie(): Plan { val o = lies(J(json())); o.feldB = feldB; o.feldH = feldH; if (imTakt) o.takt = takt; return o }
    val verhaeltnis get() = if (feldB > 0) feldB.toDouble() / feldH else VERHAELTNIS[format]
    /** [kante] = lange Seite bei 16:9; die anderen Formate haben etwa gleich viele Zeilen */
    fun masse(kante: Int): Pair<Int, Int> { if (feldB > 0) return feldB to feldH; val kurz = kante * 9 / 16 / 2 * 2; return when (format) { 0 -> kante to kurz; 1 -> kurz to kante; 3 -> kurz to kurz * 5 / 8 * 2; 4 -> kurz * 2 / 3 * 2 to kurz; 5 -> ultrabreit(kurz); else -> kurz to kurz } }

    // ---------- Größe und Ausschnitt eines Stücks ----------
    /** Breite und Höhe des Bilds im Film ohne Zoom, dazu ob es die Fläche füllt */
    fun lage(k: Stueck, w: Int, h: Int): Triple<Double, Double, Boolean> {
        val v = if (k.d.breite > 0 && k.d.hoehe > 0) k.d.breite.toDouble() / k.d.hoehe else w.toDouble() / h; val vf = w.toDouble() / h
        val deckt = fuellen || k.d.id == Bestand.KARTE || Math.abs(Math.log(v / vf)) < .13; val hh = if (deckt) maxOf(w / v, h.toDouble()) else minOf(w / v, h.toDouble()); return Triple(hh * v, hh, deckt)
    }
    /** Die zwei freien Flächen neben oder über und unter dem Stück, mit einem schmalen schwarzen Strich zum Bild; null = es passt */
    private fun flaechen(k: Stueck, w: Int, h: Int): List<DoubleArray>? { if (k.d.id == Bestand.KARTE || k.d.breite <= 0) return null; val (bw, bh, deckt) = lage(k, w, h); if (deckt) return null; val g = maxOf(2.0, minOf(w, h) / 180.0)
        return if (bw < w - 4) { val b = (w - bw) / 2 - g; if (b < w / 20.0) null else listOf(doubleArrayOf(0.0, 0.0, b / w, 1.0), doubleArrayOf(1 - b / w, 0.0, b / w, 1.0)) } else { val b = (h - bh) / 2 - g; if (b < h / 20.0) null else listOf(doubleArrayOf(0.0, 0.0, 1.0, b / h), doubleArrayOf(0.0, 1 - b / h, 1.0, b / h)) } }
    /** Freie Flächen neben Stück [i] in Bildpunkten, für [RandWirkung]; null = keine oder keine Wirkung gewählt */
    fun randFlaechen(i: Int, w: Int, h: Int): List<IntArray>? = if (randFx == 0 || fuellen || !RandWirkung.dran(i, randOft, l[i].drop)) null else flaechen(l[i], w, h)?.map { f -> val x = (f[0] * w).toInt(); val y = (f[1] * h).toInt(); intArrayOf(x, y, Math.round(f[2] * w).toInt().coerceIn(2, w - x), Math.round(f[3] * h).toInt().coerceIn(2, h - y)) }
    /** Schläge in Stück [i], Sekunden ab seinem Anfang; ohne Takt alle halbe Sekunde */
    fun schlaegeIn(i: Int, g: LongArray): DoubleArray { val lang = (g[i + 1] - g[i]) / 1e6; if (!getaktet) return DoubleArray((lang / .5).toInt().coerceIn(1, 4000)) { it * .5 }; val t = takt!!; var b = erster; for (j in 0 until i) b += maxOf(1, l[j].schlaege); val z = t.zeit(b); return DoubleArray(maxOf(1, l[i].schlaege) + 1) { t.zeit(b + it) - z } }
    /** Füllt freie Ränder mit zufälligen anderen Aufnahmen des Films. Lange Stücke wechseln dort alle paar Sekunden, im Takt auf dem Schlag. Dieselbe Rechnung für Vorschau und Film. */
    fun raender(g: LongArray): List<Rand> {
        if (balken != 2 || fuellen || l.isEmpty()) return emptyList(); val (w, h) = masse(1920); val alle = (quellen.mapNotNull { Bestand.ding(it) } + l.mapNotNull { Bestand.ding(it.herkunft) }).filter { it.art != AUDIO && !it.fern && it.breite > 0 }.distinctBy { it.id }; if (alle.isEmpty()) return emptyList()
        val o = ArrayList<Rand>(); val zuletzt = ArrayDeque<String>(); val t = takt; var beat = if (getaktet) erster else 0; val z0 = if (getaktet) t!!.zeit(beat) else 0.0
        for ((i, k) in l.withIndex()) { val s = if (getaktet) maxOf(1, k.schlaege) else 0; val f = flaechen(k, w, h); if (f == null) { beat += s; continue }; val lang = (g[i + 1] - g[i]) / 1e6
            val n = if (lang <= 8) 1 else Math.ceil(lang / 6).toInt(); val g1 = (0..n).map { j -> if (j == 0) g[i] else if (j == n) g[i + 1] else if (getaktet) Math.round((t!!.zeit(beat + s * j / n) - z0) * 1e6) else g[i] + (g[i + 1] - g[i]) * j / n }; beat += s
            for (j in 0 until n) { val r = java.util.Random(balkenSaat * 1_000_003 + i * 8191L + j * 131); repeat(3) { r.nextInt() }; val ms = (g1[j + 1] - g1[j]) / 1000; if (ms < 20) continue
                for (seite in 0..1) { val v = f[seite]; val form = v[2] * w / (v[3] * h); val andere = alle.filter { it.id != k.herkunft }.ifEmpty { alle }; val merk = minOf(zuletzt.size, if (andere.size < 2) 0 else (andere.size - 2).coerceIn(1, 6)); val frisch = andere.filter { it.id !in zuletzt.takeLast(merk) }.ifEmpty { andere }
                    // Was ungefähr dieselbe Richtung hat, passt besser in die Fläche; zu kurze Videos blieben stehen
                    val d = frisch.maxByOrNull { x -> r.nextDouble() + (if ((x.breite > x.hoehe) == (form > 1)) .7 else 0.0) - (if (x.art == VIDEO && x.dauer < ms) .6 else 0.0) - (if (x.art == BILD && ms > 5000) .2 else 0.0) }!!
                    zuletzt.addLast(d.id); while (zuletzt.size > 8) zuletzt.removeFirst(); val frei = d.dauer - ms; o += Rand(i, seite, g1[j], g1[j + 1], d, if (d.art == VIDEO && frei > 0) (frei * r.nextDouble()).toLong() else 0, if (d.art == VIDEO && frei < 0) (d.dauer / ms.toFloat()).coerceIn(.25f, 1f) else 1f, v) } } }
        return o
    }
    /** Zoom und Mitte (Anteil der Filmbreite/-höhe, unten positiv) des Ausschnitts */
    fun ort(k: Stueck, p: Double, w: Int, h: Int): DoubleArray { val (bw, bh) = lage(k, w, h); val o = Ausschnitt.bei(k.zoom, k.zx, k.zy, k.fahrt, p, bw, bh, w.toDouble(), h.toDouble()); return doubleArrayOf(o[0], o[1] / 2, -o[2] / 2) }

    /** Reihenfolge durchwürfeln wie am Handy: Gesperrtes bleibt, im Takt bleibt auch der Rhythmus an seinem Platz */
    fun wuerfeln() {
        val alt = l.toList(); val g = grenzen(); val nr = alt.map { it.herkunft }.distinct().withIndex().associate { it.value to it.index.toLong() }; val takt = getaktet
        val p = Wuerfel.werfen(LongArray(alt.size) { nr[alt[it].herkunft]!! }, BooleanArray(alt.size) { alt[it].fest || alt[it].d.id == Bestand.KARTE }, java.util.Random()) { q, platz -> if (takt && alt[q].video && (g[platz + 1] - g[platz]) / 1000 * alt[q].mittel(alt[platz].schlaege) > alt[q].d.dauer) .6 else 0.0 }
        /* Der Ton gehört zum Platz, nicht zum Stück: sonst wandert das Ende der gekürzten Musik mit */ l.clear(); p.forEachIndexed { i, q -> l += alt[q].kopie().also { n -> n.haupt = alt[i].haupt; if (takt) { val s = alt[i]; n.schlaege = s.schlaege; n.ueber = s.ueber; n.fx = s.fx; n.drop = s.drop } } }
    }

    // ---------- Längen ----------
    private fun schlagMs() = 60000 / takt!!.bpm
    /** Kurz und lang im Wechsel, jedes Mal anders. Filmlänge, Drop und gesperrte Stücke bleiben. */
    fun zufall(z: java.util.Random = java.util.Random(), erlaubt: LongArray? = null) { if (!getaktet) throw Grund("Schalte zuerst „Im Takt schneiden“ ein."); val per = schlagMs(); val d = dropStueck
        for (teil in if (d > 0) listOf(0 until d, d until l.size) else listOf(l.indices)) { val m = teil.filter { !l[it].fest }
            val hoechst = LongArray(m.size) { val k = l[m[it]]; if (k.video) maxOf(1L, (k.d.dauer / k.mittel(0) / per).toLong()) else 256L }; val summe = m.sumOf { maxOf(1, l[it].schlaege).toLong() }
            /* in einem kurzen Film keine Stücke, die ihn allein füllen */ val passt = if (laenge == 0L || erlaubt == null) erlaubt /* hier wird nichts nachgefüllt */ else erlaubt.filter { it * 4 <= summe }.toLongArray().takeIf { it.isNotEmpty() } ?: longArrayOf(erlaubt.minOrNull() ?: 1L)
            (if (passt == null) Laengen.zufall(hoechst, summe, z) else Laengen.auswahl(hoechst, summe, passt, z)).forEachIndexed { i, s -> l[m[i]].schlaege = s.toInt() } } }

    /** Nach einer Änderung an den Stücklängen wieder auf [bis] ms bringen. [alt] = der Film davor: Dort steht, wo er beginnt und wie weit es bis zum Drop ist. */
    fun halten(alt: Plan, bis: Long) {
        if (!getaktet || l.isEmpty() || bis < 500) return; val t = takt!!; val per = schlagMs(); val ad = if (alt.getaktet) alt.dropStueck else -1; val d = dropStueck; val vorn = if (d > 0 && ad > 0) alt.l.take(ad).sumOf { maxOf(1, it.schlaege) }.toLong() else 0L
        val e0 = if (vorn > 0) t.naechster(drop / 1000) - vorn.toInt() else erster; val schluss = musik!!.dauer / 1000.0; val drin = alt.grenzen().let { (alt.musikAbUs + it.last() - it.first()) / 1e6 } <= schluss + .1   // lief der Film schon über das Lied hinaus, darf er das weiter
        val grenze = if (drin) minOf(schluss, t.zeit(e0) + bis / 1000.0) else t.zeit(e0) + bis / 1000.0; var ende = e0 + 1; while (t.zeit(ende + 1) <= grenze + .02) ende++
        fun teil(a: List<Stueck>, reserve: List<Stueck>, ziel: Long): List<Stueck> { val q = a + reserve; fun hoechst(k: Stueck) = if (k.video) maxOf(1L, (k.d.dauer / k.mittel(0) / per).toLong()) else 256L
            return Laengen.halten(LongArray(q.size) { q[it].schlaege.toLong() }, BooleanArray(q.size) { q[it].fest }, LongArray(q.size) { hoechst(q[it]) }, a.size, ziel, HOECHSTENS).map { (i, s, runde) -> val k = q[i.toInt()]; (if (runde == 0L) k else k.kopie().also { n -> n.fest = false; n.text = ""; n.drop = false
                // Beim Wiederholen die nächste Stelle derselben Aufnahme zeigen statt noch einmal dasselbe
                if (n.video && !n.gleich) { val lang = (s * per * n.mittel(0)).toLong(); val platz = n.d.dauer - lang; if (platz > 0) { n.von = (n.von + runde * lang) % platz; n.bis = n.von + lang } } }).also { it.schlaege = s.toInt() } } }
        val weg = quellen.filter { i -> l.none { it.herkunft == i || it.d.id == i } && i != musik?.id }.mapNotNull { Bestand.ding(it) }.filter { it.art == VIDEO || it.art == BILD }; val mittel = l.map { it.schlaege }.sorted()[l.size / 2]
        val reserve = weg.map { x -> Stueck(x).also { k -> k.schlaege = mittel; val lang = (mittel * per).toLong(); k.von = if (k.video) maxOf(0L, (x.dauer - lang) / 2) else 0; k.bis = k.von + maxOf(200L, if (k.video) minOf(lang, x.dauer) else lang); k.laut = if (musik!!.art == VIDEO) 0f else 1f } }
        val neu = if (vorn > 0 && e0 + vorn < ende) { val a = teil(l.subList(0, d).toList(), emptyList(), vorn); val b = teil(l.subList(d, l.size).toList(), reserve, ende - e0 - vorn); a + b.also { it.forEachIndexed { i, k -> k.drop = i == 0 } } } else teil(l.toList(), reserve, (ende - e0).toLong())
        l.clear(); l += neu; if (l.none { it.drop }) { if (drop >= 0) musikAb = Math.round(t.zeit(e0) * 1000); drop = -1.0 }
    }
    /** Bringt den Film auf die Länge der Musik. [ganz] = ab dem Anfang des Lieds, sonst ab der gewählten Stelle. [bis] > 0: nur so lang (ms im Film), etwa weil die Musik gekürzt ist; dann geht es auch ohne Filmmusik, nur mit der Tonleiste. Gesperrte Stücke behalten ihre Länge. */
    fun strecken(art: Int, ganz: Boolean, bis: Long = 0) {
        if (musik == null && bis <= 0) throw Grund("Wähle zuerst ein Lied."); if (l.isEmpty()) throw Grund("Im Film ist noch nichts."); ziel = bis
        // Endete die Musik vor dem Film, endet der Film jetzt mit ihr
        if (bis > 0) l.indexOfLast { it.haupt > .005f }.let { i -> if (i >= 0) for (k in i + 1 until l.size) l[k].haupt = l[i].haupt }
        // Was gerade zu sehen ist, wird zur Grundlage; Rampen werden gleichmäßig, sobald sich das Tempo ändern muss
        val g0 = grenzen(); val alt = l.indices.map { i -> l[i].kopie().also { k -> val q = quelle(i, g0); if (k.video) { k.von = q.first; k.bis = q.second } else k.bis = (g0[i + 1] - g0[i]) / 1000 } }; val lang0 = LongArray(l.size) { (g0[it + 1] - g0[it]) / 1000 }
        if (!getaktet) { if (ganz) musikAb = 0; l.clear(); l += strecke(alt, lang0, if (bis > 0) bis else musik!!.dauer - musikAb, art, 1.0) { k, n -> if (!k.video) k.bis = n }; return }
        val t = takt!!; val per = schlagMs(); val e0 = if (ganz) t.naechster(0.0).let { x -> var i = x; while (t.zeit(i) < -1e-6) i++; i } else erster; var ende = e0 + 1; val schluss = musik!!.dauer / 1000.0; val grenze = if (bis > 0) minOf(schluss, t.zeit(e0) + bis / 1000.0) else schluss; while (t.zeit(ende + 1) <= grenze + .02) ende++
        val tun = { k: Stueck, n: Long -> k.schlaege = n.toInt() }; val d = dropStueck; val db = if (d > 0) t.naechster(drop / 1000) else -1
        if (d > 0 && db > e0 && db < ende && art != WIEDERHOLEN) { val vorn = strecke(alt.subList(0, d), lang0.copyOfRange(0, d), (db - e0).toLong(), art, per, tun); val hinten = strecke(alt.subList(d, alt.size), lang0.copyOfRange(d, alt.size), (ende - db).toLong(), art, per, tun); l.clear(); l += vorn; l += hinten; l.forEachIndexed { i, k -> k.drop = i == vorn.size } }
        else { l.clear(); l += strecke(alt, lang0, (ende - e0).toLong(), art, per, tun); l.forEach { it.drop = false }; drop = -1.0; musikAb = Math.round(t.zeit(e0) * 1000) }
    }
    /** [ziel] in Einheiten zu je [per] ms. [setz] trägt die neue Länge ein. */
    private fun strecke(alt: List<Stueck>, lang: LongArray, ziel: Long, art: Int, per: Double, setz: (Stueck, Long) -> Unit): List<Stueck> {
        if (ziel < 1) throw Grund("Dahinter ist keine Musik mehr."); val n = alt.size; val zielMs = ziel * per; val langsamst = if (art == VON_SELBST) .5 else .25
        // Bis wohin darf ein Stück wachsen? Höchstens bis dorthin, wo ein anderes Stück derselben Aufnahme anfängt, sonst sähe man dasselbe doppelt
        val von = LongArray(n); val bis = LongArray(n); for (i in 0 until n) { val k = alt[i]; von[i] = k.von; bis[i] = k.bis; if (k.video && art == VON_SELBST && !k.fest) { val andere = alt.filter { it !== k && it.d.id == k.d.id }; if (andere.none { it.von < k.bis && it.bis > k.von }) { von[i] = andere.filter { it.bis <= k.von }.maxOfOrNull { a -> (a.bis + k.von) / 2 } ?: 0; bis[i] = andere.filter { it.von >= k.bis }.minOfOrNull { a -> (a.von + k.bis) / 2 } ?: k.d.dauer } } }
        fun hoechst(i: Int, tempo: Double): Double = if (alt[i].fest) lang[i].toDouble() else if (!alt[i].video) maxOf(lang[i].toDouble(), if (art == TEMPO) lang[i] * 4.0 else 10_000.0) else (bis[i] - von[i]) / tempo
        val fassung = alt.indices.sumOf { hoechst(it, langsamst) }
        val runden = if (art == WIEDERHOLEN) Math.ceil(zielMs / maxOf(1L, lang.sum())).toInt() else Math.ceil(zielMs / fassung - 1e-6).toInt(); val mal = runden.coerceIn(1, maxOf(1, HOECHSTENS / n)); if (runden > mal) throw Grund("So viele Wiederholungen gehen nicht. Nimm mehr oder längere Aufnahmen dazu.")
        val m = minOf(n.toLong() * mal, ziel).toInt(); val o = (0 until m).map { alt[it % n].kopie().also { k -> if (it >= n) { k.fest = false; k.text = "" } } }
        if (art == WIEDERHOLEN) { val roh = LongArray(m) { maxOf(1L, Math.round(lang[it % n] / per)) }; var da = 0L; val r = ArrayList<Stueck>(); for (i in 0 until m) { if (da >= ziel) break; val s = minOf(roh[i], ziel - da); da += s; r += o[i].also { k -> setz(k, s); if (k.video && s < roh[i]) k.bis = maxOf(k.von + 100, k.von + ((k.bis - k.von) * s / roh[i])) } }
            var i = 0; while (da < ziel && r.size < HOECHSTENS) { val s = minOf(roh[i % m], ziel - da); da += s; r += o[i % m].kopie().also { k -> setz(k, s); if (k.video && s < roh[i % m]) k.bis = maxOf(k.von + 100, k.von + ((k.bis - k.von) * s / roh[i % m])) }; i++ }; return r }
        val fest = (0 until m).filter { it < n && alt[it].fest }; val frei = (0 until m) - fest.toSet(); val festSumme = fest.sumOf { maxOf(1L, Math.round(lang[it] / per)) }; val neu = LongArray(m) { maxOf(1L, Math.round(lang[it % n] / per)) }
        if (frei.isEmpty() || ziel - festSumme < frei.size) throw Grund("Mit den gesperrten Stücken geht das nicht auf. Entsperre welche und versuch es noch einmal.")
        // Erst mehr von jeder Aufnahme zeigen; reicht das nicht, laufen alle entsprechend langsamer
        val normal = LongArray(frei.size) { val i = frei[it] % n; maxOf(1L, Math.ceil(hoechst(i, if (art == TEMPO) .25 else alt[i].mittel(0)) / per - 1e-6).toLong().coerceAtLeast(1)) }; val gew = DoubleArray(frei.size) { lang[frei[it] % n].toDouble() }; var v = Laengen.verteilen(gew, normal, ziel - festSumme)
        if (v.sum() < ziel - festSumme) v = Laengen.verteilen(DoubleArray(frei.size) { normal[it].toDouble() }, LongArray(frei.size) { val i = frei[it] % n; maxOf(1L, Math.ceil(hoechst(i, .25) / per).toLong()) }, ziel - festSumme)
        frei.forEachIndexed { j, i -> neu[i] = v[j] }
        for (i in 0 until m) { val k = o[i]; val ms = neu[i] * per; setz(k, neu[i]); if (!k.video || (i < n && k.fest)) continue; val a = von[i % n]; val b = bis[i % n]
            if (art == TEMPO) { k.tempo = ((b - a) / ms).toFloat().coerceIn(.25f, 4f); k.rampe = 0 }
            val brauch = ms * k.mittel(if (per == 1.0) 0 else k.schlaege); if (brauch <= b - a + 1) { k.von = k.von.coerceIn(a, maxOf(a, b - brauch.toLong())); k.bis = k.von + brauch.toLong() } else { k.von = a; k.bis = b; k.rampe = 0; k.tempo = ((b - a) / ms).toFloat().coerceIn(.25f, 4f) } }
        return o
    }

    fun json(): Map<String, Any?> = mapOf("l" to l.map { it.json() }, "format" to format, "fuellen" to fuellen, "balken" to balken, "balkenSaat" to balkenSaat, "randFx" to randFx, "randKraft" to randKraft, "randOft" to randOft, "randMix" to randMix, "profil" to profil, "weich" to weich, "hand" to hand, "ueber" to ueber, "fx" to fx, "fxWo" to fxWo, "kraft" to kraft, "filter" to filter, "feuer" to feuer, "spur" to spur,
        "musik" to musik?.id, "musikAb" to musikAb, "ziel" to ziel, "laenge" to laenge, "musikLaut" to musikLaut, "tonLaut" to tonLaut, "ausblenden" to ausblenden, "platz" to platz, "angleich" to angleich, "imTakt" to imTakt, "dBpm" to dBpm, "dMs" to dMs, "drop" to drop, "tonband" to tonband.map { it.json() }, "quellen" to quellen, "feldB" to feldB, "feldH" to feldH)

    /** Was die Oberfläche zum Zeichnen braucht. Übergänge, Rampen und Fahrten kommen fertig gerechnet, damit die Vorschau nichts nachbauen muss. */
    fun ansicht(): Map<String, Any?> {
        val g = grenzen(); fun r(x: Double): Double { return Math.round(x * 10000) / 10000.0 }
        val (w, h) = masse(960); val a = Lage(); val b = Lage()
        val gewinn = if (angleich) Farbmittel.rechnen(this) { _, _ -> } else emptyMap()
        val ra = raender(g)
        return mapOf("raender" to ra.map { mapOf("i" to it.i, "s" to it.seite, "ab" to it.ab / 1000.0, "bis" to it.bis / 1000.0, "id" to it.d.id, "von" to it.von, "tempo" to it.tempo, "ort" to it.ort) }, "grenzen" to g.map { it / 1000.0 }, "musikAbMs" to musikAbUs / 1000.0, "bpm" to takt?.bpm, "takt" to getaktet, "dropPasst" to dropPasst, "schlaege" to raster(g), "b" to w, "h" to h,
            "stuecke" to l.indices.map { i ->
                val k = l[i]; val lang = (g[i + 1] - g[i]) / 1e6; val q = quelle(i, g); val wi = wirkung(i, g); val n = Math.ceil(lang * 60).toInt()
                val laeufe = ArrayList<Any>(); var lauf: ArrayList<Any>? = null; var ab = 0
                for (j in 0 until minOf(n, 60 * 600)) { val x = Wirkung.bei(wi, j / 60.0, a, b)
                    if (x.ruhig && x.deck >= 1 && x.hell >= 1) { lauf?.let { laeufe += mapOf("a" to ab, "w" to it) }; lauf = null }
                    else { if (lauf == null) { lauf = ArrayList(); ab = j }; lauf.add(doubleArrayOf(r(x.zoom), r(x.x), r(x.y), r(x.winkel), r(x.weiss), r(x.hell), r(x.deck))) } }
                lauf?.let { laeufe += mapOf("a" to ab, "w" to it) }
                val ra = k.rampe(if (getaktet) k.schlaege else 0); val (bw, bh, deckt) = lage(k, w, h)
                mapOf("von" to q.first, "bis" to q.second, "wirkung" to laeufe, "stand" to r(stand(i, lang)), "bw" to r(bw / w), "bh" to r(bh / h), "deckt" to deckt, "ueber" to ueberVon(i),
                    "weg" to ra?.let { x -> (0..64).map { r(x.video(it / 64.0) * lang) } }, "fahrt" to if (k.bewegt) (0..(if (k.fahrt == 0) 0 else 24)).map { p -> ort(k, p / 24.0, w, h).map { r(it) } } else null,
                    "gewinn" to gewinn[k.herkunft], "kurz" to (getaktet && k.video && (g[i + 1] - g[i]) / 1000 * k.mittel(k.schlaege) > k.d.dauer + 60)) })
    }
    /** Schlagzeiten im Film (ms); die Eins ist negativ */
    private fun raster(g: LongArray): List<Double>? {
        if (!getaktet) return null; val t = takt!!; val e = erster; val z0 = t.zeit(e); val o = ArrayList<Double>(); var i = e
        while (o.size < 60_000) { val z = Math.round((t.zeit(i) - z0) * 10000) / 10.0; if (z > g.last() / 1000.0 + 1) break; o += if (t.istEins(i)) -z - .001 else z; i++ }
        return o
    }

    companion object {
        const val VON_SELBST = 0; const val TEMPO = 1; const val WIEDERHOLEN = 2
        /** So viele Stücke darf ein Film haben */ const val HOECHSTENS = 6000
        val VERHAELTNIS = doubleArrayOf(16 / 9.0, 9 / 16.0, 1.0, 4 / 5.0, 4 / 3.0, 43 / 18.0)
        /** 21:9 wie die Bildschirme: 2560 × 1080, 3440 × 1440 (UWQHD); breiter als 3840 spielen viele Geräte nicht ab */
        private fun ultrabreit(kurz: Int) = when { kurz == 1080 -> 2560 to 1080; kurz > 1440 -> 3840 to 1608; else -> kurz * 43 / 18 / 2 * 2 to kurz }
        fun lies(j: J): Plan {
            val p = Plan(); j.a("l").mapNotNull { Stueck.lies(J(it)) }.take(HOECHSTENS).forEach { p.l += it }
            p.format = j.i("format").coerceIn(0, 5); p.fuellen = j.b("fuellen"); p.balken = j.i("balken").coerceIn(0, 2); p.balkenSaat = j.l("balkenSaat", 1); p.randFx = j.i("randFx").coerceIn(RandWirkung.NAMEN.indices); p.randKraft = j.f("randKraft", 1f).coerceIn(0f, 2f); p.randMix = j.i("randMix", RandWirkung.ALLE) and RandWirkung.ALLE; p.randOft = j.f("randOft", 1f).coerceIn(0f, 1f); p.profil = j.s("profil").take(40); p.weich = j.b("weich", true); p.hand = j.b("hand")
            p.ueber = j.i("ueber").coerceIn(0, 7); p.fx = j.i("fx").coerceIn(0, 15); p.fxWo = j.i("fxWo", 1).coerceIn(0, 2); p.kraft = j.f("kraft", .6f).coerceIn(0f, 1f); p.filter = j.i("filter").coerceIn(Farbe.FILTER.indices); p.feuer = j.f("feuer").coerceIn(0f, 1f); p.spur = if (p.feuer > 0) j.f("spur").coerceIn(0f, 5f) else 0f
            p.musik = Bestand.ding(j.s("musik")); p.musikAb = j.l("musikAb").coerceAtLeast(0); p.ziel = j.l("ziel").coerceIn(0, 6 * 3_600_000L); p.laenge = j.l("laenge").coerceIn(0, 6 * 3_600_000L); p.musikLaut = j.f("musikLaut", .8f).coerceIn(0f, 2f); p.tonLaut = j.f("tonLaut", 1f).coerceIn(0f, 2f)
            p.ausblenden = j.b("ausblenden", true); p.platz = j.b("platz"); p.angleich = j.b("angleich"); p.imTakt = j.b("imTakt"); p.dBpm = j.f("dBpm").coerceIn(-20f, 20f); p.dMs = j.f("dMs").coerceIn(-500f, 500f)
            p.drop = j.d("drop", -1.0); p.quellen = j.a("quellen").filterIsInstance<String>().take(2000); p.feldB = j.i("feldB").coerceIn(0, 4096) / 2 * 2; p.feldH = j.i("feldH").coerceIn(0, 4096) / 2 * 2; if (p.feldB < 2 || p.feldH < 2) { p.feldB = 0; p.feldH = 0 }
            j.a("tonband").mapNotNull { Tonstueck.lies(J(it)) }.take(Tonband.HOECHSTENS).forEach { p.tonband += it }
            val m = p.musik
            if (m != null && p.imTakt) p.takt = Lied.hoeren(m).takt?.let { r -> r.kopie().also { if (p.dBpm != 0f) it.tempo(r.bpm + p.dBpm, if (p.drop >= 0) p.drop / 1000 else p.musikAb / 1000.0); it.schub = p.dMs / 1000.0 } }
            // Wo das Hauptvideo zu Ende ist, kann es nichts Passendes mehr zeigen: Das Stück endet dann mit ihm
            val tv = p.tonvideo; if (tv != null && !p.getaktet) for (i in p.l.indices) { val k = p.l[i]; if (!p.zumTon(k)) continue; val o = p.musikAb + p.grenzen()[i] / 1000; if (o > tv.dauer - 300) k.gleich = false else if (o + k.frei > tv.dauer) { k.von = o; k.bis = tv.dauer } }
            return p
        }
    }
}

/** Tempo, Schläge und Drop eines Lieds; einmal gehört bleibt es gemerkt */
object Lied {
    class Gehoert(val h: Takt.Companion.Huelle, val takt: Takt?, val drops: List<Int>)
    private val l = Collections.synchronizedMap(object : LinkedHashMap<String, Gehoert>(8, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Gehoert>?) = size > 12 })
    private val sperren = ConcurrentHashMap<String, Any>()
    fun hoeren(d: Ding): Gehoert {
        val k = "${d.id}/${d.geaendert}"; l[k]?.let { return it }
        return synchronized(sperren.computeIfAbsent(k) { Any() }) { l[k] ?: neu(d).also { l[k] = it } }
    }
    private fun neu(d: Ding): Gehoert {
        if (d.fern) throw Grund("„${d.name}“ liegt nur in OneDrive. Hol das Lied zuerst auf den PC.")
        if (d.dauer > 3 * 3_600_000L) throw Grund("Für den Takt ist dieses Lied zu lang (höchstens drei Stunden).")
        val p = Ff.start("-i", d.ein, "-vn", "-sn", "-map", "0:a:0", "-ac", "1", "-ar", Takt.RATE.toString(), "-f", "f32le", "-"); p.outputStream.close()
        // Gleich in Zahlen umwandeln: Ein langes Set stünde sonst doppelt im Speicher
        var f = FloatArray((d.dauer / 1000 + 3).toInt() * Takt.RATE); var n = 0; val b = ByteArray(1 shl 16); val z = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        p.inputStream.use { e -> while (true) { val m = e.readNBytes(b, 0, b.size) / 4; if (m == 0) break; if (n + m > f.size) f = f.copyOf(n + m + f.size / 4); z.asFloatBuffer().get(f, n, m); n += m } }; if (n < 2000) throw Grund(if (d.art == VIDEO) "In diesem Video ist kein Ton." else "Dieses Lied lässt sich nicht lesen."); if (n != f.size) f = f.copyOf(n)
        val h = Takt.huelle(f); val t = LiederBau.takt(d.datei) ?: Takt.finden(h); return Gehoert(h, t, if (t != null) Takt.drops(h, t) else emptyList())
    }
    /** Wellenform für die Anzeige, 0..1 */
    fun welle(d: Ding, n: Int): FloatArray {
        val h = hoeren(d).h.voll; val o = FloatArray(n); var g = 1e-9f
        for (i in 0 until n) { val a = (h.size.toLong() * i / n).toInt(); val b = minOf(h.size, maxOf(a + 1, (h.size.toLong() * (i + 1) / n).toInt())); var s = 0f; for (k in a until b) s += h[k]; o[i] = Math.sqrt((s / maxOf(1, b - a)).toDouble()).toFloat(); g = maxOf(g, o[i]) }
        for (i in 0 until n) o[i] /= g
        return o
    }
}

/** Mittlere Farben der Aufnahmen für „Farben angleichen“ */
object Farbmittel {
    private val da = ConcurrentHashMap<String, FloatArray>()
    private fun von(d: Ding): FloatArray = da.getOrPut("${d.id}/${d.geaendert}") {
        val l = (if (d.art == VIDEO) listOf(.15, .5, .85) else listOf(0.0)).mapNotNull { a -> runCatching {
            val b = Bilder.masse(if (d.art == VIDEO) Bilder.ausFf(d, (d.dauer * a).toLong(), 160) else Bilder.lesen(d, 160), 48, 48); val s = FloatArray(3); var n = 0
            // Ausgefressenes und reines Schwarz sagen nichts über die Farbe
            for (c in px(b)) { val r = c shr 16 and 255; val g = c shr 8 and 255; val u = c and 255; val m = maxOf(r, g, u); if (m > 250 || m < 6) continue; s[0] += r / 255f; s[1] += g / 255f; s[2] += u / 255f; n++ }
            if (n < 60) null else FloatArray(3) { s[it] / n } }.getOrNull() }
        if (l.isEmpty()) FloatArray(0) else FloatArray(3) { i -> l.map { it[i] }.average().toFloat() }
    }
    fun rechnen(p: Plan, melde: (String, Float) -> Unit): Map<String, FloatArray> {
        val l = p.l.map { it.herkunft }.distinct().mapNotNull { Bestand.ding(it) }; val w = java.util.concurrent.atomic.AtomicInteger()
        val m = l.parallelStream().map { d -> von(d).also { melde("Farben werden verglichen", w.incrementAndGet() / l.size.toFloat()) } }.toList()
        val gut = l.indices.filter { m[it].isNotEmpty() }; val r = Angleich.rechnen(gut.map { m[it] }); return gut.indices.associate { l[gut[it]].id to r[it] }
    }
}

object Auto {
    private class Fest(val k: Stueck, val von: Double, val lang: Double, val schlag: Int)
    /** Baut den Film [p] neu aus [quellen]. Gesperrte Stücke bleiben an ihrem Platz. */
    fun schneiden(p: Plan, alle: List<Ding>, stil: Int, sek: Double, anzahl: Int, lupe: Int, mitDrop: Boolean, saat: Long, momente: Map<String, List<AutoSchnitt.Moment>>, /** ruhig beginnen, ruhig ausklingen */ einstieg: Boolean, ausklang: Boolean, melde: (String, Float) -> Unit, ab: () -> Boolean, /** Kommt der Ton aus einem Video: 0 = es ist nicht zu sehen, 1 = ab und zu, 2 = jedes zweite Stück */ selbst: Int = 0, /** jede Aufnahme mindestens einmal */ jede: Boolean = false, abstand: Double = 1.0) {
        val mu = p.musik ?: throw Grund("Wähle zuerst ein Lied."); val quellen = Doppelt.einmal(alle.filter { it.id != mu.id }, momente.keys, ab); if (quellen.isEmpty() && mu.art == VIDEO) throw Grund("Der Ton kommt schon aus diesem Video. Nimm noch andere Videos oder Bilder dazu, die Piks darüberlegen kann."); if (quellen.isEmpty()) throw Grund("Es sind keine Videos oder Bilder da.")
        melde("Piks hört sich das Lied an", -1f); val h = Lied.hoeren(mu); val q = Auge.quellen(quellen, momente, melde, ab); melde("Der Schnitt entsteht", -1f)
        // Was in gesperrten Stücken schon zu sehen ist, soll nicht noch einmal kommen
        val altG = p.grenzen(); val belegt = p.l.indices.filter { p.l[it].fest && p.l[it].video }.mapNotNull { i -> val n = quellen.indexOfFirst { it.id == p.l[i].d.id }; if (n < 0) null else p.quelle(i, altG).let { longArrayOf(n.toLong(), it.first, it.second) } }
        if (minOf(sek, mu.dauer / 1000.0) > 1800) melde("Der Schnitt entsteht. Bei langen Sets dauert das einige Minuten", -1f)
        // Ein sehr langes Set bekäme zu viele Stücke: dann ruhiger schneiden, statt den Film früher enden zu lassen
        fun los(s: Int) = AutoSchnitt.machen(h.h, h.takt, if (mitDrop) h.drops else emptyList(), q, s, minOf(sek, mu.dauer / 1000.0), mitDrop, null, Plan.HOECHSTENS, saat, if (anzahl > 0) anzahl + 1 else 0, lupe, belegt, einstieg, ausklang, jede && quellen.size > 2, abstand)
        var r = los(stil); var ruhiger = stil; while (r != null && r.teile.size >= Plan.HOECHSTENS && ruhiger > 0) { if (ab()) throw InterruptedException("abgebrochen"); r = los(--ruhiger) }; if (r == null) throw Grund("Der Autoschnitt hat hier nicht geklappt. Nimm ein längeres Lied oder andere Aufnahmen.")
        val laut = p.l.groupBy { it.d.id }.mapValues { it.value.first().laut }; val war = p.getaktet; val gAlt = p.grenzen()
        val fest = p.l.indices.filter { p.l[it].fest }.map { i -> Fest(p.l[i], gAlt[i] / 1e6, (gAlt[i + 1] - gAlt[i]) / 1e6, if (war) p.l.take(i).sumOf { maxOf(1, it.schlaege) } else -1) }
        val neu = r.teile.map { s -> Stueck(quellen[s.quelle]).also { k ->
            k.von = s.von; k.bis = if (k.video) maxOf(s.bis, s.von + 100) else maxOf(200, s.bis); k.schlaege = maxOf(1, s.platz.schlaege); k.ueber = s.platz.ueber; k.fx = s.platz.fx
            if (k.video) { k.rampe = s.platz.rampe; k.tempo = s.platz.tempo }
            k.drop = s.platz.drop; k.laut = laut[k.d.id] ?: if (mu.art == VIDEO) 0f else 1f } }
            .mapIndexed { i, k -> val s = r.teile[i].platz
                // Das Tonvideo dazwischen, genau an der Stelle, die gerade klingt: so passen Bild und Ton immer zusammen
                if (mu.art != VIDEO || selbst == 0 || s.moment || i % (if (selbst == 2) 2 else 4) != 0) k
                else Stueck(mu).also { n -> val lang = Math.round(s.lang * 1000); n.gleich = true; n.von = Math.round(s.von * 1000).coerceIn(0, maxOf(0, mu.dauer - lang)); n.bis = n.von + maxOf(100, lang); n.schlaege = k.schlaege; n.ueber = k.ueber; n.fx = k.fx; n.drop = k.drop; n.laut = 0f } }
        p.takt = h.takt; p.imTakt = h.takt != null; p.dBpm = 0f; p.dMs = 0f; p.musikAb = Math.round(r.start * 1000); p.drop = if (r.drop >= 0) r.drop * 1000 else -1.0; p.ueber = Wirkung.HART; p.fx = 0
        p.fxWo = if (stil == AutoSchnitt.WILD) Wirkung.JE_SCHLAG else Wirkung.JE_TAKT; p.kraft = if (stil == AutoSchnitt.WILD) .7f else .5f; p.quellen = quellen.map { it.id }; p.l.clear()
        if (fest.isEmpty()) { p.l += neu; return }
        // Ein Zähler ist ein Schlag, ohne Takt eine Millisekunde
        val per = h.takt?.let { 60000 / it.bpm } ?: 1.0; val imT = h.takt != null
        val teile = Sperre.einsetzen(neu.map { if (imT) it.schlaege.toLong() else maxOf(1, it.frei) }, fest.map { (if (imT && it.schlag >= 0) it.schlag.toLong() else Math.round(it.von * 1000 / per)) to (if (imT && it.schlag >= 0) maxOf(1, it.k.schlaege).toLong() else maxOf(1L, Math.round(it.lang * 1000 / per))) }, if (imT) 1 else 250)
        for (t in teile) {
            if (t.fest >= 0) { val k = fest[t.fest].k; if (imT) k.schlaege = t.lang.toInt(); k.drop = false; p.l += k; continue }
            val k = neu[t.alt].kopie(); if (k.video) k.von = (k.von + (t.vorn * per * k.mittel(0)).toLong()).coerceAtMost(maxOf(0, k.d.dauer - 300))
            if (imT) k.schlaege = t.lang.toInt()
            val lang = t.lang * per; k.bis = if (k.video) (k.von + (lang * k.mittel(0)).toLong()).coerceIn(k.von + 100, maxOf(k.von + 100, k.d.dauer)) else maxOf(200, lang.toLong()); k.drop = false; p.l += k
        }
        // Der Drop zählt nur, wenn dort noch ein Stück anfängt
        if (p.drop >= 0) { val soll = neu.takeWhile { !it.drop }.sumOf { it.schlaege }; var b = 0; for (k in p.l) { if (b == soll) { k.drop = true; break }; b += k.schlaege }; if (p.l.none { it.drop }) p.drop = -1.0 }
    }
    /** Übergänge und Effekte passend zur Musik, ohne den Schnitt zu ändern */
    fun passend(p: Plan, stil: Int, saat: Long) {
        val mu = p.musik ?: throw Grund("Wähle zuerst ein Lied."); val h = Lied.hoeren(mu); val g = p.grenzen(); val ab = p.musikAbUs / 1e6
        AutoSchnitt.passend(h.h, DoubleArray(g.size) { ab + g[it] / 1e6 }, p.l.indexOfFirst { it.drop }, stil, saat).forEachIndexed { i, s -> p.l[i].ueber = s.ueber; p.l[i].fx = s.fx }
    }
}
