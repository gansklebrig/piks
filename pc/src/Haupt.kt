package de.gansklebrig.piks.pc

import java.io.File
import java.io.RandomAccessFile
import kotlin.system.exitProcess

fun main(a: Array<String>) {
    java.util.Locale.setDefault(java.util.Locale.GERMANY); javax.imageio.ImageIO.setUseCache(false)
    // Der Selbsttest leert Tresor und Entwürfe, darum arbeitet er immer in einem eigenen Ordner und nie mit den Daten des Nutzers
    if (a.firstOrNull() == "--selbsttest") System.setProperty("piks.daten", File(File(a.getOrElse(1) { File(System.getProperty("java.io.tmpdir"), "piks-selbsttest").path }).absoluteFile, "daten").apply { deleteRecursively(); mkdirs() }.path)
    if (a.firstOrNull() == "--selbsttest") { val gut = try { Selbsttest(File(a.getOrElse(1) { File(Orte.temp, "selbsttest").path }), a.getOrElse(2) { "" }).alles() } catch (e: Throwable) { protokoll("Selbsttest", e); e.printStackTrace(); false }; exitProcess(if (gut) 0 else 1) }
    val ohneFenster = "--kein-fenster" in a; val port = a.indexOf("--port").let { if (it >= 0) a[it + 1].toInt() else 0 }; val geheim = a.indexOf("--geheim").let { if (it >= 0) a[it + 1] else null }
    // Nur ein Piks: Ein zweiter Start holt einfach das Fenster des ersten
    val merk = File(Orte.daten, "laeuft.txt"); val sperre = RandomAccessFile(File(Orte.daten, "sperre"), "rw").channel.tryLock()
    if (sperre == null) { runCatching { val (p, g) = merk.readText().trim().split(' '); val v = java.net.URI("http://127.0.0.1:$p/api/fenster").toURL().openConnection(java.net.Proxy.NO_PROXY) as java.net.HttpURLConnection; v.requestMethod = "POST"; v.doOutput = true; v.setRequestProperty("X-Piks", g); v.outputStream.use { it.write("{}".toByteArray()) }; v.responseCode }.onFailure { protokoll("Zweiter Start", it) }; exitProcess(0) }
    Orte.temp.listFiles()?.forEach { it.deleteRecursively() }; Merk.laden(); Bestand.laden(); Erkennen.laden(); Handy.laden(); Bandcamp.laden(); val d = if (geheim != null) Dienst(port, geheim) else Dienst(port); d.start(); merk.sicherSchreiben("${d.port} ${d.geheim}")
    if (ohneFenster) println("Piks läuft auf ${d.port}") else Fenster.oeffnen(d.adresse)
    Bestand.lesen(Merk.quellen()) { Vorrat.los(); Erkennen.los() }; Handy.los(); Updater.waechter(); Thread { runCatching { Bildchen.aufraeumen(); Umkehr.aufraeumen() } }.apply { isDaemon = true; start() }
    val anfang = System.currentTimeMillis(); var gab = false
    while (!d.schluss) { Thread.sleep(300); TresorPc.ruhe(); if (d.fenster.get() > 0) gab = true
        val weg = d.fenster.get() == 0 && System.currentTimeMillis() - d.letztes > 5000; if (weg && TresorPc.offen) TresorPc.zu()
        if (!ohneFenster && weg && !Arbeit.laeuft && !Schlange.laeuft && !Handy.uebertraegt && (gab || System.currentTimeMillis() - anfang > 90_000)) break }
    Thread.sleep(200); TresorPc.zu(); Handy.halt(); Bandcamp.ende(); Erkennen.sichern(); if (d.eingespielt) Fenster.zu() else if (Updater.bereit != null && Merk.hole("updateAn", true)) runCatching { Updater.installieren(false) }.onFailure { protokoll("Update einspielen", it) }
    d.halt(); merk.delete(); exitProcess(0)
}

/** Vorschaubilder im Hintergrund vorbereiten, die neuesten zuerst; langsam genug, dass nichts anderes stockt */
object Vorrat { @Volatile private var laeuft = false
    fun los() { synchronized(this) { if (laeuft) return; laeuft = true }; Thread({ try { val l = Bestand.alle(); val kerne = maxOf(1, Runtime.getRuntime().availableProcessors() / 2); val i = java.util.concurrent.atomic.AtomicInteger(); (0 until kerne).map { Thread { while (true) { val d = l.getOrNull(i.getAndIncrement()) ?: break; while (Arbeit.laeuft) Thread.sleep(500); if (!d.fern) runCatching { Bilder.klein(d) } } }.apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() } }.forEach { it.join() } } finally { laeuft = false } }, "vorrat").apply { isDaemon = true }.start() } }
