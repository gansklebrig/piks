package de.gansklebrig.piks.pc

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Rechnet kleine neuronale Netze im TFLite-Format, ohne fremde Bibliothek. Alles läuft mit Kommazahlen, auch Netze mit gerundeten Gewichten.
 * Die Gewichte teilen sich alle; [Lauf] hält die Zwischenergebnisse, also je Faden einen eigenen.
 */
class Netz(daten: ByteArray) {
    private val b = ByteBuffer.wrap(daten).order(ByteOrder.LITTLE_ENDIAN)
    /** Eine Tabelle im FlatBuffer */
    private inner class T(val p: Int) { private val v = p - b.getInt(p); private fun o(f: Int): Int { val i = 4 + 2 * f; return if (i < b.getShort(v)) b.getShort(v + i).toInt() and 0xFFFF else 0 }
        fun da(f: Int) = o(f) != 0; fun byte(f: Int) = o(f).let { if (it == 0) 0 else b.get(p + it).toInt() }; fun int(f: Int, sonst: Int = 0) = o(f).let { if (it == 0) sonst else b.getInt(p + it) }
        private fun ziel(f: Int) = o(f).let { if (it == 0) -1 else p + it + b.getInt(p + it) }; fun tab(f: Int): T? = ziel(f).let { if (it < 0) null else T(it) }
        fun tabs(f: Int): List<T> { val z = ziel(f); return if (z < 0) emptyList() else (0 until b.getInt(z)).map { val q = z + 4 + it * 4; T(q + b.getInt(q)) } }
        fun ints(f: Int): IntArray { val z = ziel(f); return if (z < 0) IntArray(0) else IntArray(b.getInt(z)) { b.getInt(z + 4 + it * 4) } }; fun floats(f: Int): FloatArray { val z = ziel(f); return if (z < 0) FloatArray(0) else FloatArray(b.getInt(z)) { b.getFloat(z + 4 + it * 4) } }; fun longs(f: Int): LongArray { val z = ziel(f); return if (z < 0) LongArray(0) else LongArray(b.getInt(z)) { b.getLong(z + 4 + it * 8) } }
        /** Anfang und Länge eines Byte-Felds */ fun bytes(f: Int): Pair<Int, Int>? { val z = ziel(f); return if (z < 0) null else z + 4 to b.getInt(z) } }
    private class Wert(val form: IntArray, val fest: FloatArray?, /** Grenzen, die ein gerundetes Netz nicht überschreiten kann */ val unten: Float, val oben: Float, val ganz: IntArray?)
    private class Schritt(val art: Int, val ein: IntArray, val aus: Int, val o: IntArray, /** umsortierte Gewichte: Höhe, Breite, ein, aus */ val g: FloatArray?)
    private val werte: List<Wert>; private val schritte: List<Schritt>; private val ein: Int; private val aus: IntArray; private val zahl: Int
    init {
        val m = T(b.getInt(0)); val codes = m.tabs(1).map { max(it.byte(0), it.int(3)) }; val puffer = m.tabs(4); val s = m.tabs(2)[0]
        werte = s.tabs(0).map { t -> val form = t.ints(0); val art = t.byte(1); val q = t.tab(4); val sk = q?.floats(2) ?: FloatArray(0); val np = q?.longs(3) ?: LongArray(0); val achse = q?.int(6) ?: 0; val d = puffer[t.int(2)].bytes(0); val n = form.fold(1) { a, x -> a * x }; var fest: FloatArray? = null; var ganz: IntArray? = null
            if (d != null && d.second > 0) { val p = d.first; val je = form.drop(achse + 1).fold(1) { a, x -> a * x }; fun k(i: Int) = if (sk.size > 1) i / je % sk.size else 0
                if (art == 2 && sk.isEmpty()) ganz = IntArray(n) { b.getInt(p + it * 4) } else fest = when (art) { 0 -> FloatArray(n) { b.getFloat(p + it * 4) }; 1 -> FloatArray(n) { java.lang.Float.float16ToFloat(b.getShort(p + it * 2)) }; 2 -> FloatArray(n) { b.getInt(p + it * 4) * sk[k(it)] }; 3 -> FloatArray(n) { ((b.get(p + it).toInt() and 255) - np[k(it)]) * sk[k(it)] }; 9 -> FloatArray(n) { (b.get(p + it) - np[k(it)]) * sk[k(it)] }; else -> null } }
            val g = sk.size == 1 && d == null && (art == 3 || art == 9); val a = if (art == 9) -128 else 0; Wert(form, fest, if (g) (a - np[0]) * sk[0] else -Float.MAX_VALUE, if (g) (a + 255 - np[0]) * sk[0] else Float.MAX_VALUE, ganz) }.toMutableList()
        ein = s.ints(1)[0]; aus = s.ints(2); zahl = werte.size; val l = ArrayList<Schritt>(); val w = werte as MutableList<Wert>
        for (t in s.tabs(3)) { val art = codes[t.int(0)]; val e = t.ints(1); val a = t.ints(2)[0]; val o = t.tab(4)
            if (art == ENTPACKEN && w[e[0]].fest != null) { val x = w[e[0]]; w[a] = Wert(w[a].form, x.fest, x.unten, x.oben, null); continue }   // Gewichte, die nur kleiner gespeichert sind
            var g: FloatArray? = null; val opt = when (art) {
                FALTUNG -> { val f = w[e[1]].form; val q = w[e[1]].fest!!; val (na, hh, br, ne) = f.toList(); g = FloatArray(q.size); var i = 0; for (c in 0 until na) for (y in 0 until hh) for (x in 0 until br) for (k in 0 until ne) g[((y * br + x) * ne + k) * na + c] = q[i++]; intArrayOf(o!!.byte(0), o.int(2), o.int(1), o.byte(3)) }
                EINZELN -> intArrayOf(o!!.byte(0), o.int(2), o.int(1), o.byte(4), o.int(3)); MAXIMUM, MITTEL -> intArrayOf(o!!.byte(0), o.int(2), o.int(1), o.byte(5), o.int(4), o.int(3))
                PLUS, MAL, MINUS -> intArrayOf(o?.byte(0) ?: 0); KETTE -> intArrayOf(o!!.int(0), o.byte(1)); VOLL -> intArrayOf(o?.byte(0) ?: 0); GROESSER -> intArrayOf(o?.byte(2) ?: 0, o?.byte(3) ?: 0); else -> IntArray(0) }
            require(art in KENNT) { "Rechenschritt $art fehlt" }; l += Schritt(art, e, a, opt, g) }
        schritte = l
    }
    val form get() = werte[ein].form

    inner class Lauf { private val z = arrayOfNulls<FloatArray>(zahl); private fun raum(i: Int, n: Int) = z[i]?.takeIf { it.size == n } ?: FloatArray(n).also { z[i] = it }
        /** Rechnet ein Bild (Höhe mal Breite mal 3) durch. Die Felder im Ergebnis gelten bis zum nächsten Aufruf. */
        fun rechne(bild: FloatArray): List<FloatArray> { z[ein] = bild; for (s in schritte) tun(s); return aus.map { z[it] ?: werte[it].fest!! } }
        private fun w(i: Int) = werte[i].fest ?: z[i]!!
        private fun tun(s: Schritt) {
            val e = s.ein; val a = w(e[0]); val fe = werte[e[0]].form; val fa = werte[s.aus].form; val o = s.o
            when (s.art) {
                FALTUNG -> { val f = werte[e[1]].form; val x = raum(s.aus, fa[1] * fa[2] * fa[3]); falten(a, fe[1], fe[2], fe[3], s.g!!, f[1], f[2], if (e.size > 2 && e[2] >= 0) w(e[2]) else null, x, fa[1], fa[2], fa[3], o); grenze(x, o[3], s.aus) }
                EINZELN -> { val f = werte[e[1]].form; val x = raum(s.aus, fa[1] * fa[2] * fa[3]); einzeln(a, fe[1], fe[2], fe[3], w(e[1]), f[1], f[2], if (e.size > 2 && e[2] >= 0) w(e[2]) else null, x, fa[1], fa[2], fa[3], o); grenze(x, o[3], s.aus) }
                PLUS, MAL, MINUS -> { val y = w(e[1]); val gr = if (a.size >= y.size) a else y; val kl = if (a.size >= y.size) y else a; val n = if (gr === a) gr.size else gr.size; val x = raum(s.aus, n); val k = kl.size
                    if (k == n) when (s.art) { PLUS -> for (i in 0 until n) x[i] = a[i] + y[i]; MAL -> for (i in 0 until n) x[i] = a[i] * y[i]; else -> for (i in 0 until n) x[i] = a[i] - y[i] }
                    else { var p = 0; while (p < n) { when (s.art) { PLUS -> for (i in 0 until k) x[p + i] = gr[p + i] + kl[i]; MAL -> for (i in 0 until k) x[p + i] = gr[p + i] * kl[i]; else -> if (gr === a) for (i in 0 until k) x[p + i] = gr[p + i] - kl[i] else for (i in 0 until k) x[p + i] = kl[i] - gr[p + i] }; p += k } }
                    grenze(x, o[0], s.aus) }
                NUR_PLUS -> { val x = raum(s.aus, a.size); for (i in a.indices) x[i] = max(0f, a[i]) }; NUR_PLUS6 -> { val x = raum(s.aus, a.size); for (i in a.indices) x[i] = min(6f, max(0f, a[i])) }; BETRAG -> { val x = raum(s.aus, a.size); for (i in a.indices) x[i] = abs(a[i]) }
                MAXIMUM, MITTEL -> { val x = raum(s.aus, fa[1] * fa[2] * fa[3]); buendeln(a, fe[1], fe[2], fe[3], x, fa[1], fa[2], o, s.art == MAXIMUM); grenze(x, o[3], s.aus) }
                SCHNITT -> { val c = fe[3]; val x = raum(s.aus, c); x.fill(0f); val n = a.size / c; for (i in 0 until n) for (k in 0 until c) x[k] += a[i * c + k]; for (k in 0 until c) x[k] /= n.toFloat() }
                RAND -> { val r = werte[e[1]].ganz!!; val x = raum(s.aus, fa[1] * fa[2] * fa[3]); x.fill(0f); for (y in 0 until fe[1]) for (q in 0 until fe[2]) System.arraycopy(a, (y * fe[2] + q) * fe[3], x, ((y + r[2]) * fa[2] + q + r[4]) * fa[3] + r[6], fe[3]) }
                UMFORMEN, ENTPACKEN, RUNDEN -> z[s.aus] = a
                KETTE -> { val achse = if (o[0] < 0) o[0] + fa.size else o[0]; val x = raum(s.aus, e.sumOf { w(it).size }); val vorn = fa.take(achse).fold(1) { p, q -> p * q }; val je = x.size / vorn; var ab = 0; for (i in e) { val y = w(i); val n = y.size / vorn; for (v in 0 until vorn) System.arraycopy(y, v * n, x, v * je + ab, n); ab += n } }
                GROESSER -> { val hh = fa[1]; val br = fa[2]; val c = fa[3]; val x = raum(s.aus, hh * br * c); val gleich = o[0] != 0; val halb = o[1] != 0; val sy = if (gleich && hh > 1) (fe[1] - 1f) / (hh - 1) else fe[1].toFloat() / hh; val sx = if (gleich && br > 1) (fe[2] - 1f) / (br - 1) else fe[2].toFloat() / br
                    for (y in 0 until hh) { val fy = (if (halb) (y + .5f) * sy - .5f else y * sy).coerceIn(0f, fe[1] - 1f); val y0 = fy.toInt(); val y1 = min(y0 + 1, fe[1] - 1); val ty = fy - y0; for (q in 0 until br) { val fx = (if (halb) (q + .5f) * sx - .5f else q * sx).coerceIn(0f, fe[2] - 1f); val x0 = fx.toInt(); val x1 = min(x0 + 1, fe[2] - 1); val tx = fx - x0; val p = (y * br + q) * c; val a0 = (y0 * fe[2] + x0) * c; val a1 = (y0 * fe[2] + x1) * c; val b0 = (y1 * fe[2] + x0) * c; val b1 = (y1 * fe[2] + x1) * c
                        for (k in 0 until c) { val u = a[a0 + k] + (a[a1 + k] - a[a0 + k]) * tx; val v = a[b0 + k] + (a[b1 + k] - a[b0 + k]) * tx; x[p + k] = u + (v - u) * ty } } } }
                VOLL -> { val f = werte[e[1]].form; val g = w(e[1]); val c = f[0]; val n = f[1]; val x = raum(s.aus, c); val v = if (e.size > 2 && e[2] >= 0) w(e[2]) else null; for (k in 0 until c) { var q = v?.get(k) ?: 0f; for (i in 0 until n) q += a[i] * g[k * n + i]; x[k] = q }; grenze(x, o[0], s.aus) }
                WAHRSCHEINLICH -> { val x = raum(s.aus, a.size); val m = a.max(); var q = 0f; for (i in a.indices) { x[i] = exp(a[i] - m); q += x[i] }; for (i in a.indices) x[i] /= q }
            }
        }
        private fun grenze(x: FloatArray, akt: Int, nr: Int) { var u = werte[nr].unten; var o = werte[nr].oben; if (akt == 1) u = max(u, 0f) else if (akt == 3) { u = max(u, 0f); o = min(o, 6f) } else if (akt == 2) { u = max(u, -1f); o = min(o, 1f) }; if (u == -Float.MAX_VALUE && o == Float.MAX_VALUE) return; for (i in x.indices) x[i] = min(o, max(u, x[i])) }
    }
    private companion object {
        const val PLUS = 0; const val MITTEL = 1; const val KETTE = 2; const val FALTUNG = 3; const val EINZELN = 4; const val ENTPACKEN = 6; const val VOLL = 9; const val MAXIMUM = 17; const val MAL = 18; const val NUR_PLUS = 19; const val NUR_PLUS6 = 21; const val UMFORMEN = 22; const val GROESSER = 23; const val WAHRSCHEINLICH = 25; const val RAND = 34; const val SCHNITT = 40; const val MINUS = 41; const val BETRAG = 101; const val RUNDEN = 114
        val KENNT = setOf(PLUS, MITTEL, KETTE, FALTUNG, EINZELN, ENTPACKEN, VOLL, MAXIMUM, MAL, NUR_PLUS, NUR_PLUS6, UMFORMEN, GROESSER, WAHRSCHEINLICH, RAND, SCHNITT, MINUS, BETRAG, RUNDEN)
        /** Rand vorn, wenn das Ergebnis so groß wie die Eingabe bleiben soll */
        fun vorn(gleich: Boolean, n: Int, m: Int, k: Int, s: Int) = if (gleich) max(0, (m - 1) * s + k - n) / 2 else 0

        fun falten(a: FloatArray, h: Int, w: Int, ne: Int, g: FloatArray, kh: Int, kw: Int, v: FloatArray?, x: FloatArray, zh: Int, zw: Int, na: Int, o: IntArray) {
            val oben = vorn(o[0] == 0, h, zh, kh, o[1]); val links = vorn(o[0] == 0, w, zw, kw, o[2]); val s = FloatArray(na)
            for (y in 0 until zh) for (q in 0 until zw) { if (v != null) System.arraycopy(v, 0, s, 0, na) else s.fill(0f)
                for (ky in 0 until kh) { val yy = y * o[1] - oben + ky; if (yy < 0 || yy >= h) continue; for (kx in 0 until kw) { val xx = q * o[2] - links + kx; if (xx < 0 || xx >= w) continue; vier(a, (yy * w + xx) * ne, ne, g, (ky * kw + kx) * ne * na, s, na) } }
                System.arraycopy(s, 0, x, (y * zw + q) * na, na) }
        }
        /** Immer vier Eingänge auf einmal, damit der Rechner breit rechnen kann */
        fun vier(a: FloatArray, p: Int, ne: Int, g: FloatArray, gp: Int, s: FloatArray, na: Int) { var i = 0
            while (i + 3 < ne) { val a0 = a[p + i]; val a1 = a[p + i + 1]; val a2 = a[p + i + 2]; val a3 = a[p + i + 3]; if (a0 != 0f || a1 != 0f || a2 != 0f || a3 != 0f) { val g0 = gp + i * na; val g1 = g0 + na; val g2 = g1 + na; val g3 = g2 + na; for (c in 0 until na) s[c] += a0 * g[g0 + c] + a1 * g[g1 + c] + a2 * g[g2 + c] + a3 * g[g3 + c] }; i += 4 }
            while (i < ne) { val a0 = a[p + i]; if (a0 != 0f) { val g0 = gp + i * na; for (c in 0 until na) s[c] += a0 * g[g0 + c] }; i++ } }
        fun einzeln(a: FloatArray, h: Int, w: Int, ne: Int, g: FloatArray, kh: Int, kw: Int, v: FloatArray?, x: FloatArray, zh: Int, zw: Int, na: Int, o: IntArray) {
            val oben = vorn(o[0] == 0, h, zh, kh, o[1]); val links = vorn(o[0] == 0, w, zw, kw, o[2]); val mal = na / ne; val s = FloatArray(na)
            for (y in 0 until zh) for (q in 0 until zw) { if (v != null) System.arraycopy(v, 0, s, 0, na) else s.fill(0f)
                for (ky in 0 until kh) { val yy = y * o[1] - oben + ky; if (yy < 0 || yy >= h) continue; for (kx in 0 until kw) { val xx = q * o[2] - links + kx; if (xx < 0 || xx >= w) continue; val p = (yy * w + xx) * ne; val gp = (ky * kw + kx) * na; if (mal == 1) for (c in 0 until na) s[c] += a[p + c] * g[gp + c] else for (c in 0 until ne) for (m in 0 until mal) s[c * mal + m] += a[p + c] * g[gp + c * mal + m] } }
                System.arraycopy(s, 0, x, (y * zw + q) * na, na) }
        }
        fun buendeln(a: FloatArray, h: Int, w: Int, c: Int, x: FloatArray, zh: Int, zw: Int, o: IntArray, hoch: Boolean) { val oben = vorn(o[0] == 0, h, zh, o[4], o[1]); val links = vorn(o[0] == 0, w, zw, o[5], o[2]); val s = FloatArray(c)
            for (y in 0 until zh) for (q in 0 until zw) { s.fill(if (hoch) -Float.MAX_VALUE else 0f); var n = 0; for (ky in 0 until o[4]) { val yy = y * o[1] - oben + ky; if (yy < 0 || yy >= h) continue; for (kx in 0 until o[5]) { val xx = q * o[2] - links + kx; if (xx < 0 || xx >= w) continue; val p = (yy * w + xx) * c; n++; if (hoch) for (k in 0 until c) s[k] = max(s[k], a[p + k]) else for (k in 0 until c) s[k] += a[p + k] } }; val z = (y * zw + q) * c; for (k in 0 until c) x[z + k] = if (hoch) s[k] else s[k] / n } }
    }
}
