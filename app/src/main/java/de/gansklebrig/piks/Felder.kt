package de.gansklebrig.piks

/** Anordnungen für das geteilte Bild. Reine Rechnung ohne Android-Klassen; Anteile 0..1 als links, oben, rechts, unten. */
object Felder {
    const val FENSTER = 0
    /** Name und Zahl der Felder; die Nummer steht in Entwürfen, also nur hinten ergänzen */
    val ARTEN = listOf("Kleines Fenster" to 2, "2 nebeneinander" to 2, "2 übereinander" to 2, "1 großes, 2 kleine" to 3, "3 Streifen" to 3, "4 Felder" to 4, "4 Streifen" to 4)
    fun zahl(art: Int) = ARTEN[art].second
    fun anteile(art: Int, quer: Boolean): List<FloatArray> { fun f(vararg v: Float) = v
        fun streifen(n: Int) = (0 until n).map { val a = it / n.toFloat(); val b = (it + 1) / n.toFloat(); if (quer) f(a, 0f, b, 1f) else f(0f, a, 1f, b) }
        return when (art) { 1 -> listOf(f(0f, 0f, .5f, 1f), f(.5f, 0f, 1f, 1f)); 2 -> listOf(f(0f, 0f, 1f, .5f), f(0f, .5f, 1f, 1f))
            3 -> if (quer) listOf(f(0f, 0f, 2 / 3f, 1f), f(2 / 3f, 0f, 1f, .5f), f(2 / 3f, .5f, 1f, 1f)) else listOf(f(0f, 0f, 1f, 2 / 3f), f(0f, 2 / 3f, .5f, 1f), f(.5f, 2 / 3f, 1f, 1f))
            4 -> streifen(3); 5 -> listOf(f(0f, 0f, .5f, .5f), f(.5f, 0f, 1f, .5f), f(0f, .5f, .5f, 1f), f(.5f, .5f, 1f, 1f)); 6 -> streifen(4)
            else -> listOf(f(0f, 0f, 1f, 1f)) } }
    /** In Bildpunkten (links, oben, Breite, Höhe), mit [luecke] zwischen den Feldern; alles gerade Zahlen */
    fun punkte(art: Int, w: Int, h: Int, luecke: Int): List<IntArray> { val g = luecke / 2 * 2
        return anteile(art, w >= h).map { a -> fun k(x: Float, ganz: Int, anfang: Boolean): Int { val p = Math.round(x * ganz); return (if (x <= .001f || x >= .999f) p else if (anfang) p + g / 2 else p - g / 2) / 2 * 2 }
            val l = k(a[0], w, true); val o = k(a[1], h, true); intArrayOf(l, o, k(a[2], w, false) - l, k(a[3], h, false) - o) } }
    /** Kleines Fenster: Mitte [x]/[y] und Breite [b] als Anteil am Bild, [v] = Breite durch Höhe. Bleibt immer ganz im Bild. */
    fun fenster(w: Int, h: Int, x: Float, y: Float, b: Float, v: Float): IntArray { val rand = minOf(w, h) / 40; val flaeche = Math.sqrt((w.toDouble() * h)) * b; var fb = flaeche * Math.sqrt(v.toDouble()); var fh = fb / v; val s = minOf(1.0, (w - 2.0 * rand) / fb, (h - 2.0 * rand) / fh); fb *= s; fh *= s
        val ib = maxOf(2, (fb / 2).toInt() * 2); val ih = maxOf(2, (fh / 2).toInt() * 2); val l = (x * w - ib / 2.0).coerceIn(rand.toDouble(), maxOf(rand.toDouble(), (w - rand - ib).toDouble())); val o = (y * h - ih / 2.0).coerceIn(rand.toDouble(), maxOf(rand.toDouble(), (h - rand - ih).toDouble())); return intArrayOf(l.toInt() / 2 * 2, o.toInt() / 2 * 2, ib, ih) }
}
