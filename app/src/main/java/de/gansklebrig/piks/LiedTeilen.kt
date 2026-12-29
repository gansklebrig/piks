package de.gansklebrig.piks

import android.content.Intent

/**
 * Ein Lied weitergeben: Eigene Lieder gehen als Datei hinaus. Gekauftes von Bandcamp geht als Link zu seiner Seite hinaus, dort kann der andere es anhören und selbst kaufen.
 * Die Seite kennt nur Mukke (Spalte `seite` in dessen `Freigabe.kt`).
 */
object LiedTeilen {
    /** Haupt-Faden */
    fun los(a: MainActivity, m: Medium) {
        if (m.art != AUDIO || m.datei == null) { Aktionen.teilen(a, listOf(m)); return }
        val app = a.applicationContext
        Thread { val bc = gekauft(m); val seiten = bc.map { seite(app, it) }; haupt.post { if (a.isDestroyed) return@post
            if (bc.isEmpty()) Aktionen.teilen(a, listOf(m)) else if (seiten.all { it.isNotEmpty() }) link(a, m.name.substringBeforeLast('.'), seiten.distinct()) else ohneSeite(a) } }.start() }
    /** Ein Lied aus der Mukke-Sammlung. false = es ist keins von Bandcamp und muss erst geholt werden, dann geht die Datei hinaus. */
    fun los(a: MainActivity, l: MukkeLied): Boolean { if (!l.id.startsWith("bct:")) return false; if (l.seite.isEmpty()) ohneSeite(a) else link(a, listOf(l.kuenstler, l.name).filter { it.isNotEmpty() }.joinToString(" - "), listOf(l.seite)); return true }
    private fun ohneSeite(a: MainActivity) = Meldung.zeigen(a, "Den Link dazu kennt nur Mukke. Mach dort das neueste Update, dann geht es.", ms = 5000)
    private fun link(a: MainActivity, name: String, seiten: List<String>) { val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, name).putExtra(Intent.EXTRA_TEXT, name + "\n" + seiten.joinToString("\n"))
        runCatching { a.startActivity(Intent.createChooser(i, null)) }.onFailure { android.util.Log.w("piks", "Lied teilen", it) } }
    /** Die Bandcamp-Lieder, aus denen [m] besteht, auch in zusammengefügten; leer = nichts Gekauftes darin */
    private fun gekauft(m: Medium, tief: Int = 0): List<String> { val q = Lieder.quelle(m) ?: return emptyList(); if (q.startsWith("bct:")) return listOf(q); if (tief > 4) return emptyList()
        val teile = when { q.startsWith("reihe:") -> q.substring(6).split(','); q.startsWith("folge:") -> q.split(':').subList(1, 3); else -> return emptyList() }
        val da = Lager.audio.associateBy { it.id }; return teile.mapNotNull { da[it.toLongOrNull() ?: 0] }.flatMap { gekauft(it, tief + 1) }.distinct() }
    private fun seite(c: android.content.Context, id: String): String { Lieder.seite(id).let { if (it.isNotEmpty()) return it }
        val l = MukkeBib.gemerkt()?.takeIf { x -> x.any { it.seite.isNotEmpty() } } ?: runCatching { MukkeBib.lesen(c) }.getOrDefault(emptyList()); return l.firstOrNull { it.id == id }?.seite ?: "" }
}
