package de.gansklebrig.piks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Malt Videobilder mit der Farbtabelle auf der Grafikeinheit. Alle Aufrufe auf demselben Thread. */
class GlMaler(ziel: Surface) {
    private val dis: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); private val ctx: EGLContext; private val fl: EGLSurface; private val prog: Int
    private val tex = IntArray(2); val eingang: SurfaceTexture; private val st = FloatArray(16); private var farbe = Farbe()
    private val ecken = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); rewind() }
    init {
        val v = IntArray(2); check(EGL14.eglInitialize(dis, v, 0, v, 1)) { "EGL" }
        val k = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        check(EGL14.eglChooseConfig(dis, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142, 1, EGL14.EGL_NONE), 0, k, 0, 1, n, 0) && n[0] > 0) { "EGL-Einstellung" }
        ctx = EGL14.eglCreateContext(dis, k[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0); fl = EGL14.eglCreateWindowSurface(dis, k[0], ziel, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(dis, fl, fl, ctx)) { "EGL-Fläche" }
        prog = programm(PUNKT); GLES20.glGenTextures(2, tex, 0)
        for ((i, z) in intArrayOf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_2D).withIndex()) { GLES20.glBindTexture(z, tex[i]); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE) }
        eingang = SurfaceTexture(tex[0]); faerben(farbe)
    }
    fun faerben(f: Farbe) { farbe = f; val n = Farbe.N; val b = Bitmap.createBitmap(f.tabelle(), n * n, n, Bitmap.Config.ARGB_8888); GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[1]); GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1); GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0); b.recycle() }
    /** w×h = Ausgabe, bw×bh = Größe des Videobilds, wie man es sieht */
    fun male(w: Int, h: Int, bw: Int, bh: Int, zeitNs: Long = -1, neuesBild: Boolean = true, teiler: Float = -1f, ruhe: FloatArray? = null) {
        if (neuesBild) eingang.updateTexImage(); eingang.getTransformMatrix(st); GLES20.glViewport(0, 0, w, h); GLES20.glUseProgram(prog)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0]); GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[1])
        fun u(n: String) = GLES20.glGetUniformLocation(prog, n)
        GLES20.glUniform1i(u("bild"), 0); GLES20.glUniform1i(u("lut"), 1); GLES20.glUniformMatrix4fv(u("st"), 1, false, st, 0); val o = maxOf(1f, maxOf(bw, bh) / 1800f); GLES20.glUniform2f(u("schritt"), o / bw, o / bh); GLES20.glUniform2f(u("mass"), bw.toFloat(), bh.toFloat())
        val s = farbe.licht[Farbe.SCHAERFE] / 50f; GLES20.glUniform1f(u("schaerfe"), if (s > 0) s * 1.3f / 4 else s * .8f / 4); GLES20.glUniform1f(u("rand"), farbe.licht[Farbe.RAND] / 50f); GLES20.glUniform1f(u("teiler"), teiler); GLES20.glUniform4f(u("ruhe"), ruhe?.get(0) ?: 0f, ruhe?.get(1) ?: 0f, ruhe?.get(2) ?: 0f, ruhe?.get(3) ?: 1f)
        val a = GLES20.glGetAttribLocation(prog, "ecke"); GLES20.glEnableVertexAttribArray(a); GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, ecken); GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        if (zeitNs >= 0) EGLExt.eglPresentationTimeANDROID(dis, fl, zeitNs); EGL14.eglSwapBuffers(dis, fl)
    }
    fun ende() { runCatching { eingang.release(); EGL14.eglMakeCurrent(dis, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(dis, fl); EGL14.eglDestroyContext(dis, ctx); EGL14.eglReleaseThread() } }
    companion object {
        fun programm(punkt: String): Int { val prog = GLES20.glCreateProgram(); for ((a, q) in listOf(GLES20.GL_VERTEX_SHADER to ECK, GLES20.GL_FRAGMENT_SHADER to punkt)) { val s = GLES20.glCreateShader(a); GLES20.glShaderSource(s, q); GLES20.glCompileShader(s); val o = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, o, 0); check(o[0] != 0) { GLES20.glGetShaderInfoLog(s) }; GLES20.glAttachShader(prog, s) }; GLES20.glLinkProgram(prog); return prog }
        private const val ECK = "attribute vec2 ecke; uniform mat4 st; varying vec2 roh; void main(){ roh = ecke * .5 + .5; gl_Position = vec4(ecke, 0., 1.); }"
        // dieselbe Rechnung wie Tabelle.anwenden, Tabelle.schaerfen und der Rand in Rezept.malen
        private const val PUNKT = """#extension GL_OES_EGL_image_external : require
precision highp float; uniform samplerExternalOES bild; uniform sampler2D lut; uniform highp mat4 st; uniform vec2 schritt; uniform vec2 mass; uniform float schaerfe; uniform float rand; uniform float teiler; uniform vec4 ruhe; varying vec2 roh;
// Beruhigen: verschieben (Anteile der langen Seite), drehen, vergrößern; oben ist y klein, wie in Ruhe.kt
vec2 ort(vec2 p){ if (ruhe.w == 1.) return p; float l = max(mass.x, mass.y); vec2 q = (p - .5) * mass / l; q.y = -q.y; q = q / ruhe.w - ruhe.xy; float c = cos(ruhe.z); float s = sin(ruhe.z); q = vec2(c * q.x + s * q.y, c * q.y - s * q.x); q.y = -q.y; return q * l / mass + .5; }
vec3 tab(vec3 c){ c = clamp(c, 0., 1.); float b = c.b * 32.; float s = min(floor(b), 31.); float x = (c.r * 32. + .5) / 1089.; float y = (c.g * 32. + .5) / 33.; return mix(texture2D(lut, vec2(x + s / 33., y)).rgb, texture2D(lut, vec2(x + (s + 1.) / 33., y)).rgb, b - s); }
vec3 hol(vec2 p){ return tab(texture2D(bild, (st * vec4(clamp(ort(p), 0., 1.), 0., 1.)).xy).rgb); }
void main(){ vec3 c = hol(roh); if (schaerfe != 0.) c += (c * 4. - hol(roh + vec2(schritt.x, 0.)) - hol(roh - vec2(schritt.x, 0.)) - hol(roh + vec2(0., schritt.y)) - hol(roh - vec2(0., schritt.y))) * schaerfe;
 if (rand != 0.) { float d = length((roh - .5) * mass) / (length(mass) * .525); c = mix(c, vec3(rand > 0. ? 0. : 1.), clamp((d - .45) / .55, 0., 1.) * abs(rand) * .843); }
 if (roh.x < teiler) c = texture2D(bild, (st * vec4(roh, 0., 1.)).xy).rgb; else if (roh.x < teiler + .004) c = vec3(.79, .64, .29);
 gl_FragColor = vec4(clamp(c, 0., 1.), 1.); }"""
    }
}

/** Videovorschau mit Farben: nimmt die Bilder des Abspielers und zeigt sie gefärbt. */
class VideoSchau(ziel: SurfaceTexture, private var w: Int, private var h: Int, private val bw: Int, private val bh: Int, farbe: Farbe, bereit: (Surface) -> Unit, fehler: () -> Unit) {
    private val faden = HandlerThread("videoschau").apply { start() }; private val hd = Handler(faden.looper); private var m: GlMaler? = null; private var aus: Surface? = null; private var schon = false; @Volatile private var wunsch: Farbe? = null; private var teiler = -1f
    init { val f = farbe.kopie(); hd.post { runCatching { aus = Surface(ziel); val g = GlMaler(aus!!); m = g; g.faerben(f); g.eingang.setOnFrameAvailableListener({ schon = true; runCatching { m?.male(w, h, bw, bh, teiler = teiler) } }, hd); val s = Surface(g.eingang); haupt.post { bereit(s) } }.onFailure { android.util.Log.w("piks", "Videovorschau", it); haupt.post(fehler) } } }
    fun faerben(f: Farbe) { val war = wunsch; wunsch = f.kopie(); if (war == null) hd.post { val n = wunsch; wunsch = null; if (n != null) runCatching { m?.faerben(n); if (schon) m?.male(w, h, bw, bh, neuesBild = false, teiler = teiler) } } }
    /** Vorher/Nachher: links von [x] (0..1) das unveränderte Bild, unter 0 = aus */
    fun teilen(x: Float) { hd.post { teiler = x; if (schon) runCatching { m?.male(w, h, bw, bh, neuesBild = false, teiler = teiler) } } }
    fun groesse(nw: Int, nh: Int) { hd.post { w = nw; h = nh; if (schon) runCatching { m?.male(w, h, bw, bh, neuesBild = false, teiler = teiler) } } }
    fun ende() { hd.post { m?.ende(); m = null; aus?.release(); faden.quitSafely() } }
}

object VideoFarbe {
    /** Rechnet das Video mit Farben neu. Der Ton wird unverändert übernommen; mit anderem Tempo ([tempo] 2 = doppelt so schnell) wird es stumm. Eigener Thread, dauert etwa so lange wie das Video. */
    fun schreiben(c: Context, m: Medium, ziel: File, vonUs: Long, bisUs: Long, dreh: Int, f: Farbe, tempo: Float, ruhe: Ruhe.Korrektur?, abbruch: () -> Boolean, fort: (Float) -> Unit) {
        try { lauf(c, m, ziel, vonUs, bisUs, dreh, f, tempo, ruhe, 4096, abbruch, fort) } catch (e: InterruptedException) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Video in voller Größe ging nicht, versuche Full HD", e); ziel.delete(); lauf(c, m, ziel, vonUs, bisUs, dreh, f, tempo, ruhe, 1920, abbruch, fort) }
    }
    private fun lauf(c: Context, m: Medium, ziel: File, von: Long, bis: Long, dreh: Int, f: Farbe, tempo: Float, korr: Ruhe.Korrektur?, grenze: Int, abbruch: () -> Boolean, fort: (Float) -> Unit) {
        val fd = c.contentResolver.openFileDescriptor(m.uri, "r")!!; val bx = MediaExtractor(); val tx = MediaExtractor(); val faden = HandlerThread("bildmelder").apply { start() }
        var dec: MediaCodec? = null; var enc: MediaCodec? = null; var gl: GlMaler? = null; var mux: MediaMuxer? = null; var ein: Surface? = null; var los = false
        try {
            val r = MediaMetadataRetriever(); val grund = try { r.setDataSource(fd.fileDescriptor); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0 } finally { r.release() }
            bx.setDataSource(fd.fileDescriptor); tx.setDataSource(fd.fileDescriptor)
            fun spur(x: MediaExtractor, a: String) = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(a) == true }
            val bs = spur(bx, "video/") ?: throw IllegalStateException("Kein Bild im Video"); bx.selectTrack(bs); val bf = bx.getTrackFormat(bs); val ts = if (tempo != 1f) null else spur(tx, "audio/"); val tf = ts?.let { tx.selectTrack(it); tx.getTrackFormat(it) }
            val w0 = bf.getInteger(MediaFormat.KEY_WIDTH); val h0 = bf.getInteger(MediaFormat.KEY_HEIGHT); val sk = minOf(1f, grenze.toFloat() / maxOf(w0, h0)); val w = (w0 * sk).toInt() / 2 * 2; val h = (h0 * sk).toInt() / 2 * 2
            fun zahl(k: String) = runCatching { if (bf.containsKey(k)) bf.getInteger(k) else 0 }.getOrDefault(0)
            val mime = bf.getString(MediaFormat.KEY_MIME)!!; val fps = zahl(MediaFormat.KEY_FRAME_RATE).takeIf { it in 5..240 } ?: 30; val fps2 = (fps * tempo).toInt().coerceIn(10, if (tempo == 1f) 240 else 60)
            var rate = zahl(MediaFormat.KEY_BIT_RATE).toLong(); if (rate <= 0) rate = m.groesse * 8000 / maxOf(1, m.dauer); if (mime.contains("hevc") || mime.contains("av01")) rate = rate * 3 / 2; rate = (rate * sk * sk).toLong().coerceIn(3_000_000, 100_000_000)
            val ef = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply { setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface); setInteger(MediaFormat.KEY_BIT_RATE, rate.toInt()); setInteger(MediaFormat.KEY_FRAME_RATE, fps2); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1) }
            val en = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC); enc = en; en.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); val es = en.createInputSurface(); ein = es; en.start()
            val g = GlMaler(es); gl = g; g.faerben(f); val schloss = Object(); var da = 0
            g.eingang.setOnFrameAvailableListener({ synchronized(schloss) { da++; schloss.notifyAll() } }, Handler(faden.looper))
            // Drehung erst in der fertigen Datei vermerken, HDR auf normale Farben umrechnen lassen
            bf.setInteger(MediaFormat.KEY_ROTATION, 0); if (Build.VERSION.SDK_INT >= 31 && zahl(MediaFormat.KEY_COLOR_TRANSFER) in listOf(MediaFormat.COLOR_TRANSFER_HLG, MediaFormat.COLOR_TRANSFER_ST2084)) bf.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            val de = MediaCodec.createDecoderByType(mime); dec = de; val fl = Surface(g.eingang); de.configure(bf, fl, null, 0); de.start()
            val mu = MediaMuxer(ziel.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); mux = mu; mu.setOrientationHint((grund + dreh) % 360)
            bx.seekTo(von, MediaExtractor.SEEK_TO_PREVIOUS_SYNC); tx.seekTo(von, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val ende = if (bis == Long.MAX_VALUE) m.dauer * 1000 + 1_000_000 else bis; val lang = maxOf(1L, minOf(ende, m.dauer * 1000) - von); var bi = -1; var ti = -1
            val tb = ByteBuffer.allocateDirect(maxOf(1 shl 18, runCatching { tf?.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) ?: 0 }.getOrDefault(0))); val info = MediaCodec.BufferInfo(); val ein2 = MediaCodec.BufferInfo()
            fun ton(bisZeit: Long) { if (ti < 0 || !los) return; while (tx.sampleTrackIndex >= 0) { val z = tx.sampleTime; if (z > ende || z - von > bisZeit) return; if (z >= von) { ein2.set(0, tx.readSampleData(tb, 0), z - von, MediaCodec.BUFFER_FLAG_KEY_FRAME); if (ein2.size > 0) mu.writeSampleData(ti, tb, ein2) }; if (!tx.advance()) return } }
            var vorher = Long.MIN_VALUE / 2; var rein = false; var gemalt = false; var fertig = false; var stand = 0f; var ruhe = System.currentTimeMillis()
            while (!fertig) {
                if (abbruch()) throw InterruptedException("abgebrochen"); if (System.currentTimeMillis() - ruhe > 15000) throw IllegalStateException("Es geht nicht weiter")
                if (!rein) { val i = de.dequeueInputBuffer(2000); if (i >= 0) { val n = bx.readSampleData(de.getInputBuffer(i)!!, 0); if (n < 0) { de.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); rein = true } else { de.queueInputBuffer(i, 0, n, bx.sampleTime, 0); bx.advance() }; ruhe = System.currentTimeMillis() } }
                if (!gemalt) { val o = de.dequeueOutputBuffer(info, 2000); if (o >= 0) { ruhe = System.currentTimeMillis(); val aus = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; val z = info.presentationTimeUs; val neuZ = ((z - von) / tempo).toLong(); val zeigen = info.size > 0 && z >= von && z <= ende && (tempo <= 1f || neuZ - vorher >= 15_500); if (zeigen) vorher = neuZ   // Zeitraffer: höchstens 60 Bilder je Sekunde
                    val vor = synchronized(schloss) { da }; de.releaseOutputBuffer(o, zeigen)
                    if (zeigen) { synchronized(schloss) { val t = System.currentTimeMillis() + 3000; while (da == vor) { val rest = t - System.currentTimeMillis(); if (rest <= 0) throw IllegalStateException("Bild kam nicht an"); schloss.wait(rest) } }; g.male(w, h, w, h, neuZ * 1000, ruhe = korr?.let { k -> val j = k.stelle(z); floatArrayOf(k.x[j], k.y[j], k.a[j], k.zoom) }) }
                    if (aus || z > ende) { gemalt = true; rein = true; en.signalEndOfInputStream() } } }
                while (true) { val o = en.dequeueOutputBuffer(info, if (gemalt) 2000 else 0); if (o == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { bi = mu.addTrack(en.outputFormat); if (tf != null) ti = runCatching { mu.addTrack(tf) }.getOrDefault(-1); mu.start(); los = true; continue }
                    if (o < 0) continue; ruhe = System.currentTimeMillis()
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0 && los) { val z = info.presentationTimeUs; mu.writeSampleData(bi, en.getOutputBuffer(o)!!, info); ton(z); val p = (z * tempo / lang).coerceIn(0f, 1f); if (p - stand > .01f) { stand = p; fort(p) } }
                    val s = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; en.releaseOutputBuffer(o, false); if (s) { fertig = true; break } }
            }
            if (!los) throw IllegalStateException("Der Ausschnitt ist leer"); ton(Long.MAX_VALUE); fl.release(); mu.stop(); los = false
        } finally {
            runCatching { dec?.stop() }; runCatching { dec?.release() }; runCatching { enc?.stop() }; runCatching { enc?.release() }; gl?.ende(); runCatching { ein?.release() }; runCatching { if (los) mux?.stop() }; runCatching { mux?.release() }; bx.release(); tx.release(); faden.quitSafely(); fd.close()
        }
    }
}
