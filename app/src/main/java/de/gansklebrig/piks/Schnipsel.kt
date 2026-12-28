package de.gansklebrig.piks

// Reine Rechnung ohne Android, auch vom PC-Programm übersetzt

/** Ein Teil des Videos (ms); [an] = kommt in den Film */
class Teil(val von: Long, val bis: Long, val an: Boolean = true)

/** Die Teile eines Videos zwischen den Cuts. Reine Rechnung, lückenlos und in der Reihenfolge des Videos. */
class Schnipsel(var teile: List<Teil>) {
    val von get() = teile.first().von; val bis get() = teile.last().bis; val an get() = teile.filter { it.an }
    fun bei(ms: Long) = teile.indexOfFirst { ms < it.bis }.let { if (it < 0) teile.size - 1 else it }
    /** Cut bei [ms]; zu nah an einem anderen gibt es keinen */
    fun cut(ms: Long): Boolean { val i = bei(ms); val t = teile[i]; if (ms - t.von < MIN || t.bis - ms < MIN) return false; teile = teile.take(i) + Teil(t.von, ms, t.an) + Teil(ms, t.bis, t.an) + teile.drop(i + 1); return true }
    /** Nummer des Cuts nahe [ms] (zwischen Teil i-1 und i), sonst -1 */
    fun nah(ms: Long, spiel: Long) = (1 until teile.size).filter { Math.abs(teile[it].von - ms) <= spiel }.minByOrNull { Math.abs(teile[it].von - ms) } ?: -1
    fun cutWeg(i: Int) { val a = teile[i - 1]; val b = teile[i]; teile = teile.take(i - 1) + Teil(a.von, b.bis, a.an || b.an) + teile.drop(i + 1) }
    fun umschalten(i: Int) { teile = teile.mapIndexed { j, t -> if (j == i) Teil(t.von, t.bis, !t.an) else t } }
    companion object {
        const val MIN = 200L
        /** [n] Schnipsel von je [lang] ms aus [von]..[bis]: in jedem gleich großen Abschnitt die bewegteste Stelle. [zeiten]/[wert] = wie viel sich wann bewegt */
        fun auto(von: Long, bis: Long, n: Int, lang: Long, zeiten: LongArray, wert: FloatArray): Schnipsel {
            val l = ArrayList<Teil>(); val feld = (bis - von) / n.toDouble(); val b = minOf(lang, (feld * .8).toLong(), feld.toLong() - MIN - 1).coerceAtLeast(MIN); var p = von
            for (i in 0 until n) { val a = maxOf(p + if (l.isEmpty()) 0 else MIN, von + (feld * i).toLong()); val z = (von + feld * (i + 1)).toLong() - b; if (z < a) continue; var best = -1f; var wo = (a + z) / 2; var s = a
                while (s <= z) { var q = 0f; for (k in zeiten.indices) if (zeiten[k] in s until s + b) q += wert[k]; if (q > best * 1.02f) { best = q; wo = s }; s += maxOf(50L, (z - a) / 40) }
                if (wo - p < MIN) wo = if (l.isEmpty()) von else p + MIN; if (wo > p) l += Teil(p, wo, false); l += Teil(wo, wo + b); p = wo + b }
            if (bis - p >= MIN) l += Teil(p, bis, false) else if (l.isNotEmpty() && p < bis) { val t = l.removeAt(l.size - 1); l += Teil(t.von, bis, t.an) }
            return Schnipsel(l.ifEmpty { listOf(Teil(von, bis)) })
        }
    }
}
