package de.gansklebrig.piks

import android.content.Context

/**
 * Dieselbe Datei mehrfach auf dem Handy: gleich nur bei gleicher Größe UND gleicher Prüfsumme (Tabelle `wolke`, dieselbe wie für OneDrive), vor dem Löschen noch einmal Byte für Byte verglichen.
 * Dazu [weitere]: dasselbe Bild oder Video in anderer Fassung, etwa über WhatsApp zurückgekommen, und für sich das nur Ähnliche. Markiert wird nie etwas von selbst.
 */
object Doppelt {
    private fun merkmal(m: Medium) = "${m.art}/${m.groesse}"
    /** Nur was gleich groß ist, muss gelesen werden. Hintergrund-Thread */
    fun lesen(c: Context, l: List<Medium>, ab: () -> Boolean, fort: (Int, Int) -> Unit = { _, _ -> }) { val o = l.filter { it.id > 0 && it.datei == null && it.online == null && it.groesse > 0 }.groupBy(::merkmal).values.filter { it.size > 1 }.flatten(); for ((i, m) in o.withIndex()) { if (ab()) return; Wolke.pruefsumme(c, m); fort(i, o.size) } }
    private fun nachSumme(l: List<Medium>): List<List<Medium>> { val s = Wolke.summen(); return l.filter { it.groesse > 0 }.groupBy(::merkmal).values.filter { it.size > 1 }.flatMap { g -> g.filter { s[it.id]?.let { x -> x.first == it.groesse && x.second == it.geaendert } == true }.groupBy { s[it.id]!!.third }.values.filter { it.size > 1 } } }
    /** Vorn steht, was bleiben soll: Geschütztes, dann Kamera-Ordner, dann das Älteste */
    fun gruppen(l: List<Medium> = Sicht.sichtbar): List<List<Medium>> { val inAlben = Lager.albumInhalt.values.flatten().toHashSet(); return nachSumme(l).map { g -> g.sortedWith(compareByDescending<Medium> { Aufraeumen.geschuetzt(it) }.thenByDescending { it.id in inAlben }.thenByDescending { it.pfad.startsWith("DCIM/Camera", true) }.thenBy { it.geaendert }.thenBy { it.name.length }) }.sortedByDescending { it[0].datum } }
    /** Dasselbe Foto in verschiedenen Auflösungen; vorn das größte */
    fun fassungen(l: List<Medium> = Sicht.sichtbar): List<List<Medium>> { val weg = gruppen(l).flatMap { it.drop(1) }.mapTo(HashSet()) { it.id }; return Aufraeumen.gleicheMotive(l.filter { it.id !in weg }) }
    /** Dasselbe Bild oder Video in anderer Fassung (das beste vorn) und was nur ähnlich ist, quer durch alle Ordner von [l] */
    fun weitere(l: List<Medium>, ab: () -> Boolean, sagen: (String) -> Unit): Pair<List<List<Medium>>, List<List<Medium>>> { val weg = gruppen(l).flatMap { it.drop(1) }.mapTo(HashSet()) { it.id }; val r = l.filter { it.id !in weg && it.online == null }; var w = 0L; fun selten(t: () -> String) { val j = android.os.SystemClock.uptimeMillis(); if (j - w > 250) { w = j; sagen(t()) } }
        val b = Aufraeumen.motive(r, ab) { selten { "Vergleicht Fotos miteinander: ${(it * 100).toInt()} %" } }; val v = Aufraeumen.filme(r, ab) { i, n -> selten { "Sieht sich Videos an: ${zahl(i)} von ${zahl(n)}" } }; return (b.gleich + v.gleich).sortedByDescending { it[0].datum } to (b.aehnlich + v.aehnlich).sortedByDescending { it[0].datum } }
    /** Für den Autoschnitt: welche dieser Aufnahmen gibt es weiter vorn schon? [wichtig] = mit markierten Momenten, die bleiben */
    fun schonDa(c: Context, l: List<Medium>, wichtig: Set<Long>, ab: () -> Boolean): Set<Long> { val o = HashSet<Long>(); runCatching { lesen(c, l, ab); for (g in nachSumme(l) + Aufraeumen.gleicheMotive(l)) { val bleibt = g.filter { it.id !in o }; if (bleibt.size < 2) continue; val eins = bleibt.firstOrNull { it.id in wichtig } ?: bleibt[0]; bleibt.forEach { if (it !== eins && it.id !in wichtig) o += it.id } } }.onFailure { android.util.Log.w("piks", "Doppelte", it) }; return o }
    /** Byte für Byte */
    fun gleich(c: Context, a: Medium, b: Medium): Boolean { if (a.groesse != b.groesse) return false
        fun auf(m: Medium): java.io.InputStream = c.contentResolver.openInputStream(Exif.original(c, m))!!
        return try { auf(a).use { x -> auf(b).use { y -> vergleichen(x, y) == a.groesse } } } catch (e: Exception) { false } }
    /** So viele Bytes sind gleich, -1 bei einem Unterschied */
    private fun vergleichen(x: java.io.InputStream, y: java.io.InputStream): Long { val p = ByteArray(1 shl 16); val q = ByteArray(1 shl 16); var n = 0L
        while (true) { val i = x.voll(p); val j = y.voll(q); if (i != j) return -1; for (k in 0 until i) if (p[k] != q[k]) return -1; n += i; if (i < p.size) return n } }
    /** Alben und Herz gehen auf das über, was bleibt */
    fun uebergeben(weg: Medium, bleibt: Medium) { Lager.tat { Lager.db.execSQL("INSERT OR IGNORE INTO albumbild SELECT album, ? FROM albumbild WHERE medium=?", arrayOf<Any>(bleibt.id, weg.id)) }; if (weg.id in Lager.fav && bleibt.id !in Lager.fav) Lager.favorit(listOf(bleibt.id), true) }
}
/** Liest, bis [n] Bytes da sind oder der Strom endet (readNBytes gibt es erst ab Android 13) */
fun java.io.InputStream.voll(b: ByteArray, n: Int = b.size): Int { var m = 0; while (m < n) { val k = read(b, m, n - m); if (k < 0) break; m += k }; return m }
