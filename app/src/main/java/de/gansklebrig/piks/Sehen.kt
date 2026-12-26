package de.gansklebrig.piks

/**
 * Misst an kleinen Bildern eines Videos, was wann passiert: Wie viel bewegt sich im Bild selbst, wie sehr wackelt die Kamera, wie scharf und wie hell ist es?
 * Reine Rechnung ohne Android-Klassen. Die Bilder kommen der Reihe nach in [bild], der Ton als Lautstärke je Zehntelsekunde in [fertig].
 */
class Sehen(private val w: Int, private val h: Int) {
    private val zeiten = ArrayList<Long>(); private val werte = ArrayList<FloatArray>(); private var alt: FloatArray? = null; private var altZeit = 0L; private var vx = 0f; private var vy = 0f; private var hatWeg = false
    /** [zeit] in ms; [grau] und [warm] (warmes, helles Licht) mit je einem Byte je Punkt */
    fun bild(zeit: Long, grau: ByteArray, warm: ByteArray) {
        val p = FloatArray(w * h) { (grau[it].toInt() and 255).toFloat() }; var s = 0f; var g = 0f; var li = 0f; for (v in p) s += v; val m = s / p.size
        for (y in 0 until h - 1) for (x in 0 until w - 1) { val i = y * w + x; g += Math.abs(p[i + 1] - p[i]) + Math.abs(p[i + w] - p[i]) }; for (b in warm) li += b.toInt() and 255
        val r = FloatArray(AutoSchnitt.SPALTEN); r[AutoSchnitt.ZEICHNUNG] = g / p.size; r[AutoSchnitt.LICHT] = li / 255f / p.size; r[AutoSchnitt.HELL] = m; for (i in p.indices) p[i] -= m   // ohne die mittlere Helligkeit, sonst sähe Flackern wie Bewegung aus
        val a = alt; val dt = (zeit - altZeit) / 100f
        if (a != null && dt in .2f..3f) { val b = weg(a, p); val nx = b[0] / dt / w; val ny = b[1] / dt / w; r[AutoSchnitt.BEWEGT] = b[2] / dt; if (hatWeg) r[AutoSchnitt.WACKELT] = Math.hypot((nx - vx).toDouble(), (ny - vy).toDouble()).toFloat(); vx = nx; vy = ny; hatWeg = true }
        else { r[AutoSchnitt.BEWEGT] = -1f; hatWeg = false }   // Lücke: hier ließ sich keine Bewegung messen
        alt = p; altZeit = zeit; zeiten += zeit; werte += r
    }
    /** Verschiebung der ganzen Szene von [a] nach [b] (Kamera) und was danach an Unterschied bleibt (eigene Bewegung) */
    private fun weg(a: FloatArray, b: FloatArray): FloatArray {
        fun rest(dx: Int, dy: Int, sprung: Int): Float { var s = 0f; var n = 0; val x0 = maxOf(0, -dx); val x1 = minOf(w, w - dx); var y = maxOf(0, -dy); val y1 = minOf(h, h - dy); while (y < y1) { val i = y * w; val k = (y + dy) * w + dx; var x = x0; while (x < x1) { s += Math.abs(a[i + x] - b[k + x]); n++; x += sprung }; y += sprung }; return if (n == 0) 1e9f else s / n }
        val null0 = rest(0, 0, 1); var bx = 0; var by = 0; var best = rest(0, 0, 2); val r = w / 9
        for (dy in -r..r step 2) for (dx in -r..r step 2) { val v = rest(dx, dy, 2) * (1 + .002f * (Math.abs(dx) + Math.abs(dy))); if (v < best) { best = v; bx = dx; by = dy } }
        var fein = 1e9f; val mx = bx; val my = by; for (dy in my - 1..my + 1) for (dx in mx - 1..mx + 1) { val v = rest(dx, dy, 1) * (1 + .002f * (Math.abs(dx) + Math.abs(dy))); if (v < fein) { fein = v; bx = dx; by = dy } }
        if (null0 <= fein * 1.02f) return floatArrayOf(0f, 0f, null0)
        fun halb(l: Float, m: Float, r: Float): Float { val d = l - 2 * m + r; return if (d > 1e-6f) ((l - r) / (2 * d)).coerceIn(-.5f, .5f) else 0f }
        val m = rest(bx, by, 1); return floatArrayOf(bx + halb(rest(bx - 1, by, 1), m, rest(bx + 1, by, 1)), by + halb(rest(bx, by - 1, 1), m, rest(bx, by + 1, 1)), m)
    }
    /** [ton] = Lautstärke je Zehntelsekunde ab [tonAb] ms, leer = kein Ton */
    fun fertig(ton: FloatArray = FloatArray(0), tonAb: Long = 0): Pair<LongArray, Array<FloatArray>> {
        // Lücken mit dem Nachbarn füllen, damit sie nicht als Stillstand gelten
        val b = AutoSchnitt.BEWEGT; for (i in werte.indices) if (werte[i][b] < 0) { val n = werte.drop(i + 1).take(1).firstOrNull { it[b] >= 0 } ?: werte.take(i).lastOrNull { it[b] >= 0 }; werte[i][b] = n?.get(b) ?: 0f; if (n != null) werte[i][AutoSchnitt.WACKELT] = n[AutoSchnitt.WACKELT] }
        // ein Ruck allein ist noch kein Wackeln: über eine halbe Sekunde gemittelt
        val wa = FloatArray(werte.size) { i -> var s = 0f; var n = 0; for (k in i - 2..i + 2) if (k in werte.indices && Math.abs(zeiten[k] - zeiten[i]) < 400) { s += werte[k][AutoSchnitt.WACKELT]; n++ }; s / n }; for (i in wa.indices) werte[i][AutoSchnitt.WACKELT] = wa[i]
        if (ton.isNotEmpty()) { val db = FloatArray(ton.size) { (20 * Math.log10(ton[it] + 1e-5)).toFloat() }; val so = db.sorted(); val leise = so[(so.size * .2).toInt()]; val laut = so[(so.size * .97).toInt().coerceAtMost(so.size - 1)]; val spanne = maxOf(9f, laut - leise)
            if (laut > -62) for (i in werte.indices) { val k = ((zeiten[i] - tonAb) / 100).toInt(); if (k !in db.indices) continue; var m = -200f; for (j in k - 1..k + 1) if (j in db.indices) m = maxOf(m, db[j]); werte[i][AutoSchnitt.LAUT] = ((m - leise) / spanne).coerceIn(0f, 1f)
                var vor = 0f; var n = 0; for (j in k - 8..k - 2) if (j in db.indices) { vor += db[j]; n++ }; if (n >= 3) werte[i][AutoSchnitt.EINSATZ] = ((m - vor / n - 5) / 14).coerceIn(0f, 1f) * werte[i][AutoSchnitt.LAUT] } }
        return zeiten.toLongArray() to werte.toTypedArray()
    }
    companion object {
        /** Welche Stellen ansehen? Kurzes ganz, Langes in Häppchen von [HAPPEN] ms ab je einem Schlüsselbild. Liefert Paare von, bis in ms. */
        fun plan(von: Long, bis: Long, schluessel: LongArray): List<LongArray> { val lang = bis - von; if (lang <= GANZ) return listOf(longArrayOf(von, bis)); val je = maxOf(HAPPEN.toDouble(), lang * HAPPEN / GANZ.toDouble()); val l = ArrayList<LongArray>(); var ab = von.toDouble()
            for (s in schluessel) { if (s >= bis) break; if (s < ab || s < von - 1500) continue; val e = minOf(bis, s + HAPPEN); val vor = l.lastOrNull(); if (vor != null && s <= vor[1] + 120) vor[1] = e else l += longArrayOf(s, e); ab = maxOf(ab + je, s + HAPPEN * .5) }
            return if (l.size < 8) emptyList() else l }
        const val GANZ = 30_000L; const val HAPPEN = 500L; /** Abstand der gemessenen Bilder (ms) */ const val ABSTAND = 95
    }
}
