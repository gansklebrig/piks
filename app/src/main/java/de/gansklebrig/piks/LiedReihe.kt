package de.gansklebrig.piks

/**
 * Mehrere Lieder hintereinander für einen Film. Reine JVM-Datei, auch das Windows-Programm nutzt sie: Sie rechnet nur, welcher Teil jedes Lieds zu hören ist und wo die Schläge liegen.
 * Gewechselt wird von einer Eins auf eine Eins, darum bleibt der Takt über alle Wechsel hinweg stehen. Leise Anfänge und ausklingende Enden fallen an den Wechseln weg.
 */
object LiedReihe {
    const val HOECHSTENS = 8; /** halbe Überblendung (s) */ const val HALB = .75
    class Lied(val dauer: Double, val h: Takt.Companion.Huelle, val takt: Takt?)
    /** Sekunden im jeweiligen Lied */
    class Teil(val von: Double, val bis: Double) { val lang get() = bis - von }
    class Plan(val teile: List<Teil>, val takt: Takt?) { val dauer get() = teile.sumOf { it.lang } }

    /** null = eines der Lieder ist dafür zu kurz */
    fun planen(l: List<Lied>): Plan? {
        val teile = l.mapIndexed { i, x -> val v = x.h.voll; val m = if (v.isEmpty()) 0.0 else v.average(); val r = x.h.takt
            // Halbsekunden-Mittel: Eine einzelne Pause zwischen zwei Schlägen ist noch kein Ende
            val f = maxOf(1, (r / 2).toInt()); fun laut(k: Int): Double { var s = 0.0; for (q in k until minOf(v.size, k + f)) s += v[q]; return s / f }
            var a = 0; while (a < v.size && v[a] < m * .02) a++; var e = v.size - f; while (e > a && laut(e) < m * .12) e -= f / 4 + 1; val anf = if (v.isEmpty() || a >= v.size) 0.0 else a / r; val end = if (v.isEmpty() || e <= a) x.dauer else minOf(x.dauer, (e + f) / r)
            val t = x.takt; val von = if (i == 0) 0.0 else if (t != null) { var k = t.naechsteEins(anf); if (t.zeit(k) < anf - .1) k += t.proTakt; maxOf(0.0, t.zeit(k)) } else anf
            val bis = if (i == l.size - 1) x.dauer else if (t != null) { var k = t.naechsteEins(minOf(end, x.dauer - HALB)); while (t.zeit(k) > x.dauer - HALB) k -= t.proTakt; t.zeit(k) } else minOf(end, x.dauer - HALB)
            Teil(von, bis) }
        if (teile.any { it.lang < 6 }) return null
        return Plan(teile, schlaege(l, teile))
    }
    /** Ein Raster über alle; ohne hörbaren Takt in einem Lied laufen dort gleichmäßige Schläge weiter */
    private fun schlaege(l: List<Lied>, teile: List<Teil>): Takt? {
        val erster = l.firstNotNullOfOrNull { it.takt } ?: return null; val p = erster.proTakt; val o = ArrayList<Double>(); var ab = 0.0; var eins = 0
        for (i in l.indices) { val t = l[i].takt; val e = teile[i]
            if (t != null) { var k = t.naechster(e.von); while (t.zeit(k) < e.von - .02) k++; if (i == 0) { var z = 0; while (!t.istEins(k + z)) z++; eins = z }; while (t.zeit(k) < e.bis - .1) o += ab + t.zeit(k++) - e.von }
            else { val n = maxOf(1, Math.round(e.lang / (60 / erster.bpm) / p).toInt()) * p; for (k in 0 until n) o += ab + e.lang * k / n }
            ab += e.lang }
        return if (o.size < 5) null else Takt(erster.bpm, o[0], o.toDoubleArray(), false, eins, p)
    }
}
