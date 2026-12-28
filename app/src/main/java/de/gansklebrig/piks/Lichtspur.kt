package de.gansklebrig.piks

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Aus einem Video ein Foto wie mit Langzeitbelichtung: Das erste Bild bleibt scharf stehen, von allen weiteren kommt nur das Helle dazu
 * (an jeder Stelle gewinnt der hellste Punkt). So zieht Feuer eine Spur, während der Hintergrund dunkel und die Person scharf bleibt.
 */
object Lichtspur {
    /** [ab]..[voll]: Helligkeit, ab der etwas zur Spur zählt */
    fun machen(c: Context, m: Medium, von: Long, bis: Long, extraDreh: Int, ab: Float, voll: Float, abbruch: () -> Boolean, fort: (Float) -> Unit): Bitmap {
        val fd = c.contentResolver.openFileDescriptor(m.uri, "r")!!; val x = MediaExtractor(); val faden = HandlerThread("spurbild").apply { start() }; var dec: MediaCodec? = null; var gl: Sammler? = null; var fl: Surface? = null
        try {
            val r = MediaMetadataRetriever(); val grund = try { r.setDataSource(fd.fileDescriptor); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0 } finally { r.release() }
            x.setDataSource(fd.fileDescriptor); val sp = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: throw IllegalStateException("Kein Bild im Video")
            x.selectTrack(sp); val f = x.getTrackFormat(sp); val w = f.getInteger(MediaFormat.KEY_WIDTH); val h = f.getInteger(MediaFormat.KEY_HEIGHT)
            val g = Sammler(w, h, ab, voll); gl = g; val schloss = Object(); var da = 0; g.eingang.setOnFrameAvailableListener({ synchronized(schloss) { da++; schloss.notifyAll() } }, Handler(faden.looper))
            f.setInteger(MediaFormat.KEY_ROTATION, 0); if (Build.VERSION.SDK_INT >= 31) f.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            val de = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!); dec = de; val s = Surface(g.eingang); fl = s; de.configure(f, s, null, 0); de.start(); x.seekTo(von, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val info = MediaCodec.BufferInfo(); var rein = false; var n = 0; val ende = minOf(bis, m.dauer * 1000 + 1_000_000); val lang = maxOf(1L, minOf(ende, m.dauer * 1000) - von); var ruhe = System.currentTimeMillis()
            while (true) {
                if (abbruch()) throw InterruptedException("abgebrochen"); if (System.currentTimeMillis() - ruhe > 15000) throw IllegalStateException("Es geht nicht weiter")
                if (!rein) when (de.fuettern(x)) { 1 -> ruhe = System.currentTimeMillis(); 2 -> { rein = true; ruhe = System.currentTimeMillis() } }
                val o = de.dequeueOutputBuffer(info, 4000); if (o < 0) continue
                ruhe = System.currentTimeMillis(); val t = info.presentationTimeUs; val zeigen = info.size > 0 && t >= von && t <= ende; val vor = synchronized(schloss) { da }; de.releaseOutputBuffer(o, zeigen)
                if (zeigen) { synchronized(schloss) { val z = System.currentTimeMillis() + 3000; while (da == vor) { val rest = z - System.currentTimeMillis(); if (rest <= 0) throw IllegalStateException("Bild kam nicht an"); schloss.wait(rest) } }; g.dazu(n == 0); n++; if (n % 5 == 0) fort(((t - von).toFloat() / lang).coerceIn(0f, 1f)) }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || t > ende) break
            }
            if (n < 2) throw IllegalStateException("Der Ausschnitt ist zu kurz")
            val roh = g.bild(); return Bitmap.createBitmap(roh, 0, 0, w, h, Matrix().apply { setScale(1f, -1f); postRotate(((grund + extraDreh) % 360).toFloat()) }, false)   // GL liefert kopfüber
        } finally { runCatching { dec?.stop() }; runCatching { dec?.release() }; runCatching { fl?.release() }; gl?.ende(); x.release(); faden.quitSafely(); fd.close() }
    }

    // nur das Helle eines Videobilds: Gewicht steigt zwischen grenze.x und grenze.y von 0 auf 1
    private const val HELL = """#extension GL_OES_EGL_image_external : require
precision highp float; uniform samplerExternalOES bild; uniform highp mat4 st; uniform vec2 grenze; varying vec2 roh;
void main(){ vec3 c = texture2D(bild, (st * vec4(roh, 0., 1.)).xy).rgb; float h = max(c.r, max(c.g, c.b)); gl_FragColor = vec4(c * smoothstep(grenze.x, grenze.y, h), 1.); }"""

    /**
     * Dasselbe als Video: Die Spur entsteht beim Abspielen. [schweif] = Sekunden, nach denen sie verblasst (0 = sie bleibt stehen).
     * Der Ton wird unverändert übernommen. Eigener Thread.
     */
    fun film(c: Context, m: Medium, von: Long, bis: Long, extraDreh: Int, ab: Float, voll: Float, schweif: Float, ziel: File, abbruch: () -> Boolean, fort: (Float) -> Unit) {
        val fd = c.contentResolver.openFileDescriptor(m.uri, "r")!!; val bx = MediaExtractor(); val tx = MediaExtractor(); val faden = HandlerThread("spurfilm").apply { start() }
        var dec: MediaCodec? = null; var enc: MediaCodec? = null; var gl: Filmer? = null; var mux: android.media.MediaMuxer? = null; var ein: Surface? = null; var los = false
        try {
            val r = MediaMetadataRetriever(); val grund = try { r.setDataSource(fd.fileDescriptor); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0 } finally { r.release() }
            bx.setDataSource(fd.fileDescriptor); tx.setDataSource(fd.fileDescriptor)
            fun spur(x: MediaExtractor, a: String) = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(a) == true }
            val bs = spur(bx, "video/") ?: throw IllegalStateException("Kein Bild im Video"); bx.selectTrack(bs); val bf = bx.getTrackFormat(bs); val ts = spur(tx, "audio/"); val tf = ts?.let { tx.selectTrack(it); tx.getTrackFormat(it) }
            val w0 = bf.getInteger(MediaFormat.KEY_WIDTH); val h0 = bf.getInteger(MediaFormat.KEY_HEIGHT); val sk = minOf(1f, 1920f / maxOf(w0, h0)); val w = (w0 * sk).toInt() / 2 * 2; val h = (h0 * sk).toInt() / 2 * 2
            fun zahl(k: String) = runCatching { if (bf.containsKey(k)) bf.getInteger(k) else 0 }.getOrDefault(0)
            val fps = zahl(MediaFormat.KEY_FRAME_RATE).takeIf { it in 5..240 } ?: 30
            val ef = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply { setInteger(MediaFormat.KEY_COLOR_FORMAT, android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface); setInteger(MediaFormat.KEY_BIT_RATE, (w * h * 8).coerceIn(4_000_000, 30_000_000)); setInteger(MediaFormat.KEY_FRAME_RATE, minOf(fps, 60)); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1) }
            val en = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC); enc = en; en.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); val es = en.createInputSurface(); ein = es; en.start()
            val g = Filmer(es, w, h, ab, voll); gl = g; val schloss = Object(); var da = 0
            g.eingang.setOnFrameAvailableListener({ synchronized(schloss) { da++; schloss.notifyAll() } }, Handler(faden.looper))
            bf.setInteger(MediaFormat.KEY_ROTATION, 0); if (Build.VERSION.SDK_INT >= 31) bf.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            val de = MediaCodec.createDecoderByType(bf.getString(MediaFormat.KEY_MIME)!!); dec = de; val fl = Surface(g.eingang); de.configure(bf, fl, null, 0); de.start()
            val mu = android.media.MediaMuxer(ziel.path, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); mux = mu; mu.setOrientationHint((grund + extraDreh) % 360)
            bx.seekTo(von, MediaExtractor.SEEK_TO_PREVIOUS_SYNC); tx.seekTo(von, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val ende = minOf(bis, m.dauer * 1000 + 1_000_000); val lang = maxOf(1L, minOf(ende, m.dauer * 1000) - von); var bi = -1; var ti = -1
            val tb = java.nio.ByteBuffer.allocateDirect(maxOf(1 shl 18, runCatching { tf?.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) ?: 0 }.getOrDefault(0))); val info = MediaCodec.BufferInfo(); val ein2 = MediaCodec.BufferInfo()
            fun ton(bisZeit: Long) { if (ti < 0 || !los) return; while (tx.sampleTrackIndex >= 0) { val z = tx.sampleTime; if (z > ende || z - von > bisZeit) return; if (z >= von) { ein2.set(0, tx.readSampleData(tb, 0), z - von, MediaCodec.BUFFER_FLAG_KEY_FRAME); if (ein2.size > 0) mu.writeSampleData(ti, tb, ein2) }; if (!tx.advance()) return } }
            var vorher = -1L; var rein = false; var gemalt = false; var fertig = false; var stand = 0f; var ruhe = System.currentTimeMillis()
            while (!fertig) {
                if (abbruch()) throw InterruptedException("abgebrochen"); if (System.currentTimeMillis() - ruhe > 15000) throw IllegalStateException("Es geht nicht weiter")
                if (!rein) when (de.fuettern(bx)) { 1 -> ruhe = System.currentTimeMillis(); 2 -> { rein = true; ruhe = System.currentTimeMillis() } }
                if (!gemalt) { val o = de.dequeueOutputBuffer(info, 2000); if (o >= 0) { ruhe = System.currentTimeMillis(); val aus = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; val z = info.presentationTimeUs
                    val zeigen = info.size > 0 && z >= von && z <= ende && (vorher < 0 || z - vorher >= 15_500); val vor = synchronized(schloss) { da }; de.releaseOutputBuffer(o, zeigen)
                    if (zeigen) { synchronized(schloss) { val t = System.currentTimeMillis() + 3000; while (da == vor) { val rest = t - System.currentTimeMillis(); if (rest <= 0) throw IllegalStateException("Bild kam nicht an"); schloss.wait(rest) } }
                        g.bild(if (vorher < 0) -1f else (z - vorher) / 1_000_000f, schweif, (z - von) * 1000); vorher = z }
                    if (aus || z > ende) { gemalt = true; rein = true; en.signalEndOfInputStream() } } }
                while (true) { val o = en.dequeueOutputBuffer(info, if (gemalt) 2000 else 0); if (o == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { bi = mu.addTrack(en.outputFormat); if (tf != null) ti = runCatching { mu.addTrack(tf) }.getOrDefault(-1); mu.start(); los = true; continue }
                    if (o < 0) continue
                    ruhe = System.currentTimeMillis()
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0 && los) { val z = info.presentationTimeUs; mu.writeSampleData(bi, en.getOutputBuffer(o)!!, info); ton(z); val p = (z.toFloat() / lang).coerceIn(0f, 1f); if (p - stand > .01f) { stand = p; fort(p) } }
                    val s = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0; en.releaseOutputBuffer(o, false); if (s) { fertig = true; break } }
            }
            if (!los) throw IllegalStateException("Der Ausschnitt ist leer"); ton(Long.MAX_VALUE); fl.release(); mu.stop(); los = false
        } finally { runCatching { dec?.stop() }; runCatching { dec?.release() }; runCatching { enc?.stop() }; runCatching { enc?.release() }; gl?.ende(); runCatching { ein?.release() }; runCatching { if (los) mux?.stop() }; runCatching { mux?.release() }; bx.release(); tx.release(); faden.quitSafely(); fd.close() }
    }

    /** Hält die Spur in einem eigenen Bildspeicher und legt sie über jedes Videobild. */
    private class Filmer(ziel: Surface, val w: Int, val h: Int, ab: Float, voll: Float) {
        private val grenzen = floatArrayOf(ab, voll)
        private val dis = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); private val ctx: android.opengl.EGLContext; private val fl: android.opengl.EGLSurface; private val pHell: Int; private val pFlach: Int; private val pSpur: Int; private val tex = IntArray(2); private val fbo = IntArray(1); private val st = FloatArray(16)
        val eingang: android.graphics.SurfaceTexture; private val ecken = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); rewind() }
        init {
            val v = IntArray(2); check(EGL14.eglInitialize(dis, v, 0, v, 1)); val k = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            check(EGL14.eglChooseConfig(dis, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, 0x40, 0x3142, 1, EGL14.EGL_NONE), 0, k, 0, 1, n, 0) && n[0] > 0) { "Grafik" }
            ctx = EGL14.eglCreateContext(dis, k[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0); fl = EGL14.eglCreateWindowSurface(dis, k[0], ziel, intArrayOf(EGL14.EGL_NONE), 0); check(EGL14.eglMakeCurrent(dis, fl, fl, ctx)) { "Grafik" }
            pHell = GlMaler.programm(HELL); pFlach = GlMaler.programm("precision mediump float; uniform vec4 farbe; void main(){ gl_FragColor = farbe; }"); pSpur = GlMaler.programm("precision mediump float; uniform sampler2D bild; varying vec2 roh; void main(){ gl_FragColor = vec4(texture2D(bild, roh).rgb, 1.); }")
            GLES20.glGenTextures(2, tex, 0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0]); for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, p, GLES20.GL_LINEAR)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[1]); GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null); for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_NEAREST)
            GLES20.glGenFramebuffers(1, fbo, 0); GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0]); GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex[1], 0); check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) { "Bildspeicher" }
            GLES20.glClearColor(0f, 0f, 0f, 1f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT); eingang = android.graphics.SurfaceTexture(tex[0])
        }
        private fun viereck(p: Int) { val a = GLES20.glGetAttribLocation(p, "ecke"); GLES20.glEnableVertexAttribArray(a); GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, ecken); GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4) }
        private fun hell(a: Float, b: Float) { GLES20.glUseProgram(pHell); GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0]); GLES20.glUniform1i(GLES20.glGetUniformLocation(pHell, "bild"), 0); GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(pHell, "st"), 1, false, st, 0); GLES20.glUniform2f(GLES20.glGetUniformLocation(pHell, "grenze"), a, b); viereck(pHell) }
        private fun flach(r: Float, a: Float) { GLES20.glUseProgram(pFlach); GLES20.glUniform4f(GLES20.glGetUniformLocation(pFlach, "farbe"), r, r, r, a); viereck(pFlach) }
        /** [dt] Sekunden seit dem letzten Bild, unter 0 beim ersten */
        fun bild(dt: Float, schweif: Float, zeitNs: Long) {
            eingang.updateTexImage(); eingang.getTransformMatrix(st); GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0]); GLES20.glViewport(0, 0, w, h); GLES20.glEnable(GLES20.GL_BLEND)
            if (dt >= 0 && schweif > 0) {   // verblassen: erst anteilig, dann ein fester Schritt, damit auch der letzte Rest verschwindet
                GLES20.glBlendEquation(GLES20.GL_FUNC_ADD); GLES20.glBlendFunc(GLES20.GL_ZERO, GLES20.GL_SRC_ALPHA); flach(0f, Math.exp((-dt / schweif).toDouble()).toFloat())
                GLES20.glBlendEquation(GLES20.GL_FUNC_REVERSE_SUBTRACT); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE); flach(1.5f / 255f, 0f) }
            GLES20.glBlendEquation(GLES30.GL_MAX); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE); hell(grenzen[0], grenzen[1])
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0); GLES20.glViewport(0, 0, w, h); GLES20.glDisable(GLES20.GL_BLEND); hell(-2f, -1f)
            GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendEquation(GLES30.GL_MAX); GLES20.glUseProgram(pSpur); GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[1]); GLES20.glUniform1i(GLES20.glGetUniformLocation(pSpur, "bild"), 0); viereck(pSpur)
            GLES20.glDisable(GLES20.GL_BLEND); GLES20.glBlendEquation(GLES20.GL_FUNC_ADD); android.opengl.EGLExt.eglPresentationTimeANDROID(dis, fl, zeitNs); EGL14.eglSwapBuffers(dis, fl)
        }
        fun ende() { runCatching { eingang.release(); EGL14.eglMakeCurrent(dis, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(dis, fl); EGL14.eglDestroyContext(dis, ctx); EGL14.eglReleaseThread() } }
    }

    private class Sammler(val w: Int, val h: Int, ab: Float, voll: Float) {
        private val grenzen = floatArrayOf(ab, voll)
        private val dis = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); private val ctx: android.opengl.EGLContext; private val fl: android.opengl.EGLSurface; private val prog: Int; private val tex = IntArray(2); private val fbo = IntArray(1); private val st = FloatArray(16)
        val eingang: android.graphics.SurfaceTexture; private val ecken = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); rewind() }
        init {
            val v = IntArray(2); check(EGL14.eglInitialize(dis, v, 0, v, 1)); val k = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            check(EGL14.eglChooseConfig(dis, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_NONE), 0, k, 0, 1, n, 0) && n[0] > 0) { "Grafik" }
            ctx = EGL14.eglCreateContext(dis, k[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0); fl = EGL14.eglCreatePbufferSurface(dis, k[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0); check(EGL14.eglMakeCurrent(dis, fl, fl, ctx)) { "Grafik" }
            prog = GlMaler.programm(HELL)
            GLES20.glGenTextures(2, tex, 0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0]); for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, p, GLES20.GL_LINEAR)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[1]); GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null); for (p in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, p, GLES20.GL_NEAREST)
            GLES20.glGenFramebuffers(1, fbo, 0); GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0]); GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex[1], 0); check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE) { "Bildspeicher" }
            eingang = android.graphics.SurfaceTexture(tex[0])
        }
        fun dazu(erstes: Boolean) {
            eingang.updateTexImage(); eingang.getTransformMatrix(st); GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0]); GLES20.glViewport(0, 0, w, h); GLES20.glUseProgram(prog)
            if (erstes) GLES20.glDisable(GLES20.GL_BLEND) else { GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE); GLES20.glBlendEquation(GLES30.GL_MAX) }
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0]); GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "bild"), 0); GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(prog, "st"), 1, false, st, 0)
            // erstes Bild ganz nehmen: Grenzen so tief, dass alles voll zählt
            if (erstes) GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "grenze"), -2f, -1f) else GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "grenze"), grenzen[0], grenzen[1])
            val a = GLES20.glGetAttribLocation(prog, "ecke"); GLES20.glEnableVertexAttribArray(a); GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, ecken); GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4); GLES20.glFlush()
        }
        fun bild(): Bitmap {
            val p = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder()); GLES20.glPixelStorei(GLES20.GL_PACK_ALIGNMENT, 1); GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, p); p.rewind()
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); b.copyPixelsFromBuffer(p); return b
        }
        fun ende() { runCatching { eingang.release(); EGL14.eglMakeCurrent(dis, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(dis, fl); EGL14.eglDestroyContext(dis, ctx); EGL14.eglReleaseThread() } }
    }
}

/** Zeigt die fertige Lichtspur, lässt die Empfindlichkeit wählen und speichert sie als neues Foto. */
class SpurSeite(c: Context, private val m: Medium, private val von: Long, private val bis: Long, private val dreh: Int, private val farbe: Farbe) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val schau = ImageView(c); private val stand = c.text("Lichtspur entsteht …", 16f, Stil.MATT); private var bild: Bitmap? = null; private var ab = false; private var lauf = 0
    private val sichern = c.text("Speichern", 16f, Stil.GOLD, 600); private val alsVideo = c.text("Als Video", 16f, Stil.TEXT); private var stufe = 0; private var filmt = false
    init {
        setBackgroundColor(Stil.grund); isClickable = true; val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0); addView(c.text("Zurück", 16f).apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { zurueck() } }); addView(View(c), lin(0, 1, 1f)); addView(alsVideo.apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { video() } }); addView(sichern.apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); alpha = .4f; setOnClickListener { speichern() } }) })
        val k = FrameLayout(c); k.addView(schau.apply { scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = "Lichtspur" }, rahmen()); k.addView(stand, rahmen(INHALT, INHALT, Gravity.CENTER)); s.addView(k, lin(VOLL, 0, 1f))
        s.addView(c.text("Was soll leuchten?", 14f, Stil.MATT).apply { setPadding(dp(20), dp(10), 0, 0) }); s.addView(c.chips(listOf("Nur Feuer", "Auch Schwächeres", "Alles Helle"), 0) { rechne(it) })
        s.addView(c.text("Am schönsten mit ruhig stehendem Handy und dunklem Hintergrund", 13f, Stil.MATT).apply { gravity = Gravity.CENTER; setPadding(dp(20), dp(8), dp(20), dp(16) + Rand.unten) }); rechne(0)
    }
    private fun rechne(i: Int) {
        stufe = i; val n = ++lauf; stand.visibility = VISIBLE; sichern.alpha = .4f; bild = null; val (a, v) = STUFEN[i]
        Thread {
            val lf = Rechnet.an("Lichtspur entsteht"); val e = runCatching { val b = Lichtspur.machen(context, m, von, bis, dreh, a, v, { ab || n != lauf }) { p -> lf.stand(p); haupt.post { if (n == lauf) stand.text = "Lichtspur entsteht … ${(p * 100).toInt()} %" } }
                if (farbe.leer) b else { val r = Rezept(); r.farbe.nimm(farbe); val q = Faerber.anwenden(b, farbe, false); Bitmap.createBitmap(q.width, q.height, Bitmap.Config.ARGB_8888).also { r.malen(Canvas(it), q) } } }
            lf.ende(); haupt.post { if (n != lauf || ab) return@post; e.onSuccess { bild = it; schau.setImageBitmap(it); stand.visibility = GONE; sichern.alpha = 1f }.onFailure { android.util.Log.w("piks", "Lichtspur", it); stand.text = "Aus diesem Video lässt sich keine Lichtspur machen." } }
        }.start()
    }
    private fun speichern() {
        val b = bild ?: return; val a = context.act; sichern.alpha = .4f; bild = null
        Lager.io.execute { val e = runCatching { Neu.foto(a, b, m.name.substringBeforeLast('.') + "_Lichtspur", m.datum, m) }; haupt.post { if (e.getOrNull() == 0L) { zu(); Meldung.zeigen(a, "Die Lichtspur liegt als neues Foto im Tresor") } else if (e.isSuccess) { zu(); Lager.laden(); Fertig.zeigen(a, "Lichtspur als neues Foto gespeichert", listOf(e.getOrThrow())) } else { bild = b; sichern.alpha = 1f; Meldung.zeigen(a, "Speichern ging nicht.") } } }
    }
    private fun video() {
        if (filmt) return
        Blatt(context).titel("Lichtspur als Video", "Die Spur entsteht beim Abspielen, der Ton bleibt.").zeile(R.drawable.ic_spur, "Spur bleibt stehen", "Am Ende sieht es aus wie das Foto") { film(0f) }
            .zeile(R.drawable.ic_spur, "Langer Schweif", "Die Spur verblasst nach gut einer Sekunde") { film(1.2f) }.zeile(R.drawable.ic_spur, "Kurzer Schweif", "Wie ein Komet hinter dem Feuer") { film(.35f) }.zeigen()
    }
    private fun film(schweif: Float) {
        filmt = true; alsVideo.text = "0 %"; val a = context.act; val (g0, g1) = STUFEN[stufe]; Wach.halten(this@SpurSeite, "rechnet", true)
        Thread {
            val f = File(a.cacheDir, "spur.mp4"); val lf = Rechnet.an("Lichtspur-Video wird gerechnet"); val e = runCatching { val ziel = Tresor.ablage(listOf(m)); try { Lichtspur.film(a, m, von, bis, dreh, g0, g1, schweif, f, { ab }) { p -> lf.stand(p); haupt.post { if (filmt) alsVideo.text = "${(p * 100).toInt()} %" } }; if (ziel != null) ziel.video(f, m.name.substringBeforeLast('.') + "_Lichtspur", m.datum) else Neu.video(a, f, m.name.substringBeforeLast('.') + "_Lichtspur", m.datum) } finally { ziel?.close() } }
            lf.ende(); f.delete(); e.exceptionOrNull()?.let { android.util.Log.w("piks", "Lichtspur-Video", it) }
            haupt.post { filmt = false; alsVideo.text = "Als Video"; Wach.halten(this@SpurSeite, "rechnet", false); if (e.isSuccess) { Lager.laden(); Meldung.zeigen(a, if (m.geheim) "Die Lichtspur liegt als neues Video im Tresor" else "Lichtspur als neues Video gespeichert") } else if (!ab) Meldung.zeigen(a, "Das Video ließ sich nicht rechnen.") }
        }.start()
    }
    private companion object { val STUFEN = listOf(.42f to .72f, .26f to .5f, .12f to .3f) }
    private fun zu() { ab = true; context.act.schichtAb(this, true) }
    override fun zurueck(): Boolean { zu(); return true }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); ab = true }
}

/** Neue, von Piks erzeugte Fotos (Lichtspur, Collage) */
object Neu {
    fun video(c: Context, f: File, name: String, datum: Long, ordner: String = "Movies/Piks"): Long {
        val cr = c.contentResolver; val u = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.mp4"); put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4"); put(MediaStore.MediaColumns.RELATIVE_PATH, ordner); put(MediaStore.MediaColumns.DATE_TAKEN, datum); put(MediaStore.MediaColumns.IS_PENDING, 1) }) ?: throw IllegalStateException("kein Speicherplatz")
        try { cr.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }; cr.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) } catch (e: Exception) { cr.delete(u, null, null); throw e }
        return android.content.ContentUris.parseId(u).also { Lager.datumMerken(it, datum) }
    }
    /** [aus]: die Aufnahme dahinter. Kommt sie aus dem Tresor, kommt auch das Foto dorthin (Ergebnis 0). */
    fun foto(c: Context, b: Bitmap, name: String, datum: Long, aus: Medium? = null): Long {
        val f = File.createTempFile("neu", ".jpg", c.cacheDir); f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        val x = android.media.ExifInterface(f.path); x.setAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL, java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", java.util.Locale.US).format(datum)); x.saveAttributes()
        if (aus != null) Tresor.ablage(listOf(aus))?.use { z -> try { z.foto(f, "$name.jpg", datum); return 0 } finally { f.delete() } }
        val cr = c.contentResolver; val u = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.jpg"); put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg"); put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Piks"); put(MediaStore.MediaColumns.IS_PENDING, 1) })!!
        try { cr.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }; cr.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) } catch (e: Exception) { cr.delete(u, null, null); throw e } finally { f.delete() }
        return android.content.ContentUris.parseId(u).also { Lager.datumMerken(it, datum) }
    }
}
