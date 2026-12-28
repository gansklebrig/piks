package de.gansklebrig.piks.pc

import de.gansklebrig.piks.Lage
import java.io.File
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle

/**
 * Effekte und Übergänge auf der Grafikkarte: dieselbe Rechnung wie `Maler.nach`, über OpenGL und ohne Zusatzbibliothek (Java ruft Windows direkt).
 * Benutzt wird sie erst, wenn eine Probe dieselben Bilder liefert wie der Prozessor. Eine [Flaeche] gehört dem Faden, der sie angelegt hat.
 */
object Gl {
    private val P = ValueLayout.ADDRESS; private val I = ValueLayout.JAVA_INT; private val L = ValueLayout.JAVA_LONG
    private val linker = Linker.nativeLinker(); private val immer = Arena.global()
    private fun lib(n: String) = SymbolLookup.libraryLookup(n, immer)
    private fun griff(s: MemorySegment, ret: MemoryLayout?, vararg a: MemoryLayout): MethodHandle = linker.downcallHandle(s, if (ret == null) FunctionDescriptor.ofVoid(*a) else FunctionDescriptor.of(ret, *a))
    private fun SymbolLookup.f(n: String, ret: MemoryLayout?, vararg a: MemoryLayout) = griff(find(n).orElseThrow { IllegalStateException("$n fehlt") }, ret, *a)
    private operator fun MethodHandle.invoke(vararg a: Any?): Any? = invokeWithArguments(*a)
    private fun Arena.text(s: String): MemorySegment { val b = s.toByteArray(); val m = allocate(b.size + 1L); MemorySegment.copy(b, 0, m, ValueLayout.JAVA_BYTE, 0, b.size); return m }
    private fun Arena.breit(s: String): MemorySegment { val m = allocate(s.length * 2 + 2L, 2); s.forEachIndexed { i, c -> m.setAtIndex(ValueLayout.JAVA_CHAR, i.toLong(), c) }; return m }

    /** Wege zu einem Zeichenbereich ohne Fenster auf dem Bildschirm */
    private interface Tor { fun auf(); fun zu(); fun adresse(n: String): MemorySegment }
    private class WinTor : Tor { private val u = lib("user32"); private val g = lib("gdi32"); private val o = lib("opengl32"); private var w = MemorySegment.NULL; private var dc = MemorySegment.NULL; private var rc = MemorySegment.NULL
        private val holen = o.f("wglGetProcAddress", P, P); private val jetzt = o.f("wglMakeCurrent", I, P, P)
        override fun auf() { Arena.ofConfined().use { a ->
            w = u.f("CreateWindowExW", P, I, P, P, I, I, I, I, I, P, P, P, P)(0, a.breit("STATIC"), a.breit("Piks rechnet"), 0, 0, 0, 16, 16, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL) as MemorySegment; if (w.address() == 0L) throw IllegalStateException("kein Fenster")
            dc = u.f("GetDC", P, P)(w) as MemorySegment; val f = a.allocate(40, 8); f.fill(0); f.set(ValueLayout.JAVA_SHORT, 0, 40); f.set(ValueLayout.JAVA_SHORT, 2, 1); f.set(I, 4, 0x24); f.set(ValueLayout.JAVA_BYTE, 9, 32)   // PIXELFORMATDESCRIPTOR: für OpenGL, 32 Bit
            val n = g.f("ChoosePixelFormat", I, P, P)(dc, f) as Int; if (n == 0 || g.f("SetPixelFormat", I, P, I, P)(dc, n, f) as Int == 0) throw IllegalStateException("kein Bildformat")
            rc = o.f("wglCreateContext", P, P)(dc) as MemorySegment; if (rc.address() == 0L || jetzt(dc, rc) as Int == 0) throw IllegalStateException("kein OpenGL") } }
        override fun zu() { runCatching { jetzt(MemorySegment.NULL, MemorySegment.NULL); if (rc.address() != 0L) o.f("wglDeleteContext", I, P)(rc); if (dc.address() != 0L) u.f("ReleaseDC", I, P, P)(w, dc); if (w.address() != 0L) u.f("DestroyWindow", I, P)(w) } }
        override fun adresse(n: String): MemorySegment { val s = Arena.ofConfined().use { holen(it.text(n)) as MemorySegment }; return if (s.address() in -1L..3L) o.find(n).orElseThrow { IllegalStateException("$n fehlt") } else s } }
    /** nur zum Prüfen unter Linux */
    private class EglTor : Tor { private val e = lib("libEGL.so.1"); private var d = MemorySegment.NULL; private var rc = MemorySegment.NULL; private val holen = e.f("eglGetProcAddress", P, P); private val jetzt = e.f("eglMakeCurrent", I, P, P, P, P)
        override fun auf() { Arena.ofConfined().use { a -> d = e.f("eglGetPlatformDisplay", P, I, P, P)(0x31DD, MemorySegment.NULL, MemorySegment.NULL) as MemorySegment; if (e.f("eglInitialize", I, P, P, P)(d, MemorySegment.NULL, MemorySegment.NULL) as Int == 0) throw IllegalStateException("kein EGL"); e.f("eglBindAPI", I, I)(0x30A2)
            val c = a.allocate(P); val n = a.allocate(I); val w = a.allocate(12, 4); w.set(I, 0, 0x3040); w.set(I, 4, 8); w.set(I, 8, 0x3038); e.f("eglChooseConfig", I, P, P, P, I, P)(d, w, c, 1, n); rc = e.f("eglCreateContext", P, P, P, P, P)(d, c.get(P, 0), MemorySegment.NULL, MemorySegment.NULL) as MemorySegment
            if (rc.address() == 0L || jetzt(d, MemorySegment.NULL, MemorySegment.NULL, rc) as Int == 0) throw IllegalStateException("kein OpenGL") } }
        override fun zu() { runCatching { jetzt(d, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL); if (rc.address() != 0L) e.f("eglDestroyContext", I, P, P)(d, rc) } }
        override fun adresse(n: String) = (Arena.ofConfined().use { holen(it.text(n)) as MemorySegment }).also { if (it.address() == 0L) throw IllegalStateException("$n fehlt") } }

    private const val T2D = 0x0DE1; private const val BGRA = 0x80E1; private const val ACHT = 0x8367; private const val FB = 0x8D40
    private const val ECKEN = "#version 330\nvoid main() { gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0); }"
    /** Zeile für Zeile wie `Maler.nach`: Proben mitteln, überblenden, aufhellen, abdunkeln */
    private const val PUNKTE = """#version 330
uniform sampler2D szene, alt; uniform vec2 gr; uniform int n, lagen, ueber, glut; uniform vec3 pu[48], pv[48]; uniform float deck, licht, hl; out vec4 o;
vec2 spiegel(vec2 p) { vec2 m = gr - 1.0; p = mod(abs(p), 2.0 * m); return mix(p, 2.0 * m - p, step(m + 0.00001, p)); }
vec3 probe(int k, vec3 p) { vec2 q = spiegel(vec2(dot(pu[k], p), dot(pv[k], p))); if (n > 1) return texelFetch(szene, ivec2(min(floor(q + 0.5), gr - 1.0)), 0).rgb; vec2 i = floor(q), f = floor((q - i) * 256.0) / 256.0; ivec2 a = ivec2(i), b = min(a + 1, ivec2(gr) - 1); return mix(mix(texelFetch(szene, a, 0).rgb, texelFetch(szene, ivec2(b.x, a.y), 0).rgb, f.x), mix(texelFetch(szene, ivec2(a.x, b.y), 0).rgb, texelFetch(szene, b, 0).rgb, f.x), f.y); }
void main() { vec3 p = vec3(gl_FragCoord.xy - 0.5, 1.0), c = vec3(0.0);
 for (int i = 0; i < n; i++) if (lagen == 1) c += probe(i, p); else c += vec3(probe(i * 3, p).r, probe(i * 3 + 1, p).g, probe(i * 3 + 2, p).b);
 c /= float(n);
 if (ueber == 1) { vec3 a = texelFetch(alt, ivec2(p.xy), 0).rgb; float d = deck; if (glut == 1) { float li = max(dot(c, vec3(.4, .5, .1)), dot(a, vec3(.4, .5, .1))); d = clamp(deck * 1.5 - (1.0 - li) * .5, 0.0, 1.0); d = d * d * (3.0 - 2.0 * d); c += vec3(.9, .55, .2) * (1.0 - abs(d * 2.0 - 1.0)) * li * .35; } c = a + (c - a) * d; }
 if (licht > 0.0) c += (vec3(1.0, .985, .95) - c) * licht;
 o = vec4(c * hl, 0.0); }"""

    class Flaeche internal constructor(val w: Int, val h: Int) : AutoCloseable {
        private val tor: Tor = if (windows) WinTor() else EglTor(); private val ar = Arena.ofConfined(); private val roh = ar.allocate(w * h * 4L, 64); private var offen = false
        private val hs = HashMap<String, MethodHandle>(); private fun g(n: String, ret: MemoryLayout?, vararg a: MemoryLayout) = hs.getOrPut(n) { griff(tor.adresse(n), ret, *a) }
        private val tex = IntArray(3); private val orte = HashMap<String, Int>(); private var prog = 0; val karte: String; private val werte = ar.allocate(48 * 12L, 16)
        init { try { synchronized(Gl) { tor.auf() }; offen = true
            val s = g("glGetString", P, I)(0x1F01) as MemorySegment; karte = if (s.address() == 0L) "" else { val r = s.reinterpret(200); val b = StringBuilder(); var i = 0L; while (i < 199) { val c = r.get(ValueLayout.JAVA_BYTE, i++); if (c.toInt() == 0) break; b.append(c.toInt().toChar()) }; b.toString() }
            fun stufe(art: Int, t: String): Int { val x = g("glCreateShader", I, I)(art) as Int; val z = ar.allocate(P); z.set(P, 0, ar.text(t)); g("glShaderSource", null, I, I, P, P)(x, 1, z, MemorySegment.NULL); g("glCompileShader", null, I)(x); val k = ar.allocate(I); g("glGetShaderiv", null, I, I, P)(x, 0x8B81, k); if (k.get(I, 0) == 0) throw IllegalStateException("Schattierer lässt sich nicht übersetzen"); return x }
            prog = g("glCreateProgram", I)() as Int; val v = stufe(0x8B31, ECKEN); val f = stufe(0x8B30, PUNKTE); for (x in intArrayOf(v, f)) g("glAttachShader", null, I, I)(prog, x); g("glLinkProgram", null, I)(prog); val k = ar.allocate(I); g("glGetProgramiv", null, I, I, P)(prog, 0x8B82, k); if (k.get(I, 0) == 0) throw IllegalStateException("Schattierer lässt sich nicht binden"); g("glUseProgram", null, I)(prog)
            val n = ar.allocate(I); g("glGenVertexArrays", null, I, P)(1, n); g("glBindVertexArray", null, I)(n.get(I, 0))
            for (i in 0..2) { g("glGenTextures", null, I, P)(1, n); tex[i] = n.get(I, 0); g("glActiveTexture", null, I)(0x84C0 + i); g("glBindTexture", null, I, I)(T2D, tex[i]); for (q in intArrayOf(0x2801, 0x2800)) g("glTexParameteri", null, I, I, I)(T2D, q, 0x2600); g("glTexImage2D", null, I, I, I, I, I, I, I, I, P)(T2D, 0, 0x8058, w, h, 0, BGRA, ACHT, MemorySegment.NULL) }
            g("glGenFramebuffers", null, I, P)(1, n); g("glBindFramebuffer", null, I, I)(FB, n.get(I, 0)); g("glFramebufferTexture2D", null, I, I, I, I, I)(FB, 0x8CE0, T2D, tex[2], 0); if (g("glCheckFramebufferStatus", I, I)(FB) as Int != 0x8CD5) throw IllegalStateException("kein Zeichenbereich")
            g("glViewport", null, I, I, I, I)(0, 0, w, h); for (q in intArrayOf(0x0BE2, 0x0BD0, 0x0B71)) g("glDisable", null, I)(q); eins("szene", 0); eins("alt", 1); g("glUniform2f", null, I, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT)(ort("gr"), w.toFloat(), h.toFloat()); pruefe()
        } catch (e: Throwable) { close(); throw e } }
        private fun ort(n: String) = orte.getOrPut(n) { g("glGetUniformLocation", I, I, P)(prog, ar.text(n)) as Int }
        private fun eins(n: String, v: Int) { g("glUniform1i", null, I, I)(ort(n), v) }
        private fun komma(n: String, v: Double) { g("glUniform1f", null, I, ValueLayout.JAVA_FLOAT)(ort(n), v.toFloat()) }
        private fun pruefe() { val e = g("glGetError", I)() as Int; if (e != 0) throw IllegalStateException("OpenGL meldet $e") }
        private fun laden(i: Int, b: IntArray) { MemorySegment.copy(b, 0, roh, I, 0, w * h); g("glActiveTexture", null, I)(0x84C0 + i); g("glTexSubImage2D", null, I, I, I, I, I, I, I, I, P)(T2D, 0, 0, 0, w, h, BGRA, ACHT, roh) }
        /** [a] = die Schritte aus `Maler.nach`, je Probe sechs Werte in 1/65536 Bildpunkten */
        fun malen(ziel: IntArray, s: IntArray, alt: IntArray?, a: DoubleArray, n: Int, lagen: Int, deck: Double, glut: Boolean, licht: Double, hl: Double) {
            laden(0, s); if (alt != null) laden(1, alt); eins("n", n); eins("lagen", lagen); eins("ueber", if (alt != null) 1 else 0); eins("glut", if (glut) 1 else 0); komma("deck", deck); komma("licht", licht); komma("hl", hl)
            for (t in 0..1) { for (k in 0 until n * lagen) for (j in 0..2) werte.setAtIndex(ValueLayout.JAVA_FLOAT, k * 3L + j, (a[k * 6 + t * 3 + j] / 65536).toFloat()); g("glUniform3fv", null, I, I, P)(ort(if (t == 0) "pu" else "pv"), n * lagen, werte) }
            g("glDrawArrays", null, I, I, I)(4, 0, 3); g("glReadPixels", null, I, I, I, I, I, I, P)(0, 0, w, h, BGRA, ACHT, roh); pruefe(); MemorySegment.copy(roh, I, 0, ziel, 0, w * h) }
        override fun close() { if (offen) { offen = false; synchronized(Gl) { tor.zu() } } else synchronized(Gl) { tor.zu() }; runCatching { ar.close() } }
    }

    private var geprueft = false; private var geht = false; @Volatile var name = ""; private set; @Volatile var grund = ""; private set
    private val marke get() = File(Orte.daten, "gl-versuch.txt")
    /** null = der Prozessor malt. Beim ersten Mal wird verglichen, ob die Karte dasselbe malt und schneller ist */
    fun fuer(w: Int, h: Int): Flaeche? { if (!Karte.an || !bereit() || w > 8192 || h > 8192) return null; return try { Flaeche(w, h) } catch (e: Throwable) { aus(e); null } }
    @Synchronized fun bereit(): Boolean { if (geprueft) return geht; geprueft = true
        // Ein kaputter Treiber kann das ganze Programm mitreißen; dann bleibt die Marke liegen und Piks versucht es nicht noch einmal
        if (marke.exists()) { grund = "Beim Ausprobieren ist der Grafiktreiber abgestürzt."; protokoll("Effekte auf der Karte: aus, letzter Versuch brach ab"); return false }
        try { marke.writeText(Updater.version); val (n, wort) = FilmBau.glProbe(); name = n; geht = wort.isEmpty(); grund = wort; protokoll("Effekte auf der Karte: $n, ${wort.ifEmpty { "geht" }}") } catch (e: Throwable) { grund = "Diese Grafikkarte kann die Effekte nicht rechnen."; protokoll("Effekte auf der Karte", e) } finally { marke.delete() }
        return geht }
    fun aus(e: Throwable) { protokoll("Effekte auf der Karte ausgefallen", e); synchronized(this) { geht = false; grund = "Die Karte ist beim Malen ausgestiegen. Bis zum Neustart malt der Prozessor." } }
    /** Für den Bauplatz: Die nachgebaute Karte muss geladen sein, bevor Javas Schrift die von Windows holt */
    internal fun vorladen() { runCatching { lib("opengl32") } }
    internal fun neu() = synchronized(this) { geprueft = false; geht = false; grund = ""; name = "" }
}
