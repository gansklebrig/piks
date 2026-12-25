package de.gansklebrig.piks

/**
 * Übergänge und Effekte als reine Rechnung: Wie liegt das Bild zu einem Zeitpunkt, wie stark ist es verwischt, wie hell? Ohne Android-Klassen;
 * Vorschau ([FilmSeite]) und fertiger Film ([FilmBau]) fragen dieselbe Stelle. Der Schnitt selbst liegt immer genau auf seiner Zeit,
 * die Bewegung läuft davor hinaus und danach aus.
 */
class Lage(@JvmField var zoom: Double = 1.0, @JvmField var x: Double = 0.0, @JvmField var y: Double = 0.0, @JvmField var winkel: Double = 0.0) {
    /** Bewegung während der Belichtung eines Bilds – daraus wird die Unschärfe */
    @JvmField var wZoom = 0.0; @JvmField var wX = 0.0; @JvmField var wY = 0.0; @JvmField var wWinkel = 0.0
    @JvmField var weiss = 0.0; @JvmField var hell = 1.0; @JvmField var farbe = 0.0
    /** Anteil des neuen Stücks beim Überblenden (1 = ganz da) und ob nach Helligkeit geblendet wird */
    @JvmField var deck = 1.0; @JvmField var glut = false
    val ruhig get() = zoom == 1.0 && x == 0.0 && y == 0.0 && winkel == 0.0 && weiss == 0.0 && farbe == 0.0
}
object Wirkung {
    const val HART = 0; const val WEICH = 1; const val ZOOM = 2; const val WISCH = 3; const val DREH = 4; const val BLITZ = 5; const val DUNKEL = 6; const val GLUT = 7
    val NAMEN = listOf("Hart", "Weich", "Zoom", "Wischen", "Drehen", "Blitz", "Über Schwarz", "Glut")
    const val STOSS = 1; const val LICHT = 2; const val WACKELN = 4; const val STAND = 8
    val EFFEKTE = listOf(STOSS to "Zoom-Stoß", LICHT to "Aufblitzen", WACKELN to "Wackeln", STAND to "Standbild")
    /** Wann wirken sie? */
    const val AM_SCHNITT = 0; const val JE_TAKT = 1; const val JE_SCHLAG = 2
    /** Öfter als etwa zweimal je Sekunde blitzt nichts: schnelleres Flackern kann Anfälle auslösen */
    const val BLITZ_PAUSE = .45
    private const val BELICHTUNG = 1 / 48.0

    /** So lange läuft der Übergang vor bzw. nach dem Schnitt (s); in kurzen Stücken entsprechend kürzer */
    fun hinaus(art: Int, lang: Double) = when (art) { ZOOM, WISCH, DREH -> minOf(.20, lang * .3); DUNKEL -> minOf(.28, lang * .35); else -> 0.0 }
    fun hinein(art: Int, lang: Double, takt: Boolean) = when (art) { WEICH -> minOf(if (takt) .16 else .45, lang * .6); GLUT -> minOf(.55, lang * .6); ZOOM, WISCH, DREH -> minOf(.34, lang * .45); BLITZ -> minOf(.32, lang * .6); DUNKEL -> minOf(.32, lang * .4); else -> 0.0 }

    /** Beschreibung eines Stücks. [ein]/[aus] = Übergang an seinem Anfang/Ende, [treffer] = Zeiten ab Stückanfang (s), an denen die Effekte wirken; [nr] bestimmt nur die Richtung */
    class Stueck(val lang: Double, val ein: Int, val aus: Int, val nr: Int, val takt: Boolean, val fx: Int = 0, val kraft: Double = .6, val treffer: DoubleArray = DoubleArray(0), val drop: Boolean = false) {
        internal val blitze: DoubleArray by lazy { val l = ArrayList<Double>(); for (z in treffer) if (l.isEmpty() || z - l.last() >= BLITZ_PAUSE) l += z; l.toDoubleArray() }
    }
    private fun raus3(p: Double) = p * p * p                       // beschleunigt
    private fun rein3(p: Double) = (1 - p) * (1 - p) * (1 - p)      // läuft weich aus, 1 → 0
    /** Nur die Lage, ohne Unschärfe */
    private fun lage(s: Stueck, t: Double, o: Lage) {
        o.zoom = 1.0; o.x = 0.0; o.y = 0.0; o.winkel = 0.0; val ri = if (s.nr % 2 == 0) 1 else -1; val ra = -ri
        val dh = hinein(s.ein, s.lang, s.takt); if (dh > 0 && t < dh) { val r = rein3((t / dh).coerceIn(0.0, 1.0)); when (s.ein) { ZOOM -> o.zoom *= 1 - .42 * r; WISCH -> o.x += ri * .75 * r; DREH -> { o.winkel -= ri * .85 * r; o.zoom *= 1 + .35 * r } } }
        val da = hinaus(s.aus, s.lang); if (da > 0 && t > s.lang - da) { val r = raus3(((t - s.lang + da) / da).coerceIn(0.0, 1.0)); when (s.aus) { ZOOM -> o.zoom *= 1 + .85 * r; WISCH -> o.x -= ra * .55 * r; DREH -> { o.winkel += ra * .6 * r; o.zoom *= 1 + .3 * r } } }
        if (s.fx and (STOSS or WACKELN) != 0) for ((i, z) in s.treffer.withIndex()) { val d = t - z; if (d < 0 || d > .8) continue; val g = s.kraft * if (s.drop && i == 0) 1.7 else 1.0
            if (s.fx and STOSS != 0) o.zoom *= 1 + .16 * g * Math.exp(-d / .10)
            if (s.fx and WACKELN != 0) { val a = g * Math.exp(-d / .15); o.x += .028 * a * Math.sin(2 * Math.PI * 9.5 * d + 1.1 + i); o.y += .024 * a * Math.cos(2 * Math.PI * 8.1 * d + i * 2.3); o.winkel += .016 * a * Math.sin(2 * Math.PI * 7.0 * d + i); o.zoom *= 1 + .035 * a } }
    }
    /** Alles für den Zeitpunkt [t] (s ab Stückanfang). [o] und [h] werden wiederverwendet. */
    fun bei(s: Stueck, t: Double, o: Lage = Lage(), h: Lage = Lage()): Lage {
        lage(s, t, o); o.weiss = 0.0; o.hell = 1.0; o.farbe = 0.0; o.deck = 1.0; o.glut = false
        // Unschärfe = Weg seit dem Öffnen des Verschlusses. Ein Stoß auf dem Schlag fängt scharf an.
        val v = t - BELICHTUNG; val sprung = v < 0 || s.treffer.any { it > v && it <= t }; if (sprung) { o.wZoom = 0.0; o.wX = 0.0; o.wY = 0.0; o.wWinkel = 0.0; if (v < 0 && s.ein in ZOOM..DREH) { lage(s, t + BELICHTUNG, h); o.wZoom = h.zoom - o.zoom; o.wX = h.x - o.x; o.wY = h.y - o.y; o.wWinkel = h.winkel - o.winkel } }
        else { lage(s, v, h); o.wZoom = o.zoom - h.zoom; o.wX = o.x - h.x; o.wY = o.y - h.y; o.wWinkel = o.winkel - h.winkel }
        val dh = hinein(s.ein, s.lang, s.takt); if (dh > 0 && t < dh) { val p = (t / dh).coerceIn(0.0, 1.0); when (s.ein) { WEICH -> o.deck = p * p * (3 - 2 * p); GLUT -> { o.deck = p; o.glut = true }; BLITZ -> o.weiss = .92 * (1 - p) * (1 - p); DUNKEL -> o.hell *= p * p * (3 - 2 * p) } }
        val da = hinaus(s.aus, s.lang); if (da > 0 && t > s.lang - da && s.aus == DUNKEL) { val p = ((s.lang - t) / da).coerceIn(0.0, 1.0); o.hell *= p * p * (3 - 2 * p) }
        if (s.fx and LICHT != 0) for ((i, z) in s.blitze.withIndex()) { val d = t - z; if (d in 0.0..0.6) o.weiss = maxOf(o.weiss, .6 * s.kraft * (if (s.drop && i == 0) 1.4 else 1.0) * Math.exp(-d / .075)) }
        if (s.fx and WACKELN != 0) for (z in s.treffer) { val d = t - z; if (d in 0.0..0.5) o.farbe = maxOf(o.farbe, .010 * s.kraft * Math.exp(-d / .10)) }
        o.weiss = o.weiss.coerceIn(0.0, 1.0); return o
    }
    /** So lange (s) steht das Bild am Ende still, wenn „Standbild“ gewählt ist: der letzte Schlag, ohne Takt eine halbe Sekunde */
    fun stand(fx: Int, lang: Double, schlag: Double) = if (fx and STAND == 0) 0.0 else minOf(if (schlag > 0) maxOf(schlag, .3).coerceAtMost(.9) else .5, lang * .45)
}
