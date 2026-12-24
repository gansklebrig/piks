package de.gansklebrig.piks

/**
 * Tempo-Rampe: Das Stück wird weich langsamer oder schneller. Gerechnet wird in Anteilen der Filmlänge (0..1);
 * [punkt] ist die Stelle, an der es kippt (im Takt ein Schlag). Reine Rechnung ohne Android-Klassen.
 */
class Rampe(val art: Int, val punkt: Double) {
    private val weg = DoubleArray(N + 1)
    init { for (i in 0 until N) weg[i + 1] = weg[i] + (tempo(i / N.toDouble()) + 4 * tempo((i + .5) / N) + tempo((i + 1) / N.toDouble())) / 6 / N }
    /** Durchschnittliches Tempo: so viel Video steckt in einer Sekunde Film */
    val mittel get() = weg[N]
    /** Tempo an der Stelle [p] des Films */
    fun tempo(p: Double): Double = when (art) {
        MITTE -> { val d = Math.abs(p - punkt); SCHNELL + (LANGSAM - SCHNELL) * (1 - weich((d - .10) / .20)) }
        HINEIN -> SCHNELL + (LANGSAM - SCHNELL) * weich((p - punkt + .12) / .24)
        else -> LANGSAM + (SCHNELL - LANGSAM) * weich((p - punkt + .12) / .24)
    }
    /** Wie viel Video ist bis [p] vorbeigelaufen? (in Filmlängen) */
    fun video(p: Double): Double { val x = p.coerceIn(0.0, 1.0) * N; val i = minOf(N - 1, x.toInt()); return weg[i] + (weg[i + 1] - weg[i]) * (x - i) }
    /** Umkehrung von [video]: wann im Film ist die Videostelle [v] zu sehen? */
    fun film(v: Double): Double {
        if (v <= 0) return v / tempo(0.0); if (v >= mittel) return 1 + (v - mittel) / tempo(1.0)
        var a = 0; var b = N; while (b - a > 1) { val m = (a + b) / 2; if (weg[m] <= v) a = m else b = m }
        return (a + (v - weg[a]) / (weg[b] - weg[a])) / N
    }
    companion object {
        const val MITTE = 1; const val HINEIN = 2; const val HERAUS = 3; const val SCHNELL = 1.8; const val LANGSAM = .35; private const val N = 512
        private fun weich(x: Double): Double { val t = x.coerceIn(0.0, 1.0); return t * t * (3 - 2 * t) }
        /** Kippstelle für ein Stück von [schlaege] Schlägen: der Schlag, der der Mitte am nächsten liegt; ohne Takt genau die Mitte */
        fun punkt(schlaege: Int) = if (schlaege < 2) .5 else (schlaege / 2) / schlaege.toDouble()
    }
}
