package de.gansklebrig.piks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.SurfaceTexture
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Schrift über einem Stück. [lage] 0 oben, 1 Mitte, 2 unten · [gr] 0..2 · [art] 1 = Zierschrift · [ganz] bleibt das ganze Stück stehen, sonst drei Sekunden */
class Titel(var text: String, var lage: Int = 1, var gr: Int = 1, var art: Int = 1, var gold: Boolean = true, var ganz: Boolean = false, /** ein Wort nach dem anderen, auf den Schlag */ var takt: Boolean = false) {
    fun kopie() = Titel(text, lage, gr, art, gold, ganz, takt)
    val woerter get() = text.trim().split(Regex("\\s+")).size
    /** So viele Wörter sind [seit] µs nach Stückanfang zu sehen; [schlaege] = Zeiten in s, [lang] = Länge des Stücks in s */
    fun sichtbar(seit: Long, schlaege: DoubleArray, lang: Double): Int { if (!takt) return -1; val n = woerter; val ende = if (ganz) lang else minOf(lang, 3.0); val z = schlaege.filter { it < ende * .8 }.ifEmpty { listOf(0.0) }; val je = Math.ceil(n / z.size.toDouble()).toInt(); return minOf(n, z.count { it <= seit / 1e6 + .004 } * je) }
    fun deckkraft(seit: Long, dauer: Long): Float { val ende = if (ganz) dauer else minOf(dauer, 3_000_000L); val weich = minOf(400_000L, ende / 3).coerceAtLeast(1); return minOf(seit.toFloat() / weich, (ende - seit).toFloat() / weich, 1f).coerceIn(0f, 1f) }
    /** [worte] = nur die ersten so vielen Wörter, −1 = alle; der Umbruch bleibt immer gleich */
    fun malen(c: android.graphics.Canvas, w: Int, h: Int, deck: Float = 1f, worte: Int = -1) {
        if (worte == 0) return
        val k = minOf(w, h); val p = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = k * floatArrayOf(.055f, .085f, .13f)[gr]; color = if (gold) 0xFFE0BC62.toInt() else -1; alpha = (deck * 255).toInt(); typeface = if (art == 1) zier ?: Stil.schrift(Lager.ctx, 600) else Stil.schrift(Lager.ctx, 600); setShadowLayer(textSize * .12f, 0f, textSize * .03f, ((deck * 200).toInt() shl 24)) }
        val b = (w * .88f).toInt(); val l = android.text.StaticLayout.Builder.obtain(text, 0, text.length, p, b).setAlignment(android.text.Layout.Alignment.ALIGN_CENTER).build(); val rand = h * .08f
        c.save(); c.translate((w - b) / 2f, when (lage) { 0 -> rand; 1 -> (h - l.height) / 2f; else -> h - rand - l.height })
        if (worte < 0) l.draw(c) else { var e = 0; var k = 0; for (m in Regex("\\S+").findAll(text)) { if (k++ == worte) break; e = m.range.last + 1 }; for (z in 0 until l.lineCount) { val a = l.getLineStart(z); if (a >= e) break; val r = if (e >= l.getLineVisibleEnd(z)) b.toFloat() + w else l.getPrimaryHorizontal(e) + p.textSize * .06f; c.save(); c.clipRect(-w.toFloat(), l.getLineTop(z).toFloat() - p.textSize * .1f, r, l.getLineBottom(z).toFloat() + p.textSize * .1f); l.draw(c); c.restore() } }; c.restore()
    }
    fun json(): org.json.JSONObject = org.json.JSONObject().put("t", text).put("l", lage).put("g", gr).put("a", art).put("f", gold).put("z", ganz).put("k", takt)
    companion object { private val zier by lazy { runCatching { android.graphics.Typeface.createFromAsset(Lager.ctx.assets, "schrift/Marcellus.ttf") }.getOrNull() }
        fun lies(j: org.json.JSONObject) = Titel(j.getString("t"), j.optInt("l", 1), j.optInt("g", 1), j.optInt("a", 1), j.optBoolean("f", true), j.optBoolean("z"), j.optBoolean("k")) }
}

/** Ein Stück im Film: ein Video (Ausschnitt von/bis in ms) oder ein Foto (bis = Standzeit) */
class Clip(val m: Medium) {
    var von = 0L; var bis = if (m.art == VIDEO) maxOf(500L, m.dauer) else 3500L
    var tempo = 1f; /** 0 = gleichmäßig, sonst eine [Rampe]; [tempo] zählt dann nicht */ var rampe = 0; /** dieses Stück beginnt genau auf dem Drop */ var drop = false; var titel: Titel? = null
    /** Länge in Schlägen, wenn im Takt geschnitten wird */
    var schlaege = 4
    /** Übergang am Anfang dieses Stücks ([Wirkung]), -1 = wie im ganzen Film · Effekte als Bits, -1 = wie im ganzen Film */
    var ueber = -1; var fx = -1
    /** Lautstärke dieses Stücks, 1 = wie aufgenommen, 0 = stumm, höchstens 2 */ var laut = 1f
    /** gesperrt: der Autoschnitt und der Würfel lassen dieses Stück stehen */ var fest = false
    /** zeigt das Video, von dem der Ton kommt, genau an der Stelle, die gerade klingt ([FilmPlan.zumTon]) */ var gleich = false
    /** wie laut an diesem Stück der Ton ist, der durch den ganzen Film läuft (Lied oder Hauptvideo); 0 = hier herausgeschnitten */ var haupt = 1f
    /** [Ausschnitt]: Vergrößerung, Lage −1..1, Kamerafahrt */ var zoom = 1f; var zx = 0f; var zy = 0f; var fahrt = 0
    val bewegt get() = zoom > 1.001f || fahrt != 0
    /** [Umkehr]: [m] ist dann der Zwischenfilm, [ur] die eigentliche Aufnahme mit ihrem Ausschnitt */ var kehr = 0; var ur: Medium? = null; var urVon = 0L; var urBis = 0L
    /** Die Aufnahme aus der Galerie, aus der dieses Stück stammt */
    val herkunft get() = ur ?: m
    /** Alles, was nicht am Video selbst hängt, auf ein anderes übertragen */
    fun gestalt(k: Clip) { k.tempo = tempo; k.rampe = rampe; k.drop = drop; k.titel = titel?.kopie(); k.schlaege = schlaege; k.ueber = ueber; k.fx = fx; k.laut = laut; k.haupt = haupt; k.fest = fest; k.zoom = zoom; k.zx = zx; k.zy = zy; k.fahrt = fahrt }
    val video get() = m.art == VIDEO
    /** eigene Länge in ms, ohne Takt */
    val frei get() = if (video) ((bis - von) / mittel(0)).toLong() else bis
    private var r: Rampe? = null
    /** Die Rampe für ein Stück von [n] Schlägen (0 = ohne Takt) */
    fun rampe(n: Int): Rampe? { if (rampe == 0 || !video) return null; val p = Rampe.punkt(n); val a = r; return if (a != null && a.art == rampe && a.punkt == p) a else Rampe(rampe, p).also { r = it } }
    /** Durchschnittliches Tempo */
    fun mittel(n: Int) = rampe(n)?.mittel ?: tempo.toDouble()
    /** läuft mit normalem Tempo, also mit Ton */
    val normal get() = tempo == 1f && rampe == 0
    fun kopie() = Clip(m).also { it.von = von; it.bis = bis; it.tempo = tempo; it.rampe = rampe; it.drop = drop; it.titel = titel?.kopie(); it.schlaege = schlaege; it.ueber = ueber; it.fx = fx; it.laut = laut; it.haupt = haupt; it.fest = fest; it.gleich = gleich; it.zoom = zoom; it.zx = zx; it.zy = zy; it.fahrt = fahrt; it.kehr = kehr; it.ur = ur; it.urVon = urVon; it.urBis = urBis }
    companion object {
        const val TAFEL = -77_000L
        /** Dunkle Fläche für eine Titelkarte */
        fun tafel(c: Context): Medium { val f = File(c.filesDir, "tafel.png"); if (!f.exists()) { val b = Bitmap.createBitmap(1080, 1080, Bitmap.Config.ARGB_8888); b.eraseColor(0xFF0B0B0B.toInt()); f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }; return Medium(TAFEL, BILD, Uri.fromFile(f), "Titelkarte", "", 0, 1080, 1080, f.length(), 0, "image/png", 1, f) }
    }
}

class FilmPlan {
    val clips = ArrayList<Clip>()
    /** 0 quer 16:9, 1 hoch 9:16, 2 Quadrat */
    var format = 0; var fuellen = false; /** lange Kante bei 16:9 */ var kante = 1920; /** H.265 statt H.264 */ var klein = false; /** als Feld im geteilten Bild: feste Größe in Bildpunkten, 0 = eigener Film */ var feldB = 0; var feldH = 0
    /** Was in die Ränder kommt, wenn ein Stück nicht ins Format passt: 0 weich, 1 schwarz, 2 andere Aufnahmen */
    var balken = 0; /** Bewegung in den Rändern, Nummer aus [RandWirkung] */ var randFx = 0; /** ihre Stärke (bis 2) und bei welchem Anteil der Stücke */ var randKraft = 1f; var randOft = 1f; /** welche mitspielen, wenn mehrere an sind */ var randMix = RandWirkung.ALLE; /** geladenes [Profil], nur zum Anzeigen */ var profil = ""; /** jedes Bild für sich kodieren, für [Umkehr]; nie im Entwurf */ var einzeln = false
    /** Musik wird leiser, sobald im Originalton jemand spricht */ var platz = false
    /** Farben der Aufnahmen angleichen; [farben] = Verstärkung je Aufnahme */ var angleich = false; var farben: Map<Long, FloatArray> = emptyMap()
    fun farbe(k: Clip) = if (angleich) farben[k.herkunft.id] else null
    /** Schläge im Stück [i] (s ab Stückanfang), ohne Takt alle 0,45 s */
    fun schlaege(i: Int): DoubleArray { if (!getaktet) return DoubleArray((laenge(i) / 450).toInt().coerceIn(1, 60)) { it * .45 }; val t = takt!!; var b = erster; for (j in 0 until i) b += maxOf(1, clips[j].schlaege); val z = t.zeit(b); return DoubleArray(maxOf(1, clips[i].schlaege)) { t.zeit(b + it) - z } }
    /** Anfang und Ende des Films aus dem Schwarzen */
    var weich = true; /** Schluss genau auf dem Schlag, ohne Abblende */ var hartEnde = false
    /** Übergang und Effekte für alle Stücke, die nichts Eigenes haben; [fxWo] wann, [fxKraft] wie stark */
    /** Übergänge oder Effekte sind von Hand gewählt, nicht vom Autoschnitt */ var hand = false
    var ueber = Wirkung.WEICH; var fx = 0; var fxWo = Wirkung.JE_TAKT; var fxKraft = .6f
    /** Feuer-Look 0 (aus) bis 1; [spur] = Lichtspuren in Sekunden, 0 = keine */
    var feuer = 0f; var spur = 0f
    /** Farben für den ganzen Film (gemerkter Look oder Filter), null = wie aufgenommen */ var look: Farbe? = null
    /** Tonleiste: freie Tonstücke unter dem Film, unabhängig von seinen Schnitten ([Tonband]) */
    val tonband = ArrayList<TonClip>()
    /** Woraus der Autoschnitt schöpft (Medium, von, bis) – damit „andere Version“ wieder das ganze Material hat */
    var quellen: List<Triple<Long, Long, Long>> = emptyList()
    /** Nur für Vorschau-Ausschnitte: das wievielte Stück des ganzen Films steht hier vorn? */
    var nrAb = 0
    fun ueberVon(i: Int): Int { val k = clips.getOrNull(i) ?: return Wirkung.HART; return if (i == 0) Wirkung.HART else if (k.ueber >= 0) k.ueber else ueber }
    fun fxVon(i: Int): Int { val k = clips[i]; return if (k.m.id == Clip.TAFEL) 0 else if (k.fx >= 0) k.fx else fx }
    /** Übergänge und Effekte des Stücks [i] für [Wirkung] */
    fun wirkung(i: Int, g: LongArray = grenzen()): Wirkung.Stueck { val k = clips[i]; val lang = (g[i + 1] - g[i]) / 1e6; val f = fxVon(i); val z = ArrayList<Double>()
        if (f != 0) { if (!getaktet || fxWo == Wirkung.AM_SCHNITT) z += 0.0 else { val t = takt!!; var b = erster; for (j in 0 until i) b += maxOf(1, clips[j].schlaege); val z0 = t.zeit(b); for (j in 0 until maxOf(1, k.schlaege)) if (fxWo == Wirkung.JE_SCHLAG || t.istEins(b + j) || (j == 0 && k.drop)) z += t.zeit(b + j) - z0 } }
        return Wirkung.Stueck(lang, ueberVon(i), if (i + 1 < clips.size) ueberVon(i + 1) else Wirkung.HART, i + nrAb, getaktet, f, fxKraft.toDouble(), z.toDoubleArray(), k.drop) }
    /** So lange steht das Bild am Ende des Stücks (µs) */
    fun standUs(i: Int, laenge: Long): Long = if (!clips[i].video) 0 else (Wirkung.stand(fxVon(i), laenge / 1e6, if (getaktet) 60 / takt!!.bpm else 0.0) * 1e6).toLong()
    var musik: Medium? = null; var musikAb = 0L; /** Gewollte Filmlänge aus der gekürzten Musik (ms), 0 = keine */ var ziel = 0L; /** Die Länge steht fest (auf die Musik gebracht oder von selbst geschnitten): Neues Verteilen ändert sie nicht, siehe [halten] */ var haelt = false; var musikLaut = .8f; var tonLaut = 1f; var ausblenden = true
    /** Im Takt schneiden: [roh] wie erkannt, dazu von Hand [dBpm] (Schläge je Minute) und [dMs] (Versatz) */
    var imTakt = false; var roh: Takt? = null; var dBpm = 0f; var dMs = 0f
    /** Drop der Musik in ms, -1 = keiner; das Stück mit [Clip.drop] beginnt genau dort, der Filmanfang richtet sich danach */
    var drop = -1.0
    val dropStueck get() = if (drop < 0) -1 else clips.indexOfFirst { it.drop }
    private var fertig: Takt? = null; private var fuer = ""
    /** Das Raster mit den Einstellungen von Hand */
    val takt: Takt? get() { val r = roh ?: return null; val k = "${System.identityHashCode(r)}/$dBpm/$dMs/$musikAb/$drop/${r.bpm}/${r.eins}/${r.proTakt}/${r.fest}"; if (k != fuer) { fertig = r.kopie().also { if (dBpm != 0f) it.tempo(maxOf(20.0, r.bpm + dBpm), if (drop >= 0) drop / 1000 else musikAb / 1000.0); it.schub = dMs / 1000.0 }; fuer = k }; return fertig }
    val getaktet get() = imTakt && musik != null && roh != null
    /** Schlag, auf dem der Film beginnt */
    val erster: Int get() { val t = takt!!; val s = dropStueck; if (s < 0) return t.naechster(musikAb / 1000.0); var i = t.naechster(drop / 1000) - vorDrop(s); while (t.zeit(i) < -1e-6) i++; return i }
    private fun vorDrop(s: Int) = (0 until s).sumOf { maxOf(1, clips[it].schlaege) }
    /** false = vor dem Drop ist nicht genug Musik für die Stücke davor */
    val dropPasst: Boolean get() { val s = dropStueck; if (!getaktet || s < 0) return true; val t = takt!!; return t.zeit(t.naechster(drop / 1000) - vorDrop(s)) >= -1e-6 }
    /** Stück [i] beginnt auf dem Drop bei [ms]. Ist davor zu wenig Musik, werden die längsten Stücke davor kürzer; liefert, ob das nötig war. */
    fun aufDrop(i: Int, ms: Double): Boolean { clips.forEachIndexed { j, k -> k.drop = j == i }; drop = ms; var kurz = false; while (!dropPasst) { val l = clips.take(i).maxByOrNull { it.schlaege } ?: break; if (l.schlaege <= 1) break; l.schlaege--; kurz = true }; return kurz }
    fun dropWeg() { if (getaktet) musikAb = musikAbUs / 1000; drop = -1.0; clips.forEach { it.drop = false } }
    /** Hier beginnt die Musik wirklich (µs) – im Takt genau auf einem Schlag */
    val musikAbUs get() = if (getaktet) Math.round(takt!!.zeit(erster) * 1e6) else musikAb * 1000
    /** Schnittstellen im Film in µs, erste = 0, letzte = Filmende. Im Takt direkt aus dem Raster, damit sich nichts aufsummiert. */
    fun grenzen(): LongArray { val g = LongArray(clips.size + 1)
        if (getaktet) { val t = takt!!; val e = erster; val z0 = t.zeit(e); var b = e; clips.forEachIndexed { i, k -> b += maxOf(1, k.schlaege); g[i + 1] = Math.round((t.zeit(b) - z0) * 1e6) } } else clips.forEachIndexed { i, k -> g[i + 1] = g[i] + k.frei * 1000 }
        return g }
    val dauer get() = grenzen().last() / 1000
    /** Filmlänge des Stücks [i] in ms */
    fun laenge(i: Int): Long { val g = grenzen(); return if (i + 1 in g.indices) (g[i + 1] - g[i]) / 1000 else 0 }
    /** Das Video, dessen Ton unter dem ganzen Film liegt */
    val tonVideo get() = musik?.takeIf { it.art == VIDEO }
    /** Läuft dieses Stück genau zum Ton? Dann bestimmt der Platz im Film die Stelle, nicht [Clip.von]. */
    fun zumTon(k: Clip) = k.gleich && k.normal && k.kehr == 0 && k.m.id == musik?.id
    /** [Clip.von] und [Clip.bis] auf den Stand bringen, den man gerade sieht; [los] = danach gewöhnliche Stücke */
    fun zumTonSetzen(los: Boolean = false) {
        // Wo das Hauptvideo zu Ende ist, kann es nichts Passendes mehr zeigen: Das Stück endet dann mit ihm
        val tv = tonVideo; if (tv != null && !getaktet) for (i in clips.indices) { val k = clips[i]; if (!zumTon(k)) continue; val o = musikAb + grenzen()[i] / 1000; if (o > tv.dauer - 300) k.gleich = false else if (o + k.frei > tv.dauer) { k.von = o; k.bis = tv.dauer } }
         for (i in clips.indices) { val k = clips[i]; if (!k.gleich) continue; if (zumTon(k)) { val (v, b) = quelle(i); k.von = v; k.bis = b }; if (los) k.gleich = false } }
    /** Der Ton kommt nicht mehr aus dem Hauptvideo: Die anderen bekommen ihren zurück, Herausgeschnittenes gilt nicht mehr */
    fun hauptWeg() { if (tonVideo != null) for (k in clips) if (k.laut < .005f) k.laut = 1f; clips.forEach { it.haupt = 1f } }
    /** Welcher Teil des Videos (ms) wird gezeigt? Reicht es hinten nicht, rückt der Anfang nach vorn. */
    fun quelle(i: Int): Pair<Long, Long> { val k = clips[i]; if (zumTon(k)) { val g = grenzen(); val n = (g[i + 1] - g[i]) / 1000; val a = ((musikAbUs + g[i]) / 1000).coerceIn(0, maxOf(0, k.m.dauer - n)); return a to minOf(k.m.dauer, a + n) }; if (!getaktet) return k.von to k.bis; val n = (laenge(i) * k.mittel(k.schlaege)).toLong(); val a = if (k.von + n > k.m.dauer) maxOf(0, k.m.dauer - n) else k.von; return a to minOf(k.m.dauer, a + n) }
    fun zuKurz(i: Int) = getaktet && clips[i].video && laenge(i) * clips[i].mittel(clips[i].schlaege) > clips[i].m.dauer + 60
    /** Alle Stücke gleich lang: [n] Schläge; zu kurze Videos bekommen die Hälfte, ein Viertel … */
    fun muster(n: Int) { val per = 60000 / (takt?.bpm ?: return); for (k in clips) { var s = n; if (k.video) while (s > 1 && s * per * k.mittel(s) > k.m.dauer) s /= 2; k.schlaege = maxOf(1, s) } }
    /** Kurz und lang im Wechsel, jedes Mal anders. Filmlänge, Drop und gesperrte Stücke bleiben. */
    fun zufall(erlaubt: LongArray? = null) { val per = 60000 / (takt?.bpm ?: return); val d = if (drop >= 0) clips.indexOfFirst { it.drop } else -1; for (teil in if (d > 0) listOf(0 until d, d until clips.size) else listOf(clips.indices)) { val l = teil.filter { !clips[it].fest }
        val hoechst = LongArray(l.size) { val k = clips[l[it]]; if (k.video) maxOf(1L, (k.m.dauer / k.mittel(0) / per).toLong()) else 256L }; val summe = l.sumOf { maxOf(1, clips[it].schlaege).toLong() }; val z = java.util.Random()
        /* in einem kurzen Film keine Stücke, die ihn allein füllen */ val passt = if (!haelt || erlaubt == null) erlaubt /* hier wird nichts nachgefüllt */ else erlaubt.filter { it * 4 <= summe }.toLongArray().takeIf { it.isNotEmpty() } ?: longArrayOf(erlaubt.minOrNull() ?: 1L)
        (if (passt == null) Laengen.zufall(hoechst, summe, z) else Laengen.auswahl(hoechst, summe, passt, z)).forEachIndexed { i, s -> clips[l[i]].schlaege = s.toInt() } } }
    /** Nach einer Änderung an den Stücklängen wieder auf [bis] ms bringen, wie `Plan.halten` am PC. [alt] = der Film davor: Dort steht, wo er beginnt und wie weit es bis zum Drop ist. */
    fun halten(alt: FilmPlan, bis: Long) {
        if (!getaktet || clips.isEmpty() || bis < 500) return; val t = takt!!; val per = 60000 / t.bpm; val ad = if (alt.getaktet) alt.dropStueck else -1; val d = dropStueck; val vorn = if (d > 0 && ad > 0) alt.vorDrop(ad).toLong() else 0L
        val e0 = if (vorn > 0) t.naechster(drop / 1000) - vorn.toInt() else erster; val schluss = musik!!.dauer / 1000.0; val drin = alt.musikAbUs / 1e6 + alt.dauer / 1000.0 <= schluss + .1
        val grenze = if (drin) minOf(schluss, t.zeit(e0) + bis / 1000.0) else t.zeit(e0) + bis / 1000.0; var ende = e0 + 1; while (t.zeit(ende + 1) <= grenze + .02) ende++
        fun teil(a: List<Clip>, reserve: List<Clip>, soll: Long): List<Clip> { val q = a + reserve
            return Laengen.halten(LongArray(q.size) { q[it].schlaege.toLong() }, BooleanArray(q.size) { q[it].fest }, LongArray(q.size) { val k = q[it]; if (k.video) maxOf(1L, (k.m.dauer / k.mittel(0) / per).toLong()) else 256L }, a.size, soll, FilmSeite.MAX).map { (i, s, runde) -> val k = q[i.toInt()]; (if (runde == 0L) k else k.kopie().also { n -> n.fest = false; n.titel = null; n.drop = false
                // Beim Wiederholen die nächste Stelle derselben Aufnahme zeigen statt noch einmal dasselbe
                if (n.video && !n.gleich) { val lang = (s * per * n.mittel(0)).toLong(); val platz = n.m.dauer - lang; if (platz > 0) { n.von = (n.von + runde * lang) % platz; n.bis = n.von + lang } } }).also { it.schlaege = s.toInt() } } }
        val da = clips.flatMap { listOf(it.m.id, it.herkunft.id) }.toSet(); val mittel = clips.map { it.schlaege }.sorted()[clips.size / 2]; val reserve = quellen.filter { it.first !in da && it.first != musik?.id }.mapNotNull { Tresor.medium(it.first) }.filter { it.art == VIDEO || it.art == BILD }.map { m -> Clip(m).also { k -> k.schlaege = mittel; val lang = (mittel * per).toLong(); k.von = if (k.video) maxOf(0L, (m.dauer - lang) / 2) else 0; k.bis = k.von + maxOf(200L, if (k.video) minOf(lang, m.dauer) else lang); k.laut = if (tonVideo != null) 0f else 1f } }
        val neu = if (vorn > 0 && e0 + vorn < ende) { val a = teil(clips.subList(0, d).toList(), emptyList(), vorn); val b = teil(clips.subList(d, clips.size).toList(), reserve, ende - e0 - vorn); b.forEachIndexed { i, k -> k.drop = i == 0 }; a + b } else teil(clips.toList(), reserve, (ende - e0).toLong())
        clips.clear(); clips += neu; if (clips.none { it.drop } && drop >= 0) { musikAb = Math.round(t.zeit(e0) * 1000); drop = -1.0 }
    }
    /** Länge wie von Hand geschnitten, auf ganze Schläge gerundet */
    fun geschnitten(k: Clip): Int { val per = 60000 / (takt?.bpm ?: return k.schlaege); return maxOf(1, Math.round(k.frei / per).toInt()) }
    fun wieGeschnitten() { for (k in clips) k.schlaege = geschnitten(k) }
    /** Mehrere Schnipsel aus demselben Video? */
    val zerlegt get() = clips.filter { it.video }.groupBy { it.m.id }.any { it.value.size > 1 }
    val verhaeltnis get() = if (feldB > 0 && feldH > 0) feldB.toFloat() / feldH else when (format) { 0 -> 16 / 9f; 1 -> 9 / 16f; 3 -> 4 / 5f; 4 -> 4 / 3f; 5 -> 43 / 18f; else -> 1f }
    fun masse(lang: Int): Pair<Int, Int> { if (feldB > 0 && feldH > 0) return feldB to feldH; val kurz = lang * 9 / 16 / 2 * 2; return when (format) { 0 -> lang to kurz; 1 -> kurz to lang; 3 -> kurz to kurz * 5 / 8 * 2; 4 -> kurz * 2 / 3 * 2 to kurz; 5 -> if (kurz == 1080) 2560 to 1080 else if (kurz > 1440) 3840 to 1608 else kurz * 43 / 18 / 2 * 2 to kurz; else -> kurz to kurz } }
    /** Bit je Sekunde fürs Bild */
    fun rate(lang: Int, hevc: Boolean): Int { val (w, h) = masse(lang); return ((w.toLong() * h * 6).coerceIn(4_000_000, 45_000_000) * (if (hevc) .6 else 1.0)).toInt() }
    /** Etwas darin kommt aus dem Tresor: Dann gehört auch der Entwurf und der fertige Film dorthin */
    val geheim: Boolean get() = clips.any { it.herkunft.geheim } || musik?.geheim == true || tonband.any { it.m.geheim } || quellen.any { Tresor.medium(it.first)?.geheim == true }
    fun kopie() = FilmPlan().also { it.nimm(this) }
    /** Alles von [p] übernehmen */
    fun nimm(p: FilmPlan) { val tb = p.tonband.map { it.kopie() }; clips.clear(); p.clips.forEach { clips += it.kopie() }; tonband.clear(); tonband += tb; format = p.format; fuellen = p.fuellen; balken = p.balken; randFx = p.randFx; randKraft = p.randKraft; randOft = p.randOft; randMix = p.randMix; profil = p.profil; platz = p.platz; angleich = p.angleich; farben = p.farben; einzeln = p.einzeln; kante = p.kante; klein = p.klein; feldB = p.feldB; feldH = p.feldH; weich = p.weich; hartEnde = p.hartEnde; hand = p.hand; ueber = p.ueber; fx = p.fx; fxWo = p.fxWo; fxKraft = p.fxKraft; feuer = p.feuer; spur = p.spur; look = p.look?.kopie(); quellen = p.quellen; musik = p.musik; musikAb = p.musikAb; ziel = p.ziel; haelt = p.haelt; musikLaut = p.musikLaut; tonLaut = p.tonLaut; ausblenden = p.ausblenden; imTakt = p.imTakt; roh = p.roh?.kopie(); dBpm = p.dBpm; dMs = p.dMs; drop = p.drop }

    fun json(): String {
        val j = org.json.JSONObject().put("fo", format).put("fu", fuellen).put("ba", balken).put("rx", randFx).put("rk", randKraft.toDouble()).put("ro", randOft.toDouble()).put("rm", randMix).put("we", weich).put("he", hartEnde).put("ue", ueber).put("fx", fx).put("fw", fxWo).put("fk", fxKraft.toDouble()).put("fe", feuer.toDouble()).put("sp", spur.toDouble()).put("ma", musikAb).put("zi", ziel).put("la", haelt).put("ml", musikLaut.toDouble()).put("tl", tonLaut.toDouble()).put("au", ausblenden).put("it", imTakt).put("db", dBpm.toDouble()).put("dm", dMs.toDouble()).put("dr", drop); musik?.let { j.put("mu", it.id) }
        look?.let { j.put("lo", org.json.JSONObject(Looks.text(it))) }; if (platz) j.put("pl", true); if (hand) j.put("ha", true); if (profil.isNotEmpty()) j.put("pr", profil); if (angleich) { j.put("an", true); j.put("af", org.json.JSONObject().also { o -> farben.forEach { (k, v) -> o.put(k.toString(), org.json.JSONArray(v.map { it.toDouble() })) } }) }
        if (tonband.isNotEmpty()) j.put("tb", org.json.JSONArray(tonband.map { it.json() }))
        if (quellen.isNotEmpty()) j.put("aq", org.json.JSONArray(quellen.map { org.json.JSONArray(listOf(it.first, it.second, it.third)) }))
        roh?.let { t -> j.put("ta", org.json.JSONObject().put("b", t.bpm).put("e", t.erster).put("f", t.fest).put("1", t.eins).put("n", t.proTakt).also { q -> t.spur?.let { s -> q.put("s", org.json.JSONArray(s.map { Math.round(it * 10000) })) } }) }
        return j.put("c", org.json.JSONArray(clips.map { k -> org.json.JSONObject().put("id", k.m.id).put("v", k.von).put("b", k.bis).put("t", k.tempo.toDouble()).put("s", k.schlaege).put("r", k.rampe).put("d", k.drop).put("u", k.ueber).put("fx", k.fx).put("la", k.laut.toDouble()).also { q -> if (k.fest) q.put("fs", true); if (k.gleich) q.put("gl", true); if (k.haupt != 1f) q.put("hl", k.haupt.toDouble()); if (k.bewegt) q.put("z", k.zoom.toDouble()).put("zx", k.zx.toDouble()).put("zy", k.zy.toDouble()).put("fa", k.fahrt); if (k.kehr != 0) q.put("k", org.json.JSONObject().put("a", k.kehr).put("u", k.ur!!.id).put("v", k.urVon).put("b", k.urBis).put("f", k.m.datei?.name ?: k.m.uri.lastPathSegment).put("w", k.m.breite).put("h", k.m.hoehe).put("d", k.m.dauer)); k.titel?.let { q.put("x", it.json()) } } })).toString()
    }
    companion object {
        /** Stücke, die es nicht mehr gibt, fehlen einfach */
        fun lies(c: Context, t: String): FilmPlan { val j = org.json.JSONObject(t); val p = FilmPlan(); p.format = j.optInt("fo"); p.fuellen = j.optBoolean("fu"); p.balken = j.optInt("ba").coerceIn(0, 2); p.randFx = j.optInt("rx").coerceIn(RandWirkung.NAMEN.indices); p.randKraft = j.optDouble("rk", 1.0).toFloat().coerceIn(0f, 2f); p.randMix = j.optInt("rm", RandWirkung.ALLE) and RandWirkung.ALLE; p.randOft = j.optDouble("ro", 1.0).toFloat().coerceIn(0f, 1f); p.weich = j.optBoolean("we", true); p.hartEnde = j.optBoolean("he"); p.ueber = j.optInt("ue", if (p.weich) Wirkung.WEICH else Wirkung.HART).coerceIn(0, 7); p.fx = j.optInt("fx"); p.fxWo = j.optInt("fw", Wirkung.JE_TAKT).coerceIn(0, 2); p.fxKraft = j.optDouble("fk", .6).toFloat(); p.feuer = j.optDouble("fe", 0.0).toFloat(); p.spur = j.optDouble("sp", 0.0).toFloat(); j.optJSONArray("aq")?.let { a -> p.quellen = (0 until a.length()).map { a.getJSONArray(it).let { q -> Triple(q.getLong(0), q.getLong(1), q.getLong(2)) } } }; p.musikAb = j.optLong("ma"); p.ziel = j.optLong("zi"); p.haelt = j.optBoolean("la"); p.musikLaut = j.optDouble("ml", .8).toFloat(); p.tonLaut = j.optDouble("tl", 1.0).toFloat(); p.ausblenden = j.optBoolean("au", true); p.imTakt = j.optBoolean("it"); p.dBpm = j.optDouble("db", 0.0).toFloat(); p.dMs = j.optDouble("dm", 0.0).toFloat(); p.drop = j.optDouble("dr", -1.0)
            j.optJSONObject("lo")?.let { o -> p.look = runCatching { Looks.lies(o.toString()) }.getOrNull()?.takeIf { !it.leer } }; p.platz = j.optBoolean("pl"); p.hand = j.optBoolean("ha"); p.profil = j.optString("pr"); p.angleich = j.optBoolean("an"); j.optJSONObject("af")?.let { o -> p.farben = o.keys().asSequence().associate { k -> k.toLong() to o.getJSONArray(k).let { a -> FloatArray(3) { a.getDouble(it).toFloat() } } } }
            p.tonband += TonClip.lies(j.optJSONArray("tb"))
            if (j.has("mu")) { p.musik = Lager.audio.firstOrNull { it.id == j.getLong("mu") } ?: Tresor.medium(j.getLong("mu"))?.takeIf { it.art == VIDEO }; if (p.musik == null) p.imTakt = false }
            j.optJSONObject("ta")?.let { q -> p.roh = Takt(q.getDouble("b"), q.getDouble("e"), q.optJSONArray("s")?.let { s -> DoubleArray(s.length()) { s.getLong(it) / 10000.0 } }, q.optBoolean("f", true), q.optInt("1"), q.optInt("n", 4)) }
            val a = j.getJSONArray("c"); for (i in 0 until a.length()) { val q = a.getJSONObject(i); val id = q.getLong("id"); val u = q.optJSONObject("k"); val ur = u?.let { Tresor.medium(it.getLong("u")) }; val zf = if (u == null || ur == null) null else Umkehr.wieder(c, u.getString("f"), ur.name, u.getInt("w"), u.getInt("h"), u.getLong("d")); if (u != null && ur == null) continue
                val m = if (id == Clip.TAFEL) Clip.tafel(c) else if (zf != null) zf else ur ?: Tresor.medium(id) ?: continue; p.clips += Clip(m).also { it.von = q.getLong("v"); it.bis = q.getLong("b"); if (u != null) { if (zf != null) { it.kehr = u.getInt("a"); it.ur = ur; it.urVon = u.getLong("v"); it.urBis = u.getLong("b") } else { it.von = u.getLong("v"); it.bis = u.getLong("b") } }; it.fest = q.optBoolean("fs"); it.gleich = q.optBoolean("gl"); it.haupt = q.optDouble("hl", 1.0).toFloat().coerceIn(0f, 1f); it.zoom = q.optDouble("z", 1.0).toFloat().coerceIn(1f, 4f); it.zx = q.optDouble("zx", 0.0).toFloat().coerceIn(-1f, 1f); it.zy = q.optDouble("zy", 0.0).toFloat().coerceIn(-1f, 1f); it.fahrt = q.optInt("fa").coerceIn(0, 4); it.tempo = q.optDouble("t", 1.0).toFloat(); it.schlaege = q.optInt("s", 4); it.rampe = q.optInt("r"); it.drop = q.optBoolean("d"); it.ueber = q.optInt("u", -1).coerceIn(-1, 7); it.fx = q.optInt("fx", -1); it.laut = q.optDouble("la", 1.0).toFloat().coerceIn(0f, 2f); q.optJSONObject("x")?.let { x -> it.titel = Titel.lies(x) } } }
            // Früher war neben dem Tonvideo der Originalton als Ganzes aus; jetzt ist jedes Stück für sich stumm und lässt sich einzeln einschalten
            if (p.tonVideo != null && p.tonLaut < .005f) { p.tonLaut = 1f; p.clips.forEach { it.laut = 0f } }
            return p }
    }
}

/** Ränder mit anderen Aufnahmen füllen: welche Flächen frei sind und wer dort läuft. Immer gleich gerechnet, für Vorschau und Film. */
object Balken {
    /** Die zwei freien Flächen (links, oben, Breite, Höhe) neben oder über und unter Stück [i]; null = es passt */
    fun flaechen(p: FilmPlan, i: Int, w: Int, h: Int): List<IntArray>? { val m = p.clips.getOrNull(i)?.m ?: return null; if (p.fuellen || m.id == Clip.TAFEL || m.breite <= 0 || m.hoehe <= 0) return null; return flaechen(m.breite, m.hoehe, w, h) }
    fun flaechen(bw: Int, bh: Int, w: Int, h: Int): List<IntArray>? { if (Math.abs(Math.log((bw.toDouble() / bh) / (w.toDouble() / h))) < .13) return null; val s = minOf(w.toDouble() / bw, h.toDouble() / bh); val vw = (bw * s).toInt(); val vh = (bh * s).toInt(); val g = maxOf(2, minOf(w, h) / 180)
        return if (vw < w - 4) { val b = (w - vw) / 2 - g; if (b < w / 20) null else listOf(intArrayOf(0, 0, b, h), intArrayOf(w - b, 0, b, h)) } else { val b = (h - vh) / 2 - g; if (b < h / 20) null else listOf(intArrayOf(0, 0, w, b), intArrayOf(0, h - b, w, b)) } }
    /** Aufnahme und Anfang (ms) für den Rand [seite] neben Stück [i]: nie das Stück selbst, solange es etwas anderes gibt; passendes Format zuerst */
    fun wahl(p: FilmPlan, i: Int, seite: Int): Pair<Medium, Long>? { val k = p.clips.getOrNull(i) ?: return null; val alle = (p.quellen.mapNotNull { Tresor.medium(it.first) } + p.clips.map { it.m }).filter { it.id != Clip.TAFEL }.distinctBy { it.id }; val hoch = p.verhaeltnis > k.m.breite.toFloat() / maxOf(1, k.m.hoehe)
        val andere = alle.filter { it.id != k.m.id }.ifEmpty { alle }; if (andere.isEmpty()) return null; val gut = andere.filter { (it.hoehe > it.breite) == hoch }; val topf = if (gut.size >= 2) gut else gut + andere.filter { it !in gut }; val m = topf[(i * 2 + seite) % topf.size]
        val n = p.laenge(i); return m to if (m.art == VIDEO && m.dauer > n) ((m.dauer - n) * ((i * .618 + seite * .37 + .1) % 1.0)).toLong() else 0L }
    /** Der Film für einen Rand: dieselben Schnitte wie der Hauptfilm, dazwischen nichts */
    fun film(c: Context, p: FilmPlan, seite: Int, stuecke: Set<Int>, w: Int, h: Int): FilmPlan { val o = p.kopie(); o.clips.clear(); o.weich = false; o.ueber = Wirkung.HART; o.fx = 0; o.feuer = 0f; o.spur = 0f; o.fuellen = true; o.balken = 0; o.randFx = 0; o.feldB = w; o.feldH = h; val tafel = Clip.tafel(c)
        p.clips.forEachIndexed { i, k -> val n = maxOf(40L, p.laenge(i)); val x = if (i in stuecke) wahl(p, i, seite) else null; o.clips += Clip(x?.first ?: tafel).also { q -> q.von = x?.second ?: 0; q.bis = if (q.video) q.von + n else n; q.schlaege = k.schlaege; q.drop = k.drop; q.ueber = Wirkung.HART; q.fx = 0 } }; return o }
}

/** Angefangene Filme */
class Entwurf(val id: Long, val name: String, val zeit: Long, val plan: String)
object Entwuerfe {
    // Entwürfe mit Aufnahmen aus dem Tresor stehen als {"geheim":…} da, verschlüsselt mit seinem Hauptschlüssel; „mu“ und „li“ bleiben lesbar, sonst räumt [Lieder] die Lieder weg
    private const val ANFANG = "{\"geheim\""; const val OFFENE = "plan NOT LIKE '{\"geheim\"%'"
    /** Alles, wie es dasteht: nur fürs Aufräumen und Umnummerieren */
    fun alle(wo: String = "1"): List<Entwurf> { val o = ArrayList<Entwurf>(); Lager.db.rawQuery("SELECT id, name, zeit, plan FROM film WHERE $wo ORDER BY zeit DESC", null).use { while (it.moveToNext()) o += Entwurf(it.getLong(0), it.getString(1), it.getLong(2), it.getString(3)) }; return o }
    /** [k]: der Schlüssel des Tresors, null = die gewöhnlichen */
    fun liste(k: ByteArray?): List<Entwurf> = if (k == null) alle(OFFENE) else alle("NOT ($OFFENE)").mapNotNull { e -> runCatching { val j = org.json.JSONObject(e.plan); val d = android.util.Base64.decode(j.getString("geheim"), android.util.Base64.NO_WRAP); val c = krypt(2, k, d.copyOf(12)); val x = org.json.JSONObject(String(c.doFinal(d, 12, d.size - 12))); Entwurf(e.id, x.getString("n"), e.zeit, x.getString("p")) }.getOrNull() }
    private fun krypt(art: Int, k: ByteArray, iv: ByteArray) = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(art, javax.crypto.spec.SecretKeySpec(k, "AES"), javax.crypto.spec.GCMParameterSpec(128, iv)); updateAAD("film".toByteArray()) }
    fun merken(id: Long, name: String, plan: String, k: ByteArray? = null): Long { val p = if (k == null) plan else { val iv = Safe.zufall(12); val b = iv + krypt(1, k, iv).doFinal(org.json.JSONObject().put("n", name).put("p", plan).toString().toByteArray()); val jo = org.json.JSONObject(plan); val mu = jo.optLong("mu", 0); val li = jo.optJSONArray("tb")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).getLong("id") }.filter { it < 0 }.distinct() } ?: emptyList(); "$ANFANG:\"${android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)}\"" + (if (mu != 0L) ",\"mu\":$mu" else "") + (if (li.isNotEmpty()) ",\"li\":$li" else "") + "}" }
        val v = android.content.ContentValues().apply { put("name", if (k == null) name else ""); put("zeit", System.currentTimeMillis()); put("plan", p) }; return if (id > 0 && Lager.db.update("film", v, "id=?", arrayOf(id.toString())) > 0) id else Lager.db.insert("film", null, v) }
    fun name(e: Entwurf, n: String, k: ByteArray?) { if (k == null) Lager.db.execSQL("UPDATE film SET name=? WHERE id=?", arrayOf<Any>(n, e.id)) else merken(e.id, n, e.plan, k) }
    fun weg(id: Long) = Lager.db.execSQL("DELETE FROM film WHERE id=?", arrayOf<Any>(id))
}

/** Ton für den Film: alles wird auf 48 kHz Stereo gebracht, gemischt und als AAC verpackt. */
/** Gibt dem Dekoder alles, was er gerade nehmen kann, damit er nie auf Nachschub wartet. 0 = war voll, 1 = etwas gegeben, 2 = Datei zu Ende */
internal fun MediaCodec.fuettern(x: MediaExtractor): Int { var r = 0; while (true) { val i = dequeueInputBuffer(0); if (i < 0) return r; val n = x.readSampleData(getInputBuffer(i)!!, 0); if (n < 0) { queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); return 2 }; queueInputBuffer(i, 0, n, x.sampleTime, 0); x.advance(); r = 1 } }
/** Rechnet etwas nebenher; [holen] wartet darauf und reicht auch Fehler weiter */
internal class Spaeter<T>(name: String, private val tun: (halt: () -> Boolean) -> T) {
    @Volatile private var ab = false; private var e: Result<T>? = null; private val f = Thread({ e = runCatching { tun { ab } } }, name).apply { start() }
    val da get() = !f.isAlive
    fun holen(abbruch: () -> Boolean): T { while (f.isAlive) { if (abbruch()) throw InterruptedException("abgebrochen"); f.join(50) }; return e!!.getOrThrow() }
    fun ende() { ab = true; runCatching { f.join(4000) } }
}

object FilmTon {
    const val RATE = 48000
    class Stueck(val zeit: Long, val daten: ByteArray)
    class Spur(val format: MediaFormat, val stuecke: List<Stueck>) {
        /** Fehlt kein Paket? Jedes trägt 1024 Werte, das nächste muss genau dort weitermachen */
        fun lueckenlos(n: Long): Boolean { for (i in 2 until stuecke.size) if (stuecke[i].zeit - stuecke[i - 1].zeit > 1024 * 1_500_000L / RATE) return false; return stuecke.size >= n / 1024 }
    }

    /** Liest den Ton aus [uri] ab [vonUs] und schreibt genau [n] Abtastpaare (16 Bit, links/rechts) nach [aus]. Was fehlt, wird Stille.
     * [vonAnfang] liest das Lied ab Sekunde 0 und wirft den Anfang weg: Beim Springen in MP3-Dateien liegt Android sonst manchmal deutlich daneben. */
    fun lesen(c: Context, uri: Uri, vonUs: Long, n: Long, aus: OutputStream, vonAnfang: Boolean = false, genau: Boolean = false, versuch: Int = 0, abbruch: () -> Boolean) {
        var geschrieben = 0L; var weiter = false; val pu = ByteArray(1 shl 15); var pf = 0; val kante = minOf(n / 2, 600L).coerceAtLeast(1)
        fun raus(l: Float, r: Float) {
            if (geschrieben >= n) return
            val g = if (geschrieben < kante) geschrieben.toFloat() / kante else if (n - geschrieben <= kante) (n - geschrieben).toFloat() / kante else 1f
            val a = (l * g * 32767f).toInt().coerceIn(-32768, 32767); val b = (r * g * 32767f).toInt().coerceIn(-32768, 32767)
            pu[pf] = a.toByte(); pu[pf + 1] = (a shr 8).toByte(); pu[pf + 2] = b.toByte(); pu[pf + 3] = (b shr 8).toByte(); pf += 4; geschrieben++
            if (pf == pu.size) { aus.write(pu, 0, pf); pf = 0 }
        }
        val x = MediaExtractor(); var dec: MediaCodec? = null
        try {
            c.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                x.setDataSource(fd.fileDescriptor)
                val sp = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return@use
                x.selectTrack(sp); val f = x.getTrackFormat(sp); x.seekTo(if (vonAnfang) 0 else vonUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val de = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!); dec = de; de.configure(f, null, null, 0); de.start()
                var sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var gleit = false
                val info = MediaCodec.BufferInfo(); var rein = false; var erst = true; var pos = 0.0; var basis = 0L; var ruhe = System.currentTimeMillis()
                var li = FloatArray(3); var re = FloatArray(3); var gelesen = 0L; var vorMarke = -1L; var haeppchen = 0   // wann das nächste Häppchen beginnen müsste
                while (geschrieben < n) {
                    if (abbruch()) throw InterruptedException("abgebrochen"); if (System.currentTimeMillis() - ruhe > 12000) { android.util.Log.w("piks", "Ton: Dekoder steht nach $geschrieben von $n, Versuch ${versuch + 1}"); weiter = true; break }
                    if (!rein) when (de.fuettern(x)) { 2 -> { rein = true } }
                    val o = de.dequeueOutputBuffer(info, 2000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { val of = de.outputFormat; sr = of.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT); gleit = of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT; continue }
                    if (o < 0) continue
                    ruhe = System.currentTimeMillis()
                    if (info.size > 0 && ch > 0 && sr > 0) {
                        val bb = de.getOutputBuffer(o)!!; bb.order(ByteOrder.LITTLE_ENDIAN); val breit = ch * if (gleit) 4 else 2; val m = info.size / breit; var ab = 0
                        // Ganz von vorn: Abtastwerte zählen statt Zeitmarken glauben. MP3-Vorlauf schneidet Android weg, die Marken zählen ihn aber mit.
                        // Unter Last geht manchmal ein Häppchen verloren, dann käme danach alles zu früh: noch einmal lesen. Hat die Datei selbst eine Lücke, bleibt es beim zweiten Mal dabei.
                        if (versuch == 0 && ++haeppchen > 3 && info.presentationTimeUs - vorMarke > 8000) { android.util.Log.w("piks", "Ton: Lücke von ${info.presentationTimeUs - vorMarke} µs bei $vorMarke, noch einmal"); de.releaseOutputBuffer(o, false); weiter = true; break }
                        vorMarke = info.presentationTimeUs + m * 1_000_000L / sr
                        if (vonAnfang) { if (gelesen == 0L) android.util.Log.i("piks", "Ton: erste Marke ${info.presentationTimeUs}, $m Werte, $sr Hz"); ab = (vonUs * sr / 1_000_000 - gelesen).coerceIn(0, m.toLong()).toInt(); gelesen += m }
                        else if (erst) { val d = vonUs - info.presentationTimeUs
                            if (d > 0) ab = minOf(m.toLong(), d * sr / 1_000_000).toInt() else { var st = minOf(n, -d * RATE / 1_000_000); if (st < RATE / 50 && !genau) st = 0; while (st-- > 0) raus(0f, 0f) }
                            if (ab < m) erst = false }
                        val k = m - ab
                        if (k > 0) {
                            if (li.size < k + 3) { li = li.copyOf(k + 3); re = re.copyOf(k + 3) }   // vorn stehen die drei letzten Werte des vorigen Häppchens
                            for (j in 0 until k) { val p = info.offset + (ab + j) * breit
                                val q = j + 3; if (gleit) { li[q] = bb.getFloat(p); re[q] = if (ch > 1) bb.getFloat(p + 4) else li[q] } else { li[q] = bb.getShort(p) / 32768f; re[q] = if (ch > 1) bb.getShort(p + 2) / 32768f else li[q] } }
                            val schritt = sr / RATE.toDouble()
                            while (geschrieben < n) { val g = Math.floor(pos).toLong(); if (g + 2 >= basis + k) break; val t = (pos - g).toFloat(); val i0 = (g - basis).toInt() + 3
                                raus(kurve(li, i0, t), kurve(re, i0, t)); pos += schritt }
                            for (q in 0..2) { li[q] = li[k + q]; re[q] = re[k + q] }; basis += k
                        }
                    }
                    val ende = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; de.releaseOutputBuffer(o, false); if (ende) break
                }
            }
        } catch (e: InterruptedException) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Ton lesen, Versuch ${versuch + 1}", e); weiter = e is IllegalStateException }   // auch CodecException; „Released state“ heißt: Android hat den Dekoder eingezogen finally { runCatching { dec?.stop() }; runCatching { dec?.release() }; x.release() }
        // Android nimmt einem Dekoder unter Last manchmal die Arbeit weg. Mit einem frischen geht es an derselben Stelle weiter, statt dass der Rest still bleibt
        if (weiter && geschrieben < n) { if (versuch >= 3 && geschrieben > 0) throw Arbeit.Grund("Der Ton ließ sich nicht lesen. Schließ andere Apps, die Videos zeigen, und versuch es noch einmal."); if (versuch < 3) { if (pf > 0) aus.write(pu, 0, pf); Thread.sleep(400L * (versuch + 1)); lesen(c, uri, vonUs + geschrieben * 1_000_000 / RATE, n - geschrieben, aus, vonAnfang, true, if (geschrieben > RATE) 1 else versuch + 1, abbruch); return } }   // kommt auch beim vierten Mal kein einziger Ton, ist die Spur kaputt und bleibt still
        if (geschrieben < n - RATE / 5 || versuch > 0) android.util.Log.i("piks", "Ton: ab $vonUs kamen $geschrieben von $n, Versuch $versuch")
        while (geschrieben < n) raus(0f, 0f)
        if (pf > 0) aus.write(pu, 0, pf)
    }
    /** Zwischenwert auf einer weichen Kurve durch vier Nachbarn, damit die Höhen erhalten bleiben */
    fun kurve(a: FloatArray, i: Int, t: Float): Float { if (t == 0f) return a[i]; val p = a[i - 1]; val q = a[i]; val r = a[i + 1]; val s = a[i + 2]; return q + .5f * t * (r - p + t * (2 * p - 5 * q + 4 * r - s + t * (3 * (q - r) + s - p))) }
    private fun DataInputStream.skipVoll(n: Long) { var r = n; while (r > 0) { val k = skip(r); if (k <= 0) { if (read() < 0) return; r-- } else r -= k } }
    fun stille(n: Long, aus: OutputStream) { val z = ByteArray(1 shl 14); var rest = n * 4; while (rest > 0) { val k = minOf(rest, z.size.toLong()).toInt(); aus.write(z, 0, k); rest -= k } }

    /** Mono mit [Takt.RATE] fürs Taktfinden */
    fun mono(c: Context, m: Medium, fort: (Float) -> Unit = {}, abbruch: () -> Boolean): FloatArray {
        val n = m.dauer * RATE / 1000; val o = FloatArray((n * Takt.RATE / RATE).toInt() + 1); var k = 0
        lesen(c, m.uri, 0, n, Mono { p, l -> val q = minOf(l, o.size - k); System.arraycopy(p, 0, o, k, q); k += q; fort(k.toFloat() / o.size) }, true, abbruch = abbruch); return o
    }
    /** Nimmt 48 kHz Stereo an und gibt Mono mit 12 kHz in Häppchen weiter */
    class Mono(val tun: (FloatArray, Int) -> Unit) : OutputStream() { private val t = RATE / Takt.RATE; private var s = 0; private var z = 0; private val o = FloatArray((1 shl 15) / 4)
        override fun write(b: Int) {}
        override fun write(b: ByteArray, off: Int, len: Int) { var k = 0; var i = off; while (i < off + len) { s += ((b[i].toInt() and 255) or (b[i + 1].toInt() shl 8)).toShort() + ((b[i + 2].toInt() and 255) or (b[i + 3].toInt() shl 8)).toShort(); if (++z == t) { o[k++] = s / (65536f * t); s = 0; z = 0; if (k == o.size) { tun(o, k); k = 0 } }; i += 4 }; if (k > 0) tun(o, k) } }
    /** AAC schiebt den Ton um einige Hundertstel nach hinten, je nach Gerät verschieden. Einmal mit einem Knackser messen und beim Mischen ausgleichen. */
    private val verzug: Int by lazy { runCatching {
        val n = RATE / 2; val roh = ShortArray(n * 2); for (i in 0 until 48) { val v = (Math.sin(i * .8) * 28000 * (1 - i / 48.0)).toInt().toShort(); roh[(RATE / 4 + i) * 2] = v; roh[(RATE / 4 + i) * 2 + 1] = v }
        val f = format(); val en = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC); val st = ArrayList<Stueck>(); var fmt: MediaFormat? = null
        try { en.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); en.start(); val info = MediaCodec.BufferInfo(); var k = 0; var rein = false; val bis = System.currentTimeMillis() + 5000
            while (System.currentTimeMillis() < bis) { if (!rein) { val i = en.dequeueInputBuffer(2000); if (i >= 0) { val b = en.getInputBuffer(i)!!; b.clear(); b.order(ByteOrder.LITTLE_ENDIAN); val m = minOf(n - k, minOf(b.capacity(), 8192) / 4); if (m <= 0) { en.queueInputBuffer(i, 0, 0, k * 1_000_000L / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM); rein = true } else { for (j in 0 until m * 2) b.putShort(roh[k * 2 + j]); en.queueInputBuffer(i, 0, m * 4, k * 1_000_000L / RATE, 0); k += m } } }
                val o = en.dequeueOutputBuffer(info, 2000); if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { fmt = en.outputFormat; continue }; if (o < 0) continue
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) { val d = ByteArray(info.size); val b = en.getOutputBuffer(o)!!; b.position(info.offset); b.get(d); st += Stueck(info.presentationTimeUs, d) }; val e = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; en.releaseOutputBuffer(o, false); if (e) break } } finally { runCatching { en.stop() }; en.release() }
        // zurück entschlüsseln und den Knackser suchen; gezählt wird mit den Zeiten, die auch in der Datei stehen
        val de = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC); var best = 0; var wo = 0L
        try { de.configure(fmt, null, null, 0); de.start(); val info = MediaCodec.BufferInfo(); var k = 0; var ch = 2; var rein = false; val null0 = st.first().zeit; val bis = System.currentTimeMillis() + 5000
            while (System.currentTimeMillis() < bis) { if (!rein) { val i = de.dequeueInputBuffer(2000); if (i >= 0) { if (k >= st.size) { de.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); rein = true } else { val s = st[k++]; val b = de.getInputBuffer(i)!!; b.clear(); b.put(s.daten); de.queueInputBuffer(i, 0, s.daten.size, s.zeit - null0, 0) } } }
                val o = de.dequeueOutputBuffer(info, 2000); if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { ch = de.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT); continue }; if (o < 0) continue
                val b = de.getOutputBuffer(o)!!; b.order(ByteOrder.LITTLE_ENDIAN); val m = info.size / 2 / ch; for (j in 0 until m) { val v = Math.abs(b.getShort(info.offset + j * ch * 2).toInt()); if (v > best * 1.3) { best = v; wo = info.presentationTimeUs * RATE / 1_000_000 + j } }; val e = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; de.releaseOutputBuffer(o, false); if (e) break } } finally { runCatching { de.stop() }; de.release() }
        val d = (wo - RATE / 4).toInt(); android.util.Log.i("piks", "AAC-Verzug $d"); if (best > 3000 && d in 0..6000) d else 0
    }.getOrElse { android.util.Log.w("piks", "AAC-Verzug", it); 0 } }
    private fun format() = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply { setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); setInteger(MediaFormat.KEY_BIT_RATE, 192000); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 15) }

    /** Eine Tonspur zum Mischen: Rohdatei, dazu die Lautstärke je Abschnitt; [ende] = letzte Abtastwerte der Abschnitte */
    class Stimme(val f: File, val ende: LongArray, val laut: FloatArray)
    fun mischen(orig: File?, musik: File?, n: Long, tonLaut: Float, musikLaut: Float, ausblenden: Boolean, hart: Boolean, abbruch: () -> Boolean) = mischen(if (orig == null) emptyList() else listOf(Stimme(orig, longArrayOf(n), floatArrayOf(tonLaut))), musik, n, musikLaut, ausblenden, hart, abbruch)
    /** Mischt die [stimmen] und die Musik (Rohdateien mit bis zu [n] Abtastpaaren) und liefert die fertige AAC-Spur. */
    fun mischen(stimmen: List<Stimme>, musik: File?, n: Long, musikLaut: Float, ausblenden: Boolean, hart: Boolean, abbruch: () -> Boolean, /** Verlauf aus [Vortritt] */ platz: FloatArray? = null, /** Lautstärke der Musik je Abschnitt, siehe [Clip.haupt] */ grund: Stimme? = null): Spur {
        // Ist das Handy voll ausgelastet, bleibt der Kodierer manchmal stehen. Mit einem frischen geht es weiter; die Rohdateien sind ja noch da.
        for (v in 0..2) try { val s = einmal(stimmen, musik, n, musikLaut, ausblenden, hart, abbruch, platz, grund); if (v < 2 && !s.lueckenlos(n)) { android.util.Log.w("piks", "Ton: ein Paket fehlt, noch einmal"); continue }; return s } catch (e: Steht) { android.util.Log.w("piks", "Tonkodierer stand still, Versuch ${v + 1}") } catch (e: IllegalStateException) { android.util.Log.w("piks", "Tonkodierer", e); Thread.sleep(1500L * (v + 1)) }
        return einmal(stimmen, musik, n, musikLaut, ausblenden, hart, abbruch, platz, grund)
    }
    private class Steht : IllegalStateException("Ton: es geht nicht weiter")
    private fun einmal(stimmen: List<Stimme>, musik: File?, n: Long, musikLaut: Float, ausblenden: Boolean, hart: Boolean, abbruch: () -> Boolean, platz: FloatArray?, grund: Stimme?): Spur {
        val je = (RATE * Vortritt.SCHRITT).toInt(); fun raum(q: Long): Float { if (platz == null || platz.isEmpty()) return 1f; val x = q / je.toFloat(); val i = x.toInt().coerceIn(0, platz.size - 1); val a = platz[i]; return a + (platz[minOf(i + 1, platz.size - 1)] - a) * (x - i).coerceIn(0f, 1f) }
        // Ganze Vorlauf-Pakete fallen weg, nur der Rest wird am Anfang übersprungen: so bleibt der erste Anschlag hörbar
        val f = format(); val weg = verzug / 1024; val vz = (verzug % 1024).toLong(); val rein0 = n + weg * 1024L
        val en = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC); val alle = stimmen.map { it.f } + listOfNotNull(musik); val ein0 = alle.map { DataInputStream(BufferedInputStream(FileInputStream(it), 1 shl 16)) }; val puffer = alle.map { ByteArray(8192) }; val rest = LongArray(alle.size) { alle[it].length() }
        // Lautstärke gleitet in wenigen Millisekunden, sonst knackt es beim Wechsel; was zusammen zu laut würde, wird weich begrenzt statt abgeschnitten
        var gw = 0; var gg = grund?.laut?.firstOrNull() ?: 1f; val wo = IntArray(stimmen.size); val gang = FloatArray(stimmen.size) { stimmen[it].laut.firstOrNull() ?: 0f }; val begrenzt = alle.size > 1 || musikLaut > 1f || stimmen.any { s -> s.laut.any { it > 1f } }
        fun grenze(v: Float): Float { val x = Math.abs(v) / 32767f; if (!begrenzt || x <= .8f) return v; return Math.signum(v) * 32767f * (.8f + .2f * Math.tanh(((x - .8f) / .2f).toDouble()).toFloat()) }
        val stuecke = ArrayList<Stueck>(); var fmt: MediaFormat? = null
        try {
            en.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); en.start()
            for (i in ein0.indices) { val s = minOf(rest[i], vz * 4); ein0[i].skipVoll(s); rest[i] -= s }; val info = MediaCodec.BufferInfo(); var k = 0L; var rein = false; var ruhe = System.currentTimeMillis()
            val aus = if (ausblenden) minOf(n / 2f, RATE * 2.5f) else RATE * .3f; val ein = RATE * if (hart) .003f else .2f; val schluss = RATE * .15f
            fun wert(q: ByteArray, p: Int) = ((q[p].toInt() and 255) or (q[p + 1].toInt() shl 8)).toShort().toFloat()
            while (true) {
                if (abbruch()) throw InterruptedException("abgebrochen"); if (System.currentTimeMillis() - ruhe > 20000) throw Steht()
                if (!rein) { val i = en.dequeueInputBuffer(2000); if (i >= 0) { val bb = en.getInputBuffer(i)!!; bb.clear(); bb.order(ByteOrder.LITTLE_ENDIAN)
                    val paare = minOf(rein0 - k, (minOf(bb.capacity(), 8192) / 4).toLong()).toInt()
                    if (paare <= 0) { en.queueInputBuffer(i, 0, 0, k * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM); rein = true }
                    else { val da = (n - vz - k).coerceIn(0, paare.toLong()).toInt() * 4; for (i in ein0.indices) { val l = minOf(rest[i], da.toLong()).toInt(); ein0[i].readFully(puffer[i], 0, l); rest[i] -= l; java.util.Arrays.fill(puffer[i], l, paare * 4, 0) }
                        for (j in 0 until paare) { val q = minOf(n, k + j + vz); if (grund != null) { while (gw < grund.ende.size - 1 && q >= grund.ende[gw]) gw++; gg += (grund.laut[gw] - gg) * .002f }; val gm = musikLaut * gg * raum(q) * minOf(1f, q / ein) * minOf(1f, (n - q) / aus); val ge = minOf(1f, (n - q) / schluss)
                            for (i in stimmen.indices) { val s = stimmen[i]; while (wo[i] < s.ende.size - 1 && q >= s.ende[wo[i]]) wo[i]++; gang[i] += (s.laut[wo[i]] - gang[i]) * .01f }
                            for (s in 0..1) { val p = j * 4 + s * 2; var v = 0f; for (i in stimmen.indices) v += wert(puffer[i], p) * gang[i]; if (musik != null) v += wert(puffer[stimmen.size], p) * gm; bb.putShort((grenze(v) * ge).toInt().coerceIn(-32768, 32767).toShort()) } }
                        en.queueInputBuffer(i, 0, paare * 4, k * 1_000_000 / RATE, 0); k += paare } } }
                val o = en.dequeueOutputBuffer(info, if (rein) 2000 else 0)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { fmt = en.outputFormat; continue }
                if (o < 0) continue
                ruhe = System.currentTimeMillis()
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) { val d = ByteArray(info.size); val ob = en.getOutputBuffer(o)!!; ob.position(info.offset); ob.get(d); stuecke += Stueck(info.presentationTimeUs, d) }
                val ende = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; en.releaseOutputBuffer(o, false); if (ende) break
            }
        } finally { runCatching { en.stop() }; runCatching { en.release() }; ein0.forEach { runCatching { it.close() } } }
        val gut = if (weg in 1 until stuecke.size) { val t0 = stuecke[weg].zeit - stuecke[0].zeit; stuecke.drop(weg).map { Stueck(it.zeit - t0, it.daten) } } else stuecke
        return Spur(fmt ?: throw IllegalStateException("Ton ohne Format"), gut)
    }
}

/** Setzt die Bilder zusammen: jedes Stück eingepasst (mit weichem Hintergrund) oder füllend, Übergänge über das letzte Bild des Vorgängers. */
private class FilmMaler(ziel: Surface, val w: Int, val h: Int, private val feuer: Float = 0f, private val spur: Float = 0f, private val ton: Farbe? = null) {
    private val dis = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); private val ctx: EGLContext; private val fl: EGLSurface; private val pVideo: Int; private val pBild: Int; private val pTitel: Int; private val pNach: Int; private var titelDa = false; private var look: Look? = null
    private val tex = IntArray(6); private val fbo = IntArray(3); val eingang: SurfaceTexture; private val st = FloatArray(16); private var jetzt = 0; var hatAlt = false; private set
    private val farbTafel = IntArray(1); private val kw = maxOf(16, w / 30); private val kh = maxOf(16, h / 30)
    /** Die Plätze im Grafikprogramm einmal nachschlagen, nicht bei jedem Bild */
    private val plaetze = HashMap<Int, HashMap<String, Int>>()
    private fun wo(p: Int, n: String) = plaetze.getOrPut(p) { HashMap() }.getOrPut(n) { GLES20.glGetUniformLocation(p, n) }
    private val ecken = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); rewind() }
    init {
        val v = IntArray(2); check(EGL14.eglInitialize(dis, v, 0, v, 1)) { "EGL" }; val k = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        check(EGL14.eglChooseConfig(dis, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142, 1, EGL14.EGL_NONE), 0, k, 0, 1, n, 0) && n[0] > 0) { "EGL-Einstellung" }
        ctx = EGL14.eglCreateContext(dis, k[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0); fl = EGL14.eglCreateWindowSurface(dis, k[0], ziel, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(dis, fl, fl, ctx)) { "EGL-Fläche" }
        pVideo = programm(VIDEO_PUNKT); pBild = programm(BILD_PUNKT); pTitel = programm(TITEL_PUNKT); pNach = programm(NACH_PUNKT); GLES20.glGenTextures(6, tex, 0); GLES20.glGenFramebuffers(3, fbo, 0)
        for (i in 0..5) { val z = if (i == 0) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D; GLES20.glBindTexture(z, tex[i]); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE) }
        for (i in 0..2) { val b = if (i == 2) kw else w; val ho = if (i == 2) kh else h; GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[2 + i]); GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, b, ho, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[i]); GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex[2 + i], 0); check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) { "Bildspeicher" } }
        if (feuer > 0f) look = Look()
        if (ton != null) { GLES20.glGenTextures(1, farbTafel, 0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, farbTafel[0]); for ((q, v) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, q, v)
            val b = Bitmap.createBitmap(ton.tabelle(), Farbe.N * Farbe.N, Farbe.N, Bitmap.Config.ARGB_8888); GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1); GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0); b.recycle() }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0); GLES20.glClearColor(0f, 0f, 0f, 1f); eingang = SurfaceTexture(tex[0])
    }
    private fun programm(punkt: String): Int { val p = GLES20.glCreateProgram(); for ((a, q) in listOf(GLES20.GL_VERTEX_SHADER to ECK, GLES20.GL_FRAGMENT_SHADER to punkt)) { val s = GLES20.glCreateShader(a); GLES20.glShaderSource(s, q); GLES20.glCompileShader(s); val o = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, o, 0); check(o[0] != 0) { GLES20.glGetShaderInfoLog(s) }; GLES20.glAttachShader(p, s) }; GLES20.glLinkProgram(p); GLES20.glUseProgram(p); GLES20.glGetUniformLocation(p, "farbe").let { if (it >= 0) GLES20.glUniform3f(it, 1f, 1f, 1f) }; return p }
    fun fotoLaden(b: Bitmap) { GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[1]); GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1); GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0) }
    fun titelLaden(t: Titel?, worte: Int = -1) { titelDa = t != null; if (t == null) return; val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); t.malen(android.graphics.Canvas(b), w, h, worte = worte); GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[5]); GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1); GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0); b.recycle() }
    fun videoBild() { eingang.updateTexImage(); eingang.getTransformMatrix(st) }
    /** Lage des Bildes (bw×bh, so wie man es sieht) im Film; [dreh] Grad im Uhrzeigersinn */
    private fun lage(bw: Float, bh: Float, dreh: Int, fuellen: Boolean, zoom: Float): FloatArray {
        val s = if (fuellen) maxOf(w / bw, h / bh) else minOf(w / bw, h / bh); val sx = bw * s / w * zoom; val sy = bh * s / h * zoom
        val r = Math.toRadians(dreh.toDouble()); val c = Math.cos(r).toFloat(); val si = Math.sin(r).toFloat()
        return floatArrayOf(sx * c, -sy * si, sx * si, sy * c)
    }
    private fun viereck(p: Int, m: FloatArray) { GLES20.glUniformMatrix2fv(wo(p, "m"), 1, false, m, 0); val a = GLES20.glGetAttribLocation(p, "ecke"); GLES20.glEnableVertexAttribArray(a); GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, ecken); GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4) }
    private fun bild(t: Int, m: FloatArray, hell: Float, deck: Float, kopf: Boolean) {
        GLES20.glUseProgram(pBild); GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t); GLES20.glUniform1i(wo(pBild, "bild"), 0)
        GLES20.glUniform1f(wo(pBild, "hell"), hell); GLES20.glUniform1f(wo(pBild, "deck"), deck); GLES20.glUniform1f(wo(pBild, "kopf"), if (kopf) 1f else 0f); viereck(pBild, m)
    }
    /** Verschiebung und Farbe des laufenden Stücks */
    private val schub = FloatArray(2); private var farbe: FloatArray? = null
    private fun inhalt(video: Boolean, m: FloatArray) { val p = if (video) pVideo else pBild; val f = farbe; GLES20.glUseProgram(p); setze(p, "v", schub[0], schub[1]); if (f != null) setze(p, "farbe", f[0], f[1], f[2]); inhalt0(video, m); setze(p, "v", 0f, 0f); if (f != null) setze(p, "farbe", 1f, 1f, 1f) }
    private fun inhalt0(video: Boolean, m: FloatArray) {
        if (!video) { bild(tex[1], m, 1f, 1f, true); return }
        GLES20.glUseProgram(pVideo); GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0]); GLES20.glUniform1i(wo(pVideo, "bild"), 0); GLES20.glUniformMatrix4fv(wo(pVideo, "st"), 1, false, st, 0); viereck(pVideo, m)
    }
    /** Malt das aktuelle Stück in den Bildspeicher */
    /** Eigener Bildspeicher mit Textur */
    private inner class Feld(val b: Int, val ho: Int) { val t: Int; val f: Int
        init { val a = IntArray(1); GLES20.glGenTextures(1, a, 0); t = a[0]; GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t); for ((n, v) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, n, v)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, b, ho, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null); GLES20.glGenFramebuffers(1, a, 0); f = a[0]; GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f); GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, t, 0)
            check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) { "Bildspeicher" }; GLES20.glViewport(0, 0, b, ho); GLES20.glClearColor(0f, 0f, 0f, 1f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT) } }
    private fun setze(p: Int, n: String, vararg v: Float) { val o = wo(p, n); when (v.size) { 1 -> GLES20.glUniform1f(o, v[0]); 2 -> GLES20.glUniform2f(o, v[0], v[1]); 3 -> GLES20.glUniform3f(o, v[0], v[1], v[2]); else -> GLES20.glUniform4f(o, v[0], v[1], v[2], v[3]) } }
    private fun lege(p: Int, n: String, platz: Int, t: Int) { GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + platz); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t); GLES20.glUniform1i(wo(p, n), platz) }
    /** Feuer-Look: Dunkles wird schwarz, Flammen leuchten nach außen, auf Wunsch ziehen sie Spuren */
    private inner class Look {
        val roh = Feld(w, h); private val a = Feld(maxOf(16, w / 4), maxOf(16, h / 4)); private val b = Feld(maxOf(16, w / 8), maxOf(16, h / 8)); private val c = Feld(b.b, b.ho); private val sp = Array(2) { Feld(w / 2, h / 2) }; private var s = 0; private var leer = true; private var vor = 0L
        private val pH = programm(HELL_PUNKT); private val pW = programm(WEICH_PUNKT); private val pS = programm(SPUR_PUNKT); private val pL = programm(LOOK_PUNKT)
        fun neu() { leer = true }
        private fun auf(z: Feld, p: Int) { GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, z.f); GLES20.glViewport(0, 0, z.b, z.ho); GLES20.glUseProgram(p) }
        fun malen(ziel: Int, zeitUs: Long) {
            GLES20.glDisable(GLES20.GL_BLEND); auf(a, pH); lege(pH, "bild", 0, roh.t); setze(pH, "px", 1f / w, 1f / h); viereck(pH, EINS)
            auf(b, pW); lege(pW, "bild", 0, a.t); setze(pW, "weg", 1.35f / b.b, 0f); viereck(pW, EINS); auf(c, pW); lege(pW, "bild", 0, b.t); setze(pW, "weg", 0f, 1.35f / b.ho); viereck(pW, EINS)
            if (spur > 0f) { val dt = if (leer) 1f else ((zeitUs - vor) / 1e6f).coerceIn(0f, 1f); vor = zeitUs; val z = sp[1 - s]; auf(z, pS); lege(pS, "bild", 0, roh.t); lege(pS, "alt", 1, sp[s].t); setze(pS, "halt", if (leer) 0f else Math.exp(-2.2 * dt / spur).toFloat()); viereck(pS, EINS); s = 1 - s; leer = false }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ziel); GLES20.glViewport(0, 0, w, h); GLES20.glUseProgram(pL); lege(pL, "bild", 0, roh.t); lege(pL, "schein", 1, c.t); lege(pL, "spur", 2, sp[s].t); setze(pL, "kraft", feuer); setze(pL, "mitSpur", if (spur > 0f) 1f else 0f); viereck(pL, EINS); GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        }
    }
    /** Ränder: liefert zur Filmzeit die Texturlagen der beiden Randfilme; [schwarz] = Ränder leer lassen */
    var rand: ((Long) -> List<FloatArray>)? = null; var schwarz = false; private val randTex = IntArray(2)
    fun randTextur(i: Int): Int { GLES20.glGenTextures(1, randTex, i); val z = GLES11Ext.GL_TEXTURE_EXTERNAL_OES; GLES20.glBindTexture(z, randTex[i]); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE); return randTex[i] }
    private var randSeite = 1f
    private fun raender(o: List<IntArray>, m: List<FloatArray>) { GLES20.glUseProgram(pVideo); GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        for (i in 0..1) { val q = o[i]; val y = h - q[1] - q[3]; GLES20.glScissor(q[0], y, q[2], q[3]); val f = maxOf(q[2] / randSeite, q[3].toFloat()); val vb = Math.round(f * randSeite); val vh = Math.round(f); GLES20.glViewport(q[0] + (q[2] - vb) / 2, y + (q[3] - vh) / 2, vb, vh)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, randTex[i]); GLES20.glUniform1i(wo(pVideo, "bild"), 0); GLES20.glUniformMatrix4fv(wo(pVideo, "st"), 1, false, m[i], 0); viereck(pVideo, EINS) }
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST); GLES20.glViewport(0, 0, w, h) }
    fun randForm(v: Float) { randSeite = v }
    /** Bewegung in den Rändern zur Filmzeit; null = keine */
    var wand: ((Long) -> RandWirkung.Stand)? = null; private var pWand = 0; private val wandTex = IntArray(1)
    /** Nimmt den fertigen Hintergrund als Vorlage und malt die freien Flächen daraus neu */
    private fun wandMalen(o: List<IntArray>, s: RandWirkung.Stand) {
        if (pWand == 0) { pWand = programm(WAND_PUNKT); GLES20.glGenTextures(1, wandTex, 0) }; val p = pWand
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, wandTex[0]); for ((n, v) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, n, v)
        GLES20.glCopyTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 0, 0, w, h, 0); GLES20.glUseProgram(p); GLES20.glUniform1i(wo(p, "bild"), 0); setze(p, "art", s.art.toFloat()); setze(p, "hell", s.hell); setze(p, "zeit", s.t, s.e, s.q, s.nr.toFloat()); val feld = maxOf(w, h) / 15f
        for (i in 0..1) { val q = o[i]; GLES20.glViewport(q[0], h - q[1] - q[3], q[2], q[3]); setze(p, "flaeche", q[0].toFloat() / w, q[1].toFloat() / h, q[2].toFloat() / w, q[3].toFloat() / h); setze(p, "lage", if (q[2] == w && q[3] < h) 1f else 0f, i.toFloat()); setze(p, "gitter", q[2] / feld, q[3] / feld); viereck(p, EINS) }
        GLES20.glViewport(0, 0, w, h) }
    fun stueckAnfang() { look?.neu() }
    fun szene(video: Boolean, bw: Int, bh: Int, dreh: Int, fuellen: Boolean, zoom: Float, zeitUs: Long, ohneLook: Boolean = false, /** aus [Ausschnitt] */ ort: DoubleArray? = null, gleich: FloatArray? = null) {
        farbe = gleich; schub.fill(0f)
        GLES20.glDisable(GLES20.GL_BLEND); val voll = fuellen || Math.abs(Math.log((bw.toDouble() / bh) / (w.toDouble() / h))) < .13
        if (!voll) { GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[2]); GLES20.glViewport(0, 0, kw, kh); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT); inhalt(video, lage(bw.toFloat(), bh.toFloat(), dreh, true, 1.15f)) }
        val l = if (ohneLook) null else look; GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, l?.roh?.f ?: fbo[jetzt]); GLES20.glViewport(0, 0, w, h); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val fl = if (voll || ohneLook) null else rand?.let { Balken.flaechen(bw, bh, w, h) }?.takeIf { (it[0][3] == h) == (randSeite < w.toFloat() / h) }
        if (fl != null) raender(fl, rand!!(zeitUs)) else if (!voll && !schwarz) bild(tex[4], EINS, .36f, 1f, false)
        if (!voll && !ohneLook) wand?.let { f -> Balken.flaechen(bw, bh, w, h)?.let { wandMalen(it, f(zeitUs)) } }
        if (ort != null) { schub[0] = ort[1].toFloat(); schub[1] = ort[2].toFloat() }
        inhalt(video, lage(bw.toFloat(), bh.toFloat(), dreh, voll, if (ort != null) ort[0].toFloat() else zoom)); schub.fill(0f)
        l?.malen(fbo[jetzt], zeitUs)
    }
    /** Der Text liegt über allem und bleibt ruhig stehen, auch wenn das Bild darunter stößt oder wischt */
    private fun titelMalen(titel: Float) {
        if (titelDa && titel > 0f) { GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA); GLES20.glUseProgram(pTitel); GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[5]); GLES20.glUniform1i(wo(pTitel, "bild"), 0); GLES20.glUniform1f(wo(pTitel, "deck"), titel); viereck(pTitel, EINS); GLES20.glDisable(GLES20.GL_BLEND) }
    }
    /** Gibt das Bild an den Film: [l] = Übergang und Effekte, [hell] unter 1 dunkelt ab, [titel] = Deckkraft des Texts */
    fun zeigen(zeitUs: Long, l: Lage, hell: Float, titel: Float) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0); GLES20.glViewport(0, 0, w, h); GLES20.glDisable(GLES20.GL_BLEND); val ueber = l.deck < 1.0 && hatAlt
        if (l.ruhig && !ueber && ton == null) bild(tex[2 + jetzt], EINS, hell * l.hell.toFloat(), 1f, false)
        else { val p = pNach; GLES20.glUseProgram(p); lege(p, "bild", 0, tex[2 + jetzt]); lege(p, "alt", 1, tex[2 + 1 - jetzt]); if (ton != null) lege(p, "lut", 2, farbTafel[0]); setze(p, "mitLut", if (ton != null) 1f else 0f); setze(p, "seite", w.toFloat() / h)
            setze(p, "lage", l.x.toFloat(), l.y.toFloat(), l.zoom.toFloat(), l.winkel.toFloat()); setze(p, "weg", l.wX.toFloat(), l.wY.toFloat(), l.wZoom.toFloat(), l.wWinkel.toFloat())
            setze(p, "licht", l.weiss.toFloat(), hell * l.hell.toFloat(), l.farbe.toFloat()); setze(p, "deck", if (ueber) l.deck.toFloat() else 1f, if (l.glut) 1f else 0f); viereck(p, EINS); GLES20.glActiveTexture(GLES20.GL_TEXTURE0) }
        titelMalen(titel * hell)
        EGLExt.eglPresentationTimeANDROID(dis, fl, zeitUs * 1000); EGL14.eglSwapBuffers(dis, fl)
    }
    fun stueckEnde(gemalt: Boolean) { if (gemalt) { jetzt = 1 - jetzt; hatAlt = true } }
    fun ende() { runCatching { eingang.release(); EGL14.eglMakeCurrent(dis, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(dis, fl); EGL14.eglDestroyContext(dis, ctx); EGL14.eglReleaseThread() } }
    private companion object {
        val EINS = floatArrayOf(1f, 0f, 0f, 1f)
        const val ECK = "attribute vec2 ecke; uniform mat2 m; uniform vec2 v; varying vec2 roh; void main(){ roh = ecke * .5 + .5; gl_Position = vec4(m * ecke + v, 0., 1.); }"
        const val VIDEO_PUNKT = "#extension GL_OES_EGL_image_external : require\nprecision mediump float; uniform samplerExternalOES bild; uniform highp mat4 st; uniform vec3 farbe; varying vec2 roh; void main(){ vec3 c = texture2D(bild, (st * vec4(roh, 0., 1.)).xy).rgb * farbe; gl_FragColor = vec4(c, 1.); }"
        val WAND_PUNKT = "precision highp float; uniform sampler2D bild; uniform vec4 flaeche; varying vec2 roh;\n" + RandWirkung.GLSL + "void main(){ bool qu = lage.x > .5, un = lage.y > .5; float u = roh.x, v = 1. - roh.y; float a = qu ? (un ? v : 1. - v) : (un ? u : 1. - u); vec4 p = punkt(a, qu ? u : v); float qx = qu ? p.y : un ? p.x : 1. - p.x, qy = qu ? (un ? p.x : 1. - p.x) : p.y; vec2 k = vec2(flaeche.x + qx * flaeche.z, 1. - flaeche.y - qy * flaeche.w); gl_FragColor = vec4(texture2D(bild, k).rgb * p.z + p.w * vec3(1., .78, .42), 1.); }"
        const val TITEL_PUNKT = "precision mediump float; uniform sampler2D bild; uniform float deck; varying vec2 roh; void main(){ gl_FragColor = texture2D(bild, vec2(roh.x, 1. - roh.y)) * deck; }"
        /** Helles herauslösen, aus vier Nachbarn gemittelt */
        const val HELL_PUNKT = "precision highp float; uniform sampler2D bild; uniform vec2 px; varying vec2 roh; vec3 h(vec2 o){ vec3 c = texture2D(bild, roh + o * px).rgb; float l = max(c.r, max(c.g, c.b)); return c * smoothstep(.5, .92, l) * (.45 + .55 * smoothstep(-.02, .22, c.r - c.b)); } void main(){ gl_FragColor = vec4((h(vec2(-1.)) + h(vec2(1., -1.)) + h(vec2(-1., 1.)) + h(vec2(1.))) * .25, 1.); }"
        const val WEICH_PUNKT = "precision highp float; uniform sampler2D bild; uniform vec2 weg; varying vec2 roh; void main(){ vec3 s = texture2D(bild, roh).rgb * .16; float g = .16; for (int i = 1; i < 9; i++) { float f = float(i); float a = .16 * exp(-f * f / 26.); s += (texture2D(bild, roh + weg * f).rgb + texture2D(bild, roh - weg * f).rgb) * a; g += a * 2.; } gl_FragColor = vec4(s / g, 1.); }"
        const val SPUR_PUNKT = "precision highp float; uniform sampler2D bild; uniform sampler2D alt; uniform float halt; varying vec2 roh; void main(){ vec3 c = texture2D(bild, roh).rgb; float l = max(c.r, max(c.g, c.b)); c *= smoothstep(.55, .85, l) * smoothstep(-.02, .12, c.r - c.b * .9); vec3 a = max(texture2D(alt, roh).rgb * halt - vec3(.004), 0.); gl_FragColor = vec4(max(c, a), 1.); }"
        const val LOOK_PUNKT = "precision highp float; uniform sampler2D bild; uniform sampler2D schein; uniform sampler2D spur; uniform float kraft; uniform float mitSpur; varying vec2 roh; void main(){ vec3 c = texture2D(bild, roh).rgb; vec3 g = texture2D(schein, roh).rgb; if (mitSpur > .5) c = max(c, texture2D(spur, roh).rgb * vec3(1., .86, .66)); float l = max(c.r, max(c.g, c.b)); float gl = max(g.r, max(g.g, g.b)); c *= mix(1., smoothstep(.06, .5, l + gl * .5), kraft); float warm = smoothstep(.0, .22, c.r - c.b) * smoothstep(.3, .75, l); c = mix(c, c * vec3(1.14, 1., .8), warm * kraft); c += g * vec3(1., .7, .38) * .6 * kraft; gl_FragColor = vec4(min(c, vec3(1.)), 1.); }"
        /** Übergänge und Effekte: Das Bild wird verschoben, vergrößert, gedreht und dabei entlang seiner Bewegung verwischt; über den Rand hinaus gespiegelt, damit nie Schwarz aufblitzt */
        const val NACH_PUNKT = "precision highp float; uniform sampler2D bild; uniform sampler2D alt; uniform float seite; uniform vec4 lage; uniform vec4 weg; uniform vec3 licht; uniform vec2 deck; uniform sampler2D lut; uniform float mitLut; varying vec2 roh; " +
            "vec3 tab(vec3 c){ c = clamp(c, 0., 1.); float b = c.b * 32.; float s = min(floor(b), 31.); float x = (c.r * 32. + .5) / 1089.; float y = (c.g * 32. + .5) / 33.; return mix(texture2D(lut, vec2(x + s / 33., y)).rgb, texture2D(lut, vec2(x + (s + 1.) / 33., y)).rgb, b - s); } " +
            "vec2 ort(vec4 a){ vec2 p = (roh - .5 - a.xy) * vec2(seite, 1.); float c = cos(a.w); float s = sin(a.w); p = vec2(c * p.x - s * p.y, s * p.x + c * p.y) / a.z; p = p / vec2(seite, 1.) + .5; return abs(mod(p + 1., 2.) - 1.); } " +
            "vec3 hol(vec4 a){ if (licht.z <= 0.) return texture2D(bild, ort(a)).rgb; vec4 v = vec4(licht.z, 0., 0., 0.); return vec3(texture2D(bild, ort(a + v)).r, texture2D(bild, ort(a)).g, texture2D(bild, ort(a - v)).b); } " +
            "void main(){ vec3 c; if (dot(abs(weg), vec4(1., 1., .5, .5)) < .0025) c = hol(lage); else { c = vec3(0.); float r = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5); for (int i = 0; i < 16; i++) c += hol(lage - weg * ((float(i) + r) / 16.)); c /= 16.; } " +
            "if (deck.x < 1.) { vec3 o = texture2D(alt, roh).rgb; float d = deck.x; if (deck.y > .5) { float l = max(dot(c, vec3(.4, .5, .1)), dot(o, vec3(.4, .5, .1))); d = smoothstep(0., 1., clamp((deck.x * 1.5 - (1. - l) * .5) , 0., 1.)); c += vec3(.9, .55, .2) * (1. - abs(d * 2. - 1.)) * l * .35; } c = mix(o, c, d); } " +
            "if (mitLut > .5) c = tab(c); c = mix(c, vec3(1., .985, .95), licht.x) * licht.y; gl_FragColor = vec4(min(c, vec3(1.)), 1.); }"
        const val BILD_PUNKT = "precision mediump float; uniform sampler2D bild; uniform float hell; uniform float deck; uniform float kopf; uniform vec3 farbe; varying vec2 roh; void main(){ gl_FragColor = vec4(texture2D(bild, vec2(roh.x, mix(roh.y, 1. - roh.y, kopf))).rgb * farbe * hell, deck); }"
    }
}

object FilmBau {
    /** Rechnet den Film nach [ziel]. Eigener Thread; dauert etwa so lange, wie der Film ist. */
    fun schreiben(c: Context, plan: FilmPlan, ziel: File, abbruch: () -> Boolean, kante: Int = plan.kante, fort: (String, Float) -> Unit): Int {
        if (plan.clips.isEmpty()) throw Arbeit.Grund("Der Film ist leer.")
        // Bild und Ton entstehen gleichzeitig: Das Bild rechnet vor allem der Grafikchip, den Ton der Prozessor
        val ab = android.os.SystemClock.elapsedRealtime(); val ton = Spaeter("filmton") { h -> ton(c, plan, { h() || abbruch() }) { _, _ -> } }
        try { return groessen(c, plan, ziel, ton, abbruch, kante, fort).also { android.util.Log.i("piks", "Film: ${plan.dauer} ms in $it gerechnet in ${android.os.SystemClock.elapsedRealtime() - ab} ms") } } finally { ton.ende() }
    }
    private fun groessen(c: Context, plan: FilmPlan, ziel: File, ton: Spaeter<FilmTon.Spur?>, abbruch: () -> Boolean, kante: Int, fort: (String, Float) -> Unit): Int {
        if (kante < 1280) { bild(c, plan, ziel, ton, kante, false, abbruch, fort); return kante }
        // schafft das Handy die Größe nicht, wird es eine Stufe kleiner, ganz zum Schluss mit dem gewöhnlichen Verfahren
        val stufen = listOf(3840, 2560, 1920, 1280).filter { it <= kante }.ifEmpty { listOf(1280) }; var fehler: Exception? = null
        for (s in stufen) for (hevc in if (plan.klein) listOf(true, false) else listOf(false)) { try { bild(c, plan, ziel, ton, s, hevc, abbruch, fort); return s } catch (e: InterruptedException) { throw e } catch (e: Arbeit.Grund) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Film in $s${if (hevc) " H.265" else ""} ging nicht", e); ziel.delete(); fehler = e } }
        throw fehler!!
    }
    /** Kann das Handy den Film so schreiben? */
    fun geht(plan: FilmPlan, lang: Int, hevc: Boolean): Boolean { val (w, h) = plan.masse(lang); val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        return runCatching { android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos.any { i -> i.isEncoder && i.supportedTypes.any { it.equals(mime, true) } && i.getCapabilitiesForType(mime).videoCapabilities.isSizeSupported(w, h) } }.getOrDefault(false) }
    /** Überall derselbe Farbraum, sonst verschieben sich die Farben, wenn ein Film aus Zwischenfilmen entsteht */
    fun farbraum(f: MediaFormat) { f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709); f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED); f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO) }
    /** Ein Feld für das geteilte Bild: nur das Bild, in [FilmPlan.feldB] × [FilmPlan.feldH] */
    fun nurBild(c: Context, plan: FilmPlan, ziel: File, abbruch: () -> Boolean, fort: (String, Float) -> Unit) = bild(c, plan, ziel, null, maxOf(plan.feldB, plan.feldH), false, abbruch, fort)
    /** [stimmen]: woher der Originalton kommt und wie laut; bei der Videocollage mehrere Felder zugleich */
    fun ton(c: Context, plan: FilmPlan, abbruch: () -> Boolean, stimmen: List<Pair<FilmPlan, Float>> = listOf(plan to plan.tonLaut), /** µs: beginnt so viel später; nur von … bis … zu hören */ zeiten: Map<FilmPlan, LongArray> = emptyMap(), fort: (String, Float) -> Unit): FilmTon.Spur? {
        fun hoerbar(k: Clip, v: Float) = k.video && k.normal && !plan.zumTon(k) && k.laut * v > .005f
        val reden = stimmen.filter { (p, v) -> p.clips.any { hoerbar(it, v) } }; val orig = reden.isNotEmpty(); val mu = plan.musik?.takeIf { plan.musikLaut > .01f && plan.clips.any { it.haupt > .005f } }
        val baender = stimmen.filter { (p, v) -> v > .005f && p.tonband.any { it.laut > .005f && it.ab * 1000 < plan.grenzen().last() } }.toMutableList(); if (plan.tonband.any { it.laut > .005f && it.ab * 1000 < plan.grenzen().last() } && baender.none { it.first === plan }) baender += plan to 1f
        if (!orig && mu == null && baender.isEmpty()) return null
        // aus den Schnittstellen gerechnet, damit sich keine Rundung aufsummiert
        val g = plan.grenzen(); val stelle = { us: Long -> us * FilmTon.RATE / 1_000_000 }
        val n = stelle(g.last()); val fa = reden.map { File.createTempFile("film_a", ".pcm", c.cacheDir) }; val fb = File.createTempFile("film_b", ".pcm", c.cacheDir); val fc = baender.map { File.createTempFile("film_c", ".pcm", c.cacheDir) }
        try {
            val fertig = reden.mapIndexed { r, (p, v) -> val h = p.grenzen(); val z = zeiten[p]; val spaeter = minOf(n, stelle(z?.get(0) ?: 0L))
                BufferedOutputStream(FileOutputStream(fa[r]), 1 shl 16).use { o -> if (spaeter > 0) FilmTon.stille(spaeter, o); p.clips.forEachIndexed { i, k -> fort("Ton wird vorbereitet", -1f); val m = minOf(stelle(h[i + 1]), n - spaeter) - stelle(h[i]); if (m <= 0) return@forEachIndexed; if (hoerbar(k, v)) FilmTon.lesen(c, k.m.uri, p.quelle(i).first * 1000, m, o, abbruch = abbruch) else FilmTon.stille(m, o) } }
                val enden = LongArray(p.clips.size) { stelle(h[it + 1]) + spaeter }; val laut = FloatArray(p.clips.size) { if (hoerbar(p.clips[it], v)) p.clips[it].laut * v else 0f }
                if (z == null) FilmTon.Stimme(fa[r], enden, laut) else { val auf = stelle(z[1]); val zu = stelle(z[2]); val alle = (enden.toList() + listOf(auf, zu)).filter { it in 1..n }.toSortedSet().toList().ifEmpty { listOf(n) }   // außerhalb des Fensters ist es still
                    FilmTon.Stimme(fa[r], alle.toLongArray(), FloatArray(alle.size) { i -> val m = ((if (i == 0) 0L else alle[i - 1]) + alle[i]) / 2; if (m < auf || m >= zu) 0f else laut[enden.indexOfFirst { m < it }.let { if (it < 0) laut.size - 1 else it }] }) } }
            // die Tonleiste: im eigenen Film genau so laut wie eingestellt, in der Collage so laut wie ihr Feld
            val band = baender.mapIndexed { i, (p, v) -> fort("Tonleiste wird vorbereitet", -1f); val z = zeiten[p]; val spaeter = (z?.get(0) ?: 0L) / 1000; val l = if (spaeter == 0L) p.tonband.toList() else p.tonband.map { t -> t.kopie().also { it.ab += spaeter } }
                BufferedOutputStream(FileOutputStream(fc[i]), 1 shl 16).use { o -> Tonband.mischen(l, n, FilmTon.RATE, o, { val f = File.createTempFile("film_t", ".pcm", c.cacheDir); object : Tonband.Zwischen { override fun aus() = FileOutputStream(f); override fun ein() = java.io.FileInputStream(f); override fun weg() { f.delete() } } }, { k, von, m, aus -> val q = l[k].m; if (TonClip.hatTon(c, q)) FilmTon.lesen(c, q.uri, von, m, aus, q.art != VIDEO, q.art == VIDEO, abbruch = abbruch) else FilmTon.stille(m, aus) }, abbruch) }
                val w = Tonband.GEWICHT * if (p === plan) 1f else v; if (z == null) FilmTon.Stimme(fc[i], longArrayOf(n), floatArrayOf(w)) else FilmTon.Stimme(fc[i], longArrayOf(maxOf(1, stelle(z[1])), maxOf(2, minOf(n, stelle(z[2]))), n + 1), floatArrayOf(0f, w, 0f)) }
            if (mu != null) { fort("Musik wird vorbereitet", -1f); BufferedOutputStream(FileOutputStream(fb), 1 shl 16).use { FilmTon.lesen(c, mu.uri, plan.musikAbUs, n, it, mu.art != VIDEO, mu.art == VIDEO, abbruch = abbruch) } }
            fort("Ton wird gemischt", -1f)
            val stimm = fertig + band; return FilmTon.mischen(stimm, fb.takeIf { mu != null }, n, plan.musikLaut, plan.ausblenden, plan.getaktet, abbruch, if (plan.platz && mu != null) platz(stimm, n) else null, if (mu != null && plan.clips.any { it.haupt < 1f }) FilmTon.Stimme(fb, LongArray(plan.clips.size) { stelle(g[it + 1]) }, FloatArray(plan.clips.size) { plan.clips[it].haupt }) else null)
        } finally { fa.forEach { it.delete() }; fb.delete(); fc.forEach { it.delete() } }
    }
    /** Wie laut die Musik sein darf, damit der Originalton zu verstehen ist */
    private fun platz(l: List<FilmTon.Stimme>, n: Long): FloatArray? { var o: FloatArray? = null
        for (s in l) { val v = Vortritt(FilmTon.RATE); var q = 0L; var i = 0; val b = ByteArray(1 shl 14); java.io.DataInputStream(java.io.BufferedInputStream(java.io.FileInputStream(s.f), 1 shl 16)).use { e -> var rest = minOf(n * 4, s.f.length()); while (rest > 0) { val m = minOf(rest, b.size.toLong()).toInt(); e.readFully(b, 0, m); rest -= m; var p = 0; while (p < m) { while (i < s.ende.size - 1 && q >= s.ende[i]) i++; val w = ((b[p].toInt() and 255) or (b[p + 1].toInt() shl 8)).toShort() + ((b[p + 2].toInt() and 255) or (b[p + 3].toInt() shl 8)).toShort(); v.rein(w / 65536f * s.laut[i]); p += 4; q++ } } }
            val x = v.verlauf(); val a = o; o = if (a == null) x else FloatArray(maxOf(a.size, x.size)) { minOf(a.getOrElse(it) { 1f }, x.getOrElse(it) { 1f }) } }
        return o }
    private fun bild(c: Context, plan: FilmPlan, ziel: File, ton: Spaeter<FilmTon.Spur?>?, lang: Int, hevc: Boolean, abbruch: () -> Boolean, fort: (String, Float) -> Unit) {
        val (w, h) = plan.masse(lang)
        // Ränder mit anderen Aufnahmen: zwei schmale Filme mit denselben Schnitten, vorweg gerechnet
        val raender = if (plan.balken == 2 && !plan.fuellen) plan.clips.indices.mapNotNull { i -> Balken.flaechen(plan, i, w, h)?.let { i to it } }.toMap() else emptyMap(); val streifen = ArrayList<File>()
        if (raender.isNotEmpty()) { val quer = raender.values.count { it[0][3] == h } * 2 >= raender.size; val nur = raender.filter { (it.value[0][3] == h) == quer }; val sb = nur.values.maxOf { it[0][2] } / 2 * 2; val sh = nur.values.maxOf { it[0][3] } / 2 * 2; val m = maxOf(1f, 176f / minOf(sb, sh))
            try { for (seite in 0..1) { val f = File.createTempFile("rand$seite", ".mp4", c.cacheDir); streifen += f; bild(c, Balken.film(c, plan, seite, nur.keys, (sb * m / 2).toInt() * 2, (sh * m / 2).toInt() * 2), f, null, maxOf(sb, sh), false, abbruch) { _, x -> fort("Ränder werden gefüllt", (seite + maxOf(0f, x)) / 6) } } } catch (e: Throwable) { streifen.forEach { it.delete() }; throw e } }
        try { bildMalen(c, plan, ziel, ton, lang, hevc, w, h, streifen, abbruch) { t, x -> fort(t, if (streifen.isEmpty() || x < 0) x else 1 / 3f + x * 2 / 3) } } finally { streifen.forEach { it.delete() } }
    }
    private fun bildMalen(c: Context, plan: FilmPlan, ziel: File, ton: Spaeter<FilmTon.Spur?>?, lang: Int, hevc: Boolean, w: Int, h: Int, streifen: List<File>, abbruch: () -> Boolean, fort: (String, Float) -> Unit) {
        val faden = HandlerThread("filmbild").apply { start() }; val leser = ArrayList<FeldBau.Leser>()
        var enc: MediaCodec? = null; var gl: FilmMaler? = null; var mux: MediaMuxer? = null; var ein: Surface? = null; var los = false
        try {
            val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC; val ef = MediaFormat.createVideoFormat(mime, w, h).apply { setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface); setInteger(MediaFormat.KEY_BIT_RATE, if (plan.einzeln) minOf(60_000_000, plan.rate(lang, hevc) * 4) else plan.rate(lang, hevc)); setInteger(MediaFormat.KEY_FRAME_RATE, 30); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, if (plan.einzeln) 0 else 1); farbraum(this) }
            val en = MediaCodec.createEncoderByType(mime); enc = en; en.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); val es = en.createInputSurface(); ein = es; en.start()
            val g = FilmMaler(es, w, h, plan.feuer, plan.spur, plan.look?.takeIf { !it.leer }); gl = g; g.schwarz = plan.balken == 1; streifen.forEachIndexed { i, f -> val vr = android.media.MediaMetadataRetriever(); try { vr.setDataSource(f.path); g.randForm((vr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull() ?: 1f) / (vr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull() ?: 1f)) } finally { vr.release() }; leser += FeldBau.Leser(f, g.randTextur(i), Handler(faden.looper)) }; if (leser.size == 2) g.rand = { z -> leser.forEach { it.bis(z, abbruch) }; leser.map { it.m } }; val ank = Ankunft(g.eingang, Handler(faden.looper))
            val mu = MediaMuxer(ziel.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); mux = mu
            val info = MediaCodec.BufferInfo(); val tinfo = MediaCodec.BufferInfo(); var bi = -1; var ti = -1; var tn = 0; var letzte = -1L; val gr = plan.grenzen(); val gesamt = maxOf(1L, gr.last()); var stand = -1f
            var spur: FilmTon.Spur? = null; var bf: MediaFormat? = null; val warten = ArrayList<Triple<ByteArray, Long, Int>>(); var warteGr = 0L
            fun tonBis(z: Long) { val sp = spur; if (sp == null || ti < 0) return; while (tn < sp.stuecke.size && sp.stuecke[tn].zeit <= z) { val s = sp.stuecke[tn++]; tinfo.set(0, s.daten.size, s.zeit, MediaCodec.BUFFER_FLAG_KEY_FRAME); mu.writeSampleData(ti, ByteBuffer.wrap(s.daten), tinfo) } }
            /** Die Datei beginnt, sobald der Ton da ist; bis dahin warten die fertigen Bilder im Speicher */
            fun beginnen(zwang: Boolean) { val f = bf; if (los || f == null || (ton != null && !ton.da && !zwang)) return; spur = try { ton?.holen(abbruch) } catch (e: InterruptedException) { throw e } catch (e: Arbeit.Grund) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Filmton", e); throw Arbeit.Grund("Der Ton ließ sich nicht rechnen. Vielleicht fehlt das Lied oder der Speicher ist voll.") }; bi = mu.addTrack(f); spur?.let { ti = mu.addTrack(it.format) }; mu.start(); los = true
                val i = MediaCodec.BufferInfo(); for ((d, z, fl) in warten) { i.set(0, d.size, z, fl); mu.writeSampleData(bi, ByteBuffer.wrap(d), i); tonBis(z) }; warten.clear() }
            fun leeren(schluss: Boolean) {
                beginnen(false); var ruhe = System.currentTimeMillis()
                while (true) { val o = en.dequeueOutputBuffer(info, if (schluss) 2000 else 0)
                    if (o == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!schluss) return; if (System.currentTimeMillis() - ruhe > 15000) throw IllegalStateException("Es geht nicht weiter"); continue }
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { bf = en.outputFormat; beginnen(false); continue }
                    if (o < 0) continue
                    ruhe = System.currentTimeMillis()
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0 && bf != null) { val b = en.getOutputBuffer(o)!!; if (los) { mu.writeSampleData(bi, b, info); tonBis(info.presentationTimeUs) } else { val d = ByteArray(info.size); b.position(info.offset); b.get(d); warten += Triple(d, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()); warteGr += d.size; if (warteGr > 48L shl 20) beginnen(true) } }
                    val s = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; en.releaseOutputBuffer(o, false); if (s) return }
            }
            var basis = 0L; var nr = 0; var seitZuletzt = -1L
            val lage = Lage(); val hilf = Lage(); var wirk = plan.wirkung(0, gr); var titelK: Clip? = null; var titelL = 1L; var titelZ = DoubleArray(0); var titelN = -1
            /** Ausschnitt und Kamerafahrt des Stücks zum Zeitpunkt [t] µs */
            fun ort(k: Clip, bw: Int, bh: Int, t: Long): DoubleArray? { if (!k.bewegt) return null; val v = bw.toDouble() / bh; val voll = plan.fuellen || Math.abs(Math.log(v / (w.toDouble() / h))) < .13; val s = if (voll) maxOf(w / v, h.toDouble()) else minOf(w / v, h.toDouble()); return Ausschnitt.bei(k.zoom, k.zx, k.zy, k.fahrt, t / maxOf(1L, gr[nr + 1] - gr[nr]).toDouble(), s * v, s, w.toDouble(), h.toDouble()) }
            fun raus(seitStueck: Long) {
                seitZuletzt = seitStueck; var t = basis + seitStueck; if (t <= letzte) t = letzte + 1000; letzte = t
                titelK?.titel?.let { x -> if (x.takt) { val n = x.sichtbar(seitStueck, titelZ, titelL / 1e6); if (n != titelN) { titelN = n; g.titelLaden(x, n) } } }
                val hell = if (plan.weich) minOf(1f, t / 300_000f, if (plan.hartEnde) 1f else (gesamt - t) / 500_000f).coerceIn(0f, 1f) else 1f
                Wirkung.bei(wirk, seitStueck / 1e6, lage, hilf); g.zeigen(t, lage, hell, titelK?.titel?.deckkraft(seitStueck, titelL) ?: 0f); leeren(false)
                val p = (t.toFloat() / gesamt).coerceIn(0f, 1f); if (p - stand >= .01f) { stand = p; fort("Stück ${nr + 1} von ${plan.clips.size}", p) }
            }
            /** Lücken bis [bis] mit dem stehenden Bild füllen – für Zeitlupe, und wenn ein Video kürzer ist als sein Platz im Takt */
            // Steht das Hauptbild, laufen die Ränder trotzdem weiter
            var nochmal: ((Long) -> Unit)? = null
            fun halten(bis: Long) { if (seitZuletzt < 0) return; while (bis - seitZuletzt > 50_000) { if (abbruch()) throw InterruptedException("abgebrochen"); nochmal?.invoke(basis + seitZuletzt + 33_333); raus(seitZuletzt + 33_333) } }

            fun video(k: Clip): Boolean {
                val laenge = gr[nr + 1] - gr[nr]; val ra = k.rampe(if (plan.getaktet) k.schlaege else 0)
                val fd = c.contentResolver.openFileDescriptor(k.m.uri, "r") ?: return false; val x = MediaExtractor(); var dec: MediaCodec? = null; var flaeche: Surface? = null; var gemalt = false
                try {
                    val r = MediaMetadataRetriever(); val dreh = try { r.setDataSource(fd.fileDescriptor); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0 } finally { r.release() }
                    x.setDataSource(fd.fileDescriptor); val sp = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return false
                    x.selectTrack(sp); val f = x.getTrackFormat(sp); val w0 = f.getInteger(MediaFormat.KEY_WIDTH); val h0 = f.getInteger(MediaFormat.KEY_HEIGHT); val quer = dreh % 180 != 0
                    f.setInteger(MediaFormat.KEY_ROTATION, 0); val tr = runCatching { if (f.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) f.getInteger(MediaFormat.KEY_COLOR_TRANSFER) else 0 }.getOrDefault(0)
                    if (Build.VERSION.SDK_INT >= 31 && (tr == MediaFormat.COLOR_TRANSFER_HLG || tr == MediaFormat.COLOR_TRANSFER_ST2084)) f.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                    val de = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!); dec = de; val s = Surface(g.eingang); flaeche = s; de.configure(f, s, null, 0); de.start()
                    val steht = laenge - plan.standUs(nr, laenge); val (qv, qb) = plan.quelle(nr); val von = qv * 1000; val bis = maxOf(qb * 1000, von + (laenge * k.mittel(if (plan.getaktet) k.schlaege else 0)).toLong()); x.seekTo(von, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    val i2 = MediaCodec.BufferInfo(); var rein = false; var vorher = Long.MIN_VALUE / 2; var ruhe = System.currentTimeMillis()
                    while (true) {
                        if (abbruch()) throw InterruptedException("abgebrochen"); if (System.currentTimeMillis() - ruhe > 15000) throw IllegalStateException("Es geht nicht weiter")
                        if (!rein) when (de.fuettern(x)) { 1 -> ruhe = System.currentTimeMillis(); 2 -> { rein = true; ruhe = System.currentTimeMillis() } }
                        val o = de.dequeueOutputBuffer(i2, 2000); if (o < 0) continue
                        ruhe = System.currentTimeMillis(); val z = i2.presentationTimeUs; val aus = i2.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val neu = if (!gemalt) 0L else if (ra != null) (ra.film((z - von) / laenge.toDouble()) * laenge).toLong() else ((z - von) / k.tempo).toLong(); val zeigen = i2.size > 0 && z >= von && z < bis && neu < steht + (if (gemalt) 0 else 1) && (!gemalt || neu - vorher >= 15_500); if (zeigen) halten(neu) /* mit dem alten Bild, darum bevor das neue kommt */; ank.vorher(); de.releaseOutputBuffer(o, zeigen)
                        if (zeigen) { vorher = neu
                            ank.holen(i2.presentationTimeUs)
                            g.videoBild(); val vb = if (quer) h0 else w0; val vh = if (quer) w0 else h0; val fa = plan.farbe(k); g.szene(true, vb, vh, dreh, plan.fuellen, 1f, basis + neu, ort = ort(k, vb, vh, neu), gleich = fa); raus(neu); gemalt = true; if (leser.isNotEmpty() || k.fahrt != 0 || plan.randFx > 0) nochmal = { q -> g.szene(true, vb, vh, dreh, plan.fuellen, 1f, q, ort = ort(k, vb, vh, q - basis), gleich = fa) } }
                        if (aus || z >= bis) break
                    }
                } finally { runCatching { dec?.stop() }; runCatching { dec?.release() }; runCatching { flaeche?.release() }; x.release(); fd.close() }
                if (gemalt) halten(laenge); return gemalt
            }
            fun foto(k: Clip): Boolean {
                val q = if (k.m.datei != null) ImageDecoder.createSource(k.m.datei) else ImageDecoder.createSource(c.contentResolver, k.m.uri)
                val b = ImageDecoder.decodeBitmap(q) { d, i, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val f = lang.toFloat() / maxOf(i.size.width, i.size.height); if (f < 1) d.setTargetSize(maxOf(1, (i.size.width * f).toInt()), maxOf(1, (i.size.height * f).toInt())) }
                val laenge = gr[nr + 1] - gr[nr]; g.fotoLaden(b); val n = maxOf(1, Math.ceil(laenge * 30 / 1e6 - .3).toInt()); val ruhig = k.m.id == Clip.TAFEL
                for (j in 0 until n) { if (abbruch()) throw InterruptedException("abgebrochen"); val p = j / n.toFloat(); val t = j * 1_000_000L / 30; g.szene(false, b.width, b.height, 0, plan.fuellen || ruhig, if (ruhig) 1f else 1.02f + .06f * (if (nr % 2 == 0) p else 1 - p), basis + t, ruhig, if (ruhig) null else ort(k, b.width, b.height, t), plan.farbe(k)); raus(t) }
                b.recycle(); return true
            }
            for (k in plan.clips) {
                if (abbruch()) throw InterruptedException("abgebrochen")
                basis = gr[nr]; seitZuletzt = -1; nochmal = null; wirk = plan.wirkung(nr, gr); titelK = k; titelL = gr[nr + 1] - gr[nr]; titelZ = if (k.titel?.takt == true) plan.schlaege(nr) else DoubleArray(0); titelN = -1; g.wand = if (plan.randFx == 0 || plan.fuellen || !RandWirkung.dran(nr, plan.randOft, k.drop)) null else { val art = RandWirkung.art(plan.randFx, nr, 1, plan.randMix); val s = plan.schlaege(nr); val ab = basis; val n = nr * 5; { z -> RandWirkung.Stand(art, (z - ab) / 1e6f, s, n, k.drop, plan.randKraft) } }; g.stueckAnfang(); g.titelLaden(k.titel, if (k.titel?.takt == true) 0 else -1); val gemalt = try { if (k.video) video(k) else foto(k) } catch (e: InterruptedException) { throw e } catch (e: Arbeit.Grund) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Stück ${k.m.name}", e); false }
                g.stueckEnde(gemalt); nr++
            }
            if (letzte < 0) throw Arbeit.Grund("Keines der Stücke ließ sich lesen.")
            en.signalEndOfInputStream(); leeren(true); beginnen(true)
            if (!los) throw IllegalStateException("Der Film ist leer"); tonBis(Long.MAX_VALUE); mu.stop(); los = false
        } finally {
            leser.forEach { it.weg() }; runCatching { enc?.stop() }; runCatching { enc?.release() }; gl?.ende(); runCatching { ein?.release() }; runCatching { if (los) mux?.stop() }; runCatching { mux?.release() }; faden.quitSafely()
        }
    }
}
