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

/** Ein Stück im Film: ein Video (Ausschnitt von/bis in ms) oder ein Foto (bis = Standzeit) */
class Clip(val m: Medium) {
    var von = 0L; var bis = if (m.art == VIDEO) maxOf(500L, m.dauer) else 3500L
    val dauer get() = bis - von
    val video get() = m.art == VIDEO
}

class FilmPlan {
    val clips = ArrayList<Clip>()
    /** 0 quer 16:9, 1 hoch 9:16, 2 Quadrat */
    var format = 0; var fuellen = false; var weich = true
    var musik: Medium? = null; var musikAb = 0L; var musikLaut = .8f; var tonLaut = 1f; var ausblenden = true
    val dauer get() = clips.sumOf { it.dauer }
    val verhaeltnis get() = when (format) { 0 -> 16 / 9f; 1 -> 9 / 16f; else -> 1f }
    fun masse(lang: Int): Pair<Int, Int> { val kurz = lang * 9 / 16 / 2 * 2; return when (format) { 0 -> lang to kurz; 1 -> kurz to lang; else -> kurz to kurz } }
    fun kopie() = FilmPlan().also { p -> clips.forEach { k -> p.clips += Clip(k.m).also { it.von = k.von; it.bis = k.bis } }; p.format = format; p.fuellen = fuellen; p.weich = weich; p.musik = musik; p.musikAb = musikAb; p.musikLaut = musikLaut; p.tonLaut = tonLaut; p.ausblenden = ausblenden }
}

/** Ton für den Film: alles wird auf 48 kHz Stereo gebracht, gemischt und als AAC verpackt. */
object FilmTon {
    const val RATE = 48000
    class Stueck(val zeit: Long, val daten: ByteArray)
    class Spur(val format: MediaFormat, val stuecke: List<Stueck>)

    /** Liest den Ton aus [uri] ab [vonUs] und schreibt genau [n] Abtastpaare (16 Bit, links/rechts) nach [aus]. Was fehlt, wird Stille. */
    fun lesen(c: Context, uri: Uri, vonUs: Long, n: Long, aus: OutputStream, abbruch: () -> Boolean) {
        var geschrieben = 0L; val pu = ByteArray(1 shl 15); var pf = 0; val kante = minOf(n / 2, 600L).coerceAtLeast(1)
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
                x.selectTrack(sp); val f = x.getTrackFormat(sp); x.seekTo(vonUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val de = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!); dec = de; de.configure(f, null, null, 0); de.start()
                var sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var gleit = false
                val info = MediaCodec.BufferInfo(); var rein = false; var erst = true; var pos = 0.0; var basis = 0L; var vl = 0f; var vr = 0f; var ruhe = System.currentTimeMillis()
                var li = FloatArray(0); var re = FloatArray(0)
                while (geschrieben < n) {
                    if (abbruch()) throw InterruptedException("abgebrochen"); if (System.currentTimeMillis() - ruhe > 15000) break
                    if (!rein) { val i = de.dequeueInputBuffer(2000); if (i >= 0) { val k = x.readSampleData(de.getInputBuffer(i)!!, 0); if (k < 0) { de.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); rein = true } else { de.queueInputBuffer(i, 0, k, x.sampleTime, 0); x.advance() } } }
                    val o = de.dequeueOutputBuffer(info, 2000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { val of = de.outputFormat; sr = of.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT); gleit = of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT; continue }
                    if (o < 0) continue
                    ruhe = System.currentTimeMillis()
                    if (info.size > 0 && ch > 0 && sr > 0) {
                        val bb = de.getOutputBuffer(o)!!; bb.order(ByteOrder.LITTLE_ENDIAN); val breit = ch * if (gleit) 4 else 2; val m = info.size / breit; var ab = 0
                        if (erst) { val d = vonUs - info.presentationTimeUs
                            if (d > 0) ab = minOf(m.toLong(), d * sr / 1_000_000).toInt() else { var st = minOf(n, -d * RATE / 1_000_000); if (st < RATE / 50) st = 0; while (st-- > 0) raus(0f, 0f) }
                            if (ab < m) erst = false }
                        val k = m - ab
                        if (k > 0) {
                            if (li.size < k) { li = FloatArray(k); re = FloatArray(k) }
                            for (j in 0 until k) { val p = info.offset + (ab + j) * breit
                                if (gleit) { li[j] = bb.getFloat(p); re[j] = if (ch > 1) bb.getFloat(p + 4) else li[j] } else { li[j] = bb.getShort(p) / 32768f; re[j] = if (ch > 1) bb.getShort(p + 2) / 32768f else li[j] } }
                            val schritt = sr / RATE.toDouble()
                            while (geschrieben < n) { val g = Math.floor(pos).toLong(); if (g + 1 >= basis + k) break; val t = (pos - g).toFloat(); val i0 = (g - basis).toInt()
                                val l0 = if (i0 < 0) vl else li[i0]; val r0 = if (i0 < 0) vr else re[i0]; raus(l0 + (li[i0 + 1] - l0) * t, r0 + (re[i0 + 1] - r0) * t); pos += schritt }
                            vl = li[k - 1]; vr = re[k - 1]; basis += k
                        }
                    }
                    val ende = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; de.releaseOutputBuffer(o, false); if (ende) break
                }
            }
        } catch (e: InterruptedException) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Ton lesen", e) } finally { runCatching { dec?.stop() }; runCatching { dec?.release() }; x.release() }
        while (geschrieben < n) raus(0f, 0f)
        if (pf > 0) aus.write(pu, 0, pf)
    }
    fun stille(n: Long, aus: OutputStream) { val z = ByteArray(1 shl 14); var rest = n * 4; while (rest > 0) { val k = minOf(rest, z.size.toLong()).toInt(); aus.write(z, 0, k); rest -= k } }

    /** Mischt Originalton und Musik (je eine Rohdatei mit [n] Abtastpaaren oder null) und liefert die fertige AAC-Spur. */
    fun mischen(orig: File?, musik: File?, n: Long, tonLaut: Float, musikLaut: Float, ausblenden: Boolean, abbruch: () -> Boolean): Spur {
        val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply { setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); setInteger(MediaFormat.KEY_BIT_RATE, 192000); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 15) }
        val en = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC); val a = orig?.let { DataInputStream(BufferedInputStream(FileInputStream(it), 1 shl 16)) }; val b = musik?.let { DataInputStream(BufferedInputStream(FileInputStream(it), 1 shl 16)) }
        val stuecke = ArrayList<Stueck>(); var fmt: MediaFormat? = null
        try {
            en.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); en.start()
            val info = MediaCodec.BufferInfo(); var k = 0L; var rein = false; val pa = ByteArray(8192); val pb = ByteArray(8192); var ruhe = System.currentTimeMillis()
            val aus = if (ausblenden) minOf(n / 2f, RATE * 2.5f) else RATE * .3f; val ein = RATE * .2f; val schluss = RATE * .15f
            fun wert(q: ByteArray, p: Int) = ((q[p].toInt() and 255) or (q[p + 1].toInt() shl 8)).toShort().toFloat()
            while (true) {
                if (abbruch()) throw InterruptedException("abgebrochen"); if (System.currentTimeMillis() - ruhe > 20000) throw IllegalStateException("Ton: es geht nicht weiter")
                if (!rein) { val i = en.dequeueInputBuffer(2000); if (i >= 0) { val bb = en.getInputBuffer(i)!!; bb.clear(); bb.order(ByteOrder.LITTLE_ENDIAN)
                    val paare = minOf(n - k, (minOf(bb.capacity(), 8192) / 4).toLong()).toInt()
                    if (paare <= 0) { en.queueInputBuffer(i, 0, 0, k * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM); rein = true }
                    else { a?.readFully(pa, 0, paare * 4); b?.readFully(pb, 0, paare * 4)
                        for (j in 0 until paare) { val q = k + j; val gm = musikLaut * minOf(1f, q / ein) * minOf(1f, (n - q) / aus); val ge = minOf(1f, (n - q) / schluss)
                            for (s in 0..1) { val p = j * 4 + s * 2; var v = 0f; if (a != null) v += wert(pa, p) * tonLaut; if (b != null) v += wert(pb, p) * gm; bb.putShort((v * ge).toInt().coerceIn(-32768, 32767).toShort()) } }
                        en.queueInputBuffer(i, 0, paare * 4, k * 1_000_000 / RATE, 0); k += paare } } }
                val o = en.dequeueOutputBuffer(info, if (rein) 2000 else 0)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { fmt = en.outputFormat; continue }
                if (o < 0) continue
                ruhe = System.currentTimeMillis()
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) { val d = ByteArray(info.size); val ob = en.getOutputBuffer(o)!!; ob.position(info.offset); ob.get(d); stuecke += Stueck(info.presentationTimeUs, d) }
                val ende = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; en.releaseOutputBuffer(o, false); if (ende) break
            }
        } finally { runCatching { en.stop() }; runCatching { en.release() }; runCatching { a?.close() }; runCatching { b?.close() } }
        return Spur(fmt ?: throw IllegalStateException("Ton ohne Format"), stuecke)
    }
}

/** Setzt die Bilder zusammen: jedes Stück eingepasst (mit weichem Hintergrund) oder füllend, Übergänge über das letzte Bild des Vorgängers. */
private class FilmMaler(ziel: Surface, val w: Int, val h: Int) {
    private val dis = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); private val ctx: EGLContext; private val fl: EGLSurface; private val pVideo: Int; private val pBild: Int
    private val tex = IntArray(5); private val fbo = IntArray(3); val eingang: SurfaceTexture; private val st = FloatArray(16); private var jetzt = 0; var hatAlt = false; private set
    private val kw = maxOf(16, w / 30); private val kh = maxOf(16, h / 30)
    private val ecken = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); rewind() }
    init {
        val v = IntArray(2); check(EGL14.eglInitialize(dis, v, 0, v, 1)) { "EGL" }; val k = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        check(EGL14.eglChooseConfig(dis, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142, 1, EGL14.EGL_NONE), 0, k, 0, 1, n, 0) && n[0] > 0) { "EGL-Einstellung" }
        ctx = EGL14.eglCreateContext(dis, k[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0); fl = EGL14.eglCreateWindowSurface(dis, k[0], ziel, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(dis, fl, fl, ctx)) { "EGL-Fläche" }
        pVideo = programm(VIDEO_PUNKT); pBild = programm(BILD_PUNKT); GLES20.glGenTextures(5, tex, 0); GLES20.glGenFramebuffers(3, fbo, 0)
        for (i in 0..4) { val z = if (i == 0) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D; GLES20.glBindTexture(z, tex[i]); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE); GLES20.glTexParameteri(z, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE) }
        for (i in 0..2) { val b = if (i == 2) kw else w; val ho = if (i == 2) kh else h; GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[2 + i]); GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, b, ho, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[i]); GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex[2 + i], 0); check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) { "Bildspeicher" } }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0); GLES20.glClearColor(0f, 0f, 0f, 1f); eingang = SurfaceTexture(tex[0])
    }
    private fun programm(punkt: String): Int { val p = GLES20.glCreateProgram(); for ((a, q) in listOf(GLES20.GL_VERTEX_SHADER to ECK, GLES20.GL_FRAGMENT_SHADER to punkt)) { val s = GLES20.glCreateShader(a); GLES20.glShaderSource(s, q); GLES20.glCompileShader(s); val o = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, o, 0); check(o[0] != 0) { GLES20.glGetShaderInfoLog(s) }; GLES20.glAttachShader(p, s) }; GLES20.glLinkProgram(p); return p }
    fun fotoLaden(b: Bitmap) { GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[1]); GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1); GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0) }
    fun videoBild() { eingang.updateTexImage(); eingang.getTransformMatrix(st) }
    /** Lage des Bildes (bw×bh, so wie man es sieht) im Film; [dreh] Grad im Uhrzeigersinn */
    private fun lage(bw: Float, bh: Float, dreh: Int, fuellen: Boolean, zoom: Float): FloatArray {
        val s = if (fuellen) maxOf(w / bw, h / bh) else minOf(w / bw, h / bh); val sx = bw * s / w * zoom; val sy = bh * s / h * zoom
        val r = Math.toRadians(dreh.toDouble()); val c = Math.cos(r).toFloat(); val si = Math.sin(r).toFloat()
        return floatArrayOf(sx * c, -sy * si, sx * si, sy * c)
    }
    private fun viereck(p: Int, m: FloatArray) { GLES20.glUniformMatrix2fv(GLES20.glGetUniformLocation(p, "m"), 1, false, m, 0); val a = GLES20.glGetAttribLocation(p, "ecke"); GLES20.glEnableVertexAttribArray(a); GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, ecken); GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4) }
    private fun bild(t: Int, m: FloatArray, hell: Float, deck: Float, kopf: Boolean) {
        GLES20.glUseProgram(pBild); GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t); GLES20.glUniform1i(GLES20.glGetUniformLocation(pBild, "bild"), 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(pBild, "hell"), hell); GLES20.glUniform1f(GLES20.glGetUniformLocation(pBild, "deck"), deck); GLES20.glUniform1f(GLES20.glGetUniformLocation(pBild, "kopf"), if (kopf) 1f else 0f); viereck(pBild, m)
    }
    private fun inhalt(video: Boolean, m: FloatArray) {
        if (!video) { bild(tex[1], m, 1f, 1f, true); return }
        GLES20.glUseProgram(pVideo); GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0]); GLES20.glUniform1i(GLES20.glGetUniformLocation(pVideo, "bild"), 0); GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(pVideo, "st"), 1, false, st, 0); viereck(pVideo, m)
    }
    /** Malt das aktuelle Stück in den Bildspeicher */
    fun szene(video: Boolean, bw: Int, bh: Int, dreh: Int, fuellen: Boolean, zoom: Float) {
        GLES20.glDisable(GLES20.GL_BLEND); val voll = fuellen || Math.abs(Math.log((bw.toDouble() / bh) / (w.toDouble() / h))) < .13
        if (!voll) { GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[2]); GLES20.glViewport(0, 0, kw, kh); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT); inhalt(video, lage(bw.toFloat(), bh.toFloat(), dreh, true, 1.15f)) }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[jetzt]); GLES20.glViewport(0, 0, w, h); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (!voll) bild(tex[4], EINS, .36f, 1f, false)
        inhalt(video, lage(bw.toFloat(), bh.toFloat(), dreh, voll, zoom))
    }
    /** Gibt das Bild an den Film: [deck] unter 1 blendet vom letzten Bild des vorigen Stücks über, [hell] unter 1 dunkelt ab */
    fun zeigen(zeitUs: Long, deck: Float, hell: Float) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0); GLES20.glViewport(0, 0, w, h); GLES20.glDisable(GLES20.GL_BLEND)
        if (deck < 1f && hatAlt) { bild(tex[2 + 1 - jetzt], EINS, hell, 1f, false); GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA); bild(tex[2 + jetzt], EINS, hell, deck, false); GLES20.glDisable(GLES20.GL_BLEND) }
        else bild(tex[2 + jetzt], EINS, hell, 1f, false)
        EGLExt.eglPresentationTimeANDROID(dis, fl, zeitUs * 1000); EGL14.eglSwapBuffers(dis, fl)
    }
    fun stueckEnde(gemalt: Boolean) { if (gemalt) { jetzt = 1 - jetzt; hatAlt = true } }
    fun ende() { runCatching { eingang.release(); EGL14.eglMakeCurrent(dis, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(dis, fl); EGL14.eglDestroyContext(dis, ctx); EGL14.eglReleaseThread() } }
    private companion object {
        val EINS = floatArrayOf(1f, 0f, 0f, 1f)
        const val ECK = "attribute vec2 ecke; uniform mat2 m; varying vec2 roh; void main(){ roh = ecke * .5 + .5; gl_Position = vec4(m * ecke, 0., 1.); }"
        const val VIDEO_PUNKT = "#extension GL_OES_EGL_image_external : require\nprecision mediump float; uniform samplerExternalOES bild; uniform highp mat4 st; varying vec2 roh; void main(){ gl_FragColor = vec4(texture2D(bild, (st * vec4(roh, 0., 1.)).xy).rgb, 1.); }"
        const val BILD_PUNKT = "precision mediump float; uniform sampler2D bild; uniform float hell; uniform float deck; uniform float kopf; varying vec2 roh; void main(){ gl_FragColor = vec4(texture2D(bild, vec2(roh.x, mix(roh.y, 1. - roh.y, kopf))).rgb * hell, deck); }"
    }
}

object FilmBau {
    /** Rechnet den Film nach [ziel]. Eigener Thread; dauert etwa so lange, wie der Film ist. */
    fun schreiben(c: Context, plan: FilmPlan, ziel: File, abbruch: () -> Boolean, fort: (String, Float) -> Unit) {
        if (plan.clips.isEmpty()) throw Arbeit.Grund("Der Film ist leer.")
        val ton = ton(c, plan, abbruch, fort)
        try { bild(c, plan, ziel, ton, 1920, abbruch, fort) } catch (e: InterruptedException) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Film in Full HD ging nicht, versuche kleiner", e); ziel.delete(); bild(c, plan, ziel, ton, 1280, abbruch, fort) }
    }
    private fun ton(c: Context, plan: FilmPlan, abbruch: () -> Boolean, fort: (String, Float) -> Unit): FilmTon.Spur? {
        val orig = plan.tonLaut > .01f && plan.clips.any { it.video }; val mu = plan.musik?.takeIf { plan.musikLaut > .01f }
        if (!orig && mu == null) return null
        fun paare(k: Clip) = k.dauer * FilmTon.RATE / 1000
        val n = plan.clips.sumOf { paare(it) }; val fa = File(c.cacheDir, "film_a.pcm"); val fb = File(c.cacheDir, "film_b.pcm")
        try {
            if (orig) BufferedOutputStream(FileOutputStream(fa), 1 shl 16).use { o -> plan.clips.forEachIndexed { i, k -> fort("Ton wird vorbereitet", -1f); if (k.video) FilmTon.lesen(c, k.m.uri, k.von * 1000, paare(k), o, abbruch) else FilmTon.stille(paare(k), o) } }
            if (mu != null) { fort("Musik wird vorbereitet", -1f); BufferedOutputStream(FileOutputStream(fb), 1 shl 16).use { FilmTon.lesen(c, mu.uri, plan.musikAb * 1000, n, it, abbruch) } }
            fort("Ton wird gemischt", -1f)
            return FilmTon.mischen(fa.takeIf { orig }, fb.takeIf { mu != null }, n, plan.tonLaut, plan.musikLaut, plan.ausblenden, abbruch)
        } finally { fa.delete(); fb.delete() }
    }
    private fun bild(c: Context, plan: FilmPlan, ziel: File, ton: FilmTon.Spur?, lang: Int, abbruch: () -> Boolean, fort: (String, Float) -> Unit) {
        val (w, h) = plan.masse(lang); val faden = HandlerThread("filmbild").apply { start() }
        var enc: MediaCodec? = null; var gl: FilmMaler? = null; var mux: MediaMuxer? = null; var ein: Surface? = null; var los = false
        try {
            val ef = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply { setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface); setInteger(MediaFormat.KEY_BIT_RATE, (w * h * 6).coerceIn(4_000_000, 16_000_000)); setInteger(MediaFormat.KEY_FRAME_RATE, 30); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1) }
            val en = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC); enc = en; en.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); val es = en.createInputSurface(); ein = es; en.start()
            val g = FilmMaler(es, w, h); gl = g; val schloss = Object(); var da = 0
            g.eingang.setOnFrameAvailableListener({ synchronized(schloss) { da++; schloss.notifyAll() } }, Handler(faden.looper))
            val mu = MediaMuxer(ziel.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); mux = mu
            val info = MediaCodec.BufferInfo(); val tinfo = MediaCodec.BufferInfo(); var bi = -1; var ti = -1; var tn = 0; var letzte = -1L; val gesamt = maxOf(1L, plan.dauer * 1000); var stand = -1f
            fun tonBis(z: Long) { if (ton == null || ti < 0) return; while (tn < ton.stuecke.size && ton.stuecke[tn].zeit <= z) { val s = ton.stuecke[tn++]; tinfo.set(0, s.daten.size, s.zeit, MediaCodec.BUFFER_FLAG_KEY_FRAME); mu.writeSampleData(ti, ByteBuffer.wrap(s.daten), tinfo) } }
            fun leeren(schluss: Boolean) {
                var ruhe = System.currentTimeMillis()
                while (true) { val o = en.dequeueOutputBuffer(info, if (schluss) 2000 else 0)
                    if (o == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!schluss) return; if (System.currentTimeMillis() - ruhe > 15000) throw IllegalStateException("Es geht nicht weiter"); continue }
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { bi = mu.addTrack(en.outputFormat); if (ton != null) ti = mu.addTrack(ton.format); mu.start(); los = true; continue }
                    if (o < 0) continue
                    ruhe = System.currentTimeMillis()
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0 && los) { mu.writeSampleData(bi, en.getOutputBuffer(o)!!, info); tonBis(info.presentationTimeUs) }
                    val s = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; en.releaseOutputBuffer(o, false); if (s) return }
            }
            var basis = 0L; var nr = 0
            fun raus(seitStueck: Long) {
                var t = basis + seitStueck; if (t <= letzte) t = letzte + 1000; letzte = t
                val deck = if (plan.weich && g.hatAlt && seitStueck < 450_000) seitStueck / 450_000f else 1f
                val hell = if (plan.weich) minOf(1f, t / 300_000f, (gesamt - t) / 500_000f).coerceIn(0f, 1f) else 1f
                g.zeigen(t, deck, hell); leeren(false)
                val p = (t.toFloat() / gesamt).coerceIn(0f, 1f); if (p - stand >= .01f) { stand = p; fort("Stück ${nr + 1} von ${plan.clips.size}", p) }
            }
            fun video(k: Clip): Boolean {
                val fd = c.contentResolver.openFileDescriptor(k.m.uri, "r") ?: return false; val x = MediaExtractor(); var dec: MediaCodec? = null; var flaeche: Surface? = null; var gemalt = false
                try {
                    val r = MediaMetadataRetriever(); val dreh = try { r.setDataSource(fd.fileDescriptor); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0 } finally { r.release() }
                    x.setDataSource(fd.fileDescriptor); val sp = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return false
                    x.selectTrack(sp); val f = x.getTrackFormat(sp); val w0 = f.getInteger(MediaFormat.KEY_WIDTH); val h0 = f.getInteger(MediaFormat.KEY_HEIGHT); val quer = dreh % 180 != 0
                    f.setInteger(MediaFormat.KEY_ROTATION, 0); val tr = runCatching { if (f.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) f.getInteger(MediaFormat.KEY_COLOR_TRANSFER) else 0 }.getOrDefault(0)
                    if (Build.VERSION.SDK_INT >= 31 && (tr == MediaFormat.COLOR_TRANSFER_HLG || tr == MediaFormat.COLOR_TRANSFER_ST2084)) f.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                    val de = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!); dec = de; val s = Surface(g.eingang); flaeche = s; de.configure(f, s, null, 0); de.start()
                    val von = k.von * 1000; val bis = k.bis * 1000; x.seekTo(von, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    val i2 = MediaCodec.BufferInfo(); var rein = false; var vorher = Long.MIN_VALUE / 2; var ruhe = System.currentTimeMillis()
                    while (true) {
                        if (abbruch()) throw InterruptedException("abgebrochen"); if (System.currentTimeMillis() - ruhe > 15000) throw IllegalStateException("Es geht nicht weiter")
                        if (!rein) { val i = de.dequeueInputBuffer(2000); if (i >= 0) { val n = x.readSampleData(de.getInputBuffer(i)!!, 0); if (n < 0) { de.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); rein = true } else { de.queueInputBuffer(i, 0, n, x.sampleTime, 0); x.advance() }; ruhe = System.currentTimeMillis() } }
                        val o = de.dequeueOutputBuffer(i2, 2000); if (o < 0) continue
                        ruhe = System.currentTimeMillis(); val z = i2.presentationTimeUs; val aus = i2.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val zeigen = i2.size > 0 && z >= von && z < bis && z - vorher >= 15_500; val vor = synchronized(schloss) { da }; de.releaseOutputBuffer(o, zeigen)
                        if (zeigen) { vorher = z
                            synchronized(schloss) { val t = System.currentTimeMillis() + 3000; while (da == vor) { val rest = t - System.currentTimeMillis(); if (rest <= 0) throw IllegalStateException("Bild kam nicht an"); schloss.wait(rest) } }
                            g.videoBild(); g.szene(true, if (quer) h0 else w0, if (quer) w0 else h0, dreh, plan.fuellen, 1f); raus(z - von); gemalt = true }
                        if (aus || z >= bis) break
                    }
                } finally { runCatching { dec?.stop() }; runCatching { dec?.release() }; runCatching { flaeche?.release() }; x.release(); fd.close() }
                return gemalt
            }
            fun foto(k: Clip): Boolean {
                val q = if (k.m.datei != null) ImageDecoder.createSource(k.m.datei) else ImageDecoder.createSource(c.contentResolver, k.m.uri)
                val b = ImageDecoder.decodeBitmap(q) { d, i, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val f = lang.toFloat() / maxOf(i.size.width, i.size.height); if (f < 1) d.setTargetSize(maxOf(1, (i.size.width * f).toInt()), maxOf(1, (i.size.height * f).toInt())) }
                g.fotoLaden(b); val n = maxOf(1, (k.dauer * 30 / 1000).toInt())
                for (j in 0 until n) { if (abbruch()) throw InterruptedException("abgebrochen"); val p = j / n.toFloat(); g.szene(false, b.width, b.height, 0, plan.fuellen, 1.02f + .06f * (if (nr % 2 == 0) p else 1 - p)); raus(j * 1_000_000L / 30) }
                b.recycle(); return true
            }
            for (k in plan.clips) {
                if (abbruch()) throw InterruptedException("abgebrochen")
                val gemalt = try { if (k.video) video(k) else foto(k) } catch (e: InterruptedException) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Stück ${k.m.name}", e); false }
                g.stueckEnde(gemalt); basis += k.dauer * 1000; nr++
            }
            if (letzte < 0) throw Arbeit.Grund("Keines der Stücke ließ sich lesen.")
            en.signalEndOfInputStream(); leeren(true)
            if (!los) throw IllegalStateException("Der Film ist leer"); tonBis(Long.MAX_VALUE); mu.stop(); los = false
        } finally {
            runCatching { enc?.stop() }; runCatching { enc?.release() }; gl?.ende(); runCatching { ein?.release() }; runCatching { if (los) mux?.stop() }; runCatching { mux?.release() }; faden.quitSafely()
        }
    }
}
