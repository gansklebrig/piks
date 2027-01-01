package de.gansklebrig.piks

/** Bringt einen Film auf die Länge seiner Musik. Dieselbe Rechnung wie am PC (`Plan.strecken`), dort mit Tests für alle Arten. */
object Strecken {
    const val VON_SELBST = 0; const val TEMPO = 1; const val WIEDERHOLEN = 2
    /** Bringt den Film auf die Länge der Musik. [ganz] = ab dem Anfang des Lieds, sonst ab der gewählten Stelle. [bis] > 0: nur so lang (ms im Film), etwa weil die Musik gekürzt ist; dann geht es auch ohne Filmmusik, nur mit der Tonleiste. Gesperrte Stücke behalten ihre Länge. */
    fun strecken(p: FilmPlan, art: Int, ganz: Boolean, bis: Long = 0) = with(p) { val l = clips
        val mu = musik?.takeIf { tonVideo == null }; if (mu == null && bis <= 0) throw Arbeit.Grund("Wähle zuerst ein Lied."); if (l.isEmpty()) throw Arbeit.Grund("Im Film ist noch nichts."); ziel = bis
        // Endete die Musik vor dem Film, endet der Film jetzt mit ihr
        if (bis > 0) l.indexOfLast { it.haupt > .005f }.let { i -> if (i >= 0) for (k in i + 1 until l.size) l[k].haupt = l[i].haupt }
        // Was gerade zu sehen ist, wird zur Grundlage; Rampen werden gleichmäßig, sobald sich das Tempo ändern muss
        val g0 = grenzen(); val alt = l.indices.map { i -> l[i].kopie().also { k -> val q = quelle(i); if (k.video) { k.von = q.first; k.bis = q.second } else k.bis = (g0[i + 1] - g0[i]) / 1000 } }; val lang0 = LongArray(l.size) { (g0[it + 1] - g0[it]) / 1000 }
        if (!getaktet) { if (ganz) musikAb = 0; l.clear(); l += strecke(alt, lang0, if (bis > 0) bis else mu!!.dauer - musikAb, art, 1.0) { k, n -> if (!k.video) k.bis = n }; return@with }
        val t = takt!!; val per = 60000 / t.bpm; val e0 = if (ganz) t.naechster(0.0).let { x -> var i = x; while (t.zeit(i) < -1e-6) i++; i } else erster; var ende = e0 + 1; val schluss = musik!!.dauer / 1000.0; val grenze = if (bis > 0) minOf(schluss, t.zeit(e0) + bis / 1000.0) else schluss; while (t.zeit(ende + 1) <= grenze + .02) ende++
        val tun = { k: Clip, n: Long -> k.schlaege = n.toInt() }; val d = dropStueck; val db = if (d > 0) t.naechster(drop / 1000) else -1
        if (d > 0 && db > e0 && db < ende && art != WIEDERHOLEN) { val vorn = strecke(alt.subList(0, d), lang0.copyOfRange(0, d), (db - e0).toLong(), art, per, tun); val hinten = strecke(alt.subList(d, alt.size), lang0.copyOfRange(d, alt.size), (ende - db).toLong(), art, per, tun); l.clear(); l += vorn; l += hinten; l.forEachIndexed { i, k -> k.drop = i == vorn.size } }
        else { l.clear(); l += strecke(alt, lang0, (ende - e0).toLong(), art, per, tun); l.forEach { it.drop = false }; drop = -1.0; musikAb = Math.round(t.zeit(e0) * 1000) }
    }
    /** [ziel] in Einheiten zu je [per] ms. [setz] trägt die neue Länge ein. */
    private fun strecke(alt: List<Clip>, lang: LongArray, ziel: Long, art: Int, per: Double, setz: (Clip, Long) -> Unit): List<Clip> {
        if (ziel < 1) throw Arbeit.Grund("Dahinter ist keine Musik mehr."); val n = alt.size; val zielMs = ziel * per; val langsamst = if (art == VON_SELBST) .5 else .25
        // Bis wohin darf ein Stück wachsen? Höchstens bis dorthin, wo ein anderes Stück derselben Aufnahme anfängt, sonst sähe man dasselbe doppelt
        val von = LongArray(n); val bis = LongArray(n); for (i in 0 until n) { val k = alt[i]; von[i] = k.von; bis[i] = k.bis; if (k.video && art == VON_SELBST && !k.fest) { val andere = alt.filter { it !== k && it.m.id == k.m.id }; if (andere.none { it.von < k.bis && it.bis > k.von }) { von[i] = andere.filter { it.bis <= k.von }.maxOfOrNull { a -> (a.bis + k.von) / 2 } ?: 0; bis[i] = andere.filter { it.von >= k.bis }.minOfOrNull { a -> (a.von + k.bis) / 2 } ?: k.m.dauer } } }
        fun hoechst(i: Int, tempo: Double): Double = if (alt[i].fest) lang[i].toDouble() else if (!alt[i].video) maxOf(lang[i].toDouble(), if (art == TEMPO) lang[i] * 4.0 else 10_000.0) else (bis[i] - von[i]) / tempo
        val fassung = alt.indices.sumOf { hoechst(it, langsamst) }
        val runden = if (art == WIEDERHOLEN) Math.ceil(zielMs / maxOf(1L, lang.sum())).toInt() else Math.ceil(zielMs / fassung - 1e-6).toInt(); val mal = runden.coerceIn(1, maxOf(1, FilmSeite.MAX / n)); if (runden > mal) throw Arbeit.Grund("So viele Wiederholungen gehen nicht. Nimm mehr oder längere Aufnahmen dazu.")
        val m = minOf(n.toLong() * mal, ziel).toInt(); val o = (0 until m).map { alt[it % n].kopie().also { k -> if (it >= n) { k.fest = false; k.titel = null } } }
        if (art == WIEDERHOLEN) { val roh = LongArray(m) { maxOf(1L, Math.round(lang[it % n] / per)) }; var da = 0L; val r = ArrayList<Clip>(); for (i in 0 until m) { if (da >= ziel) break; val s = minOf(roh[i], ziel - da); da += s; r += o[i].also { k -> setz(k, s); if (k.video && s < roh[i]) k.bis = maxOf(k.von + 100, k.von + ((k.bis - k.von) * s / roh[i])) } }
            var i = 0; while (da < ziel && r.size < FilmSeite.MAX) { val s = minOf(roh[i % m], ziel - da); da += s; r += o[i % m].kopie().also { k -> setz(k, s); if (k.video && s < roh[i % m]) k.bis = maxOf(k.von + 100, k.von + ((k.bis - k.von) * s / roh[i % m])) }; i++ }; return r }
        val fest = (0 until m).filter { it < n && alt[it].fest }; val frei = (0 until m) - fest.toSet(); val festSumme = fest.sumOf { maxOf(1L, Math.round(lang[it] / per)) }; val neu = LongArray(m) { maxOf(1L, Math.round(lang[it % n] / per)) }
        if (frei.isEmpty() || ziel - festSumme < frei.size) throw Arbeit.Grund("Mit den gesperrten Stücken geht das nicht auf. Entsperre welche und versuch es noch einmal.")
        // Erst mehr von jeder Aufnahme zeigen; reicht das nicht, laufen alle entsprechend langsamer
        val normal = LongArray(frei.size) { val i = frei[it] % n; maxOf(1L, Math.ceil(hoechst(i, if (art == TEMPO) .25 else alt[i].mittel(0)) / per - 1e-6).toLong().coerceAtLeast(1)) }; val gew = DoubleArray(frei.size) { lang[frei[it] % n].toDouble() }; var v = Laengen.verteilen(gew, normal, ziel - festSumme)
        if (v.sum() < ziel - festSumme) v = Laengen.verteilen(DoubleArray(frei.size) { normal[it].toDouble() }, LongArray(frei.size) { val i = frei[it] % n; maxOf(1L, Math.ceil(hoechst(i, .25) / per).toLong()) }, ziel - festSumme)
        frei.forEachIndexed { j, i -> neu[i] = v[j] }
        for (i in 0 until m) { val k = o[i]; val ms = neu[i] * per; setz(k, neu[i]); if (!k.video || (i < n && k.fest)) continue; val a = von[i % n]; val b = bis[i % n]
            if (art == TEMPO) { k.tempo = ((b - a) / ms).toFloat().coerceIn(.25f, 4f); k.rampe = 0 }
            val brauch = ms * k.mittel(if (per == 1.0) 0 else k.schlaege); if (brauch <= b - a + 1) { k.von = k.von.coerceIn(a, maxOf(a, b - brauch.toLong())); k.bis = k.von + brauch.toLong() } else { k.von = a; k.bis = b; k.rampe = 0; k.tempo = ((b - a) / ms).toFloat().coerceIn(.25f, 4f) } }
        return o
    }
}
