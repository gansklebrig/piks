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

/** Sieht sich ein Video in kleinen Probebildern an: wie viel Bewegung, Zeichnung und Helles steckt wo? Nur auf dem Gerät. */
object Auge {
    class Blick(val zeiten: LongArray, val werte: Array<FloatArray>)
    fun sehen(c: Context, m: Medium, von: Long, bis: Long, ab: () -> Boolean, fort: (Float) -> Unit): Blick {
        val n = ((bis - von) / 350).toInt().coerceIn(8, 60); val z = LongArray(n) { von + (bis - von) * (2L * it + 1) / (2 * n) }; val w = Array(n) { FloatArray(4) }; var alt: IntArray? = null; var gleich = 0; val r = MediaMetadataRetriever()
        try { r.setDataSource(c, m.uri)
            for (i in 0 until n) { if (ab()) throw InterruptedException("abgebrochen"); fort(i / n.toFloat()); val b0 = r.getScaledFrameAtTime(z[i] * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 64, 64); if (b0 == null) { if (i > 0) w[i] = w[i - 1].copyOf(); continue }
                val b = if (b0.config == Bitmap.Config.HARDWARE) b0.copy(Bitmap.Config.ARGB_8888, false) else b0; val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); var d = 0L; var g = 0L; var h = 0; var s = 0L; val a = alt?.takeIf { it.size == px.size }
                for (k in px.indices) { val p = px[k]; val ro = p shr 16 and 255; val gr = p shr 8 and 255; val bl = p and 255; s += (ro * 3 + gr * 6 + bl) / 10; if (maxOf(ro, gr) > 200 && ro >= bl) h++; if (k % b.width > 0) g += Math.abs(gr - (px[k - 1] shr 8 and 255)); if (a != null) d += Math.abs(gr - (a[k] shr 8 and 255)) + Math.abs(ro - (a[k] shr 16 and 255)) }
                val q = px.size.toFloat(); w[i][0] = d / q; w[i][1] = g / q; w[i][2] = h / q; w[i][3] = s / q
                if (a != null && d == 0L) { gleich++; w[i][0] = if (i > 0) w[i - 1][0] else 0f } else if (gleich > 0) { w[i][0] = w[i][0] / (gleich + 1); gleich = 0 }   // dasselbe Schlüsselbild noch einmal: Bewegung auf die Lücke verteilen
                alt = px }
        } finally { r.release() }
        if (n > 1) w[0][0] = w[1][0]; return Blick(z, w)
    }
}

/** Macht aus Aufnahmen bewertete [AutoSchnitt.Quelle]n. Einmal Angesehenes bleibt im Speicher. Hintergrund-Thread. */
object AutoQuellen {
    private val blicke = object : LinkedHashMap<String, Auge.Blick>(32, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Auge.Blick>?) = size > 200 }
    /** [q] = Medium, von, bis (ms) zu jedem der [medien] */
    fun holen(c: Context, q: List<Triple<Long, Long, Long>>, medien: List<Medium>, momente: List<List<AutoSchnitt.Moment>>, lf: Rechnet.Lauf, halt: () -> Boolean): List<AutoSchnitt.Quelle> {
        val blick = medien.mapIndexed { i, m -> if (m.art != VIDEO) null else { val k = "${m.id}/${m.geaendert}/${q[i].second}/${q[i].third}"; synchronized(blicke) { blicke[k] } ?: Auge.sehen(c, m, q[i].second, minOf(q[i].third, m.dauer), halt) { lf.stand((i + it) / medien.size) }.also { synchronized(blicke) { blicke[k] = it } } } }
        lf.text = "Der Schnitt entsteht"; lf.stand(-1f); val nr = medien.indices.filter { blick[it] != null }; val w = AutoSchnitt.bewerten(nr.map { blick[it]!!.werte }, nr.map { blick[it]!!.zeiten }, nr.map { medien[it].dauer })
        return medien.mapIndexed { i, m -> val x = nr.indexOf(i); if (x >= 0) AutoSchnitt.Quelle(true, q[i].second, minOf(q[i].third, m.dauer), blick[i]!!.zeiten, w[x], momente[i].filter { it.zeit in q[i].second..q[i].third }) else AutoSchnitt.Quelle(false, 0, 3500) }
    }
}

/** Ein gemerkter Edit: Rhythmus, Übergänge, Effekte und Look, ohne Bilder und Musik */
class Vorlage(val id: Long, val name: String, val werte: JSONObject) {
    val schlaege: IntArray get() { val a = werte.getJSONArray("st"); return IntArray(a.length()) { a.getJSONObject(it).optInt("s", 4) } }
    val stuecke get() = werte.getJSONArray("st").length()
    /** Legt das Muster auf [p]; hat der Film mehr Stücke, fängt es von vorn an. [laengen] = auch den Rhythmus */
    fun anwenden(p: FilmPlan, laengen: Boolean) {
        val a = werte.getJSONArray("st"); if (a.length() == 0) return; val per = p.takt?.let { 60000 / it.bpm }
        p.ueber = werte.optInt("ue").coerceIn(0, 7); p.fx = werte.optInt("fx"); p.fxWo = werte.optInt("fw", 1).coerceIn(0, 2); p.fxKraft = werte.optDouble("fk", .6).toFloat(); p.feuer = werte.optDouble("fe", 0.0).toFloat(); p.spur = werte.optDouble("sp", 0.0).toFloat(); p.weich = werte.optBoolean("we", true)
        p.clips.forEachIndexed { i, k -> val s = a.getJSONObject(i % a.length()); if (k.m.id == Clip.TAFEL) return@forEachIndexed; k.ueber = s.optInt("u", -1).coerceIn(-1, 7); k.fx = s.optInt("x", -1); if (k.video) { k.rampe = s.optInt("r").coerceIn(0, 3); k.tempo = s.optDouble("t", 1.0).toFloat().coerceIn(.25f, 4f) }
            if (!laengen) return@forEachIndexed
            if (p.getaktet && per != null) { var n = maxOf(1, s.optInt("s", 4)); while (k.video && n > 1 && n * per * k.mittel(n) > k.m.dauer) n--; k.schlaege = n }
            else { val l = s.optLong("l", 2000).coerceAtLeast(200); if (!k.video) k.bis = l else { val b = (l * k.mittel(0)).toLong().coerceAtMost(k.m.dauer); if (k.von + b > k.m.dauer) k.von = k.m.dauer - b; k.bis = k.von + b } } }
    }
}
object Vorlagen {
    fun alle(): List<Vorlage> { val o = ArrayList<Vorlage>(); Lager.db.rawQuery("SELECT id, name, werte FROM vorlage ORDER BY id DESC", null).use { while (it.moveToNext()) { val i = it.getLong(0); val n = it.getString(1); val t = it.getString(2); runCatching { val v = Vorlage(i, n, JSONObject(t)); if (v.stuecke > 0) o += v } } }; return o }
    fun merken(name: String, p: FilmPlan) { val g = p.grenzen()
        val j = JSONObject().put("ue", p.ueber).put("fx", p.fx).put("fw", p.fxWo).put("fk", p.fxKraft.toDouble()).put("fe", p.feuer.toDouble()).put("sp", p.spur.toDouble()).put("we", p.weich)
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
        setOnClickListener { sp?.let { runCatching { if (it.isPlaying) it.pause() else it.start() } } }
        flaeche.surfaceTextureListener = object : TextureView.SurfaceTextureListener { override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { schirm = Surface(t); sp = MediaPlayer().apply { setSurface(schirm); isLooping = true; setOnPreparedListener { it.start() }; setOnErrorListener { _, _, _ -> Meldung.zeigen(context.act, "Die Vorschau lässt sich nicht abspielen."); true }; runCatching { setDataSource(f.path); prepareAsync() } } }
            override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}; override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}; override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { sp?.release(); sp = null; schirm?.release(); schirm = null; return true } }
        c.act.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    override fun zurueck(): Boolean { context.act.schichtAb(this, true); return true }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); sp?.release(); sp = null; context.act.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
}
