package de.gansklebrig.piks

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Sieht sich ein Video einmal klein durch und hört hinein (Rechnung in [Sehen]). Das Ergebnis bleibt gemerkt. Nur auf dem Gerät. */
object Auge {
    class Blick(val zeiten: LongArray, val werte: Array<FloatArray>)
    private const val TON_BIS = 4 * 60_000L
    fun sehen(c: Context, m: Medium, von: Long, bis: Long, ab: () -> Boolean, fort: (Float) -> Unit): Blick {
        val f = File(File(c.cacheDir, "blicke").apply { mkdirs() }, "${m.id}_${m.geaendert}_${m.groesse}_${von}_${bis}_1"); if (!m.geheim) lesen(f)?.let { return it }
        val t0 = android.os.SystemClock.elapsedRealtime(); val n = ((bis - von) / 100).toInt(); val ton = if (n in 5..(TON_BIS / 100).toInt()) Spaeter("augeton") { h -> lautheit(c, m, von, n) { h() || ab() } } else null
        try { var s: Sehen? = null
            Beruhigen.ansehen(c, m, von, bis, ab, fort, { b, h -> s = Sehen(b, h) }) { t, g, w -> s!!.bild(t, g, w) }
            val (z, w) = s!!.fertig(ton?.holen(ab) ?: FloatArray(0), von); android.util.Log.i("piks", "Auge: ${m.dauer} ms Video, ${z.size} Bilder in ${android.os.SystemClock.elapsedRealtime() - t0} ms"); return Blick(z, w).also { if (z.isNotEmpty() && !m.geheim) ablegen(f, it) }
        } catch (e: InterruptedException) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Auge ${if (m.geheim) "Tresor" else m.name}", e); return Blick(LongArray(0), emptyArray()) } finally { ton?.ende() }
    }
    private fun lautheit(c: Context, m: Medium, von: Long, n: Int, ab: () -> Boolean): FloatArray { val je = Takt.RATE / 10; val o = FloatArray(n); var k = 0; var s = 0.0; FilmTon.lesen(c, m.uri, von * 1000, n * (FilmTon.RATE / 10).toLong(), FilmTon.Mono { p, l -> for (i in 0 until l) { s += p[i] * p[i]; if (++k % je == 0) { val q = k / je - 1; if (q < n) o[q] = Math.sqrt(s / je).toFloat(); s = 0.0 } } }, abbruch = ab); return if (o.all { it < 1e-5f }) FloatArray(0) else o }
    private fun lesen(f: File): Blick? { if (!f.exists()) return null; return runCatching { val b = java.nio.ByteBuffer.wrap(f.readBytes()); val n = b.int; require(n in 1..100_000); val z = LongArray(n) { b.long }; val w = Array(n) { FloatArray(AutoSchnitt.SPALTEN) { b.float } }; require(!b.hasRemaining()); f.setLastModified(System.currentTimeMillis()); Blick(z, w) }.getOrElse { f.delete(); null } }
    private fun ablegen(f: File, x: Blick) { runCatching { val b = java.nio.ByteBuffer.allocate(4 + x.zeiten.size * (8 + 4 * AutoSchnitt.SPALTEN)); b.putInt(x.zeiten.size); x.zeiten.forEach { b.putLong(it) }; x.werte.forEach { r -> r.forEach { b.putFloat(it) } }; val t = File(f.path + ".neu"); t.writeBytes(b.array()); t.renameTo(f); f.parentFile?.listFiles()?.sortedByDescending { it.lastModified() }?.drop(600)?.forEach { it.delete() } } }
}

/** Macht aus Aufnahmen bewertete [AutoSchnitt.Quelle]n. Einmal Angesehenes bleibt im Speicher. Hintergrund-Thread. */
object AutoQuellen {
    private val blicke = object : LinkedHashMap<String, Auge.Blick>(32, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Auge.Blick>?) = size > 1000 }
    /** [q] = (Medium, von, bis) */
    fun holen(c: Context, q: List<Triple<Long, Long, Long>>, medien: List<Medium>, momente: List<List<AutoSchnitt.Moment>>, lf: Rechnet.Lauf, halt: () -> Boolean): List<AutoSchnitt.Quelle> {
        val blick = arrayOfNulls<Auge.Blick>(medien.size); val dran = java.util.concurrent.atomic.AtomicInteger(); val videos = medien.indices.filter { medien[it].art == VIDEO }; val stand = java.util.concurrent.atomic.AtomicIntegerArray(medien.size)
        fun arbeiten(h: () -> Boolean) { while (true) { val i = videos.getOrNull(dran.getAndIncrement()) ?: return; val m = medien[i]
            // Kürzere Videos gleich ganz ansehen, dann passt das Ergebnis auch noch, wenn der Ausschnitt sich ändert
            val (a, b) = if (m.dauer <= 60_000) 0L to m.dauer else q[i].second to minOf(q[i].third, m.dauer); val k = "${m.id}/${m.geaendert}/$a/$b"
            blick[i] = synchronized(blicke) { blicke[k] } ?: Auge.sehen(c, m, a, b, { h() || halt() }) { x -> stand.set(i, (x * 1000).toInt()); var s = 0; for (j in 0 until stand.length()) s += stand.get(j); lf.stand(s / 1000f / maxOf(1, videos.size)) }.also { if (it.zeiten.isNotEmpty()) synchronized(blicke) { blicke[k] = it } }; stand.set(i, 1000) } }
        val zweiter = if (videos.size > 1) Spaeter("auge2") { h -> arbeiten(h) } else null; try { arbeiten { false }; zweiter?.holen(halt) } finally { zweiter?.ende() }
        lf.text = "Der Schnitt entsteht"; lf.stand(-1f); val nr = medien.indices.filter { blick[it] != null && blick[it]!!.zeiten.isNotEmpty() }; val w = AutoSchnitt.bewerten(nr.map { blick[it]!!.werte }, nr.map { blick[it]!!.zeiten }, nr.map { medien[it].dauer })
        val dop = Doppelt.schonDa(c, medien, medien.indices.filter { momente[it].isNotEmpty() }.mapTo(HashSet()) { medien[it].id }, halt)
        return medien.mapIndexed { i, m -> val x = nr.indexOf(i); if (m.art != VIDEO) AutoSchnitt.Quelle(false, 0, 3500, doppelt = m.id in dop) else { val mo = momente[i].filter { it.zeit in q[i].second..q[i].third }; val bis = minOf(q[i].third, m.dauer); if (x < 0) AutoSchnitt.Quelle(true, q[i].second, bis, momente = mo) else AutoSchnitt.Quelle(true, q[i].second, bis, blick[i]!!.zeiten, w[x].wert, mo, w[x].ruhig, w[x].spitzen, w[x].staerke, m.id in dop) } }
    }
}

/** Ein gemerkter Edit: Rhythmus, Übergänge, Effekte und Look, ohne Bilder und Musik */
class Vorlage(val id: Long, val name: String, val werte: JSONObject) {
    val schlaege: IntArray get() { val a = werte.getJSONArray("st"); return IntArray(a.length()) { a.getJSONObject(it).optInt("s", 4) } }
    val stuecke get() = werte.getJSONArray("st").length()
    /** Legt das Muster auf [p]; hat der Film mehr Stücke, fängt es von vorn an. [laengen] = auch den Rhythmus */
    fun anwenden(p: FilmPlan, laengen: Boolean) {
        val a = werte.getJSONArray("st"); if (a.length() == 0) return; val per = p.takt?.let { 60000 / it.bpm }
        p.ueber = werte.optInt("ue").coerceIn(0, 7); p.fx = werte.optInt("fx"); p.fxWo = werte.optInt("fw", 1).coerceIn(0, 2); p.fxKraft = werte.optDouble("fk", .6).toFloat(); p.feuer = werte.optDouble("fe", 0.0).toFloat(); p.spur = werte.optDouble("sp", 0.0).toFloat(); p.weich = werte.optBoolean("we", true); p.look = werte.optJSONObject("lo")?.let { o -> runCatching { Looks.lies(o.toString()) }.getOrNull() }
        p.clips.forEachIndexed { i, k -> val s = a.getJSONObject(i % a.length()); if (k.m.id == Clip.TAFEL) return@forEachIndexed; k.ueber = s.optInt("u", -1).coerceIn(-1, 7); k.fx = s.optInt("x", -1); if (k.video) { k.rampe = s.optInt("r").coerceIn(0, 3); k.tempo = s.optDouble("t", 1.0).toFloat().coerceIn(.25f, 4f) }
            if (!laengen) return@forEachIndexed
            if (p.getaktet && per != null) { var n = maxOf(1, s.optInt("s", 4)); while (k.video && n > 1 && n * per * k.mittel(n) > k.m.dauer) n--; k.schlaege = n }
            else { val l = s.optLong("l", 2000).coerceAtLeast(200); if (!k.video) k.bis = l else { val b = (l * k.mittel(0)).toLong().coerceAtMost(k.m.dauer); if (k.von + b > k.m.dauer) k.von = k.m.dauer - b; k.bis = k.von + b } } }
    }
}
object Vorlagen {
    fun alle(): List<Vorlage> { val o = ArrayList<Vorlage>(); Lager.db.rawQuery("SELECT id, name, werte FROM vorlage ORDER BY id DESC", null).use { while (it.moveToNext()) { val i = it.getLong(0); val n = it.getString(1); val t = it.getString(2); runCatching { val v = Vorlage(i, n, JSONObject(t)); if (v.stuecke > 0) o += v } } }; return o }
    fun merken(name: String, p: FilmPlan) { val g = p.grenzen()
        val j = JSONObject().put("ue", p.ueber).put("fx", p.fx).put("fw", p.fxWo).put("fk", p.fxKraft.toDouble()).put("fe", p.feuer.toDouble()).put("sp", p.spur.toDouble()).put("we", p.weich).also { o -> p.look?.let { o.put("lo", JSONObject(Looks.text(it))) } }
            .put("st", JSONArray(p.clips.withIndex().filter { it.value.m.id != Clip.TAFEL }.map { (i, k) -> JSONObject().put("s", k.schlaege).put("l", (g[i + 1] - g[i]) / 1000).put("u", k.ueber).put("x", k.fx).put("r", k.rampe).put("t", k.tempo.toDouble()) }))
        Lager.db.insert("vorlage", null, ContentValues().apply { put("name", name); put("werte", j.toString()) }) }
    fun umbenennen(id: Long, n: String) = Lager.db.execSQL("UPDATE vorlage SET name=? WHERE id=?", arrayOf<Any>(n, id))
    fun weg(id: Long) = Lager.db.execSQL("DELETE FROM vorlage WHERE id=?", arrayOf<Any>(id))
}

/** Spielt eine fertig gerechnete Vorschau in Schleife: genau das Bild, das auch der Film bekommt */
class ProbeSeite(c: Context, f: File, wort: String, private val v: Float) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private var sp: MediaPlayer? = null; private var schirm: Surface? = null; private val flaeche = TextureView(c)
    init {
        setBackgroundColor(0xFF000000.toInt()); isClickable = true; contentDescription = "Vorschau, antippen hält an"; addView(flaeche, rahmen(VOLL, VOLL, Gravity.CENTER))
        addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0); addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { zurueck() }); addView(c.text(wort, 15f, Stil.TEXT).apply { gravity = Gravity.CENTER }, lin(0, INHALT, 1f)); addView(View(c), lin(dp(48), 1)) }, rahmen(VOLL, INHALT))
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> val b = minOf(width.toFloat(), (height - Rand.oben - dp(60) - Rand.unten) * v).toInt(); val lp = flaeche.layoutParams as LayoutParams; if (width > 0 && lp.width != b) { lp.width = b; lp.height = (b / v).toInt(); flaeche.post { flaeche.requestLayout() } } }
        setOnClickListener { sp?.let { runCatching { if (it.isPlaying) it.pause() else it.start(); Wach.halten(this, "spielt", it.isPlaying) } } }
        flaeche.surfaceTextureListener = object : TextureView.SurfaceTextureListener { override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { schirm = Surface(t); sp = MediaPlayer().apply { setSurface(schirm); isLooping = true; setOnPreparedListener { if (context.act.vorn) { it.start(); Wach.halten(this@ProbeSeite, "spielt", true) } }; setOnErrorListener { _, _, _ -> Meldung.zeigen(context.act, "Die Vorschau lässt sich nicht abspielen."); true }; runCatching { setDataSource(f.path); prepareAsync() } } }
            override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}; override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}; override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { sp?.release(); sp = null; schirm?.release(); schirm = null; return true } }
    }
    override fun pausieren() { runCatching { sp?.takeIf { it.isPlaying }?.pause() }; Wach.halten(this, "spielt", false) }
    override fun zurueck(): Boolean { context.act.schichtAb(this, true); return true }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); sp?.release(); sp = null; Wach.halten(this@ProbeSeite, "spielt", false) }
}
