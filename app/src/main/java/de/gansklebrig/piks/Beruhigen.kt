package de.gansklebrig.piks

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Schaut ein Video einmal klein durch und misst, wie die Kamera gewackelt hat (Rechnung in [Ruhe]). Eigener Thread. */
object Beruhigen {
    fun messen(c: Context, m: Medium, von: Long, bis: Long, abbruch: () -> Boolean, fort: (Float) -> Unit): Ruhe {
        val fd = c.contentResolver.openFileDescriptor(m.uri, "r")!!; val x = MediaExtractor(); val faden = HandlerThread("ruhebild").apply { start() }; var dec: MediaCodec? = null; var gl: Klein? = null; var fl: Surface? = null
        try {
            x.setDataSource(fd.fileDescriptor); val sp = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: throw IllegalStateException("Kein Bild im Video")
            x.selectTrack(sp); val f = x.getTrackFormat(sp); val w0 = f.getInteger(MediaFormat.KEY_WIDTH); val h0 = f.getInteger(MediaFormat.KEY_HEIGHT); val s = 320f / maxOf(w0, h0); val w = maxOf(64, (w0 * s).toInt() / 4 * 4); val h = maxOf(64, (h0 * s).toInt() / 4 * 4)
            val g = Klein(w, h); gl = g; val schloss = Object(); var da = 0; g.eingang.setOnFrameAvailableListener({ synchronized(schloss) { da++; schloss.notifyAll() } }, Handler(faden.looper))
            f.setInteger(MediaFormat.KEY_ROTATION, 0); val de = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!); dec = de; val s2 = Surface(g.eingang); fl = s2; de.configure(f, s2, null, 0); de.start(); x.seekTo(von, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val r = Ruhe(w, h); val info = MediaCodec.BufferInfo(); var rein = false; val ende = minOf(bis, m.dauer * 1000 + 1_000_000); val lang = maxOf(1L, minOf(ende, m.dauer * 1000) - von); var ruhe = System.currentTimeMillis()
            while (true) {
                if (abbruch()) throw InterruptedException("abgebrochen"); if (System.currentTimeMillis() - ruhe > 15000) throw IllegalStateException("Es geht nicht weiter")
                if (!rein) when (de.fuettern(x)) { 1 -> ruhe = System.currentTimeMillis(); 2 -> { rein = true; ruhe = System.currentTimeMillis() } }
                val o = de.dequeueOutputBuffer(info, 4000); if (o < 0) continue
                ruhe = System.currentTimeMillis(); val t = info.presentationTimeUs; val zeigen = info.size > 0 && t in von..ende; val vor = synchronized(schloss) { da }; de.releaseOutputBuffer(o, zeigen)
                if (zeigen) { synchronized(schloss) { val z = System.currentTimeMillis() + 3000; while (da == vor) { val rest = z - System.currentTimeMillis(); if (rest <= 0) throw IllegalStateException("Bild kam nicht an"); schloss.wait(rest) } }; r.dazu(t, g.grau()); fort(((t - von).toFloat() / lang).coerceIn(0f, 1f)) }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || t > ende) break
            }
            return r
        } finally { runCatching { dec?.stop() }; runCatching { dec?.release() }; runCatching { fl?.release() }; gl?.ende(); x.release(); faden.quitSafely(); fd.close() }
    }

    /**
     * Zeigt [bild] kleine Bilder aus dem Video, etwa alle [Sehen.ABSTAND] ms: Zeit (ms), Grau, warmes Licht. Kurze Videos ganz, lange in Häppchen, die an Schlüsselbildern beginnen.
     * Ein einziger Dekoder läuft durch; das geht viel schneller, als jedes Bild einzeln zu holen.
     */
    fun ansehen(c: Context, m: Medium, von: Long, bis: Long, abbruch: () -> Boolean, fort: (Float) -> Unit, anfang: (Int, Int) -> Unit, bild: (Long, ByteArray, ByteArray) -> Unit) {
        val fd = c.contentResolver.openFileDescriptor(m.uri, "r")!!; val x = MediaExtractor(); val faden = HandlerThread("auge").apply { start() }; var dec: MediaCodec? = null; var gl: Klein? = null; var fl: Surface? = null
        try {
            x.setDataSource(fd.fileDescriptor); val sp = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: throw IllegalStateException("Kein Bild im Video"); x.selectTrack(sp)
            val f = x.getTrackFormat(sp); val w0 = f.getInteger(MediaFormat.KEY_WIDTH); val h0 = f.getInteger(MediaFormat.KEY_HEIGHT); val s = 96f / maxOf(w0, h0); val w = maxOf(24, (w0 * s).toInt() / 4 * 4); val h = maxOf(24, (h0 * s).toInt() / 4 * 4); anfang(w, h)
            val lang = maxOf(1L, bis - von); val schluessel = ArrayList<Long>(); if (lang > Sehen.GANZ) { val je = maxOf(Sehen.HAPPEN, lang * Sehen.HAPPEN / Sehen.GANZ); var z = von; while (z < bis) { x.seekTo(z * 1000, MediaExtractor.SEEK_TO_NEXT_SYNC); val t = x.sampleTime; if (t < 0) break; if (schluessel.lastOrNull() != t / 1000) schluessel += t / 1000; z = maxOf(z + je, t / 1000 + 1) } }
            val teile = Sehen.plan(von, bis, schluessel.toLongArray()).ifEmpty { listOf(longArrayOf(von, bis)) }
            val g = Klein(w, h); gl = g; val schloss = Object(); var da = 0; g.eingang.setOnFrameAvailableListener({ synchronized(schloss) { da++; schloss.notifyAll() } }, Handler(faden.looper))
            f.setInteger(MediaFormat.KEY_ROTATION, 0); val de = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!); dec = de; val s2 = Surface(g.eingang); fl = s2; de.configure(f, s2, null, 0); de.start()
            var rn = 0; var rein = false; var an = 0; var letzte = Long.MIN_VALUE / 2; var ruhe = System.currentTimeMillis(); val info = MediaCodec.BufferInfo(); x.seekTo(teile[0][0] * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            while (true) {
                if (abbruch()) throw InterruptedException("abgebrochen"); if (System.currentTimeMillis() - ruhe > 15000) throw IllegalStateException("Es geht nicht weiter")
                while (!rein) { if (x.sampleTime < 0 || x.sampleTime / 1000 > teile[rn][1]) { if (x.sampleTime >= 0 && rn < teile.size - 1) { x.seekTo(teile[++rn][0] * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC); continue } }
                    val i = de.dequeueInputBuffer(0); if (i < 0) break; val k = if (x.sampleTime < 0 || (rn == teile.size - 1 && x.sampleTime / 1000 > teile[rn][1])) -1 else x.readSampleData(de.getInputBuffer(i)!!, 0)
                    if (k < 0) { de.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); rein = true } else { de.queueInputBuffer(i, 0, k, x.sampleTime, 0); x.advance() } }
                val o = de.dequeueOutputBuffer(info, 4000); if (o < 0) continue; ruhe = System.currentTimeMillis(); val t = info.presentationTimeUs / 1000; while (an < teile.size - 1 && t > teile[an][1] && t >= teile[an + 1][0]) an++
                val zeigen = info.size > 0 && t in teile[an][0]..teile[an][1] && t - letzte >= Sehen.ABSTAND; val vor = synchronized(schloss) { da }; de.releaseOutputBuffer(o, zeigen)
                if (zeigen) { letzte = t; synchronized(schloss) { val z = System.currentTimeMillis() + 3000; while (da == vor) { val rest = z - System.currentTimeMillis(); if (rest <= 0) throw IllegalStateException("Bild kam nicht an"); schloss.wait(rest) } }; val gr = g.grau(); bild(t, gr, g.warm()); fort(((t - von).toFloat() / lang).coerceIn(0f, 1f)) }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally { runCatching { dec?.stop() }; runCatching { dec?.release() }; runCatching { fl?.release() }; gl?.ende(); x.release(); faden.quitSafely(); fd.close() }
    }

    /** Verkleinert Videobilder zu Graubildern (oberste Zeile zuerst) */
    private class Klein(val w: Int, val h: Int) {
        private val dis = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); private val ctx: android.opengl.EGLContext; private val fl: android.opengl.EGLSurface; private val prog: Int; private val tex = IntArray(1); private val st = FloatArray(16); val eingang: SurfaceTexture
        private val ecken = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); rewind() }; private val puffer = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        init {
            val v = IntArray(2); check(EGL14.eglInitialize(dis, v, 0, v, 1)); val k = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            check(EGL14.eglChooseConfig(dis, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE), 0, k, 0, 1, n, 0) && n[0] > 0) { "Grafik" }
            ctx = EGL14.eglCreateContext(dis, k[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0); fl = EGL14.eglCreatePbufferSurface(dis, k[0], intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0); check(EGL14.eglMakeCurrent(dis, fl, fl, ctx)) { "Grafik" }
            // sechzehn Stellen je Punkt mitteln, damit feine Muster beim Verkleinern nicht flimmern
            prog = GlMaler.programm("""#extension GL_OES_EGL_image_external : require
precision highp float; uniform samplerExternalOES bild; uniform highp mat4 st; uniform vec2 mass; varying vec2 roh;
void main(){ float s = 0.; float warm = 0.; for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) { vec3 c = texture2D(bild, (st * vec4(roh + (vec2(float(i), float(j)) - 1.5) / 4. / mass, 0., 1.)).xy).rgb; s += dot(c, vec3(.299, .587, .114)); warm += step(.78, max(c.r, c.g)) * step(c.b, c.r); } gl_FragColor = vec4(s / 16., warm / 16., s / 16., 1.); }""")
            GLES20.glGenTextures(1, tex, 0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0]); for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, p, GLES20.GL_LINEAR); eingang = SurfaceTexture(tex[0])
        }
        fun grau(): ByteArray {
            eingang.updateTexImage(); eingang.getTransformMatrix(st); GLES20.glViewport(0, 0, w, h); GLES20.glUseProgram(prog); GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0]); GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "bild"), 0); GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(prog, "st"), 1, false, st, 0); GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "mass"), w.toFloat(), h.toFloat())
            val a = GLES20.glGetAttribLocation(prog, "ecke"); GLES20.glEnableVertexAttribArray(a); GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, ecken); GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            puffer.clear(); GLES20.glPixelStorei(GLES20.GL_PACK_ALIGNMENT, 1); GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, puffer); return ByteArray(w * h) { puffer.get(((h - 1 - it / w) * w + it % w) * 4) }
        }
        /** Das warme, helle Licht zum zuletzt geholten Bild */
        fun warm() = ByteArray(w * h) { puffer.get(((h - 1 - it / w) * w + it % w) * 4 + 1) }
        fun ende() { runCatching { eingang.release(); EGL14.eglMakeCurrent(dis, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(dis, fl); EGL14.eglDestroyContext(dis, ctx); EGL14.eglReleaseThread() } }
    }
}
