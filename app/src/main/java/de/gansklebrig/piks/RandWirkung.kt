package de.gansklebrig.piks

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Bewegung in den Rändern neben (oder über und unter) einem Stück, das nicht ins Format passt. Reine Rechnung für Handy und PC.
 * Für jeden Punkt der Randfläche sagt sie, woher das Bild kommt und wie viel Licht dazukommt. Der Punkt: [a] quer, 0 an der Bildkante bis 1 außen; [l] längs, 0 oben/links bis 1.
 * [GLSL] ist dieselbe Rechnung für die Grafikkarte (Handy und Vorschau am PC): Änderungen immer an beiden Stellen.
 */
object RandWirkung {
    /** Die Nummer steht in Entwürfen und Profilen, also nur hinten ergänzen */
    val NAMEN = listOf("Keine", "Bunt gemischt", "Puls", "Hereingleiten", "Spiegel", "Welle", "Lichtlauf", "Funken", "Pegel", "Sprung")
    const val GEMISCHT = 1; const val PULS = 2; const val GLEITEN = 3; const val SPIEGEL = 4; const val WELLE = 5; const val LAUF = 6; const val FUNKEN = 7; const val PEGEL = 8; const val SPRUNG = 9
    /** Goldlicht, Anteile Rot, Grün, Blau */ val LICHT = floatArrayOf(1f, .78f, .42f)
    /** Welche Wirkung hat Stück [i]? Gemischt wechselt sie von Stück zu Stück und ist nie zweimal hintereinander gleich */
    fun art(wahl: Int, i: Int, saat: Long): Int { if (wahl != GEMISCHT) return wahl; val r = java.util.Random(saat * 7919 + 13); repeat(3) { r.nextInt() }; var v = -1; val n = NAMEN.size - 2; repeat(i + 1) { v = if (v < 0) r.nextInt(n) else (v + 1 + r.nextInt(n - 1)) % n }; return v + 2 }

    /** Ein Augenblick: [t] = Sekunden ab Stückanfang, [schlaege] = Schläge im Stück (s ab Stückanfang), [drop] = das Stück beginnt auf dem Drop */
    class Stand(val art: Int, val t: Float, schlaege: DoubleArray, nrVorher: Int, drop: Boolean) {
        /** Abklingen seit dem letzten Schlag, Weg bis zum nächsten (0..1), Nummer des Schlags, Aufleuchten auf dem Drop */
        val e: Float; val q: Float; val nr: Int; val hell: Float
        init { var j = schlaege.indexOfLast { it <= t + 1e-4 }; if (j < 0) j = 0; val s = schlaege.getOrElse(j) { 0.0 }; val n = schlaege.getOrElse(j + 1) { s + if (j > 0) s - schlaege[j - 1] else .5 }; val seit = max(0.0, t - s); e = exp(-seit * 5).toFloat(); q = (seit / max(.05, n - s)).coerceIn(0.0, 1.0).toFloat(); nr = nrVorher + j; hell = if (drop) .3f * exp(-t * 3) else 0f }
    }
    private fun streu(x: Int, y: Int, z: Int): Float { var h = x * 374761393 + y * 668265263 + z * 1274126177; h = (h xor (h ushr 13)) * 1274126177; return ((h xor (h ushr 16)) ushr 8 and 0xFFFF) / 65535f }
    private fun bruch(x: Float) = x - floor(x)
    /** [aus]: Quelle quer, Quelle längs, Helligkeit, Licht. [quer] = die Fläche liegt über oder unter dem Bild, [unten] = darunter, [gx]/[gy] = Größe der Fläche in Funkenfeldern */
    fun punkt(s: Stand, a: Float, l: Float, quer: Boolean, unten: Boolean, gx: Float, gy: Float, aus: FloatArray) {
        var qa = a; var ql = l; var g = 1f; var li = s.hell
        when (s.art) {
            PULS -> { val z = 1 / (1 + .14f * s.e); qa = .5f + (a - .5f) * z; ql = .5f + (l - .5f) * z; g = .9f + .22f * s.e }
            GLEITEN -> { val r = (1 - s.t / .45f).coerceIn(0f, 1f); qa = a - r * r * r; if (qa < 0) { qa = 0f; g = 0f } }
            SPIEGEL -> { val z = .82f - .1f * s.e; qa = .09f + abs(2 * a - 1) * z; ql = abs(2 * bruch(l * .9f + .05f + s.t * .03f) - 1) * .96f + .02f }
            WELLE -> { val k = .4f + .6f * s.e; qa = a + .05f * k * sin(2 * PI.toFloat() * (l * 2 - s.t * .6f)); ql = l + .025f * k * sin(2 * PI.toFloat() * (a * 1.3f + s.t * .5f)) }
            LAUF -> { val w = if (s.nr and 1 == 0) 1.1f - 1.2f * s.q else -.1f + 1.2f * s.q; val d = (l - w) / .07f; li += .6f * exp(-d * d); g = .82f }
            FUNKEN -> { g = .78f; val x = (if (quer) l else if (unten) a else 1 - a) * gx; val y = (if (!quer) l else if (unten) a else 1 - a) * gy
                for (k in 0..1) { val yy = y + s.t * (1.1f + .8f * k) + k * 17; val xx = x + k * .5f; val cx = floor(xx).toInt(); val cy = floor(yy).toInt(); val h = streu(cx, cy, k); if (h < .45f) continue; val mx = .3f + .4f * streu(cx, cy, k + 5) + .12f * sin(s.t * 2.5f + h * 40); val my = .3f + .4f * streu(cx, cy, k + 9); val dx = xx - cx - mx; val dy = (yy - cy - my) * .7f; val r = .035f + .05f * streu(cx, cy, k + 3)
                    val d = (dx * dx + dy * dy) / (r * r); if (d < 9) li += exp(-d) * (.65f + .35f * sin(s.t * 9 + h * 60)) * (.8f + .5f * s.e) } }
            PEGEL -> { val n = if (quer) 24f else 16f; val k = floor(l * n).toInt(); val h = (.12f + .78f * s.e) * (.35f + .65f * streu(k, s.nr, 1)) + .04f * streu(k, s.nr, 2); g = .5f; val b = bruch(l * n); if (a < h && b > .18f && b < .82f) li += .8f * (1 - .55f * a / max(h, .01f)) }
            SPRUNG -> { val n = s.nr; val u = min(1f, s.q * 4); val w = u * u * (3 - 2 * u); fun ort(z: Int) = .22f * (streu(n, z, 7) * w + streu(n - 1, z, 7) * (1 - w))
                qa = a * .78f + ort(0); ql = l * .78f + ort(1); g = .92f + .12f * s.e }
        }
        aus[0] = qa.coerceIn(.015f, .985f); aus[1] = ql.coerceIn(.008f, .992f) /* die äußerste Zeile kann schwarz sein */; aus[2] = g; aus[3] = li
    }
    /** punkt(a, l) → Quelle quer, Quelle längs, Helligkeit, Licht. Werte: art, zeit = (t, e, q, nr), hell, lage = (quer, unten), gitter */
    const val GLSL = """uniform highp float art, hell; uniform highp vec4 zeit; uniform highp vec2 lage, gitter;
highp float streu(highp vec3 p){ p = fract(p * vec3(.1031, .1030, .0973)); p += dot(p, p.yzx + 33.33); return fract((p.x + p.y) * p.z); }
highp vec4 punkt(highp float a, highp float l){ highp float t = zeit.x, e = zeit.y, q = zeit.z, nr = zeit.w, qa = a, ql = l, g = 1., li = hell;
if (art < 1.5) {} else if (art < 2.5) { highp float z = 1. / (1. + .14 * e); qa = .5 + (a - .5) * z; ql = .5 + (l - .5) * z; g = .9 + .22 * e; }
else if (art < 3.5) { highp float r = clamp(1. - t / .45, 0., 1.); qa = a - r * r * r; if (qa < 0.) { qa = 0.; g = 0.; } }
else if (art < 4.5) { highp float z = .82 - .1 * e; qa = .09 + abs(2. * a - 1.) * z; ql = abs(2. * fract(l * .9 + .05 + t * .03) - 1.) * .96 + .02; }
else if (art < 5.5) { highp float k = .4 + .6 * e; qa = a + .05 * k * sin(6.2831853 * (l * 2. - t * .6)); ql = l + .025 * k * sin(6.2831853 * (a * 1.3 + t * .5)); }
else if (art < 6.5) { highp float w = mod(nr, 2.) < .5 ? 1.1 - 1.2 * q : -.1 + 1.2 * q; highp float d = (l - w) / .07; li += .6 * exp(-d * d); g = .82; }
else if (art < 7.5) { g = .78; highp float x = (lage.x > .5 ? l : lage.y > .5 ? a : 1. - a) * gitter.x, y = (lage.x < .5 ? l : lage.y > .5 ? a : 1. - a) * gitter.y;
for (int i = 0; i < 2; i++) { highp float k = float(i), yy = y + t * (1.1 + .8 * k) + k * 17., xx = x + k * .5; highp vec2 c = floor(vec2(xx, yy)); highp float h = streu(vec3(c, k)); if (h >= .45) { highp float mx = .3 + .4 * streu(vec3(c, k + 5.)) + .12 * sin(t * 2.5 + h * 40.), my = .3 + .4 * streu(vec3(c, k + 9.)); highp vec2 d = vec2(xx - c.x - mx, (yy - c.y - my) * .7); highp float r = .035 + .05 * streu(vec3(c, k + 3.)); li += exp(-min(40., dot(d, d) / (r * r))) * (.65 + .35 * sin(t * 9. + h * 60.)) * (.8 + .5 * e); } } }
else if (art < 8.5) { highp float n = lage.x > .5 ? 24. : 16., k = floor(l * n), h = (.12 + .78 * e) * (.35 + .65 * streu(vec3(k, nr, 1.))) + .04 * streu(vec3(k, nr, 2.)), b = fract(l * n); g = .5; if (a < h && b > .18 && b < .82) li += .8 * (1. - .55 * a / max(h, .01)); }
else { highp float u = min(1., q * 4.), w = u * u * (3. - 2. * u); qa = a * .78 + .22 * mix(streu(vec3(nr - 1., 0., 7.)), streu(vec3(nr, 0., 7.)), w); ql = l * .78 + .22 * mix(streu(vec3(nr - 1., 1., 7.)), streu(vec3(nr, 1., 7.)), w); g = .92 + .12 * e; }
return vec4(clamp(qa, .015, .985), clamp(ql, .008, .992), g, li); }
"""
}
