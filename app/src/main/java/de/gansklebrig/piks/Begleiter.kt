package de.gansklebrig.piks

import android.content.Context
import android.media.MediaPlayer
import android.os.SystemClock

/**
 * Lässt in der Vorschau die Musik zum Bild mitlaufen. Das Bild gibt die Zeit vor.
 * Wichtig: Steht das Bild, schweigt die Musik. Sonst zöge jede Korrektur sie immer wieder an dieselbe Stelle zurück, und man hörte endlos dieselbe Sekunde.
 * Nachgestellt wird höchstens zweimal je Anlauf; ein Gerät, das seine Stelle etwas versetzt meldet, kommt so nicht ins Stottern.
 */
class Begleiter(private val c: Context) {
    private var mp: MediaPlayer? = null; private var fuer = 0L; private var springt = 0L; private var gestellt = 0; private var letzte = 0L; private var bild = -1L; private var bewegt = 0L; private var war = -1L
    /** Bei jedem Schritt der Vorschau: [im] = Stelle im Video (ms ab Anfang des Ausschnitts), [video] = seine Länge. [neu] = Einstellung geändert oder gesprungen */
    fun mit(u: Musik, im: Long, video: Long, neu: Boolean = false) {
        val t = SystemClock.uptimeMillis(); if (im != bild) { bild = im; bewegt = t }; val s = u.stelle(video); val z = s.im(im)
        if (z < 0 || t - bewegt > 250) { still(); war = -1; return }
        if (mp == null || fuer != u.m.id) { mp?.release(); springt = 0; war = -1; fuer = u.m.id; mp = runCatching { MediaPlayer().apply { setDataSource(c, u.m.uri); prepare(); setOnSeekCompleteListener { springt = 0; letzte = SystemClock.uptimeMillis() } } }.getOrNull() }
        val p = mp ?: return; val v = u.laut * s.blende(im.toDouble()); runCatching { p.setVolume(v, v) }
        runCatching { if (!p.isPlaying) { gestellt = 0; hin(p, z, t); p.start() }
        else if (neu || (war >= 0 && z < war - 200)) { gestellt = 0; hin(p, z, t) }   // neu eingestellt, oder der Teil fängt von vorn an
        else if (springt == 0L || t - springt > 1500) { if (t - letzte > 500 && gestellt < 2 && Math.abs(p.currentPosition - z) > 300) { gestellt++; hin(p, z, t) } } }.onFailure { weg(); return }   // das Lied ist weg oder der Abspieler hängt: nächstes Mal frisch öffnen
        war = z
    }
    private fun hin(p: MediaPlayer, z: Long, t: Long) { springt = t; letzte = t; p.seekTo(z, MediaPlayer.SEEK_CLOSEST) }
    /** Ein neues Stück beginnt: danach darf wieder nachgestellt werden */
    fun neuesStueck() { gestellt = 0 }
    fun still() { runCatching { if (mp?.isPlaying == true) mp?.pause() } }
    fun weg() { mp?.release(); mp = null; fuer = 0; springt = 0; war = -1 }
}

/**
 * Startet das Bild einer Vorschau verlässlich. Erst springen, dann ankommen lassen, dann loslaufen: Wer direkt nach dem Ende springt und sofort startet,
 * bei dem meldet Android mitunter für immer dieselbe Stelle. Bleibt das Bild trotzdem stehen, springt der Lauf noch einmal, danach öffnet er das Video neu.
 */
class Bildlauf(private val sp: () -> MediaPlayer?, private val bereitIst: () -> Boolean, private val start: (MediaPlayer) -> Unit, private val neuOeffnen: () -> Unit) {
    private var wartet = 0L; private var ziel = 0L; private var alt = -1; private var bewegt = 0L; private var versuche = 0; private var frisch = false; private var lief = false; private var auftrag = 0L; private var letzterFehler = 0L; private var laufend = false; private var zurueck = false
    /** Das Video ist durchgelaufen. Nie allein aus der Stelle schließen: Ist der Ton kürzer als das Bild, meldet Android am Ende plötzlich wieder den Anfang und bleibt dort. */
    var ende = false; private set
    /** aus setOnCompletionListener */
    fun durch() { if (laufend && wartet == 0L && !frisch) ende = true }
    /** Von [z] (ms) an abspielen */
    fun los(z: Long) { versuche = 0; auftrag = SystemClock.uptimeMillis(); laufend = true; android.util.Log.i("piks", "Vorschau ab $z, bereit ${bereitIst()}"); if (bereitIst()) springen(z) else { ziel = z; frisch = true; if (sp() == null) neuOeffnen() } }
    /** aus setOnErrorListener: einmal neu öffnen und weitermachen. false = es klappt nicht */
    fun fehler(was: Int, mehr: Int): Boolean { val t = SystemClock.uptimeMillis(); android.util.Log.w("piks", "Vorschau: Fehler $was/$mehr"); if (t - letzterFehler < 4000) return false; letzterFehler = t; frisch = laufend; wartet = 0; neuOeffnen(); return true }
    private fun springen(z: Long) { val s = sp() ?: return; ziel = z; ende = false; zurueck = false; wartet = SystemClock.uptimeMillis(); alt = -1; lief = false; runCatching { s.seekTo(z, MediaPlayer.SEEK_CLOSEST) } }
    /** aus setOnSeekCompleteListener */
    fun angekommen() { if (wartet > 0) anlaufen() }
    /** aus setOnPreparedListener nach [neuOeffnen]; true = der Lauf übernimmt */
    fun bereit(): Boolean { if (!frisch) return false; frisch = false; springen(ziel); return true }
    private fun anlaufen() { wartet = 0; bewegt = SystemClock.uptimeMillis(); alt = -1; lief = false; sp()?.let { s -> runCatching { start(s) } } }
    fun halt() { laufend = false; ende = false; wartet = 0; frisch = false }
    /** Bei jedem Schritt der Vorschau. true = das Bild läuft, false = noch warten */
    fun laeuft(): Boolean { val t = SystemClock.uptimeMillis(); if (frisch) return false; if (ende) return true
        if (wartet > 0) { if (t - wartet > 1500) anlaufen(); return false }
        val p = runCatching { sp()?.currentPosition }.getOrNull() ?: return false; if (lief && runCatching { sp()?.isPlaying }.getOrNull() == false) { ende = true; return true }; if (alt < 0) { alt = p; return true }
        // Ohne Auftrag zurückgesprungen: meist ist das schon das Ende und die Meldung kommt gleich. Bis es sich klärt, schweigt die Musik.
        if (p < alt - 300) { zurueck = true; alt = p; bewegt = t; return false }; if (zurueck && p == alt) { if (t - bewegt > 600) ende = true; return ende }; zurueck = false; if (p != alt) { if (!lief) { lief = true; android.util.Log.i("piks", "Vorschau läuft nach ${t - auftrag} ms") }; alt = p; bewegt = t; return true }
        if (versuche < 3 && t - bewegt > if (lief) 1200 else 2500) { android.util.Log.w("piks", "Vorschau: Bild steht bei $p, Versuch ${versuche + 1}"); val z = p.toLong(); if (++versuche == 1) springen(z) else { versuche = 3; ziel = z; frisch = true; wartet = 0; bewegt = t; neuOeffnen() }; return false }
        return true }
}
