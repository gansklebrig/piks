package de.gansklebrig.piks

/**
 * Zauberstab: schlägt aus einem kleinen Bild Licht- und Farbwerte vor und erkennt einen schiefen Horizont.
 * Vorsichtig eingestellt: Nachtaufnahmen bleiben dunkel, kräftige Farbstimmungen (Feuer, Abendrot) bleiben erhalten.
 * Reine Rechnung ohne Android-Klassen, damit sie sich am PC prüfen lässt.
 */
object Zauber {
    class Rat(val licht: FloatArray, val ton: FloatArray, val winkel: Float) {
        fun auf(f: Farbe) { for (i in licht.indices) f.licht[i] = licht[i]; for (i in ton.indices) f.ton[i] = ton[i] }
    }

    /** [px] 0xAARRGGBB, Zeile für Zeile; am besten um 200 Punkte lange Seite */
    fun rat(px: IntArray, w: Int, h: Int): Rat {
        val licht = FloatArray(6); val ton = FloatArray(4); if (px.isEmpty()) return Rat(licht, ton, 0f)
        val hist = IntArray(256); var sSumme = 0.0; var sZahl = 0; var nr = 0.0; var ng = 0.0; var nb = 0.0; var nz = 0
        for (p in px) { val r = p ushr 16 and 255; val g = p ushr 8 and 255; val b = p and 255; val l = (r * 54 + g * 183 + b * 19) shr 8; hist[l]++
            val mx = maxOf(r, g, b); val mn = minOf(r, g, b); val s = if (mx == 0) 0f else (mx - mn).toFloat() / mx
            if (l in 30..225) { sSumme += s; sZahl++ }
            if (s < .22f && l in 60..200) { nr += r; ng += g; nb += b; nz++ } }
        fun stelle(anteil: Float): Int { var n = 0; val ziel = (px.size * anteil).toInt(); for (i in 0..255) { n += hist[i]; if (n > ziel) return i }; return 255 }
        val lo = stelle(.005f) / 255f; val mi = stelle(.5f) / 255f; val hi = stelle(.995f) / 255f
        // Nur ein Stück des Wegs gehen: Nebel soll Nebel bleiben, Nacht soll Nacht bleiben
        val dunkel = mi < .16f
        if (hi < .95f) licht[4] = ((1 - hi / .97f) / .25f * .6f).coerceIn(0f, if (dunkel && hi > .55f) .15f else .4f) * 50
        licht[5] = -(lo / .2f * .6f).coerceIn(0f, if (dunkel) .1f else .35f) * 50
        if (!dunkel) { val f = Farbe(); f.licht[4] = licht[4]; f.licht[5] = licht[5]; val a = floatArrayOf(mi, mi, mi); f.rechne(a); val m2 = a[0]
            if (m2 > .03f && m2 < .97f) { val ziel = m2 + (.42f - m2) * (if (m2 < .25f) .2f else .4f); val e = Math.log(ziel.toDouble()) / Math.log(m2.toDouble()); licht[0] = (-(Math.log(e) / Math.log(2.0)) / 1.1 * 50).toFloat().coerceIn(-6f, 10f) } }
        licht[1] = if (hi - lo < .55f) 7f else 4f
        if (nz > px.size * .12) { val r = nr / nz; val g = ng / nz; val b = nb / nz
            if (b > 1 && r > 1) { val wa = (-(r / b - 1) * .75 * 50).toFloat().coerceIn(-6f, 6f); if (Math.abs(wa) >= 2f) ton[0] = wa
                val tg = ((g / ((r + b) / 2) - 1) * 1.5 * 50).toFloat().coerceIn(-5f, 5f); if (Math.abs(tg) >= 2f) ton[1] = tg } }
        val satt = if (sZahl == 0) 1.0 else sSumme / sZahl
        ton[3] = if (dunkel) 3f else if (satt < .18) 8f else if (satt < .3) 6f else if (satt < .45) 3f else 0f
        for (i in licht.indices) licht[i] = Math.round(licht[i]).toFloat(); for (i in ton.indices) ton[i] = Math.round(ton[i]).toFloat()
        return Rat(licht, ton, horizont(px, w, h))
    }

    /**
     * Um wie viel Grad (im Uhrzeigersinn) liegen die geraden Linien schief? 0 = nichts Sicheres gefunden.
     * Waagrechte und senkrechte Kanten zählen zusammen; nur ein deutlicher, schmaler Ausschlag zwischen 0,5° und 8° gilt.
     */
    fun horizont(px: IntArray, w: Int, h: Int): Float {
        if (w < 40 || h < 40) return 0f
        val g = IntArray(w * h) { val p = px[it]; ((p ushr 16 and 255) * 54 + (p ushr 8 and 255) * 183 + (p and 255) * 19) shr 8 }
        val n = 361; val hist = DoubleArray(n); var summe = 0.0
        for (y in 1 until h - 1) for (x in 1 until w - 1) { val i = y * w + x
            val gx = g[i - w + 1] + 2 * g[i + 1] + g[i + w + 1] - g[i - w - 1] - 2 * g[i - 1] - g[i + w - 1]; val gy = g[i + w - 1] + 2 * g[i + w] + g[i + w + 1] - g[i - w - 1] - 2 * g[i - w] - g[i - w + 1]
            val m = Math.sqrt((gx * gx + gy * gy).toDouble()); if (m < 110) continue
            var a = Math.toDegrees(Math.atan2(gx.toDouble(), -gy.toDouble())); a = ((a + 45) % 90 + 90) % 90 - 45   // Richtung der Linie, auf ±45° gefaltet
            val k = (a + 45) * 4; val k0 = Math.floor(k).toInt(); val f = k - k0; hist[k0.coerceIn(0, n - 1)] += m * (1 - f); hist[(k0 + 1).coerceIn(0, n - 1)] += m * f; summe += m }
        if (summe < w * h * 4.0) return 0f
        val glatt = DoubleArray(n) { i -> var s = 0.0; for (d in -2..2) s += hist[(i + d).coerceIn(0, n - 1)] * (3 - Math.abs(d)); s / 9 }
        var best = 0; for (i in 0 until n) if (glatt[i] > glatt[best]) best = i
        var um = 0.0; var sw = 0.0; for (i in maxOf(0, best - 5)..minOf(n - 1, best + 5)) { um += hist[i]; sw += hist[i] * (i / 4.0 - 45) }
        // die grobe Kantenmessung liegt bei kleinen Bildern knapp ein Zehntel zu niedrig (an gedrehten Testbildern gemessen)
        val winkel = (sw / um * 1.08).toFloat(); val anteil = um / summe
        return if (anteil < .2 || Math.abs(winkel) < .5f || Math.abs(winkel) > 8f) 0f else winkel
    }
}
