package de.gansklebrig.piks

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Geteiltes Bild oder kleines Fenster. Jedes Feld ist ein eigener [FilmPlan] mit allem, was ein Film kann; Musik, Länge und Rand gelten für alle. */
class FeldPlan {
    var art = 5; var format = 0; /** 0 ohne Rand, 1 schwarz, 2 Gold */ var rand = 1; var rund = false; var weich = true
    val felder = arrayOfNulls<FilmPlan>(4)
    var musik: Medium? = null; var musikAb = 0L; var musikLaut = .8f; /** wie laut der Originalton jedes Felds ist, 0 = stumm */ val laut = floatArrayOf(0f, 0f, 0f, 0f)
    /** Länge in ms, solange kein Feld im Takt geschnitten ist */ var lang = 15_000L
    /** Kleines Fenster: Mitte, Größe, Form (0 wie das Video, 1 Quadrat, 2 Kreis), sichtbar von/bis (ms, bis 0 = Ende) */
    var px = .78f; var py = .76f; var pb = .32f; var form = 0; var pAb = 0L; var pBis = 0L
    val zahl get() = Felder.zahl(art)
    val mass get() = FilmPlan().also { it.format = format }
    private val imTakt get() = (0 until zahl).firstNotNullOfOrNull { i -> felder[i]?.takeIf { it.getaktet } }
    val dauer get() = imTakt?.dauer ?: lang
    /** Etwas darin kommt aus dem Tresor, siehe [FilmPlan.geheim] */
    val geheim: Boolean get() = felder.any { it?.geheim == true } || musik?.geheim == true
    /** Das kleine Fenster beginnt, wenn es erscheint (µs). Im Takt geschnitten läuft es dagegen mit der Musik, sonst lägen seine Schnitte neben dem Schlag. */
    val schub get() = if (art == Felder.FENSTER && felder[1]?.getaktet != true) pAb * 1000 else 0L
    val musikStart get() = imTakt?.let { it.musikAbUs / 1000 } ?: musikAb
    fun verhaeltnis(i: Int): Float { if (art == Felder.FENSTER) return if (i == 0) mass.verhaeltnis else if (form > 0) 1f else felder[1]?.clips?.firstOrNull()?.m?.let { if (it.breite > 0 && it.hoehe > 0) (it.breite.toFloat() / it.hoehe).coerceIn(.45f, 2.2f) else 1f } ?: 1f; val o = orte(1600, (1600 / mass.verhaeltnis).toInt())[i]; return o[2].toFloat() / o[3] }
    /** links, oben, Breite, Höhe je Feld */
    fun orte(w: Int, h: Int): List<IntArray> = if (art == Felder.FENSTER) listOf(intArrayOf(0, 0, w, h), Felder.fenster(w, h, px, py, pb, verhaeltnis(1))) else Felder.punkte(art, w, h, if (rand == 0) 0 else maxOf(2, minOf(w, h) / (if (rand == 2) 160 else 90)))
    /** Der Film des Felds, genau [dauer] lang: zu Kurzes fängt von vorn an, zu Langes hört früher auf */
    fun film(i: Int): FilmPlan? { val p = felder[i]?.kopie() ?: return null; if (p.clips.isEmpty()) return null; p.weich = false; val ziel = dauer
        if (p.getaktet) { val per = 60000 / p.takt!!.bpm; val soll = maxOf(1, Math.round(ziel / per).toInt()); var da = p.clips.sumOf { maxOf(1, it.schlaege) }; val s = p.clips.map { it.kopie() }; var k = 0
            while (da < soll) { val n = s[k++ % s.size].kopie(); n.drop = false; n.schlaege = minOf(maxOf(1, n.schlaege), soll - da); p.clips += n; da += n.schlaege }
            while (da > soll) { val l = p.clips.last(); val weg = minOf(da - soll, maxOf(1, l.schlaege)); if (weg >= l.schlaege && p.clips.size > 1) p.clips.removeAt(p.clips.size - 1) else l.schlaege -= weg; da -= weg } }
        else { p.clips.singleOrNull()?.let { if (it.video) it.bis = minOf(it.m.dauer, it.von + maxOf(500, (ziel * it.mittel(0)).toLong())) }   // ein einzelnes Video läuft einfach weiter, solange es reicht
            val s = p.clips.map { it.kopie() }; var da = p.clips.sumOf { it.frei }; var k = 0; while (da < ziel && p.clips.size < 400) { val n = s[k++ % s.size].kopie(); if (n.frei <= 0) break; p.clips += n; da += n.frei }
            while (da > ziel) { val l = p.clips.last(); if (da - l.frei >= ziel && p.clips.size > 1) { da -= l.frei; p.clips.removeAt(p.clips.size - 1); continue }; val rest = ziel - (da - l.frei); if (l.video) l.bis = l.von + maxOf(40L, (rest * l.mittel(0)).toLong()) else l.bis = maxOf(40L, rest); break } }
        return p }
    /** Musik oder Anfang geändert: Die Schnitte bleiben, wo sie sind, hängen aber nicht mehr am Raster des alten Lieds */
    fun loesen(): Boolean { var war = false; val d = dauer; val ab = musikStart; for (p in felder) if (p != null && p.getaktet) { war = true; val q = p.clips.indices.map { p.quelle(it) to p.laenge(it) }; p.imTakt = false; p.dropWeg(); p.clips.forEachIndexed { i, k -> if (k.video) { k.von = q[i].first.first; k.bis = q[i].first.second } else k.bis = q[i].second } }; for (p in felder) if (p != null) { p.musik = null; p.roh = null }; if (war) { lang = d; musikAb = ab }; return war }   // das alte Lied bleibt auch beim einzelnen Schneiden nicht hängen
    fun kopie() = FeldPlan().also { it.nimm(this) }
    fun nimm(p: FeldPlan) { art = p.art; format = p.format; rand = p.rand; rund = p.rund; weich = p.weich; for (i in 0..3) felder[i] = p.felder[i]?.kopie(); musik = p.musik; musikAb = p.musikAb; musikLaut = p.musikLaut; p.laut.copyInto(laut); lang = p.lang; px = p.px; py = p.py; pb = p.pb; form = p.form; pAb = p.pAb; pBis = p.pBis }
    fun json(): String = JSONObject().put("felder", 1).put("a", art).put("fo", format).put("ra", rand).put("ru", rund).put("we", weich).put("ma", musikAb).put("ml", musikLaut.toDouble()).put("la", JSONArray(laut.map { it.toDouble() })).put("l", lang).put("x", px.toDouble()).put("y", py.toDouble()).put("b", pb.toDouble()).put("f", form).put("v", pAb).put("bi", pBis).also { j -> musik?.let { j.put("mu", it.id) } }
        .put("p", JSONArray(felder.map { if (it == null) JSONObject.NULL else JSONObject(it.json()) })).toString()
    companion object {
        fun ist(t: String) = t.startsWith("{\"felder\"")
        fun lies(c: Context, t: String): FeldPlan { val j = JSONObject(t); val p = FeldPlan(); p.art = j.optInt("a", 5).coerceIn(Felder.ARTEN.indices); p.format = j.optInt("fo"); p.rand = j.optInt("ra", 1); p.rund = j.optBoolean("ru"); p.weich = j.optBoolean("we", true); p.musikAb = j.optLong("ma"); p.musikLaut = j.optDouble("ml", .8).toFloat(); j.optJSONArray("la").let { l -> if (l != null) for (i in 0 until minOf(4, l.length())) p.laut[i] = l.optDouble(i, 0.0).toFloat().coerceIn(0f, 2f) else j.optInt("tf", -1).let { if (it in 0..3) p.laut[it] = j.optDouble("tl", 1.0).toFloat() } }; p.lang = j.optLong("l", 15000).coerceAtLeast(1000)
            p.px = j.optDouble("x", .78).toFloat(); p.py = j.optDouble("y", .76).toFloat(); p.pb = j.optDouble("b", .32).toFloat(); p.form = j.optInt("f"); p.pAb = j.optLong("v"); p.pBis = j.optLong("bi"); if (j.has("mu")) p.musik = Lager.audio.firstOrNull { it.id == j.getLong("mu") } ?: Tresor.medium(j.getLong("mu"))?.takeIf { it.art == VIDEO }
            val a = j.getJSONArray("p"); for (i in 0 until minOf(4, a.length())) if (!a.isNull(i)) p.felder[i] = FilmPlan.lies(c, a.getJSONObject(i).toString()).takeIf { it.clips.isNotEmpty() }; return p }
    }
}

/** Rechnet erst jedes Feld als kleinen Film (mit denselben Übergängen und Effekten wie sonst), dann alle zusammen in ein Bild. */
object FeldBau {
    fun schreiben(c: Context, p: FeldPlan, ziel: File, kante: Int, klein: Boolean, abbruch: () -> Boolean, fort: (String, Float) -> Unit): Int {
        if ((0 until p.zahl).none { p.felder[it] != null }) throw Arbeit.Grund("In den Feldern ist noch nichts.")
        val stufen = if (kante < 1280) listOf(kante) else listOf(3840, 2560, 1920, 1280).filter { it <= kante }; var fehler: Exception? = null
        for (s in stufen) for (hevc in if (klein) listOf(true, false) else listOf(false)) try { einmal(c, p, ziel, s, hevc, abbruch, fort); return s } catch (e: InterruptedException) { throw e } catch (e: Arbeit.Grund) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Felder in $s gingen nicht", e); ziel.delete(); fehler = e }
        throw fehler!!
    }
    private fun ton(c: Context, p: FeldPlan, abbruch: () -> Boolean): FilmTon.Spur? {
        val filme = (0 until p.zahl).map { p.film(it) }; val q = filme.firstOrNull { it != null }?.kopie()?.also { it.clips.forEach { k -> k.haupt = 1f } } ?: return null; val ab = p.musikStart
        if (q.getaktet && p.musik !== q.musik) q.imTakt = false; q.musik = p.musik; if (!q.getaktet) q.musikAb = ab; q.musikLaut = p.musikLaut; q.ausblenden = true
        val z = filme.getOrNull(1)?.takeIf { p.art == Felder.FENSTER }?.let { mapOf(it to longArrayOf(p.schub, p.pAb * 1000, if (p.pBis <= 0) Long.MAX_VALUE / 100_000 else p.pBis * 1000)) } ?: emptyMap()
        return FilmBau.ton(c, q, abbruch, filme.mapIndexedNotNull { i, f -> f?.let { it to p.laut[i] * it.tonLaut } }, z) { _, _ -> }
    }
    private fun einmal(c: Context, p: FeldPlan, ziel: File, kante: Int, hevc: Boolean, abbruch: () -> Boolean, fort: (String, Float) -> Unit) {
        val mass = p.mass; val (w, h) = mass.masse(kante); val orte = p.orte(w, h); val gesamt = p.dauer * 1000; val teile = arrayOfNulls<File>(orte.size); val n = orte.size + 1f
        try {
            for ((i, o) in orte.withIndex()) { val q = p.film(i) ?: continue; val s = maxOf(1f, 176f / minOf(o[2], o[3])); q.feldB = (o[2] * s / 2).toInt() * 2; q.feldH = (o[3] * s / 2).toInt() * 2; val f = File.createTempFile("feld$i", ".mp4", c.cacheDir); teile[i] = f
                FilmBau.nurBild(c, q, f, abbruch) { _, x -> fort("Feld ${i + 1} von ${orte.size}", (i + maxOf(0f, x)) / n) } }
            fort("Ton wird gemischt", -1f); val t = ton(c, p, abbruch); zusammen(p, w, h, mass.rate(kante, hevc), hevc, orte, teile, gesamt, t, ziel, abbruch) { fort("Felder werden zusammengesetzt", (orte.size + it) / n) }
        } finally { teile.forEach { it?.delete() } }
    }

    internal class Leser(f: File, textur: Int, handler: Handler) {
        private val x = MediaExtractor(); private val de: MediaCodec; val st = SurfaceTexture(textur); private val fl = Surface(st); val m = FloatArray(16); private val schloss = Object(); private var da = 0; private val info = MediaCodec.BufferInfo(); private var rein = false; private var bereit = -1; private var zeit = 0L; private var ende = false; var gemalt = false; private set
        init { st.setOnFrameAvailableListener({ synchronized(schloss) { da++; schloss.notifyAll() } }, handler); x.setDataSource(f.path); val s = (0 until x.trackCount).first { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }; x.selectTrack(s); val q = x.getTrackFormat(s); de = MediaCodec.createDecoderByType(q.getString(MediaFormat.KEY_MIME)!!); de.configure(q, fl, null, 0); de.start() }
        /** Wann kommt das nächste Bild? (µs) */
        val naechstes get() = if (bereit >= 0) zeit else Long.MAX_VALUE / 2
        /** Holt das Bild, das zur Zeit [t] (µs) zu sehen ist */
        fun bis(t: Long, abbruch: () -> Boolean) { var ruhe = System.currentTimeMillis()
            while (true) {
                if (bereit < 0 && !ende) { if (abbruch()) throw InterruptedException("abgebrochen"); if (System.currentTimeMillis() - ruhe > 15000) throw IllegalStateException("Feld: es geht nicht weiter")
                    if (!rein) when (de.fuettern(x)) { 2 -> { rein = true } }
                    val o = de.dequeueOutputBuffer(info, 1000); if (o < 0) continue; ruhe = System.currentTimeMillis(); if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ende = true; if (info.size > 0) { bereit = o; zeit = info.presentationTimeUs } else de.releaseOutputBuffer(o, false); continue }
                if (bereit < 0 || (gemalt && zeit > t)) return
                val vor = synchronized(schloss) { da }; de.releaseOutputBuffer(bereit, true); bereit = -1; synchronized(schloss) { val z = System.currentTimeMillis() + 3000; while (da == vor) { val r = z - System.currentTimeMillis(); if (r <= 0) throw IllegalStateException("Feld: Bild kam nicht an"); schloss.wait(r) } }
                st.updateTexImage(); st.getTransformMatrix(m); gemalt = true } }
        fun weg() { runCatching { de.stop() }; runCatching { de.release() }; runCatching { fl.release() }; runCatching { st.release() }; x.release() }
    }
    private fun zusammen(p: FeldPlan, w: Int, h: Int, rate: Int, hevc: Boolean, orte: List<IntArray>, teile: Array<File?>, gesamt: Long, ton: FilmTon.Spur?, ziel: File, abbruch: () -> Boolean, fort: (Float) -> Unit) {
        val faden = HandlerThread("felder").apply { start() }; var enc: MediaCodec? = null; var maler: Maler? = null; var mux: MediaMuxer? = null; var ein: Surface? = null; var los = false; val leser = arrayOfNulls<Leser>(orte.size)
        try {
            val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC; val en = MediaCodec.createEncoderByType(mime); enc = en
            en.configure(MediaFormat.createVideoFormat(mime, w, h).apply { setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface); setInteger(MediaFormat.KEY_BIT_RATE, rate); setInteger(MediaFormat.KEY_FRAME_RATE, 30); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1); FilmBau.farbraum(this) }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val es = en.createInputSurface(); ein = es; en.start(); val g = Maler(es, w, h, orte.size); maler = g; val hd = Handler(faden.looper); for (i in orte.indices) teile[i]?.let { leser[i] = Leser(it, g.tex[i], hd) }
            val mu = MediaMuxer(ziel.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); mux = mu; val info = MediaCodec.BufferInfo(); val ti = MediaCodec.BufferInfo(); var bs = -1; var ts = -1; var tn = 0
            fun tonBis(z: Long) { if (ton == null || ts < 0) return; while (tn < ton.stuecke.size && ton.stuecke[tn].zeit <= z) { val s = ton.stuecke[tn++]; ti.set(0, s.daten.size, s.zeit, MediaCodec.BUFFER_FLAG_KEY_FRAME); mu.writeSampleData(ts, ByteBuffer.wrap(s.daten), ti) } }
            fun leeren(schluss: Boolean) { var ruhe = System.currentTimeMillis(); while (true) { val o = en.dequeueOutputBuffer(info, if (schluss) 2000 else 0)
                if (o == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!schluss) return; if (System.currentTimeMillis() - ruhe > 15000) throw IllegalStateException("Es geht nicht weiter"); continue }
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { bs = mu.addTrack(en.outputFormat); if (ton != null) ts = mu.addTrack(ton.format); mu.start(); los = true; continue }; if (o < 0) continue; ruhe = System.currentTimeMillis()
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0 && los) { mu.writeSampleData(bs, en.getOutputBuffer(o)!!, info); tonBis(info.presentationTimeUs) }; val s = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; en.releaseOutputBuffer(o, false); if (s) return } }
            val fenster = p.art == Felder.FENSTER; val pBis = if (p.pBis <= 0 || p.pBis * 1000 >= gesamt) Long.MAX_VALUE / 2 else p.pBis * 1000; val dick = maxOf(2f, minOf(w, h) / 180f)
            // Neue Bilder genau dann, wenn in einem Feld eins kommt: So sitzt jeder Schnitt auf dem Schlag, statt auf das nächste Dreißigstel zu rutschen
            var t = 0L; var stand = 0L
            while (t < gesamt) { if (abbruch()) throw InterruptedException("abgebrochen"); val hell = if (p.weich) minOf(1f, t / 300_000f, (gesamt - t) / 500_000f).coerceIn(0f, 1f) else 1f
                for ((i, l) in leser.withIndex()) l?.bis(if (fenster && i == 1) maxOf(0, t - p.schub) else t, abbruch)
                g.anfang(if (fenster || p.rand != 2) null else GOLD, hell)
                for ((i, o) in orte.withIndex()) { val klein = fenster && i == 1; val l = leser[i]
                    if (!klein) { if (l != null && l.gemalt) g.feld(i, l.m, o, if (p.rund && !fenster) minOf(w, h) / 40f else 0f, 1f, hell); continue }
                    if (l == null || !l.gemalt) continue; val auf = if (p.pAb <= 0) 1f else ((t - p.pAb * 1000) / 250_000f).coerceIn(0f, 1f); val zu = ((pBis - t) / 250_000f).coerceIn(0f, 1f); val d = minOf(auf, zu); if (d <= 0f) continue; val r = if (p.form == 2) minOf(o[2], o[3]) / 2f else if (p.rund) minOf(o[2], o[3]) / 9f else 0f
                    if (p.rand > 0) g.flaeche(intArrayOf((o[0] - dick).toInt(), (o[1] - dick).toInt(), (o[2] + 2 * dick).toInt(), (o[3] + 2 * dick).toInt()), if (p.rand == 2) GOLD else SCHWARZ, if (r > 0) r + dick else 0f, d, hell); g.feld(1, l.m, o, r, d, hell) }
                g.fertig(t); leeren(false); if (t - stand > 400_000) { stand = t; fort(t / gesamt.toFloat()) }
                var n = t + 33_333; for ((i, l) in leser.withIndex()) if (l != null) { val v = l.naechstes + if (fenster && i == 1) p.schub else 0; if (v > t) n = minOf(n, v) }; t = maxOf(n, t + 12_000) }
            en.signalEndOfInputStream(); leeren(true); if (!los) throw IllegalStateException("Der Film ist leer"); tonBis(Long.MAX_VALUE); mu.stop(); los = false
        } finally { leser.forEach { it?.weg() }; runCatching { enc?.stop() }; runCatching { enc?.release() }; maler?.ende(); runCatching { ein?.release() }; runCatching { if (los) mux?.stop() }; runCatching { mux?.release() }; faden.quitSafely() }
    }
    private val GOLD = floatArrayOf(.788f, .635f, .29f); private val SCHWARZ = floatArrayOf(.03f, .03f, .03f)

    private class Maler(ziel: Surface, val w: Int, val h: Int, n: Int) {
        private val dis = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); private val ctx: EGLContext; private val fl: EGLSurface; val tex = IntArray(n); private val pB: Int; private val pF: Int
        private val ecken = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); rewind() }
        init { val v = IntArray(2); check(EGL14.eglInitialize(dis, v, 0, v, 1)) { "EGL" }; val k = arrayOfNulls<EGLConfig>(1); val a = IntArray(1)
            check(EGL14.eglChooseConfig(dis, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142, 1, EGL14.EGL_NONE), 0, k, 0, 1, a, 0) && a[0] > 0) { "EGL-Einstellung" }
            ctx = EGL14.eglCreateContext(dis, k[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0); fl = EGL14.eglCreateWindowSurface(dis, k[0], ziel, intArrayOf(EGL14.EGL_NONE), 0); check(EGL14.eglMakeCurrent(dis, fl, fl, ctx)) { "EGL-Fläche" }
            pB = programm(BILD); pF = programm(FLAECHE); GLES20.glGenTextures(n, tex, 0); val z = GLES11Ext.GL_TEXTURE_EXTERNAL_OES; for (t in tex) { GLES20.glBindTexture(z, t); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE) } }
        private fun programm(q: String): Int { val p = GLES20.glCreateProgram(); for ((a, s) in listOf(GLES20.GL_VERTEX_SHADER to ECK, GLES20.GL_FRAGMENT_SHADER to q)) { val i = GLES20.glCreateShader(a); GLES20.glShaderSource(i, s); GLES20.glCompileShader(i); val o = IntArray(1); GLES20.glGetShaderiv(i, GLES20.GL_COMPILE_STATUS, o, 0); check(o[0] != 0) { "Shader: " + GLES20.glGetShaderInfoLog(i) }; GLES20.glAttachShader(p, i) }
            GLES20.glLinkProgram(p); val o = IntArray(1); GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, o, 0); check(o[0] != 0) { "Shader" }; return p }
        fun anfang(f: FloatArray?, hell: Float) { GLES20.glViewport(0, 0, w, h); GLES20.glClearColor((f?.get(0) ?: 0f) * hell, (f?.get(1) ?: 0f) * hell, (f?.get(2) ?: 0f) * hell, 1f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT); GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA) }
        private fun u(p: Int, n: String) = GLES20.glGetUniformLocation(p, n)
        private fun malen(p: Int, o: IntArray, r: Float, deck: Float, hell: Float) { GLES20.glUniform4f(u(p, "ort"), (o[0] + o[2] / 2f) / w * 2 - 1, 1 - (o[1] + o[3] / 2f) / h * 2, o[2].toFloat() / w, o[3].toFloat() / h); GLES20.glUniform2f(u(p, "gr"), o[2].toFloat(), o[3].toFloat()); GLES20.glUniform1f(u(p, "r"), r); GLES20.glUniform1f(u(p, "deck"), deck); GLES20.glUniform1f(u(p, "hell"), hell)
            val a = GLES20.glGetAttribLocation(p, "ecke"); GLES20.glEnableVertexAttribArray(a); GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, ecken); GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4) }
        fun feld(i: Int, st: FloatArray, o: IntArray, r: Float, deck: Float, hell: Float) { GLES20.glUseProgram(pB); GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[i]); GLES20.glUniform1i(u(pB, "bild"), 0); GLES20.glUniformMatrix4fv(u(pB, "st"), 1, false, st, 0); malen(pB, o, r, deck, hell) }
        fun flaeche(o: IntArray, f: FloatArray, r: Float, deck: Float, hell: Float) { GLES20.glUseProgram(pF); GLES20.glUniform3f(u(pF, "farbe"), f[0], f[1], f[2]); malen(pF, o, r, deck, hell) }
        fun fertig(t: Long) { EGLExt.eglPresentationTimeANDROID(dis, fl, t * 1000); EGL14.eglSwapBuffers(dis, fl) }
        fun ende() { runCatching { EGL14.eglMakeCurrent(dis, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(dis, fl); EGL14.eglDestroyContext(dis, ctx); EGL14.eglReleaseThread() } }
        private companion object {
            const val ECK = "attribute vec2 ecke; uniform vec4 ort; varying vec2 roh; void main(){ roh = ecke * .5 + .5; gl_Position = vec4(ort.xy + ecke * ort.zw, 0., 1.); }"
            /** weiche Kante, runde Ecken: Abstand zum Rand in Bildpunkten */
            const val KANTE = "float rand(){ if (r <= 0.) return 1.; vec2 p = abs(roh - .5) * gr - (gr * .5 - r); return clamp(r + .5 - length(max(p, 0.)), 0., 1.); } "
            const val BILD = "#extension GL_OES_EGL_image_external : require\nprecision highp float; uniform samplerExternalOES bild; uniform mat4 st; uniform vec2 gr; uniform float r; uniform float deck; uniform float hell; varying vec2 roh; " + KANTE + "void main(){ float a = rand() * deck; gl_FragColor = vec4(texture2D(bild, (st * vec4(roh, 0., 1.)).xy).rgb * hell * a, a); }"
            const val FLAECHE = "precision highp float; uniform vec3 farbe; uniform vec2 gr; uniform float r; uniform float deck; uniform float hell; varying vec2 roh; " + KANTE + "void main(){ float a = rand() * deck; gl_FragColor = vec4(farbe * hell * a, a); }"
        }
    }
}
