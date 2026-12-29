package de.gansklebrig.piks

import android.content.Context
import android.media.MediaMetadataRetriever
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/**
 * Ein Musikstück aussuchen. Zuerst stehen die Quellen da (zuletzt benutzt, Bandcamp-Sammlung aus Mukke, Ton aus einem Video) und die Ordner, erst dahinter die Lieder.
 * Die Suche geht von der ersten Seite aus über alles, sonst über das, was gerade offen ist. Was aus Mukke angetippt wird, holt Piks erst auf das Handy.
 */
class MusikWahl(c: Context, private val ueber: String = "Musik wählen", private val mitVideo: Boolean = false, private val tun: (Medium) -> Unit) : FrameLayout(c), Schicht {
    override val leisten get() = true
    /** Eine Seite der Auswahl; [stelle]/[rand] = wie weit sie gerollt ist */
    private class Ebene(val art: Int, val name: String = "", val wo: String = "") { var stelle = 0; var rand = 0; /** was hier gesucht wurde, für den Weg zurück */ var wort = "" }
    /** [res] = 0: Überschrift */
    private class Zeile(val res: Int, val t: String, val z: String = "", val r: String = "", val teilen: (() -> Unit)? = null, /** Ordner: wie tief er unter einem aufgeklappten steht, und ob er selbst offen ist (null = keine Unterordner) */ val tief: Int = 0, val offen: Boolean? = null, val klapp: () -> Unit = {}, val tun: () -> Unit = {})
    private companion object { /** aufgeklappte Ordner, solange die App läuft */ val offene = HashSet<String>(); const val START = 0; const val ALLE = 1; const val ZULETZT = 2; const val ORDNER = 3; const val GEHOLT = 4; const val BANDCAMP = 5; const val ALBUM = 6; const val BC_ALLE = 7
        /** Bis zu so vielen Liedern stehen sie gleich auf der ersten Seite, dann gibt es nichts zu ordnen */ const val WENIG = 15; const val MERKEN = 20
        val SORTEN = listOf("Nach Name", "Neueste zuerst", "Kürzeste zuerst") }
    private val weg0 = ArrayList<Ebene>().also { it += Ebene(START) }; private val hier get() = weg0.last()
    private var alleLieder: List<MukkeLied> = MukkeBib.gemerkt() ?: emptyList(); private var weg = false; private var holt = false; private var wort = ""; private var grund = ""; private val schonDa = HashSet<String>(); private val mitMukke = MukkeBib.installiert(c)
    private var sorte = Einst.p(c).getInt("musik_sorte", 0).coerceIn(0, SORTEN.size - 1)
    private val titel = c.titel(ueber, 23f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val leer = c.text("", 15f, Stil.MATT).apply { setPadding(dp(28), 0, dp(28), 0); setLineSpacing(0f, 1.15f); gravity = Gravity.CENTER }; private val feld = Blatt.eingabefeld(c, "", "Suchen")
    private var zeilen: List<Zeile> = emptyList(); private val liste = ListView(c)
    private val anpasser = object : BaseAdapter() {
        override fun getCount() = zeilen.size; override fun getItem(i: Int): Any = zeilen[i]; override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 2; override fun getItemViewType(i: Int) = if (zeilen[i].res == 0) 0 else 1; override fun isEnabled(i: Int) = zeilen[i].res != 0; override fun areAllItemsEnabled() = false
        override fun getView(i: Int, alt: View?, p: ViewGroup): View { val x = zeilen[i]; if (x.res == 0) return if (x.r.isEmpty()) context.bereich(x.t) else context.bereich(x.t, x.r) { x.tun() }
            val v = alt as? LinearLayout ?: context.zeile(R.drawable.ic_ton, "x", "x", "x"); (v.getChildAt(0) as ImageView).setImageResource(x.res)
            fun setz(tag: String, w: String) = v.findViewWithTag<TextView>(tag).apply { text = w; if (tag != "r") { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }; visibility = if (w.isEmpty()) GONE else VISIBLE }
            setz("t", x.t); setz("z", x.z); setz("r", x.r); v.teilenKnopf(x.t, x.teilen); v.klappKnopf(x.t, x.offen == true, if (x.offen == null) null else x.klapp); v.setPadding(context.dp(20 + 20 * x.tief), v.paddingTop, v.paddingRight, v.paddingBottom); return v } }
    init {
        setBackgroundColor(Stil.grund); isClickable = true; val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(4), Rand.oben, dp(16), 0); addView(c.symbol(R.drawable.ic_zurueck, "Zurück") { zurueck() }); addView(titel, lin(0, INHALT, 1f)) })
        s.addView(feld, lin().apply { setMargins(dp(20), dp(4), dp(20), dp(4)) })
        feld.addTextChangedListener(object : TextWatcher { override fun afterTextChanged(e: Editable?) { val w = e.toString().trim(); if (w != wort) { wort = w; hier.stelle = 0; hier.rand = 0; neu() } }
            override fun beforeTextChanged(a: CharSequence?, b: Int, c2: Int, d: Int) {}; override fun onTextChanged(a: CharSequence?, b: Int, c2: Int, d: Int) {} })
        liste.apply { adapter = anpasser; divider = null; selector = android.graphics.drawable.ColorDrawable(0x22C9A24A); setPadding(0, 0, 0, Rand.unten); clipToPadding = false; setOnItemClickListener { _, _, i, _ -> zeilen.getOrNull(i)?.tun?.invoke() } }
        val k = FrameLayout(c); k.addView(liste, rahmen()); k.addView(leer, rahmen(INHALT, INHALT, Gravity.CENTER)); s.addView(k, lin(VOLL, 0, 1f)); neu(); if (mitMukke) laden()
    }

    // ---------- Seiten ----------
    private fun pfad(m: Medium) = m.pfad.trim('/')
    private fun lieder(n: Int) = if (n == 1) "1 Lied" else "${zahl(n)} Lieder"
    private fun merken() { hier.stelle = liste.firstVisiblePosition; hier.rand = (liste.getChildAt(0)?.top ?: 0) - liste.paddingTop }
    private fun auf(e: Ebene) { merken(); hier.wort = wort; tastaturWeg(); wort = ""; weg0 += e; feld.setText(""); neu() }
    private fun passt(vararg s: String) = wort.split(' ').filter { it.isNotEmpty() }.all { w -> s.any { it.contains(w, true) } }
    private fun eigene() = Lager.audio.filter { it.datei == null }
    private fun geholte() = Lager.audio.filter { it.datei != null }
    private fun sortiert(l: List<Medium>) = when (sorte) { 1 -> l.sortedByDescending { it.datum }; 2 -> l.sortedBy { it.dauer }; else -> l.sortedBy { it.name.lowercase() } }
    private fun kopf(n: Int) = Zeile(0, lieder(n), r = if (n > 1) SORTEN[sorte] else "") { sorte = (sorte + 1) % SORTEN.size; Einst.p(context).edit().putInt("musik_sorte", sorte).apply(); hier.stelle = 0; hier.rand = 0; neu() }
    private fun zeile(m: Medium) = Zeile(if (m.art == VIDEO) R.drawable.ic_film else R.drawable.ic_ton, m.name.substringBeforeLast('.'), if (m.datei != null) "Aus Mukke, ${pfad(m)}" else pfad(m).substringAfterLast('/').let { if (it.isEmpty()) "Ohne Ordner" else Ordner.schoen(it) }, dauer(m.dauer), { tastaturWeg(); LiedTeilen.los(context.act, m) }) { fertig(m) }
    private fun zeile(l: MukkeLied, mitAlbum: Boolean = true) = Zeile(R.drawable.ic_ton, l.name, listOf(l.kuenstler, if (mitAlbum) l.album else "").filter { it.isNotEmpty() }.joinToString(", ") + (if (l.bpm > 0) ", ${Math.round(l.bpm)} BPM" else "") + if (l.id in schonDa) ", schon geholt" else "", if (l.dauer > 0) dauer(l.dauer) else "", { tastaturWeg(); if (!LiedTeilen.los(context.act, l)) holen(l) { LiedTeilen.los(context.act, it) } }) { holen(l) }
    /** Die Ordner direkt unter [ab], leere Zwischenstufen übersprungen: Pfad → Zahl der Lieder darin und darunter */
    private fun ordner(l: List<Medium>, ab: String): List<Pair<String, Int>> { val vor = if (ab.isEmpty()) "" else "$ab/"; val gr = l.filter { pfad(it).startsWith(vor) && pfad(it) != ab }.groupBy { vor + pfad(it).substring(vor.length).substringBefore('/') }
        return gr.map { (p, x) -> var q = p; while (x.none { pfad(it) == q }) { val n = x.map { q + "/" + pfad(it).substring(q.length + 1).substringBefore('/') }.toHashSet(); if (n.size != 1) break; q = n.first() }; q to x.size }.sortedBy { it.first.substringAfterLast('/').lowercase() } }
    private fun ordnerZeile(p: String, n: Int): Zeile = if (p.endsWith("/")) p.dropLast(1).let { q -> val w = "Direkt in „${Ordner.schoen(q.substringAfterLast('/'))}“"; Zeile(R.drawable.ic_ordner, w, "Ohne die Unterordner", zahl(n)) { auf(Ebene(ALBUM, w, "n:$q")) } } else Zeile(R.drawable.ic_ordner, Ordner.schoen(p.substringAfterLast('/')), p.substringBeforeLast('/', "").replace("/", " › "), zahl(n)) { auf(Ebene(ORDNER, Ordner.schoen(p.substringAfterLast('/')), p)) }
    /** Ordner mit Pfeil: der Name öffnet ihn, der Pfeil zeigt seine Unterordner gleich hier */
    private fun ast(o: ArrayList<Zeile>, h: List<Medium>, p: String, n: Int, tief: Int = 0) { val unter = if (p.endsWith("/")) emptyList() else ordner(h, p); val z = ordnerZeile(p, n); val auf = p in offene
        o += Zeile(z.res, z.t, if (tief > 0) "" else z.z, z.r, null, tief, if (unter.isEmpty()) null else auf, { merken(); if (!offene.remove(p)) offene += p; neu() }, z.tun); if (auf) unter.forEach { ast(o, h, it.first, it.second, tief + 1) } }
    private fun zuletzt() = (Einst.p(context).getString("musik_zuletzt", "") ?: "").split(',').mapNotNull { it.toLongOrNull() }.mapNotNull { id -> Lager.audio.firstOrNull { it.id == id } ?: Lager.nachId[id]?.takeIf { mitVideo && it.art == VIDEO } }

    private fun bauen(): List<Zeile> { val o = ArrayList<Zeile>(); val e = hier
        fun songs(l: List<Medium>) { val x = l.filter { passt(it.name, it.pfad) }; if (x.isEmpty()) return; o += kopf(x.size); sortiert(x).forEach { o += zeile(it) } }
        fun alben(l: List<MukkeLied>) = l.groupBy { it.album to if (it.album.isEmpty()) it.kuenstler else "" }.entries.sortedBy { (k, v) -> (k.first.ifEmpty { v[0].kuenstler }).lowercase() }.forEach { (k, v) -> val wer = v.map { it.kuenstler }.distinct().let { if (it.size == 1) it[0] else "Verschiedene" }
            o += Zeile(R.drawable.ic_album, k.first.ifEmpty { "Einzelne Lieder" }, wer, zahl(v.size)) { auf(Ebene(ALBUM, k.first.ifEmpty { wer }, k.first + "\u0000" + k.second)) } }
        when (e.art) {
            START -> if (wort.isNotEmpty()) {   // über alles hinweg, nach Quelle getrennt
                    val or = eigene(); val treffer = ordner0(or).filter { passt(it.first.substringAfterLast('/')) }; if (treffer.isNotEmpty()) { o += Zeile(0, "Ordner"); treffer.take(12).forEach { o += ordnerZeile(it.first, it.second) } }
                    songs(or + geholte()); val b = if (mitMukke) alleLieder.filter { passt(it.name, it.kuenstler, it.album) } else emptyList(); if (b.isNotEmpty()) { o += Zeile(0, "In der Bandcamp-Sammlung"); b.take(200).forEach { o += zeile(it) } }
                } else { val z = zuletzt(); val g = geholte(); val h = eigene()
                    if (z.isNotEmpty()) o += Zeile(R.drawable.ic_zuruecksetzen, "Zuletzt benutzt", z.take(3).joinToString(", ") { it.name.substringBeforeLast('.') }, zahl(z.size)) { auf(Ebene(ZULETZT, "Zuletzt benutzt")) }
                    if (mitMukke) o += Zeile(R.drawable.ic_album, "Bandcamp-Sammlung", if (alleLieder.isEmpty()) grund.ifEmpty { "Piks fragt Mukke nach deinen Liedern …" } else "Aus Mukke, nach Alben", if (alleLieder.isEmpty()) "" else zahl(alleLieder.size)) { auf(Ebene(BANDCAMP, "Bandcamp-Sammlung")) }
                    Sicht.musik(context).sorted().map { p -> p to h.count { pfad(it) == p || pfad(it).startsWith("$p/") } }.filter { it.second > 0 }.let { l -> if (l.isNotEmpty() && h.size + g.size > WENIG) { o += Zeile(0, "Deine Musikordner", r = "Ändern") { Sicht.musikWahl(context.act) }; l.forEach { ast(o, h, it.first, it.second) }; o += Zeile(0, "Weitere Quellen") } }
                    if (g.isNotEmpty() && h.size + g.size > WENIG) o += Zeile(R.drawable.ic_holen, "Schon geholt", "Bandcamp-Lieder auf dem Handy", zahl(g.size)) { auf(Ebene(GEHOLT, "Schon geholt")) }
                    if (mitVideo) o += Zeile(R.drawable.ic_film, "Ton aus einem Video", "Läuft durch, die anderen Aufnahmen werden darauf geschnitten") { ausVideo() }
                    if (h.size + g.size <= WENIG) songs(h + g) else { o += Zeile(R.drawable.ic_ton, "Alle Lieder auf dem Handy", "", zahl(h.size + g.size)) { auf(Ebene(ALLE, "Alle Lieder")) }
                        o += Zeile(0, "Ordner"); ordner0(h).forEach { ast(o, h, it.first, it.second) }; h.count { pfad(it).isEmpty() }.let { n -> if (n > 0) o += Zeile(R.drawable.ic_ordner, "Ohne Ordner", "", zahl(n)) { auf(Ebene(ORDNER, "Ohne Ordner", "")) } } } }
            ALLE -> songs(Lager.audio)
            ZULETZT -> zuletzt().filter { passt(it.name, it.pfad) }.forEach { o += zeile(it) }
            GEHOLT -> songs(geholte())
            ORDNER -> { val h = eigene(); if (e.wo.isEmpty()) songs(h.filter { pfad(it).isEmpty() }) else { val drin = h.filter { pfad(it) == e.wo || pfad(it).startsWith(e.wo + "/") }; val unter = ordner(h, e.wo)
                if (wort.isNotEmpty()) songs(drin) else { unter.forEach { ast(o, h, it.first, it.second) }; if (unter.isNotEmpty() && drin.size > unter.maxOf { it.second }) o += Zeile(R.drawable.ic_ton, "Alles aus „${e.name}“", "Mit allen Unterordnern", zahl(drin.size)) { auf(Ebene(ALBUM, e.name, "o:" + e.wo)) }; songs(h.filter { pfad(it) == e.wo }) } } }
            BANDCAMP -> if (wort.isNotEmpty()) alleLieder.filter { passt(it.name, it.kuenstler, it.album) }.forEach { o += zeile(it) } else if (alleLieder.isNotEmpty()) { o += Zeile(R.drawable.ic_ton, "Alle Lieder", "Nach Name", zahl(alleLieder.size)) { auf(Ebene(BC_ALLE, "Bandcamp, alle Lieder")) }; o += Zeile(0, "Alben"); alben(alleLieder) }
            BC_ALLE -> alleLieder.filter { passt(it.name, it.kuenstler, it.album) }.sortedBy { it.name.lowercase() }.forEach { o += zeile(it) }
            ALBUM -> if (e.wo.startsWith("n:")) songs(eigene().filter { pfad(it) == e.wo.substring(2) }) else if (e.wo.startsWith("o:")) { val p = e.wo.substring(2); songs(eigene().filter { pfad(it) == p || pfad(it).startsWith("$p/") }) } else alleLieder.filter { it.album + "\u0000" + (if (it.album.isEmpty()) it.kuenstler else "") == e.wo && passt(it.name, it.kuenstler) }.sortedBy { it.nr }.forEach { o += zeile(it, false) }
        }
        return o }
    /** Die oberste Stufe. Liegt alles unter einem einzigen Ordner wie „Music“, gleich dessen Inhalt zeigen. */
    private fun ordner0(l: List<Medium>): List<Pair<String, Int>> { val o = ordner(l, ""); if (o.size != 1) return o; val p = o[0].first; val u = ordner(l, p); val n = l.count { pfad(it) == p }; return if (u.isEmpty()) o else u + if (n > 0) listOf("$p/" to n) else emptyList() }
    private fun neu() { val e = hier; titel.text = if (e.art == START) ueber else e.name; feld.hint = if (e.art == START) "Alles durchsuchen" else "Hier suchen"; zeilen = bauen(); anpasser.notifyDataSetChanged(); liste.isFastScrollEnabled = zeilen.size > 60; liste.setSelectionFromTop(e.stelle.coerceAtMost(maxOf(0, zeilen.size - 1)), e.rand)
        val nichts = zeilen.isEmpty() || (e.art == START && wort.isEmpty() && Lager.audio.isEmpty() && !mitMukke)
        leer.text = if (wort.isNotEmpty()) "Dazu gibt es nichts." else if (e.art == BANDCAMP || e.art == ALBUM || e.art == BC_ALLE) grund.ifEmpty { "Piks fragt Mukke nach deinen Liedern …" } else "Keine Musik auf dem Handy gefunden.\nLege Musikdateien in den Ordner „Music“."; leer.visibility = if (nichts) VISIBLE else GONE }

    // ---------- Holen und fertig ----------
    private fun laden() { val app = context.applicationContext; Thread { val e = runCatching { MukkeBib.lesen(app) }; val da = runCatching { val h = HashSet<String>(); Lager.db.rawQuery("SELECT quelle FROM lied", null).use { while (it.moveToNext()) h += it.getString(0) }; h }.getOrDefault(HashSet()); haupt.post { if (weg) return@post; schonDa += da; val l = e.getOrNull()
        if (l != null) { alleLieder = l; grund = if (l.isEmpty()) "In Mukke sind noch keine Bandcamp-Lieder. Melde dich dort bei Bandcamp an." else "" } else { e.exceptionOrNull()?.let { android.util.Log.w("piks", "Mukke", it) }; if (alleLieder.isEmpty()) grund = (e.exceptionOrNull() as? MukkeBib.Fehler)?.message ?: "Mukke antwortet nicht. Öffne die App einmal und versuch es dann noch mal." }; merken(); neu() } }.start() }
    private fun holen(l: MukkeLied, dann: (Medium) -> Unit = ::fertig) { if (holt) return; holt = true; val a = context.act; val app = a.applicationContext; tastaturWeg(); Meldung.zeigen(a, "„${l.name}“ wird geholt …", "Stopp", 120000) { stopp = true }; stopp = false
        Thread { val e = runCatching { Rechnet.mit("Lied wird geholt") { lf -> MukkeBib.holen(app, l, { lf.stand(it) }) { weg || stopp } } }; haupt.post { holt = false; if (weg) return@post; val m = e.getOrNull()
            if (m != null) { Meldung.zeigen(a, "Da ist es", ms = 700); schonDa += l.id; dann(m) } else { val x = e.exceptionOrNull(); if (x is InterruptedException) Meldung.zeigen(a, "Gestoppt", ms = 1200) else { android.util.Log.w("piks", "Lied holen", x); Meldung.zeigen(a, (x as? MukkeBib.Fehler)?.message ?: "Das Lied ließ sich nicht holen.", ms = 5000) } } } }.start() }
    @Volatile private var stopp = false
    private fun ausVideo() { val a = context.act; tastaturWeg(); a.schichtAuf(RasterSeite(context, "Von welchem Video kommt der Ton?", { Sicht.sichtbar.filter { it.art == VIDEO } }, RasterSeite.WAHL).also { s -> s.gewaehlt = { m -> a.schichtAb(s, true); val app = a.applicationContext
        Lager.io.execute { val ja = mitTon(app, m); haupt.post { if (weg) return@post; if (ja) fertig(m) else Meldung.zeigen(a, "In diesem Video ist kein Ton.", ms = 4000) } } } }) }
    private fun mitTon(c: Context, m: Medium) = runCatching { MediaMetadataRetriever().let { r -> try { r.setDataSource(c, m.uri); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null } finally { r.release() } } }.getOrDefault(false)
    private fun fertig(m: Medium) { val p = Einst.p(context); val l = (listOf(m.id.toString()) + (p.getString("musik_zuletzt", "") ?: "").split(',').filter { it.isNotEmpty() && it != m.id.toString() }).take(MERKEN); p.edit().putString("musik_zuletzt", l.joinToString(",")).apply(); schliessen(); tun(m) }
    private fun tastaturWeg() { context.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); weg = true }
    private fun schliessen() { tastaturWeg(); context.act.schichtAb(this, true) }
    /** Erst die Suche leeren, dann eine Seite zurück, dann schließen */
    override fun zurueck(): Boolean { tastaturWeg(); if (wort.isNotEmpty()) { feld.setText(""); return true }; if (weg0.size > 1) { weg0.removeAt(weg0.size - 1); wort = hier.wort; feld.setText(wort); feld.setSelection(wort.length); neu(); return true }; schliessen(); return true }
}
