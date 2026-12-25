package de.gansklebrig.piks

/**
 * Welcher Teil eines Lieds ist wann unter dem Video zu hören? Reine Rechnung ohne Android-Klassen, eine Quelle für Vorschau, Anzeige und fertige Datei.
 * Alles in ms: [lied] Länge des Lieds, [video] Länge des Videos, [ab] erster Ton im Lied, [ein] Einsatz im Video, [lang] gewünschte Länge (0 = so lang wie möglich),
 * [auf]/[zu] Ein- und Ausblenden, [nochmal] = der Teil fängt von vorn an, bis das Video zu Ende ist.
 */
class Stelle(val lied: Long, val video: Long, val ab: Long, val ein: Long, lang: Long, private val auf: Long, private val zu: Long, nochmal: Boolean) {
    /** So lang könnte das Stück aus dem Lied höchstens sein */
    val platz = maxOf(0L, video - ein)
    val hoechstens = maxOf(1L, minOf(platz, lied - ab))
    /** So lang ist es wirklich */
    val teil = if (lang <= 0) hoechstens else lang.coerceIn(1, hoechstens)
    val wieder = nochmal && teil >= KURZ && ein + teil < video
    /** Wann im Video die Musik zu Ende ist */
    val ende = if (wieder) video else ein + teil
    /** Stelle im Lied zur Videozeit [im], -1 = keine Musik */
    fun im(im: Long): Long = if (im < ein || im >= ende) -1 else ab + if (wieder) (im - ein) % teil else im - ein
    /** 0..1: Ein- und Ausblenden. Ist zu wenig Platz für beides, teilen sie sich den Weg. */
    fun blende(im: Double): Float { val l = (ende - ein).toDouble(); if (im < ein || im > ende || l <= 0) return 0f; val k = if (auf + zu > l) l / (auf + zu) else 1.0
        val a = if (auf <= 0) 1.0 else ((im - ein) / (auf * k)).coerceIn(0.0, 1.0); val z = if (zu <= 0) 1.0 else ((ende - im) / (zu * k)).coerceIn(0.0, 1.0); return (a * z).toFloat() }
    companion object {
        /** Kürzer darf ein Stück nicht sein */
        const val KURZ = 500L
        /** Wo geht das Lied am stärksten los? [voll] = Kraft je Messpunkt, [einsatz] = wo etwas Neues beginnt, [takt] Messpunkte je Sekunde. Gibt ms zurück. */
        fun staerkste(voll: FloatArray, einsatz: FloatArray, takt: Double, teil: Long): Long {
            val n = voll.size; if (n < 4) return 0; val s = DoubleArray(n + 1); for (i in 0 until n) s[i + 1] = s[i] + voll[i]
            fun m(a: Int, b: Int): Double { val x = a.coerceIn(0, n); val y = b.coerceIn(0, n); return if (y <= x) 0.0 else (s[y] - s[x]) / (y - x) }
            val nach = (minOf(8.0, maxOf(2.0, teil / 1000.0)) * takt).toInt(); val davor = (4 * takt).toInt(); val letzte = maxOf(0, n - (minOf(teil / 1000.0, n / takt) * takt).toInt()); var best = -1e18; var wo = 0; var i = 0; val schritt = maxOf(1, (takt / 10).toInt())
            while (i <= letzte) { val w = m(i, i + nach) - .6 * m(i - davor, i); if (w > best) { best = w; wo = i }; i += schritt }
            // genau auf den Anschlag rücken, der dort am deutlichsten ist
            val r = (takt * .3).toInt(); var h = -1f; var g = wo; for (k in maxOf(0, wo - r)..minOf(letzte, wo + r)) if (k < einsatz.size && einsatz[k] > h) { h = einsatz[k]; g = k }
            return maxOf(0L, Math.round(g / takt * 1000) - 10)
        }
    }
}
