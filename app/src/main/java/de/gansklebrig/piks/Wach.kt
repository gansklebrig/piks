package de.gansklebrig.piks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.view.View
import android.view.WindowManager

/**
 * Hält den Bildschirm an, solange ein Video läuft oder jemand auf ein Ergebnis wartet. Jeder Grund meldet sich einzeln an und ab,
 * damit eine Seite, die gerade verschwindet, der nächsten nicht das Licht ausmacht. Nur vom Hauptfaden.
 * Bei [SPIELT] und [TON] bittet Piks außerdem andere Programme, still zu sein, und hält an, wenn der Kopfhörer herausgezogen wird.
 */
object Wach {
    /** Bild und Ton */ const val SPIELT = "spielt"; /** nur Bild: der Bildschirm bleibt an, fremde Musik läuft weiter */ const val BILD = "bild"; /** nur Ton: der Bildschirm darf ausgehen */ const val TON = "ton"; const val RECHNET = "rechnet"
    private val gruende = HashSet<String>(); private var hell = false; private var bitte: AudioFocusRequest? = null
    private fun kennung(wer: Any) = Integer.toHexString(System.identityHashCode(wer)) + "/"
    fun halten(wer: View, grund: String, an: Boolean) { val k = kennung(wer) + grund; if (if (an) gruende.add(k) else gruende.remove(k)) stellen(wer.context.act) }
    fun halten(a: MainActivity, grund: String, an: Boolean) { val k = kennung(a) + grund; if (if (an) gruende.add(k) else gruende.remove(k)) stellen(a) }
    /** Diese Seite gibt es nicht mehr */
    fun weg(wer: View) { val k = kennung(wer); if (gruende.removeAll { it.startsWith(k) }) stellen(wer.context.act) }
    /** Eine neue Oberfläche fängt von vorn an */
    fun neu(a: MainActivity) { gruende.clear(); hell = false; still(a) }
    /** Ein Fenster kommt wieder nach vorn: Seine Einstellung kann von einem anderen Fenster überholt sein */
    fun richten(a: MainActivity) { val f = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON; hell = gruende.any { !it.endsWith("/$TON") }; if (hell) a.window.addFlags(f) else a.window.clearFlags(f) }

    private fun stellen(a: MainActivity) {
        val f = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON; val an = gruende.any { !it.endsWith("/$TON") }
        if (an != hell) { hell = an; if (an) a.window.addFlags(f) else a.window.clearFlags(f); android.util.Log.i("piks", "Bildschirm bleibt an: $an") }
        if (gruende.any { it.endsWith("/$SPIELT") || it.endsWith("/$TON") }) fokus(a) else still(a)
    }
    private val kabel = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { vorn?.tonWeg() } }
    private var vorn: MainActivity? = null
    private fun fokus(a: MainActivity) { if (bitte != null) return; vorn = a
        val q = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setOnAudioFocusChangeListener({ if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) vorn?.tonWeg() }, haupt).build()
        bitte = q; runCatching { a.getSystemService(AudioManager::class.java).requestAudioFocus(q) }; runCatching { a.applicationContext.registerReceiver(kabel, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)) } }
    private fun still(a: MainActivity) { val q = bitte ?: return; bitte = null; vorn = null; runCatching { a.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(q) }; runCatching { a.applicationContext.unregisterReceiver(kabel) } }
}
