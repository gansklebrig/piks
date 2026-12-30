package de.gansklebrig.piks

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Lange Arbeiten (Film rechnen, nach OneDrive hochladen), die weiterlaufen, auch wenn Piks nicht offen ist.
 * Gerechnet wird immer nur eine; was dazukommt, stellt sich mit [anstellen] hinten an. Der [Dienst] hält alles mit einer Benachrichtigung am Leben.
 */
object Arbeit {
    const val DATEN = 0; const val MEDIEN = 1
    class Stand(val titel: String, val text: String, val anteil: Float, val laeuft: Boolean, val fehler: Boolean = false, val nr: Int = 0)
    /** Fehler mit einem Satz, den der Nutzer lesen soll */
    class Grund(s: String) : Exception(s)
    /** [name] steht in der Warteschlange, [titel] solange es läuft */
    class Auftrag(val nr: Int, val titel: String, val name: String, val art: Int, /** kam nie dran */ internal val nie: () -> Unit = {}, internal val tun: ((String, Float) -> Unit, () -> Boolean) -> String)
    class Fertiges(val text: String, val ids: List<Long>, val fehler: Boolean)
    @Volatile var stand: Stand? = null; private set
    @Volatile var art = DATEN; private set
    @Volatile private var halt = false
    val hoerer = CopyOnWriteArrayList<(Stand) -> Unit>()
    /** Was dabei entstanden ist, für „Ansehen“ und „Teilen“. Nur die laufende Arbeit schreibt hierhin. */
    @Volatile var ergebnis: List<Long> = emptyList()
    val laeuft get() = stand?.laeuft == true
    private var zaehler = 0; private val reihe = ArrayDeque<Auftrag>(); private val fertige = ArrayList<Fertiges>()
    /** Was noch wartet, in der Reihenfolge */
    val wartende: List<Auftrag> get() = synchronized(this) { reihe.toList() }
    /** 0 = läuft (oder ist fertig), sonst der Platz in der Reihe */
    fun platz(nr: Int): Int = wartende.indexOfFirst { it.nr == nr } + 1

    /** Beginnt sofort oder gar nicht (false): für Übertragungen, bei denen die Gegenseite wartet. [tun] läuft auf eigenem Thread, meldet Text und Anteil (0..1, unter 0 = unbestimmt) und liefert den Schlusssatz. */
    fun start(c: Context, titel: String, art: Int, tun: (melde: (String, Float) -> Unit, abbruch: () -> Boolean) -> String): Boolean {
        val x = synchronized(this) { if (laeuft) return false; Auftrag(++zaehler, titel, titel, art, tun = tun).also(::bereiten) }; los(c.applicationContext, x); return true }
    /** Beginnt, sobald alles davor fertig ist. Liefert die Nummer, siehe [platz] und [abbrechen]. */
    fun anstellen(c: Context, titel: String, art: Int, name: String = titel, nie: () -> Unit = {}, tun: (melde: (String, Float) -> Unit, abbruch: () -> Boolean) -> String): Int {
        val x: Auftrag; val gleich: Boolean; synchronized(this) { x = Auftrag(++zaehler, titel, name, art, nie, tun); gleich = !laeuft; if (gleich) bereiten(x) else reihe += x }
        if (gleich) los(c.applicationContext, x) else melden(stand); return x.nr }
    /** Der Satz dazu: läuft schon oder wartet noch */
    fun wort(nr: Int, laeuft: String): String = platz(nr).let { if (it == 0) laeuft else if (it == 1) "Steht in der Warteschlange und kommt als Nächstes dran." else "Steht in der Warteschlange auf Platz $it und kommt von selbst dran." }
    private fun bereiten(x: Auftrag) { halt = false; ergebnis = emptyList(); art = x.art; stand = Stand(x.titel, "Beginnt …", -1f, true, nr = x.nr) }
    private fun los(app: Context, erster: Auftrag) {
        runCatching { app.startForegroundService(Intent(app, Dienst::class.java)) }.onFailure { android.util.Log.w("piks", "Dienst", it) }
        val wach = runCatching { app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "piks:arbeit").apply { setReferenceCounted(false) } }.getOrNull()
        Thread({
            var x: Auftrag? = erster
            while (x != null) { val a = x; runCatching { wach?.acquire(6 * 3600_000L) }; var zuletzt = 0L
                val e = runCatching { a.tun({ t, p -> stand = if (halt) Stand(a.titel, "Wird abgebrochen …", -1f, true, nr = a.nr) else Stand(a.titel, t, p, true, nr = a.nr); val n = SystemClock.uptimeMillis(); if (n - zuletzt > 350) { zuletzt = n; melden(stand) } }, { halt }) }
                val f = e.exceptionOrNull(); if (f != null && f !is InterruptedException) android.util.Log.w("piks", a.titel, f)
                val s = Stand(a.titel, e.getOrNull() ?: if (f is InterruptedException) "Abgebrochen" else (f as? Grund)?.message ?: "Das hat nicht geklappt.", 1f, false, f != null, a.nr)
                // In einem Zug: Dazwischen darf niemand denken, es liefe nichts mehr
                x = synchronized(this) { fertige += Fertiges(s.text, if (f == null) ergebnis else emptyList(), f != null); stand = s; reihe.removeFirstOrNull()?.also(::bereiten) }
                melden(s); if (x != null) { android.util.Log.i("piks", "Warteschlange: ${x.name}"); melden(stand) } }
            runCatching { wach?.release() }
        }, "arbeit").start()
    }
    /** Nur das, was gerade läuft; das Nächste beginnt dann */
    fun abbrechen() { halt = true }
    fun abbrechen(nr: Int) { val x = synchronized(this) { if (laeuft && stand?.nr == nr) { halt = true; null } else reihe.firstOrNull { it.nr == nr }?.also { reihe.remove(it); it.nie() } } ?: return; melden(Stand(x.titel, "Aus der Warteschlange genommen", 1f, false, true, x.nr)); melden(stand) }
    fun allesAb() { synchronized(this) { reihe.forEach { it.nie() }; reihe.clear(); halt = true }; melden(stand) }
    /** Was fertig geworden ist und noch niemand gesehen hat */
    fun abholen(): List<Fertiges> = synchronized(this) { val l = fertige.toList(); fertige.clear(); if (!laeuft) stand = null; l }
    private fun melden(s: Stand?) { if (s != null) haupt.post { hoerer.forEach { it(s) } } }
}

class Dienst : Service() {
    private val h: (Arbeit.Stand) -> Unit = { s -> if (s.laeuft) runCatching { nm().notify(7, notiz(s)) } else if (Arbeit.laeuft) runCatching { nm().notify(8, notiz(s)) } else ende() }
    private fun nm() = getSystemService(NotificationManager::class.java)
    override fun onBind(i: Intent?) = null
    override fun onCreate() { super.onCreate(); nm().createNotificationChannel(NotificationChannel("arbeit", "Laufende Arbeit", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }); Arbeit.hoerer += h }
    override fun onDestroy() { Arbeit.hoerer -= h; super.onDestroy() }
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == STOPP) Arbeit.abbrechen()
        val s = Arbeit.stand ?: Arbeit.Stand("Piks", "Fertig", 1f, false)
        runCatching { if (Build.VERSION.SDK_INT >= 29) startForeground(7, notiz(s), if (Build.VERSION.SDK_INT >= 35 && Arbeit.art == Arbeit.MEDIEN) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(7, notiz(s)) }
            .onFailure { android.util.Log.w("piks", "Vordergrund", it) }
        if (!s.laeuft) ende()
        return START_NOT_STICKY
    }
    private fun notiz(s: Arbeit.Stand): Notification {
        val auf = PendingIntent.getActivity(this, 1, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = Notification.Builder(this, "arbeit").setSmallIcon(R.drawable.ic_bild).setColor(Stil.GOLD).setContentTitle(s.titel).setContentText(s.text).setContentIntent(auf).setOnlyAlertOnce(true).setOngoing(s.laeuft).setAutoCancel(!s.laeuft)
        Arbeit.wartende.size.let { if (s.laeuft && it > 0) b.setSubText(if (it == 1) "Danach noch eins" else "Danach noch $it") }
        if (s.laeuft) { b.setProgress(1000, (s.anteil.coerceIn(0f, 1f) * 1000).toInt(), s.anteil < 0)
            b.addAction(Notification.Action.Builder(null, "Abbrechen", PendingIntent.getService(this, 2, Intent(this, Dienst::class.java).setAction(STOPP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()) }
        return b.build()
    }
    private fun ende() { stopForeground(STOP_FOREGROUND_REMOVE); Arbeit.stand?.let { if (!it.laeuft) runCatching { nm().notify(8, notiz(it)) } }; stopSelf() }
    /** Android begrenzt solche Arbeiten auf einige Stunden am Tag */
    override fun onTimeout(startId: Int, fgsType: Int) { Arbeit.allesAb(); ende() }
    companion object { const val STOPP = "de.gansklebrig.piks.STOPP" }
}
