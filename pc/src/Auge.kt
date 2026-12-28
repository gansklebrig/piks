package de.gansklebrig.piks.pc

import de.gansklebrig.piks.AutoSchnitt
import de.gansklebrig.piks.Sehen
import de.gansklebrig.piks.Takt
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Sieht sich ein Video einmal klein durch und hört hinein, dieselbe Messung ([Sehen]) wie am Handy. Das Ergebnis bleibt gemerkt. */
object Auge {
    class Blick(val zeiten: LongArray, val werte: Array<FloatArray>)
    private val geheimes = java.util.concurrent.ConcurrentHashMap<String, Blick>(); fun geheimesWeg() = geheimes.clear()
    private const val TON_BIS = 4 * 60_000L
    private val ordner = File(Orte.daten, "blicke").apply { mkdirs() }
    private class Klein(val zeit: Long, val grau: ByteArray, val warm: ByteArray)

    fun sehen(d: Ding, ab: () -> Boolean, fort: (Float) -> Unit): Blick {
        if (d.geheim) geheimes[d.id]?.let { return it }; val f = File(ordner, "${d.id}_${(d.geaendert xor d.groesse).toString(36)}_1"); if (!d.geheim) lesen(f)?.let { return it }
        try {
            val s = 96.0 / maxOf(d.breite, d.hoehe, 1); val w = maxOf(24, (d.breite * s).toInt() / 4 * 4); val h = maxOf(24, (d.hoehe * s).toInt() / 4 * 4)
            // Kurzes ganz, Langes in 60 Häppchen von einer halben Sekunde
            val teile = if (d.dauer <= Sehen.GANZ) listOf(longArrayOf(0, d.dauer)) else (0 until 60).map { val a = d.dauer * it / 60; longArrayOf(a, minOf(d.dauer, a + Sehen.HAPPEN)) }
            val tonFaden = if (d.dauer in 500..TON_BIS && Spur.von(d).ton) java.util.concurrent.CompletableFuture.supplyAsync { runCatching { lautheit(d, ab) }.getOrDefault(FloatArray(0)) } else null
            val pool = Executors.newFixedThreadPool(if (teile.size > 1) 3 else 1); val fertig = AtomicInteger(); val alle = try { teile.map { t -> pool.submit<List<Klein>> { bilder(d, t[0], t[1], w, h, ab) { x -> if (teile.size == 1) fort(x) }.also { if (teile.size > 1) fort(fertig.incrementAndGet() / teile.size.toFloat()) } } }.flatMap { try { it.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e } } } finally { pool.shutdownNow() }
            val m = Sehen(w, h); for (k in alle) m.bild(k.zeit, k.grau, k.warm); val (z, x) = m.fertig(tonFaden?.get() ?: FloatArray(0), 0); return Blick(z, x).also { if (z.isNotEmpty()) { if (d.geheim) geheimes[d.id] = it else ablegen(f, it) } }
        } catch (e: InterruptedException) { throw e } catch (e: Exception) { protokoll("Ansehen ${if (d.geheim) "einer Aufnahme aus dem Tresor" else d.name}", e); return Blick(LongArray(0), emptyArray()) }
    }
    private fun bilder(d: Ding, von: Long, bis: Long, w: Int, h: Int, ab: () -> Boolean, fort: (Float) -> Unit): List<Klein> {
        // Viermal so groß lesen und selbst mitteln: „hell und warm“ zählt am einzelnen Punkt, nicht am Mittelwert
        val gb = w * 4; val gh = h * 4; val hw = Leser.fuer(d, true); val p = Ff.start(*(hw?.vor ?: listOf("-skip_loop_filter", "all")).toTypedArray(), "-ss", dez(von / 1000.0), "-i", d.ein, "-an", "-sn", "-t", dez((bis - von) / 1000.0), "-vf", "fps=10,${hw?.dazu(d, gb, gh, false) ?: ""}scale=$gb:$gh:flags=fast_bilinear", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"); p.outputStream.close(); val b = ByteArray(gb * gh * 3); val l = ArrayList<Klein>()
        try { p.inputStream.buffered(1 shl 17).use { e -> while (e.voll(b)) { if (ab()) throw InterruptedException("abgebrochen"); val g = ByteArray(w * h); val wa = ByteArray(w * h)
            for (y in 0 until h) for (x in 0 until w) { var s = 0; var n = 0; for (j in 0 until 4) { var q = ((y * 4 + j) * gb + x * 4) * 3; for (i in 0 until 4) { val r = b[q].toInt() and 255; val gr = b[q + 1].toInt() and 255; val bl = b[q + 2].toInt() and 255; s += r * 299 + gr * 587 + bl * 114; if (maxOf(r, gr) >= 199 && r >= bl) n++; q += 3 } }; g[y * w + x] = (s / 16000).toByte(); wa[y * w + x] = (n * 255 / 16).toByte() }
            l += Klein(von + l.size * 100L, g, wa); fort((l.size * 100f / maxOf(1, bis - von)).coerceIn(0f, 1f)) } } } finally { p.destroyForcibly() }
        if (hw != null && l.isEmpty() && !ab()) { Leser.weg(d); return bilder(d, von, bis, w, h, ab, fort) }
        return l
    }
    private fun lautheit(d: Ding, ab: () -> Boolean): FloatArray { val je = Takt.RATE / 10; val p = Ff.start("-i", d.ein, "-vn", "-sn", "-map", "0:a:0", "-ac", "1", "-ar", "${Takt.RATE}", "-f", "f32le", "-"); p.outputStream.close(); val o = ArrayList<Float>(); val b = ByteArray(je * 4)
        try { p.inputStream.buffered(1 shl 16).use { e -> while (e.voll(b)) { if (ab()) throw InterruptedException("abgebrochen"); val f = ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); var s = 0.0; for (i in 0 until je) { val v = f.get(i); s += v * v }; o += Math.sqrt(s / je).toFloat() } } } finally { p.destroyForcibly() }; return if (o.all { it < 1e-5f }) FloatArray(0) else o.toFloatArray() }
    private fun lesen(f: File): Blick? { if (!f.exists()) return null; return runCatching { val b = ByteBuffer.wrap(f.readBytes()); val n = b.int; require(n in 1..100_000); val z = LongArray(n) { b.long }; val w = Array(n) { FloatArray(AutoSchnitt.SPALTEN) { b.float } }; require(!b.hasRemaining()); f.setLastModified(System.currentTimeMillis()); Blick(z, w) }.getOrElse { f.delete(); null } }
    private fun ablegen(f: File, x: Blick) { runCatching { val b = ByteBuffer.allocate(4 + x.zeiten.size * (8 + 4 * AutoSchnitt.SPALTEN)); b.putInt(x.zeiten.size); x.zeiten.forEach { b.putLong(it) }; x.werte.forEach { r -> r.forEach { b.putFloat(it) } }; val t = File(f.path + ".neu"); t.writeBytes(b.array()); f.delete(); t.renameTo(f); ordner.listFiles()?.sortedByDescending { it.lastModified() }?.drop(2000)?.forEach { it.delete() } } }
    fun weg(id: String) { ordner.listFiles { f -> f.name.startsWith(id + "_") }?.forEach { it.delete() } }

    /** Alle Aufnahmen ansehen und bewerten, für Autoschnitt und Collage */
    fun quellen(l: List<Ding>, momente: Map<String, List<AutoSchnitt.Moment>>, melde: (String, Float) -> Unit, ab: () -> Boolean): List<AutoSchnitt.Quelle> {
        val videos = l.filter { it.art == VIDEO }; val stand = java.util.concurrent.atomic.AtomicIntegerArray(maxOf(1, videos.size)); melde("Piks sieht sich deine Aufnahmen an", 0f)
        // Zwei Aufnahmen gleichzeitig: ffmpeg nutzt je Aufnahme schon mehrere Kerne
        val pool = Executors.newFixedThreadPool(2); val bl = try { videos.mapIndexed { i, d -> pool.submit<Blick> { sehen(d, ab) { x -> stand.set(i, (x * 1000).toInt()); var s = 0; for (j in 0 until stand.length()) s += stand.get(j); melde("Piks sieht sich deine Aufnahmen an", s / 1000f / videos.size) } } }.map { try { it.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e } } } finally { pool.shutdownNow() }
        val nr = videos.indices.filter { bl[it].zeiten.isNotEmpty() }; val w = AutoSchnitt.bewerten(nr.map { bl[it].werte }, nr.map { bl[it].zeiten }, nr.map { videos[it].dauer })
        return l.map { d -> val i = videos.indexOf(d); val x = nr.indexOf(i); val m = momente[d.id] ?: emptyList(); if (i < 0) AutoSchnitt.Quelle(false, 0, 3500) else if (x < 0) AutoSchnitt.Quelle(true, 0, d.dauer, momente = m) else AutoSchnitt.Quelle(true, 0, d.dauer, bl[i].zeiten, w[x].wert, m, w[x].ruhig, w[x].spitzen, w[x].staerke) }
    }
    /** Stellen, die Piks als Moment vorschlägt (ms) */
    fun vorschlaege(d: Ding, melde: (String, Float) -> Unit, ab: () -> Boolean): List<Long> { val q = quellen(listOf(d), emptyMap(), melde, ab)[0]; return q.spitzen.indices.sortedByDescending { q.staerke[it] }.take(8).map { q.spitzen[it] }.sorted() }
}
