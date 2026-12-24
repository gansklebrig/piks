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
 * Eine lange Arbeit (Film rechnen, nach OneDrive hochladen), die weiterläuft, auch wenn Piks nicht offen ist.
 * Immer nur eine zur Zeit. Der [Dienst] hält sie mit einer Benachrichtigung am Leben; gerechnet wird hier.
 */
object Arbeit {
    const val DATEN = 0; const val MEDIEN = 1
    class Stand(val titel: String, val text: String, val anteil: Float, val laeuft: Boolean, val fehler: Boolean = false)
    /** Fehler mit einem Satz, den der Nutzer lesen soll */
    class Grund(s: String) : Exception(s)
    @Volatile var stand: Stand? = null; private set
    @Volatile var art = DATEN; private set
    @Volatile private var halt = false
    val hoerer = CopyOnWriteArrayList<(Stand) -> Unit>()
    /** Was dabei entstanden ist, für „Ansehen“ und „Teilen“ */
    @Volatile var ergebnis: List<Long> = emptyList()
    val laeuft get() = stand?.laeuft == true

    /** [tun] läuft auf eigenem Thread, meldet Text und Anteil (0..1, unter 0 = unbestimmt) und liefert den Schlusssatz. */
    fun start(c: Context, titel: String, art: Int, tun: (melde: (String, Float) -> Unit, abbruch: () -> Boolean) -> String): Boolean {
        synchronized(this) { if (laeuft) return false; halt = false; ergebnis = emptyList(); this.art = art; stand = Stand(titel, "Beginnt …", -1f, true) }
        val app = c.applicationContext
        runCatching { app.startForegroundService(Intent(app, Dienst::class.java)) }.onFailure { android.util.Log.w("piks", "Dienst", it) }
        val wach = runCatching { app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "piks:arbeit").apply { setReferenceCounted(false); acquire(6 * 3600_000L) } }.getOrNull()
        Thread({
            var zuletzt = 0L
            val e = runCatching { tun({ t, p -> stand = Stand(titel, t, p, true); val n = SystemClock.uptimeMillis(); if (n - zuletzt > 350) { zuletzt = n; melden() } }, { halt }) }
            val x = e.exceptionOrNull(); if (x != null && x !is InterruptedException) android.util.Log.w("piks", titel, x)
            stand = Stand(titel, e.getOrNull() ?: if (x is InterruptedException) "Abgebrochen" else (x as? Grund)?.message ?: "Das hat nicht geklappt.", 1f, false, x != null)
            runCatching { wach?.release() }; melden()
        }, "arbeit").start()
        return true
    }
    fun abbrechen() { halt = true }
    /** Das Ergebnis wurde gezeigt */
    fun quittieren() { if (!laeuft) stand = null }
    private fun melden() { val s = stand ?: return; haupt.post { hoerer.forEach { it(s) } } }
}

class Dienst : Service() {
    private val h: (Arbeit.Stand) -> Unit = { s -> if (s.laeuft) runCatching { nm().notify(7, notiz(s)) } else ende() }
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
        if (s.laeuft) { b.setProgress(1000, (s.anteil.coerceIn(0f, 1f) * 1000).toInt(), s.anteil < 0)
            b.addAction(Notification.Action.Builder(null, "Abbrechen", PendingIntent.getService(this, 2, Intent(this, Dienst::class.java).setAction(STOPP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()) }
        return b.build()
    }
    private fun ende() { stopForeground(STOP_FOREGROUND_REMOVE); Arbeit.stand?.let { if (!it.laeuft) runCatching { nm().notify(8, notiz(it)) } }; stopSelf() }
    /** Android begrenzt solche Arbeiten auf einige Stunden am Tag */
    override fun onTimeout(startId: Int, fgsType: Int) { Arbeit.abbrechen(); ende() }
    companion object { const val STOPP = "de.gansklebrig.piks.STOPP" }
}
