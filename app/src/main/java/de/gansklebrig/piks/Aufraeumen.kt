package de.gansklebrig.piks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView

/** Findet, was weg kann. Es wird nur vorgeschlagen; gelöscht wird erst auf Knopfdruck, und auch dann nur in den Papierkorb. */
object Aufraeumen {
    /** [schaerfe]: 0 = verwaschen, ab etwa 0,2 brauchbar · [klein]: 16×16 Graubild zum Vergleichen */
    class Guete(val geaendert: Long, val schaerfe: Float, val klein: ByteArray)
    const val UNSCHARF = .165f
    private val werte = java.util.concurrent.ConcurrentHashMap<Long, Guete>(); private var gelesen = false
    @Volatile var laeuft = false; private set
    @Volatile private var halt = false
    private fun lesen() { if (gelesen) return; Lager.db.rawQuery("SELECT id, geaendert, schaerfe, klein FROM guete", null).use { while (it.moveToNext()) werte[it.getLong(0)] = Guete(it.getLong(1), it.getFloat(2), it.getBlob(3)) }; gelesen = true }
    fun halten() { halt = true }
    /** Wer zuletzt fragt, bekommt den Stand, auch wenn der Lauf schon vorher begann */
    @Volatile private var fort: (Int, Int) -> Unit = { _, _ -> }; @Volatile private var fertig: () -> Unit = {}
    fun start(fort: (Int, Int) -> Unit, fertig: () -> Unit) {
        this.fort = fort; this.fertig = fertig; halt = false; if (laeuft) return; laeuft = true
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            try {
                nachmessen(Lager.alle, { halt }) { i, n -> haupt.post { this.fort(i, n) } }
                Doppelt.lesen(Lager.ctx, Sicht.sichtbar, { halt }) { i, n -> if (i % 10 == 0) haupt.post { this.fort(i, n) } }
            } catch (e: Exception) { android.util.Log.w("piks", "Aufräumen", e) }
            laeuft = false; haupt.post { this.fertig() }
        }, "guete").start()
    }
    /** Misst, was von [l] noch fehlt */
    fun nachmessen(l: List<Medium>, ab: () -> Boolean, fort: (Int, Int) -> Unit) {
        lesen(); val offen = l.filter { it.art == BILD && !it.gif && werte[it.id]?.geaendert != it.geaendert }; val neu = ArrayList<Pair<Long, Guete>>()
        fun sichern() { if (neu.isEmpty()) return; val t = ArrayList(neu); neu.clear(); Lager.tat { t.forEach { (id, g) -> Lager.db.execSQL("INSERT OR REPLACE INTO guete VALUES(?,?,?,?)", arrayOf<Any>(id, g.geaendert, g.schaerfe, g.klein)) } } }
        for ((i, m) in offen.withIndex()) { if (ab()) break; runCatching { Vorschau.lesen(m, 400)?.let { messen(it, m.geaendert) } }.getOrNull()?.let { werte[m.id] = it; neu += m.id to it }; if (neu.size >= 100) sichern(); if (i % 10 == 0) fort(i, offen.size) }
        sichern()
    }
    private fun messen(b0: Bitmap, geaendert: Long): Guete {
        val f = 400f / maxOf(b0.width, b0.height); val soft = if (b0.config != Bitmap.Config.ARGB_8888) b0.copy(Bitmap.Config.ARGB_8888, false) else b0
        val b = if (f < .95f) Bitmap.createScaledBitmap(soft, maxOf(1, (soft.width * f).toInt()), maxOf(1, (soft.height * f).toInt()), true) else soft
        val w = b.width; val h = b.height; val p = IntArray(w * h); b.getPixels(p, 0, w, 0, 0, w, h); val g = IntArray(w * h) { val c = p[it]; ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8 }
        return Guete(geaendert, schaerfe(g, w, h), klein(g, w, h))
    }
    /** Wie fein sind die Kanten in den sechs kontrastreichsten von 36 Feldern? So zählt ein scharfes Motiv auch vor verschwommenem oder schwarzem Hintergrund. */
    fun schaerfe(g: IntArray, w: Int, h: Int): Float {
        if (w < 24 || h < 24) return 1f
        val d = LongArray(36); val l = LongArray(36); val n = IntArray(36)
        for (y in 1 until h - 1) for (x in 1 until w - 1) { val i = y * w + x; val k = y * 6 / h * 6 + x * 6 / w; d[k] += (Math.abs(g[i + 1] - g[i - 1]) + Math.abs(g[i + w] - g[i - w])).toLong(); l[k] += Math.abs(4 * g[i] - g[i - 1] - g[i + 1] - g[i - w] - g[i + w]).toLong(); n[k]++ }
        val o = (0 until 36).filter { n[it] > 0 }.sortedByDescending { d[it].toFloat() / n[it] }.take(6); val dd = o.map { d[it].toFloat() / n[it] }.average(); val ll = o.map { l[it].toFloat() / n[it] }.average()
        return (ll / (dd + 4)).toFloat()
    }
    fun klein(g: IntArray, w: Int, h: Int): ByteArray { val s = LongArray(256); val n = IntArray(256); for (y in 0 until h) for (x in 0 until w) { val k = y * 16 / h * 16 + x * 16 / w; s[k] += g[y * w + x].toLong(); n[k]++ }; return ByteArray(256) { (s[it] / maxOf(1, n[it])).toInt().toByte() } }
    /** Gleicht das Muster von Hell und Dunkel fast genau? Einfarbige Bilder gelten nie als ähnlich. */
    fun aehnlich(a: ByteArray, b: ByteArray): Boolean {
        var ma = 0.0; var mb = 0.0; for (i in 0 until 256) { ma += a[i].toInt() and 255; mb += b[i].toInt() and 255 }; ma /= 256; mb /= 256; if (Math.abs(ma - mb) > 25) return false
        var ab = 0.0; var aa = 0.0; var bb = 0.0; for (i in 0 until 256) { val x = (a[i].toInt() and 255) - ma; val y = (b[i].toInt() and 255) - mb; ab += x * y; aa += x * x; bb += y * y }
        return aa > 256 * 9 && bb > 256 * 9 && ab / Math.sqrt(aa * bb) > .93
    }

    /** Dasselbe Foto in anderer Qualität, das beste vorn (siehe [Motiv]). Nur schon gemessene Bilder. */
    fun gleicheMotive(alle: List<Medium>, ab: () -> Boolean = { false }): List<List<Medium>> { lesen(); return Motiv.gruppen(alle.filter { it.art == BILD && !it.gif }.mapNotNull { m -> werte[m.id]?.takeIf { it.geaendert == m.geaendert }?.let { Motiv.Bild(m, it.klein, m.breite, m.hoehe, m.groesse, m.datum) } }, ab, ::grau).sortedByDescending { it[0].datum } }
    private val graue = object : android.util.LruCache<String, IntArray>(400) {}
    private fun grau(m: Medium, w: Int, h: Int): IntArray? { val k = "${m.id}/${m.geaendert}/$w/$h"; graue.get(k)?.let { return it }
        return runCatching { val b0 = Vorschau.lesen(m, 400) ?: return null; val b = Bitmap.createScaledBitmap(if (b0.config != Bitmap.Config.ARGB_8888) b0.copy(Bitmap.Config.ARGB_8888, false) else b0, w, h, true); val p = IntArray(w * h); b.getPixels(p, 0, w, 0, 0, w, h); IntArray(w * h) { val c = p[it]; ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8 } }.getOrNull()?.also { graue.put(k, it) } }

    /** Darf nie vorgeschlagen werden: Favoriten und bearbeitete Bilder */
    fun geschuetzt(m: Medium) = m.id in Lager.fav || Lager.original.containsKey(m.id)
    /** Reihen fast gleicher Bilder, höchstens zehn Minuten auseinander; das beste steht vorn. */
    fun gruppen(): List<List<Medium>> {
        lesen(); val l = Sicht.sichtbar.filter { it.art == BILD && !it.gif && werte[it.id] != null }; val o = ArrayList<List<Medium>>(); val weg = HashSet<Long>()
        for (i in l.indices) { val a = l[i]; if (a.id in weg) continue; val r = arrayListOf(a); var letzte = a; val ga = werte[a.id]!!; val quer = a.breite > a.hoehe
            var j = i + 1; while (j < l.size && letzte.datum - l[j].datum <= 600_000) { val b = l[j]; if (b.id !in weg && (b.breite > b.hoehe) == quer && aehnlich(ga.klein, werte[b.id]!!.klein)) { r += b; letzte = b; weg += b.id }; j++ }
            if (r.size > 1) { /* Schärfe wird verkleinert gemessen, darum zählt eine höhere Auflösung zuerst */ val voll = r.maxOf { it.breite.toLong() * it.hoehe } * 9 / 10; o += r.sortedWith(compareByDescending<Medium> { geschuetzt(it) }.thenByDescending { it.breite.toLong() * it.hoehe >= voll }.thenByDescending { werte[it.id]!!.schaerfe }.thenByDescending { it.groesse }) } }
        return o
    }
    fun unscharfe() = Sicht.sichtbar.filter { it.art == BILD && !it.gif && !screenshot(it) && !geschuetzt(it) && (werte[it.id]?.schaerfe ?: 1f) < UNSCHARF }
    fun grosse() = Sicht.sichtbar.filter { it.art == VIDEO && it.groesse > 100_000_000 && !geschuetzt(it) }
    fun alteScreenshots() = (System.currentTimeMillis() - 90L * 86400000).let { g -> Sicht.sichtbar.filter { screenshot(it) && it.datum < g && !geschuetzt(it) } }
    fun screenshot(m: Medium) = m.pfad.contains("screenshot", true) || m.name.startsWith("Screenshot", true)
}

class AufraeumSeite(c: Context) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val s = c.spalte(); private val stand = c.text("Piks schaut deine Bilder durch …", 15f, Stil.MATT); private var weg = false
    init {
        setBackgroundColor(Stil.grund); isClickable = true; val r = c.spalte(); addView(r, rahmen())
        r.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(4), Rand.oben, dp(4), 0); addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { zurueck() }); addView(c.titel("Aufräumen", 23f)) })
        r.addView(c.text("Hier wird nichts von selbst gelöscht. Du entscheidest, und alles liegt danach 30 Tage im Papierkorb. Favoriten und bearbeitete Bilder schlägt Piks nie vor.", 15f, Stil.MATT).apply { setPadding(dp(20), dp(4), dp(20), dp(10)); setLineSpacing(0f, 1.15f) })
        r.addView(stand.apply { setPadding(dp(20), 0, dp(20), dp(8)) }); r.addView(ScrollView(c).apply { addView(s) }, lin(VOLL, 0, 1f)); bauen(); los()
    }
    private fun los() = Aufraeumen.start({ i, n -> stand.text = "Piks schaut deine Bilder durch: ${zahl(i)} von ${zahl(n)}" }) { if (!weg) { stand.visibility = GONE; bauen() } }
    private fun bauen() = Lager.io.execute {
        val dp = Doppelt.gruppen(); val fa = Doppelt.fassungen(); val g = Aufraeumen.gruppen(); val u = Aufraeumen.unscharfe(); val v = Aufraeumen.grosse(); val t = Aufraeumen.alteScreenshots()
        haupt.post { if (weg) return@post; val c = context; val a = c.act; s.removeAllViews()
            fun z(res: Int, n: String, x: String, l: Int, tun: () -> Unit) = s.addView(c.zeile(res, n, if (l == 0) "Nichts gefunden" else x, if (l == 0) "" else zahl(l), if (l == 0) Stil.MATT else Stil.TEXT) { if (l > 0) tun() })
            fun liste(n: String, q: () -> List<Medium>) = a.schichtAuf(RasterSeite(c, n, q)).also { Meldung.zeigen(a, "Lange drücken und weiterziehen wählt mehrere aus.") }
            z(R.drawable.ic_raster, "Doppelte Bilder und Videos", (if (dp.isEmpty()) "" else "Mehrfach dieselbe Datei, " + bytes(dp.sumOf { r -> r.drop(1).sumOf { it.groesse } }) + " zu holen") + (if (dp.isNotEmpty() && fa.isNotEmpty()) ". " else "") + if (fa.isEmpty()) "" else "${zahl(fa.size)}-mal dasselbe Foto in anderer Qualität", dp.size + fa.size) { a.schichtAuf(AehnlichSeite(c, true)) }
            z(R.drawable.ic_album, "Fast gleiche Bilder", "Mehrmals dasselbe fotografiert, zusammen " + bytes(g.sumOf { r -> r.drop(1).sumOf { it.groesse } }) + " zu holen", g.size) { a.schichtAuf(AehnlichSeite(c)) }
            z(R.drawable.ic_filter, "Unscharfe Bilder", bytes(u.sumOf { it.groesse }), u.size) { liste("Unscharfe Bilder") { Aufraeumen.unscharfe() } }
            z(R.drawable.ic_play, "Große Videos", "Über 100 MB, zusammen " + bytes(v.sumOf { it.groesse }), v.size) { liste("Große Videos") { Aufraeumen.grosse() } }
            if (Wolke.angemeldet(c)) { val si = Wolke.sichere(); z(R.drawable.ic_wolke, "Schon in OneDrive gesichert", "Geprüft dort vorhanden, belegen hier " + bytes(si.sumOf { it.groesse }), si.size) { a.schichtAuf(WolkeSeite(c)) } }
            else s.addView(c.zeile(R.drawable.ic_wolke, "OneDrive verbinden", "Dann zeigt Piks, was schon gesichert ist") { a.schichtAuf(WolkeSeite(c)) })
            z(R.drawable.ic_handy, "Alte Bildschirmfotos", "Älter als drei Monate, " + bytes(t.sumOf { it.groesse }), t.size) { liste("Alte Bildschirmfotos") { Aufraeumen.alteScreenshots() } } }
    }
    override fun datenNeu() { if (!Aufraeumen.laeuft) los() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); weg = true; Aufraeumen.halten() }
    override fun zurueck(): Boolean { context.act.schichtAb(this, true); return true }
}

/** Fast gleiche Bilder nebeneinander: antippen markiert zum Löschen, lange drücken zeigt groß. Das letzte einer Reihe lässt sich nicht markieren. */
class AehnlichSeite(c: Context, /** dieselbe Datei mehrfach statt ähnlicher Bilder, siehe [Doppelt] */ private val doppelt: Boolean = false, /** nur in einem Ordner suchen: sein Name und was darin liegt; mit Unterordnern */ private val nur: Pair<String, () -> List<Medium>>? = null) : FrameLayout(c), Schicht {
    @Volatile private var zu = false; private var gelesen = nur == null
    override val leisten get() = true
    private var reihen: List<List<Medium>> = emptyList(); /** Reihe mit demselben Foto in anderer Qualität? Dieselbe Datei ist immer gleich groß; ein Bild kann vorn in beiden Arten von Reihen stehen */ private fun kleinere(r: List<Medium>) = doppelt && r.any { it.groesse != r[0].groesse }; private val weg = LinkedHashSet<Long>(); private val knopf = c.knopf("", true) { loeschen() }; private val liste = ListView(c); private val leer = c.text("Suche …", 16f, Stil.MATT)
    private val anpasser = object : BaseAdapter() { override fun getCount() = reihen.size; override fun getItem(i: Int) = reihen[i]; override fun getItemId(i: Int) = i.toLong(); override fun getView(i: Int, v: View?, p: ViewGroup): View = reihe(reihen[i]) }
    init {
        setBackgroundColor(Stil.grund); isClickable = true; val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(4), Rand.oben, dp(4), 0); addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { zurueck() }); addView(c.titel(if (nur != null) "Doppelte in „${nur.first}“" else if (doppelt) "Doppelte" else "Fast gleiche Bilder", 23f)) })
        s.addView(c.text((if (doppelt) "Vorn steht, was bleibt. Vor dem Löschen vergleicht Piks Byte für Byte. " + (if (nur != null) "Name und Datum dürfen anders sein, nur Ähnliches zählt nicht. Dasselbe Foto in schlechterer Qualität steht mit dabei, das beste bleibt. " else "Dasselbe Foto in schlechterer Qualität steht mit dabei, das beste bleibt. ") else "Vorn steht jeweils das mit der besten Qualität: erst höhere Auflösung, dann Schärfe. ") + "Antippen markiert zum Löschen, lange drücken zeigt groß.", 14f, Stil.MATT).apply { setPadding(dp(20), 0, dp(20), dp(8)) })
        val k = FrameLayout(c); k.addView(liste.apply { divider = null; selector = android.graphics.drawable.ColorDrawable(0); adapter = anpasser }, rahmen()); k.addView(leer, rahmen(INHALT, INHALT, Gravity.CENTER)); s.addView(k, lin(VOLL, 0, 1f))
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(8), dp(16), dp(10) + Rand.unten); addView(c.knopf(if (doppelt) "Überall nur eins" else "Überall nur das beste") { for (r in reihen) nurBestes(r); neu(); if (weg.isEmpty() && reihen.isNotEmpty()) Meldung.zeigen(c.act, "Was übrig ist, sind Favoriten oder bearbeitete Bilder. Die schlägt Piks nie vor.") }, lin(0, INHALT, 1f)); addView(knopf, lin(0, INHALT, 1f).apply { marginStart = dp(10) }) }); neu(); if (nur == null) lesen() else suchen()
    }
    private fun suchen() { val app = context.applicationContext; Thread { runCatching { Doppelt.lesen(app, nur!!.second(), { zu }) { i, n -> if (i % 5 == 0) haupt.post { if (!gelesen) leer.text = "Vergleicht gleich große Dateien: ${zahl(i)} von ${zahl(n)}" } } }.onFailure { android.util.Log.w("piks", "Doppelte im Ordner", it) }; runCatching { Aufraeumen.nachmessen(nur!!.second(), { zu }) { i, n -> haupt.post { if (!gelesen) leer.text = "Vergleicht Fotos: ${zahl(i)} von ${zahl(n)}" } } }.onFailure { android.util.Log.w("piks", "Fotos im Ordner", it) }; haupt.post { gelesen = true; if (!zu) lesen() } }.start() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); zu = true }
    private fun nurBestes(r: List<Medium>) { r.forEachIndexed { i, m -> if (i == 0 || Aufraeumen.geschuetzt(m)) weg -= m.id else weg += m.id } }
    private fun lesen() = Lager.io.execute { val q = nur?.second?.invoke() ?: Sicht.sichtbar; val g = if (doppelt) Doppelt.gruppen(q) + Doppelt.fassungen(q) else Aufraeumen.gruppen(); haupt.post { reihen = g; val da = g.flatten().map { it.id }.toHashSet(); weg.retainAll(da); leer.visibility = if (g.isEmpty()) VISIBLE else GONE; leer.text = if (doppelt) "Nichts Doppeltes" else "Keine fast gleichen Bilder"; neu() } }
    private fun neu() { knopf.text = if (weg.isEmpty()) "Nichts markiert" else "${zahl(weg.size)} löschen"; knopf.alpha = if (weg.isEmpty()) .4f else 1f; anpasser.notifyDataSetChanged() }
    private fun loeschen() { val l = reihen.flatten().filter { it.id in weg }; if (l.isEmpty()) return; val t = bytes(l.sumOf { it.groesse }); Blatt.frage(context, if (l.size == 1) (if (doppelt) "1 Datei löschen?" else "1 Bild löschen?") else "${zahl(l.size)} ${if (doppelt) "Dateien" else "Bilder"} löschen?", "Zusammen $t. Sie liegen noch 30 Tage im Papierkorb.", "In den Papierkorb") { if (doppelt) geprueft(l) else Aktionen.loeschen(context.act, l) { weg.clear(); neu() } } }
    /** Gelöscht wird nur, was mit dem, das bleibt, Byte für Byte übereinstimmt; eine kleinere Fassung nur, wenn die größere noch da ist */
    private fun geprueft(l: List<Medium>) { val a = context.act; val r = reihen; val an = l.mapTo(HashSet()) { it.id }
        /** dasselbe Foto in besserer Qualität, das stehen bleibt */ fun besser(m: Medium) = r.firstOrNull { m in it && kleinere(it) }?.firstOrNull { it.id !in an }
        fun da(m: Medium) = runCatching { a.contentResolver.openInputStream(m.uri)!!.use { it.read() >= 0 } }.getOrDefault(false)
        Thread { val gut = ArrayList<Pair<Medium, Medium>>(); Rechnet.mit("Piks vergleicht Byte für Byte") { lf -> for ((i, m) in l.withIndex()) { lf.stand(i.toFloat() / l.size); val g = r.firstOrNull { m in it && !kleinere(it) }; val b = g?.firstOrNull { it.id !in an }; if (b != null) { if (Doppelt.gleich(a, m, b)) gut += m to b; continue }
            val f = besser(m); if (f != null) { if (da(f)) gut += m to f; continue }; /* auch das erste der Gruppe geht, weil es das Foto besser gibt */ val e = g?.firstOrNull { it.id != m.id && besser(it) != null } ?: continue; val x = besser(e)!!; if (Doppelt.gleich(a, m, e) && da(x)) gut += m to x } }
            haupt.post { if (a.isDestroyed) return@post; if (gut.isEmpty()) { Meldung.zeigen(a, "Diese Dateien haben sich geändert. Es wurde nichts gelöscht."); return@post }; Aktionen.loeschen(a, gut.map { it.first }) { Lager.io.execute { gut.forEach { (m, b) -> Doppelt.uebergeben(m, b) }; Lager.neu() }; weg.clear(); neu() } } }.start() }
    private val lagen = HashMap<Long, Int>()
    private fun reihe(r: List<Medium>): View { val c = context; val s = c.spalte()
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(6), dp(8), 0); addView(c.text(if (kleinere(r)) "Dasselbe Foto, " + r.joinToString(" und ") { "${it.breite} × ${it.hoehe} (${bytes(it.groesse)})" } else if (doppelt) "${r.size}-mal, " + r.map { Ordner.schoen(it.pfad.substringAfterLast('/')) }.distinct().joinToString(", ") else Tag.voll(r[0].datum), 14f, Stil.MATT).apply { maxLines = 2 }, lin(0, INHALT, 1f)); addView(c.text(if (doppelt) "Nur eins" else "Nur das beste", 14f, Stil.GOLD, 600).apply { gravity = Gravity.CENTER; minHeight = dp(44); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { nurBestes(r); neu() } }) })
        s.addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(LinearLayout(c).apply { setPadding(dp(16), 0, dp(16), dp(8)); r.forEachIndexed { i, m -> addView(Karte(c, m, r, i == 0), lin(dp(128), dp(150)).apply { marginEnd = dp(6) }) } })
            // nach einer Aktion steht die Reihe wieder genau dort, wo sie war
            val k = r[0].id; val x = lagen[k] ?: 0; if (x > 0) addOnLayoutChangeListener(object : View.OnLayoutChangeListener { override fun onLayoutChange(v: View, a: Int, b: Int, e: Int, f: Int, g: Int, h: Int, i: Int, j: Int) { v.removeOnLayoutChangeListener(this); v.scrollTo(x, 0) } }); setOnScrollChangeListener { _, n, _, _, _ -> lagen[k] = n } }); return s }
    private inner class Karte(c: Context, val m: Medium, val r: List<Medium>, val bestes: Boolean) : View(c) {
        private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        init { val an = m.id in weg; contentDescription = (if (doppelt) (if (bestes) "Erstes" else if (kleinere(r)) "Schlechtere Fassung" else "Doppeltes") else if (bestes) "Bestes Bild" else "Ähnliches Bild") + if (an) ", wird gelöscht" else ", bleibt"
            setOnClickListener { if (m.id in weg) weg -= m.id else if (r.count { it.id !in weg } <= 1) Meldung.zeigen(c.act, "Eines bleibt immer stehen.") else weg += m.id; neu() }
            setOnLongClickListener { val b = Betrachter(c, { r }, m); c.act.schichtAuf(b); b.auf(null); true } }
        override fun onDraw(cv: Canvas) {
            val an = m.id in weg; val e = Vorschau.hole(m, width) ?: run { Vorschau.bitte(m, width, ::invalidate); Vorschau.irgendeine(m) }; val z = Rect(0, 0, width, height); p.alpha = 255
            if (e == null) { p.color = Stil.GOLD_TON; cv.drawRect(z, p) } else { val b = e.bild; val v = width.toFloat() / height; val w = minOf(b.width.toFloat(), b.height * v); val h = w / v; p.alpha = if (an) 90 else 255; cv.drawBitmap(b, Rect(((b.width - w) / 2).toInt(), ((b.height - h) / 2).toInt(), ((b.width + w) / 2).toInt(), ((b.height + h) / 2).toInt()), z, p) }
            p.alpha = 255; p.typeface = Stil.schrift(context, 600); p.textSize = dpf(13f); p.textAlign = Paint.Align.CENTER
            val t = if (an) "Wird gelöscht" else if (Aufraeumen.geschuetzt(m)) "Geschützt" else if (bestes) (if (kleinere(r)) "Beste Qualität" else if (doppelt) "Bleibt" else "Bestes") else ""; if (t.isNotEmpty()) { p.color = 0xB3000000.toInt(); cv.drawRect(0f, height - dpf(28f), width.toFloat(), height.toFloat(), p); p.color = if (an) Stil.WARN else Stil.GOLD; cv.drawText(t, width / 2f, height - dpf(9f), p) }
            if (bestes && !an) { p.style = Paint.Style.STROKE; p.strokeWidth = dpf(2f); p.color = Stil.GOLD; cv.drawRect(dpf(1f), dpf(1f), width - dpf(1f), height - dpf(1f), p); p.style = Paint.Style.FILL }
        }
    }
    override fun datenNeu() { if (gelesen) lesen() }
    override fun zurueck(): Boolean { context.act.schichtAb(this, true); return true }
}
