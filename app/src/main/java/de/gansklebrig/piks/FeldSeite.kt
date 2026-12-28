package de.gansklebrig.piks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/**
 * Videocollage: mehrere Filme in einem Bild, als Felder nebeneinander oder als kleines Fenster. Piks füllt die Felder auf Wunsch selbst auf den Beat,
 * oder jedes Feld wird von Hand eingestellt; „Einzeln schneiden“ öffnet ein Feld im gewöhnlichen Film-Editor.
 */
class FeldSeite(c: Context, l: List<Medium>, entwurf: Entwurf? = null, basis: FilmPlan? = null) : FrameLayout(c), Schicht {
    override val leisten get() = true
    private val p = entwurf?.let { FeldPlan.lies(c, it.plan) } ?: FeldPlan(); private val neuer = entwurf == null; private val name = entwurf?.name ?: "Videocollage vom ${Tag.tagLang(System.currentTimeMillis())}"
    /** woraus Piks beim automatischen Füllen schöpft */
    private var medien = l.filter { it.art != AUDIO && it.datei == null }.sortedBy { it.datum }
    private val rohtext = entwurf?.plan; private val altGeheim: Boolean
    @Volatile private var entwurfId = entwurf?.id ?: 0L; private val anfang: String; private var gemerkt = ""; private var weg = false; private var wahl = 0; private var teil = 0; private var fuellt = false; private var probt = false; @Volatile private var probeAb = true; private var probeFuer = ""
    private val laenge = c.text("", 15f, Stil.MATT); private val unten = c.spalte(); private val reiter = LinearLayout(c); private val buehne = Buehne(c); private val rolle = Deckel(c, (resources.displayMetrics.heightPixels * .42f).toInt())
    private val verlauf = Verlauf({ p.json() }, { p.kopie() }) { s -> p.nimm(s); wahl = wahl.coerceIn(0, p.zahl - 1); alles() }; private var finger = false
    private val merker = object : Runnable { override fun run() { if (weg) return; if (finger) haupt.postDelayed(this, 250) else verlauf.merken() } }
    private val mitschrift = object : Runnable { override fun run() { if (weg) return; entwurfMerken(); haupt.postDelayed(this, 1500) } }
    override fun dispatchTouchEvent(e: MotionEvent): Boolean { when (e.actionMasked) { MotionEvent.ACTION_DOWN -> finger = true; MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { finger = false; merkenBald() } }; return super.dispatchTouchEvent(e) }
    private fun merkenBald() { haupt.removeCallbacks(merker); haupt.postDelayed(merker, 300) }

    init {
        if (basis != null) { p.art = Felder.FENSTER; p.format = basis.format; p.felder[0] = basis.kopie(); p.musik = basis.musik; p.musikAb = basis.musikAbUs / 1000; p.musikLaut = basis.musikLaut; p.laut[0] = 1f; p.lang = basis.dauer.coerceAtLeast(1000); medien = basis.clips.map { it.m }.filter { it.id != Clip.TAFEL }.distinctBy { it.id }; wahl = 1 }
        else if (entwurf == null) { p.format = if (medien.count { it.hoehe > it.breite } * 2 > medien.size) 1 else 0; p.art = when { medien.size == 2 -> if (p.format == 1) 2 else 1; medien.size == 3 -> 3; else -> 5 }; ganzeVideos() }
        else medien = p.felder.filterNotNull().flatMap { f -> f.quellen.mapNotNull { Tresor.medium(it.first) } + f.clips.map { it.m } }.filter { it.id != Clip.TAFEL }.distinctBy { it.id }
        altGeheim = geheim; anfang = p.json(); gemerkt = if (neuer) "" else anfang; verlauf.anfang()
        setBackgroundColor(Stil.grund); isClickable = true; val s = c.spalte(); addView(s, rahmen())
        s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), Rand.oben, dp(8), 0); addView(c.text("Schließen", 16f).apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { zurueck() } })
            addView(laenge.apply { gravity = Gravity.CENTER; maxLines = 1 }, lin(0, INHALT, 1f)); addView(verlauf.knoepfe(c)); addView(c.text("Speichern", 16f, Stil.GOLD, 600).apply { gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), 0, dp(12), 0); setOnClickListener { speichern() } }) })
        s.addView(buehne, lin(VOLL, 0, 1f)); s.addView(LinearLayout(c).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(6), dp(16), dp(4)); addView(c.knopf("Automatisch füllen", true) { fuellBlatt() }, lin(INHALT).apply { marginEnd = dp(10) }); addView(c.knopf("Ansehen") { ansehen() }) })
        s.addView(rolle.apply { addView(unten) }, lin(VOLL, (resources.displayMetrics.heightPixels * .32f).toInt()));   // feste Höhe: das Bild bleibt beim Reiterwechsel, wo es ist
         s.addView(View(c).apply { setBackgroundColor(Stil.LINIE) }, lin(VOLL, 1)); s.addView(reiter.apply { setPadding(dp(4), dp(4), dp(4), dp(4) + Rand.unten) }); alles()
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); haupt.postDelayed(mitschrift, 1500) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); if (!weg) entwurfMerken(); weg = true; probeAb = true; haupt.removeCallbacks(merker); haupt.removeCallbacks(mitschrift); hoerWeg(); if (geheim || geheimGewesen) context.cacheDir.listFiles { f -> f.name.startsWith("probe") }?.forEach { it.delete() } }
    private fun entwurfMerken(sicher: Boolean = false) { val j = p.json(); if (j == gemerkt || (!sicher && neuer && j == anfang && entwurfId == 0L)) return; val k = if (geheim) { geheimGewesen = true; Tresor.schluesselFuerEntwurf() ?: return } else null; gemerkt = j; Lager.io.execute { entwurfId = Entwuerfe.merken(entwurfId, name, j, k) } }
    /** Auch das Material, das gerade in keinem Feld steckt, zählt */
    private val geheim get() = p.geheim || medien.any { it.geheim }; private var geheimGewesen = false
    private fun alles() { buehne.neu(); zeigeTeil(teil) }
    private fun kopf() { laenge.text = "${p.zahl} Felder, ${sek(p.dauer)}".let { if (p.art == Felder.FENSTER) "Fenster, ${sek(p.dauer)}" else it } }
    private fun sek(ms: Long) = if (ms < 10_000) String.format(java.util.Locale.GERMAN, "%.1f s", ms / 1000f) else dauer(ms)

    // ---------- Füllen ----------
    /** ein Video oder Foto als ganzes Feld */
    private fun feldAus(m: Medium, von: Long = 0) = FilmPlan().also { f -> f.fuellen = true; f.weich = false; f.ueber = Wirkung.HART; f.clips += Clip(m).also { k -> if (k.video) { k.von = von.coerceIn(0, maxOf(0, m.dauer - 500)); k.bis = minOf(m.dauer, k.von + p.lang).coerceAtLeast(k.von + 500) } else k.bis = p.lang } }
    /** Jedes Feld zeigt eins der Videos am Stück; sind es zu wenige, kommen andere Stellen derselben Videos dran */
    private fun ganzeVideos() { val v = medien.filter { it.art == VIDEO }; if (medien.isEmpty()) return; p.loesen(); if (v.isNotEmpty()) p.lang = v.maxOf { it.dauer }.coerceIn(1000, 30_000)
        for (i in 0 until p.zahl) { val m = medien[i % medien.size]; val runde = i / medien.size; p.felder[i] = feldAus(m, if (m.art == VIDEO && runde > 0) (m.dauer * runde / (p.zahl / medien.size + 1)) else 0) }; p.laut.fill(0f); (0 until p.zahl).firstOrNull { p.felder[it]!!.clips[0].video }?.let { p.laut[it] = 1f } }
    private var autoStil = AutoSchnitt.TREIBEND; private var autoSek = 20; private var autoZahl = 0; private var autoLupe = 1; private var mischen = true; private var versetzt = true; private var autoTon = 0f
    private fun fuellBlatt() { val c = context; if (fuellt) return; hoerWeg(); if (medien.isEmpty()) { dazu { fuellBlatt() }; return }; val mu = p.musik
        val b = Blatt(c).titel("Automatisch füllen", "Piks nimmt die besten Stellen aus ${if (medien.size == 1) "deiner Aufnahme" else "deinen ${medien.size} Aufnahmen"} und verteilt sie auf die Felder.")
        b.zeile(R.drawable.ic_bild, "Medien", "Aufnahmen hinzufügen oder entfernen") { medienBlatt() }; b.zeile(R.drawable.ic_film, "Jedes Feld zeigt ein ganzes Video", "Ohne Schnitte, die Stelle wählst du selbst") { ganzeVideos(); alles(); verlauf.merken() }
        if (mu == null) { b.zeile(R.drawable.ic_ton, "Auf den Beat schneiden", "Dafür zuerst ein Lied wählen") { musikWaehlen { haupt.postDelayed({ if (!weg) fuellBlatt() }, 200) } }; b.zeigen(); return }
        val videos = medien.filter { it.art == VIDEO }; val anz = videos.sumOf { Momente.von(it.id).size }; if (videos.isNotEmpty()) b.zeile(R.drawable.ic_herz, "Beste Momente", if (anz == 0) "Markiere, was sicher zu sehen sein soll" else "$anz markiert") { c.act.schichtAuf(MomentSeite(c, videos) { if (!weg) fuellBlatt() }) }
        b.dazu(c.text("Auf „${mu.name.substringBeforeLast('.')}“ schneiden", 15f, Stil.TEXT, 600).apply { setPadding(dp(20), dp(10), dp(20), 0) })
        val hoch = minOf((mu.dauer / 1000).toInt(), 120); val tief = minOf(6, hoch); autoSek = autoSek.coerceIn(tief, hoch); fun lang(n: Int) = "Länge: etwa $n Sekunden"
        fun zahl(n: Int) = "Schnitte je Feld: " + if (n == 0) "passend zur Musik" else "etwa $n"
        b.dazu(c.schieber(lang(autoSek), if (hoch == tief) 1f else Math.sqrt((autoSek - tief) / (hoch - tief).toDouble()).toFloat(), "Länge der Collage") { x, _, t -> autoSek = (tief + (hoch - tief) * x * x).toInt(); t.text = lang(autoSek) })
        b.dazu(c.schieber(zahl(autoZahl), autoZahl / 40f, "Zahl der Schnitte je Feld") { x, _, t -> autoZahl = Math.round(x * 40).let { if (it < 2) 0 else it }; t.text = zahl(autoZahl) })
        b.dazu(c.chips(listOf("Ruhig", "Treibend", "Wild"), autoStil) { autoStil = it }); b.dazu(c.chips(listOf("Keine Zeitlupe", "Wenig Zeitlupe", "Viel Zeitlupe"), autoLupe) { autoLupe = it })
        b.dazu(c.chips(listOf("Alles mischen", "Jedes Feld ein Video"), if (mischen) 0 else 1) { mischen = it == 0 }); b.dazu(c.chips(listOf("Felder wechseln versetzt", "Alle gleichzeitig"), if (versetzt) 0 else 1) { versetzt = it == 0 })
        b.dazu(Pegel(c, "Originalton", autoTon, 2f) { v, _ -> autoTon = v }); b.dazu(Pegel(c, "Musik", p.musikLaut) { v, _ -> p.musikLaut = v }); b.knoepfe("Füllen") { fuellen(if (p.felder.any { it?.getaktet == true }) System.currentTimeMillis() else 1) }.zeigen() }
    private fun fuellen(saat: Long) {
        val mu = p.musik ?: return; if (fuellt) return; fuellt = true; val a = context.act; val app = a.applicationContext; val alle = medien.take(FilmSeite.MAX); val zahl = p.zahl; val stil = autoStil; val sek = autoSek.toDouble(); val anzahl = autoZahl; val lupe = autoLupe; val mix = mischen; val vers = versetzt; val fenster = p.art == Felder.FENSTER
        val q = alle.map { Triple(it.id, 0L, if (it.art == VIDEO) it.dauer else 3500L) }; val momente = alle.map { if (it.art == VIDEO) Momente.von(it.id) else emptyList() }
        Thread { val e = runCatching {
                val h = Wellen.da(mu) ?: Rechnet.mit("Piks hört sich das Lied an") { l -> Wellen.untersuchen(app, mu, { l.stand(it * .9f) }) { weg } }.also { x -> haupt.post { Wellen.merken(mu, x) } }
                Rechnet.mit("Piks sieht sich deine Aufnahmen an") { lf -> val quellen = AutoQuellen.holen(app, q, alle, momente, lf) { weg }; val t = Lieder.takt(mu, h) ?: throw Arbeit.Grund("In diesem Lied ist kein Takt zu hören."); val dr = Takt.drops(h, t)
                    val belegt = ArrayList<LongArray>(); var grund = 0
                    (0 until zahl).map { i ->
                        // Entweder schöpft jedes Feld aus allem (aber nie zweimal dieselbe Stelle), oder es bekommt eigene Videos. Markierte Momente kommen genau einmal vor.
                        val nr = alle.indices.filter { mix || it % zahl == i }.ifEmpty { listOf(i % alle.size) }; var zaehler = 0; val eigen = nr.map { n -> val x = quellen[n]; if (!mix) x else AutoSchnitt.Quelle(x.video, x.von, x.bis, x.zeiten, x.wert, x.momente.filter { m -> if (m.drop) i == 0 else zaehler++ % zahl == i }, x.ruhig, x.spitzen, x.staerke, x.doppelt) }
                        val soll = if (anzahl > 0) anzahl + 1 else if (i > 0 && vers) grund else 0; val versatz = if (vers && i > 0) intArrayOf(0, 2, -1, 4)[i] else 0
                        val r = AutoSchnitt.machen(h, t, dr, eigen, stil, sek, true, null, 80, saat, if (soll == 0) 0 else maxOf(2, soll + versatz), lupe, belegt.mapNotNull { b -> nr.indexOf(b[0].toInt()).takeIf { it >= 0 }?.let { longArrayOf(it.toLong(), b[1], b[2], b[3], b[4]) } }) ?: throw IllegalStateException("nichts"); if (i == 0) grund = r.teile.size
                        for (s in r.teile) belegt += longArrayOf(nr[s.quelle].toLong(), s.von, s.bis, (s.platz.von * 1000).toLong(), (s.platz.bis * 1000).toLong())
                        FilmPlan().also { f -> f.fuellen = true; f.weich = false; f.ueber = Wirkung.HART; f.fxWo = Wirkung.JE_TAKT; f.fxKraft = if (stil == AutoSchnitt.WILD) .6f else .4f; f.musik = mu; f.roh = t.kopie(); f.imTakt = true; f.quellen = nr.map { q[it] }
                            for (s in r.teile) f.clips += Clip(alle[nr[s.quelle]]).also { k -> k.von = s.von; k.bis = s.bis; k.schlaege = s.platz.schlaege; k.ueber = s.platz.ueber; k.fx = s.platz.fx; if (k.video) { k.rampe = s.platz.rampe; k.tempo = s.platz.tempo }; k.drop = s.platz.drop }
                            f.musikAb = Math.round(r.start * 1000); f.drop = if (r.drop >= 0) r.drop * 1000 else -1.0 } } } }
            haupt.post { fuellt = false; if (weg || p.musik !== mu) return@post; val r = e.getOrNull(); if (r == null) { e.exceptionOrNull()?.let { if (it !is InterruptedException) { android.util.Log.w("piks", "Felder füllen", it); Meldung.zeigen(a, (it as? Arbeit.Grund)?.message ?: "Das hat hier nicht geklappt. Von Hand geht es weiter.") } }; return@post }
                r.forEachIndexed { i, f -> p.felder[i] = f }; p.laut.fill(0f); p.laut[0] = autoTon; p.lang = p.dauer; p.musikAb = p.musikStart; alles(); verlauf.merken(); android.util.Log.i("piks", "Felder gefüllt: " + r.joinToString { f -> "${f.clips.size} Stücke ${f.dauer} ms ab ${f.musikAbUs / 1000}" })
                Meldung.zeigen(a, "${r.sumOf { it.clips.size }} Stücke in $zahl Feldern, ${sek(p.dauer)}.", "Andere Version", 12000) { fuellen(System.currentTimeMillis()) } } }.start()
    }
    private fun dazu(danach: (Medium) -> Unit) { val a = context.act; a.schichtAuf(RasterSeite(context, "Aufnahme wählen", { Tresor.wahl(geheim) }, RasterSeite.WAHL).also { s -> s.gewaehlt = { m -> a.schichtAb(s, true); if (medien.none { it.id == m.id }) medien = medien + m; danach(m) } }) }
    private fun allesMaterial(): List<Medium> { medien = (medien + p.felder.filterNotNull().flatMap { f -> f.clips.map { it.m } }).filter { it.id != Clip.TAFEL }.distinctBy { it.id }; return medien }
    private fun medienBlatt() { hoerWeg(); val n = p.felder.filterNotNull().flatMap { it.clips }.groupingBy { it.m.id }.eachCount(); MedienBlatt.zeigen(context, allesMaterial().map { Zutat(it, n[it.id] ?: 0) }, { MedienBlatt.waehlen(context, FilmSeite.MAX - medien.size, geheim) { l -> medien = (medien + l).distinctBy { it.id }; neuVerteilt(l) } }, { m -> p.felder.indexOfFirst { f -> f != null && f.clips.any { it.m.id == m.id } }.let { if (it >= 0) { wahl = it; teil = 1; alles() } } }) { m -> medienWeg(m) } }
    /** Neue Aufnahmen füllen zuerst leere Felder; sonst kann Piks alles neu verteilen */
    private fun neuVerteilt(l: List<Medium>) { val leer = (0 until p.zahl).filter { p.felder[it] == null }; for ((i, m) in leer.zip(l)) p.felder[i] = feldAus(m); alles(); verlauf.merken(); Meldung.zeigen(context.act, if (l.size <= leer.size) "Hinzugefügt" else "Hinzugefügt. Soll Piks die Felder neu füllen?", if (l.size <= leer.size) null else "Neu füllen", 8000) { fuellBlatt() } }
    private fun medienWeg(m: Medium): Boolean { if (allesMaterial().size <= 1) { Meldung.zeigen(context.act, "Eine Aufnahme muss bleiben. Füge erst eine andere hinzu."); return false }; verlauf.merken(); hoerWeg(); medien = medien.filter { it.id != m.id }
        for (i in p.felder.indices) { val f = p.felder[i] ?: continue; if (f.clips.none { it.m.id == m.id } && f.quellen.none { it.first == m.id }) continue; if (f.clips.any { it.m.id == m.id && it.drop }) f.dropWeg(); f.quellen = f.quellen.filter { it.first != m.id }; f.clips.removeAll { it.m.id == m.id }; if (f.clips.none { it.m.id != Clip.TAFEL }) { p.felder[i] = null; p.laut[i] = 0f } }
        alles(); verlauf.merken(); Meldung.zeigen(context.act, "Entfernt. Der Pfeil oben holt es zurück.", "Neu füllen", 7000) { fuellBlatt() }; return true }
    private fun inFeld(i: Int) { dazu { m -> p.felder[i] = feldAus(m); if (m.art == VIDEO && p.musik == null && p.laut.all { it == 0f }) p.laut[i] = 1f; wahl = i; teil = 1; alles(); verlauf.merken() } }

    // ---------- Bedienung ----------
    private fun zeigeTeil(t: Int) { val gleich = teil == t && reiter.childCount > 0; teil = t; val c = context; if (!gleich) reiter.removeAllViews(); unten.removeAllViews(); kopf()
        fun r(n: Int, res: Int, w: String) { if (!gleich) reiter.addView(c.symbolText(res, w, if (teil == n) Stil.GOLD else Stil.TEXT) { zeigeTeil(n) }, lin(0, INHALT, 1f)) }
        r(0, R.drawable.ic_raster, "Anordnung"); r(1, R.drawable.ic_film, "Felder"); r(2, R.drawable.ic_ton, "Musik"); r(3, R.drawable.ic_filter, "Rand"); when (t) { 0 -> anordnung(); 1 -> feld(); 2 -> musik(); else -> stil() }; if (!gleich) rolle.scrollTo(0, 0) }
    private fun hinweis(s: String) = unten.addView(context.text(s, 13.5f, Stil.MATT).apply { setPadding(dp(20), dp(6), dp(20), dp(6)); setLineSpacing(0f, 1.12f) })
    private fun anordnung() { val c = context
        unten.addView(c.chips(Felder.ARTEN.map { it.first }, p.art) { p.art = it; wahl = wahl.coerceIn(0, p.zahl - 1); buehne.neu(); kopf(); merkenBald(); zeigeTeil(0) }); unten.addView(c.chips(FORMATE.map { it.second }, FORMATE.indexOfFirst { it.first == p.format }) { p.format = FORMATE[it].first; buehne.neu(); merkenBald() })
        if (p.art == Felder.FENSTER) hinweis("Schieb das kleine Fenster im Bild an seinen Platz, zwei Finger ändern die Größe. Wann es zu sehen ist, stellst du unter „Felder“ ein.") else hinweis("Ein Feld antippen wählt es. Halten und auf ein anderes ziehen tauscht die beiden.")
        if (p.felder.none { it?.getaktet == true }) unten.addView(c.schieber("Länge: ${sek(p.lang)}", ((p.lang - 1000) / 59_000f).coerceIn(0f, 1f), "Länge der Collage") { v, los, t -> p.lang = (1000 + (v * 59_000).toLong()) / 500 * 500; t.text = "Länge: ${sek(p.lang)}"; kopf(); if (los) merkenBald() }) }
    private fun medienZeile() { unten.addView(context.zeile(R.drawable.ic_bild, "Medien", "Aufnahmen hinzufügen oder entfernen") { medienBlatt() }) }
    private fun feld() { val c = context; val i = wahl; val f = p.felder[i]
        unten.addView(c.chips((0 until p.zahl).map { if (p.art == Felder.FENSTER) (if (it == 0) "Großes Bild" else "Kleines Fenster") else "Feld ${it + 1}" }, i) { wahl = it; buehne.invalidate(); zeigeTeil(1) })
        if (f == null) { unten.addView(c.zeile(R.drawable.ic_plus, "Video oder Bild wählen") { inFeld(i) }); medienZeile(); return }
        val k = f.clips.first(); if (f.clips.size == 1 && !f.getaktet && k.video) { val t = c.text("", 14f, Stil.TEXT).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(4), dp(16), dp(4)) }; fun wort() { val d = p.dauer; t.text = if (k.m.dauer <= d) "Das ganze Video${if (k.m.dauer < d - 200) ", danach fängt es von vorn an" else ""}" else "Zu sehen: ${zehntel(k.von)} bis ${zehntel(minOf(k.m.dauer, k.von + d))}" }
            unten.addView(StelleBand(c, k.m, { k.von }, { p.dauer }) { v, los -> k.von = v; k.bis = minOf(k.m.dauer, v + maxOf(500, p.dauer)); wort(); buehne.bildNeu(i, los); if (los) merkenBald() }, lin(VOLL, dp(58)).apply { setMargins(dp(20), dp(6), dp(20), 0) }); unten.addView(t); wort() }
        else hinweis(if (f.clips.size == 1) "Ein Foto, es bleibt die ganze Zeit stehen." else "${f.clips.size} Stücke" + if (f.getaktet) ", auf den Beat geschnitten." else ".")
        unten.addView(LinearLayout(c).apply { setPadding(dp(8), dp(2), dp(8), 0); addView(c.symbolText(R.drawable.ic_bild, "Anderes") { inFeld(i) }, lin(0, INHALT, 1f)); addView(c.symbolText(R.drawable.ic_schere, "Einzeln schneiden", Stil.GOLD) { einzeln(i) }, lin(0, INHALT, 1.5f)); addView(c.symbolText(if (f.fuellen) R.drawable.ic_schneiden else R.drawable.ic_raster, if (f.fuellen) "Ganz zeigen" else "Füllen") { f.fuellen = !f.fuellen; buehne.invalidate(); merkenBald(); zeigeTeil(1) }, lin(0, INHALT, 1f)); addView(c.symbolText(R.drawable.ic_muell, "Leeren") { p.felder[i] = null; p.laut[i] = 0f; alles(); merkenBald() }, lin(0, INHALT, 1f)) })
        medienZeile()
        if (p.art == Felder.FENSTER && i == 1) { unten.addView(c.chips(listOf("Form wie das Video", "Quadrat", "Kreis"), p.form) { p.form = it; buehne.invalidate(); merkenBald() }); val d = p.dauer; val b0 = if (p.pBis <= 0) d else minOf(p.pBis, d)
            unten.addView(c.schieber("Größe", ((p.pb - .12f) / .58f).coerceIn(0f, 1f), "Größe des Fensters") { v, _, _ -> p.pb = .12f + v * .58f; buehne.invalidate() })
            fun an() = if (p.pAb <= 0) "Erscheint gleich am Anfang" else "Erscheint bei ${zehntel(p.pAb)}"
            fun aus() = if (p.pBis <= 0) "Bleibt bis zum Schluss" else "Verschwindet bei ${zehntel(p.pBis)}"
            unten.addView(c.schieber(an(), p.pAb.toFloat() / d, "Fenster erscheint") { v, los, t -> p.pAb = (v * d).toLong() / 100 * 100; if (p.pAb > d - 600) p.pAb = maxOf(0, d - 600); if (p.pBis in 1 until p.pAb + 500) p.pBis = 0; t.text = an(); if (los) zeigeTeil(1) }); unten.addView(c.schieber(aus(), b0.toFloat() / d, "Fenster verschwindet") { v, los, t -> val z = (v * d).toLong() / 100 * 100; p.pBis = if (z >= d - 100) 0 else maxOf(z, p.pAb + 500); t.text = aus(); if (los) zeigeTeil(1) }) } }
    private fun einzeln(i: Int) { val f = p.felder[i]?.kopie() ?: return; hoerWeg(); val v = p.verhaeltnis(i); f.feldB = if (v >= 1) 1600 else (1600 * v).toInt(); f.feldH = if (v >= 1) (1600 / v).toInt() else 1600; if (f.musik == null) { f.musik = p.musik; f.musikAb = p.musikStart }
        val takt = f.getaktet; context.act.schichtAuf(FilmSeite(context, emptyList(), feld = f, uebernehmen = { n -> if (n.clips.isNotEmpty()) { n.feldB = 0; n.feldH = 0; if (!takt && !n.getaktet) n.musik = null; p.felder[i] = n; alles(); verlauf.merken() } })) }
    private fun musik() { val c = context; val a = c.act; val mu = p.musik
        unten.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, dp(6), 0); addView(c.zeile(R.drawable.ic_ton, mu?.name?.substringBeforeLast('.') ?: "Musik wählen", if (mu == null) "Ein Lied für alle Felder" else "Antippen wählt ein anderes Lied", if (mu == null) "" else dauer(mu.dauer)) { musikWaehlen() }, lin(0, INHALT, 1f)); if (mu != null) addView(c.symbol(R.drawable.ic_muell, "Ohne Musik", Stil.MATT) { hoerWeg(); geloest(); p.musik = null; zeigeTeil(2); merkenBald() }) })
        if (mu != null) { val t = c.text("Musik beginnt bei ${zehntel(p.musikStart)}", 14f, Stil.MATT).apply { setPadding(dp(20), dp(4), dp(20), 0) }
            unten.addView(LiedBand(c, { Musik(mu, p.musikStart) }, { Stelle(mu.dauer, p.dauer, p.musikStart, 0, 0, 0, 0, false) }, { ms, los -> geloest(); p.musikAb = ms.coerceAtMost(maxOf(0, mu.dauer - 1000)); t.text = "Musik beginnt bei ${zehntel(p.musikAb)}"; if (los) { hoeren(); merkenBald() } }, null), lin(VOLL, dp(100)).apply { setMargins(dp(20), dp(2), dp(20), 0) }); unten.addView(t)
        }
        unten.addView(c.bereich("Mixer")); if (mu != null) unten.addView(Pegel(c, "Musik", p.musikLaut) { v, los -> p.musikLaut = v; runCatching { mp?.setVolume(v, v) }; if (los) { merkenBald(); if (mp == null) hoeren() } })
        for (i in 0 until p.zahl) { val f = p.felder[i] ?: continue; if (f.clips.any { it.video }) unten.addView(Pegel(c, if (p.art == Felder.FENSTER) (if (i == 0) "Großes Bild" else "Kleines Fenster") else "Feld ${i + 1}", p.laut[i], 2f, f.clips.first { it.video }.m) { v, los -> p.laut[i] = v; if (los) merkenBald() }) }
        hinweis("Der Originalton ist unter „Ansehen“ zu hören. Einzelne Stücke stellst du unter „Felder“, „Einzeln schneiden“ ein."); if (a.isDestroyed) return }
    private fun stil() { val c = context; unten.addView(c.chips(listOf("Ohne Rand", "Schwarz", "Gold"), p.rand) { p.rand = it; buehne.invalidate(); merkenBald() }); unten.addView(c.schalter("Runde Ecken", "", p.rund) { p.rund = it; buehne.invalidate(); merkenBald() }); unten.addView(c.schalter("Film weich beginnen und enden", "Aus dem Schwarzen und wieder hinein", p.weich) { p.weich = it; merkenBald() }) }
    /** Lied geändert: die Schnitte passen dann nicht mehr zum Beat, das wird einmal gesagt */
    private fun geloest() { if (p.loesen()) { kopf(); Meldung.zeigen(context.act, "Die Schnitte liegen jetzt nicht mehr auf dem Beat.", "Neu füllen", 8000) { fuellBlatt() } } }
    private fun musikWaehlen(danach: () -> Unit = {}) { hoerWeg(); val a = context.act; a.mitAudio { a.schichtAuf(MusikWahl(context, mitVideo = true) { m -> if (p.musik?.id != m.id) { p.loesen(); p.musik = m; p.musikAb = 0 }; teil = 2; alles(); verlauf.merken(); danach() }) } }
    private var mp: android.media.MediaPlayer? = null; private val hoerEnde = Runnable { hoerWeg() }
    private fun hoeren() { val m = p.musik ?: return; hoerWeg(); mp = runCatching { android.media.MediaPlayer().apply { setDataSource(context, m.uri); prepare(); seekTo(p.musikStart, android.media.MediaPlayer.SEEK_CLOSEST); setVolume(p.musikLaut, p.musikLaut); start() } }.getOrNull(); Wach.halten(this, Wach.SPIELT, true); haupt.postDelayed(hoerEnde, 5000) }
    override fun pausieren() = hoerWeg()
    private fun hoerWeg() { haupt.removeCallbacks(hoerEnde); mp?.release(); mp = null; Wach.halten(this, Wach.SPIELT, false) }

    // ---------- Ansehen und speichern ----------
    private fun bereit(): Boolean { val a = context.act; if (fuellt || probt) { Meldung.zeigen(a, "Piks rechnet noch. Einen Moment."); return false }; val leer = (0 until p.zahl).firstOrNull { p.felder[it] == null }; if (leer != null) { wahl = leer; teil = 1; alles(); Meldung.zeigen(a, if (p.art == Felder.FENSTER) "Hier fehlt noch ein Video oder Bild." else "Feld ${leer + 1} ist noch leer."); return false }; hoerWeg(); return true }
    private fun ansehen() { if (!bereit()) return; val a = context.act; val app = a.applicationContext; val q = p.kopie(); val f = File(a.cacheDir, "probe_f.mp4"); val j = q.json(); val zeigen = { a.schichtAuf(ProbeSeite(context, f, if (q.art == Felder.FENSTER) "Mit kleinem Fenster" else "Videocollage", q.mass.verhaeltnis)) }; if (j == probeFuer && f.exists()) { zeigen(); return }
        probt = true; probeAb = false; probeFuer = ""; Meldung.zeigen(a, "Die Vorschau wird gerechnet …", "Stopp", 600000) { probeAb = true }
        Thread { val e = runCatching { Rechnet.mit("Vorschau wird gerechnet") { l -> f.delete(); FeldBau.schreiben(app, q, f, 960, false, { probeAb }) { _, x -> l.stand(x) } } }; if (e.isFailure) { f.delete(); e.exceptionOrNull().let { if (it !is InterruptedException) android.util.Log.w("piks", "Feldvorschau", it) } }
            haupt.post { probt = false; if (a.isDestroyed) return@post; if (weg) { Meldung.zeigen(a, "Vorschau gestoppt", ms = 1200); return@post }; if (e.isSuccess) { probeFuer = j; Meldung.zeigen(a, "Fertig", ms = 600); zeigen() } else Meldung.zeigen(a, if (probeAb) "Gestoppt" else (e.exceptionOrNull() as? Arbeit.Grund)?.message ?: "Die Vorschau ließ sich nicht rechnen.", ms = 3000) } }.start() }
    private fun speichern() { if (!bereit()) return; val m = p.mass; SpeicherWahl.zeigen(context, "Videocollage speichern", m, p.dauer, { b -> if (p.art != Felder.FENSTER) b.zeile(R.drawable.ic_film, "Jedes Feld als eigenes Video", "${p.zahl} einzelne Videos in Full HD, alle mit der Musik") { rechnen(m, true) } }) { rechnen(m, false) } }
    private fun rechnen(m: FilmPlan, getrennt: Boolean) { val a = context.act; a.notizRecht(); entwurfMerken(true); val q = p.kopie(); val app = a.applicationContext; val ziel = try { Tresor.ablage(q.felder.filterNotNull().flatMap { f -> f.clips.map { it.herkunft } } + listOfNotNull(q.musik)) } catch (e: Arbeit.Grund) { Meldung.zeigen(a, e.message!!); return }; val zeit = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(System.currentTimeMillis())
        val nr = Arbeit.anstellen(a, if (getrennt) "Einzelne Videos werden gerechnet" else "Videocollage wird gerechnet", Arbeit.MEDIEN, if (ziel != null) "Videocollage" else name.ifEmpty { "Videocollage" }, { ziel?.close() }) { melde, ab -> val f = File(app.cacheDir, "film.mp4")
            try { if (!getrennt) { val s = FeldBau.schreiben(app, q, f, m.kante, m.klein, ab, melde); if (ziel != null) ziel.video(f, "Collage_$zeit", System.currentTimeMillis()) else Arbeit.ergebnis = listOf(Neu.video(app, f, "Collage_$zeit", System.currentTimeMillis())); (if (ziel != null) "Die Videocollage liegt jetzt im Tresor" else "Videocollage gespeichert") + if (s < m.kante) " in ${SpeicherWahl.name(s)}, mehr schafft das Handy hier nicht" else "" }
                else { val ids = ArrayList<Long>(); for (i in 0 until q.zahl) { val x = q.film(i) ?: continue; val v = q.verhaeltnis(i).let { v -> listOf(16 / 9f, 9 / 16f, 1f, 4 / 3f, 3 / 4f, 4 / 5f).firstOrNull { Math.abs(v / it - 1) < .03f } ?: v }; val kurz = if (v > 1.9f || v < .53f) 1920 * minOf(v, 1 / v) else 1080f; x.feldB = Math.round((if (v >= 1) kurz * v else kurz) / 2) * 2; x.feldH = Math.round((if (v >= 1) kurz else kurz / v) / 2) * 2; val start = q.musikStart; if (x.musik !== q.musik) x.imTakt = false; x.musik = q.musik; if (!x.getaktet) x.musikAb = start; x.musikLaut = q.musikLaut; x.tonLaut *= q.laut[i]; x.weich = q.weich
                    FilmBau.schreiben(app, x, f, ab, 1920) { _, y -> melde("Video ${i + 1} von ${q.zahl}", (i + maxOf(0f, y)) / q.zahl) }; if (ziel != null) { ziel.video(f, "Collage_${zeit}_Feld${i + 1}", System.currentTimeMillis() - i * 1000); ids += 0 } else ids += Neu.video(app, f, "Collage_${zeit}_Feld${i + 1}", System.currentTimeMillis() - i * 1000); f.delete() }; if (ziel == null) Arbeit.ergebnis = ids; "${ids.size} einzelne Videos " + if (ziel != null) "liegen jetzt im Tresor" else "gespeichert" } }
            catch (e: InterruptedException) { throw e } catch (e: Arbeit.Grund) { throw e } catch (e: Exception) { android.util.Log.w("piks", "Felder", e); throw Arbeit.Grund("Die Videocollage ließ sich nicht rechnen.") } finally { f.delete(); ziel?.close() } }
        Meldung.zeigen(a, Arbeit.wort(nr, "Wird gerechnet, auch wenn du Piks verlässt.") + (if (ziel != null) " Alles kommt in den Tresor, der Entwurf auch." else " Zum Weiterbearbeiten bleibt alles unter „Alben“ als Entwurf."), ms = 6000) }
    override fun zurueck(): Boolean { val a = context.act; if (p.json() == anfang) { weg = true; if (neuer && entwurfId > 0) { val i = entwurfId; Lager.io.execute { Entwuerfe.weg(i); Lager.neu() } }; a.schichtAb(this, true); return true }
        Blatt(context).titel("Videocollage behalten?", "Deine Bilder und Videos bleiben unverändert.").zeile(R.drawable.ic_haken, "Als Entwurf behalten", if (geheim) "Verschlüsselt, im Menü des Tresors unter „Angefangene Filme“" else "Weiter geht es unter „Alben“, „Angefangene Filme“") { entwurfMerken(); weg = true; a.schichtAb(this, true); Lager.io.execute { Lager.neu() } }
            .zeile(R.drawable.ic_muell, if (neuer) "Verwerfen" else "Änderungen verwerfen", farbe = Stil.WARN) { weg = true; Lager.io.execute { val i = entwurfId; if (neuer) { if (i > 0) Entwuerfe.weg(i) } else { val alt = if (altGeheim) Tresor.schluesselFuerEntwurf() else null; if (!altGeheim || alt != null) Entwuerfe.merken(i, name, rohtext ?: anfang, alt) }; Lager.neu() }; a.schichtAb(this, true) }.zeigen(); return true }
    private companion object { val FORMATE = listOf(0 to "Quer 16:9", 1 to "Hoch 9:16", 3 to "Hoch 4:5", 2 to "Quadrat", 4 to "Quer 4:3", 5 to "Ultrabreit 21:9") }

    /** Die Felder mit ihrem ersten Bild */
    private inner class Buehne(c: Context) : View(c) {
        private val pi = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private val r = RectF(); private val pfad = Path(); private val bilder = arrayOfNulls<Bitmap>(4); private val fuer = arrayOfNulls<String>(4); private var x0 = 0f; private var y0 = 0f; private var griff = -1; private var bewegt = false; private var tausch = false; private var fx = 0f; private var fy = 0f; private var px0 = 0f; private var py0 = 0f; private var zoomt = false
        private val lang = Runnable { if (griff >= 0 && !bewegt && p.art != Felder.FENSTER) { tausch = true; performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); invalidate() } }
        private val zoom = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() { override fun onScaleBegin(d: ScaleGestureDetector) = p.art == Felder.FENSTER; override fun onScale(d: ScaleGestureDetector): Boolean { zoomt = true; p.pb = (p.pb * d.scaleFactor).coerceIn(.12f, .7f); invalidate(); return true } })
        init { contentDescription = "Videocollage, ein Feld antippen wählt es" }
        private fun rahmenGroesse(): RectF { val v = p.mass.verhaeltnis; val m = dpf(12f); val w = minOf(width - 2 * m, (height - m) * v); val h = w / v; return RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2) }
        private fun orte(): List<RectF> { val g = rahmenGroesse(); if (g.width() <= 0) return emptyList(); val w = 1920; val h = maxOf(2, (1920 / p.mass.verhaeltnis).toInt()); val f = g.width() / w; return p.orte(w, h).map { RectF(g.left + it[0] * f, g.top + it[1] * f, g.left + (it[0] + it[2]) * f, g.top + (it[1] + it[3]) * f) } }
        fun neu() { for (i in 0..3) bildNeu(i, true); invalidate() }
        fun bildNeu(i: Int, sicher: Boolean) { val k = p.felder[i]?.let { f -> f.clips.firstOrNull()?.let { it to (if (it.video) f.quelle(0).first else 0L) } }; if (k == null) { bilder[i] = null; fuer[i] = null; invalidate(); return }; if (!sicher) return; val s = "${k.first.m.id}/${k.second}"; if (fuer[i] == s) return; if (fuer[i]?.substringBefore('/') != "${k.first.m.id}") bilder[i] = null; fuer[i] = s; val m = k.first.m; val app = context.applicationContext
            Lager.io.execute { val b = runCatching { if (m.art == VIDEO && m.id != Clip.TAFEL) { val x = MediaMetadataRetriever(); try { x.setDataSource(app, m.uri); val f = 720f / maxOf(1, maxOf(m.breite, m.hoehe)); x.getScaledFrameAtTime(k.second * 1000, MediaMetadataRetriever.OPTION_CLOSEST, maxOf(1, (m.breite * f).toInt()), maxOf(1, (m.hoehe * f).toInt())) } finally { x.release() } } else Vorschau.lesen(m, 720) }.getOrNull() ?: runCatching { Vorschau.lesen(m, 720) }.getOrNull(); haupt.post { if (fuer[i] == s) { bilder[i] = b; invalidate() } } } }
        private fun malen(cv: Canvas, i: Int, o: RectF, fenster: Boolean) { val e = if (fenster) (if (p.form == 2) minOf(o.width(), o.height()) / 2 else if (p.rund) minOf(o.width(), o.height()) / 9 else 0f) else if (p.rund && p.art != Felder.FENSTER) rahmenGroesse().let { minOf(it.width(), it.height()) } / 40 else 0f
            if (fenster && p.rand > 0) { val d = dpf(2f); r.set(o); r.inset(-d, -d); pi.color = if (p.rand == 2) Stil.GOLD else 0xFF080808.toInt(); cv.drawRoundRect(r, if (e > 0) e + d else 0f, if (e > 0) e + d else 0f, pi) }
            cv.save(); pfad.reset(); pfad.addRoundRect(o, e, e, Path.Direction.CW); cv.clipPath(pfad); pi.color = Stil.LINIE; cv.drawRect(o, pi); val b = bilder[i]
            if (b != null) { val f = if (p.felder[i]?.fuellen != false) maxOf(o.width() / b.width, o.height() / b.height) else minOf(o.width() / b.width, o.height() / b.height); val w = b.width * f / 2; val h = b.height * f / 2; r.set(o.centerX() - w, o.centerY() - h, o.centerX() + w, o.centerY() + h); pi.color = 0xFFFFFFFF.toInt(); cv.drawBitmap(b, null, r, pi) }
            else if (p.felder[i] == null) { pi.color = Stil.GOLD; val d = dpf(9f); cv.drawRect(o.centerX() - d, o.centerY() - dpf(1f), o.centerX() + d, o.centerY() + dpf(1f), pi); cv.drawRect(o.centerX() - dpf(1f), o.centerY() - d, o.centerX() + dpf(1f), o.centerY() + d, pi) }
            cv.restore() }
        override fun onDraw(cv: Canvas) { val g = rahmenGroesse(); val o = orte(); if (o.isEmpty()) return; pi.color = if (p.rand == 2 && p.art != Felder.FENSTER) Stil.GOLD else 0xFF000000.toInt(); cv.drawRect(g, pi); for ((i, q) in o.withIndex()) malen(cv, i, q, p.art == Felder.FENSTER && i == 1)
            val w = o.getOrNull(wahl); if (w != null) { pi.style = Paint.Style.STROKE; pi.strokeWidth = dpf(2f); pi.color = Stil.TEXT; r.set(w); r.inset(dpf(1f), dpf(1f)); cv.drawRect(r, pi); pi.style = Paint.Style.FILL }
            if (tausch && griff >= 0) { val z = o.indexOfFirst { it.contains(fx, fy) }; if (z >= 0 && z != griff) { pi.color = 0x66C9A24A; cv.drawRect(o[z], pi) }; val q = o[griff]; r.set(q); r.offset(fx - x0, fy - y0); r.inset(q.width() * .12f, q.height() * .12f); bilder[griff]?.let { b -> pi.color = 0xCCFFFFFF.toInt(); val f = maxOf(r.width() / b.width, r.height() / b.height); cv.save(); cv.clipRect(r); val a = RectF(r.centerX() - b.width * f / 2, r.centerY() - b.height * f / 2, r.centerX() + b.width * f / 2, r.centerY() + b.height * f / 2); cv.drawBitmap(b, null, a, pi); cv.restore() } } }
        override fun onTouchEvent(e: MotionEvent): Boolean { zoom.onTouchEvent(e); val o = orte(); if (o.isEmpty()) return false; fx = e.x; fy = e.y
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; bewegt = false; tausch = false; zoomt = false; griff = if (p.art == Felder.FENSTER && RectF(o[1]).apply { inset(-dpf(10f), -dpf(10f)) }.contains(e.x, e.y)) 1 else o.indexOfFirst { it.contains(e.x, e.y) }; px0 = o.getOrNull(1)?.centerX() ?: 0f; py0 = o.getOrNull(1)?.centerY() ?: 0f; haupt.postDelayed(lang, 400) }
                MotionEvent.ACTION_MOVE -> { if (!bewegt && Math.hypot((e.x - x0).toDouble(), (e.y - y0).toDouble()) > dpf(8f)) { bewegt = true; if (!tausch) haupt.removeCallbacks(lang) }; if (zoomt || e.pointerCount > 1) return true; if (tausch) invalidate() else if (bewegt && p.art == Felder.FENSTER && griff == 1) { val g = rahmenGroesse(); val fw = o[1].width() / 2 / g.width(); val fh = o[1].height() / 2 / g.height(); p.px = ((px0 + e.x - x0 - g.left) / g.width()).coerceIn(minOf(.5f, fw), maxOf(.5f, 1 - fw)); p.py = ((py0 + e.y - y0 - g.top) / g.height()).coerceIn(minOf(.5f, fh), maxOf(.5f, 1 - fh)); invalidate() } }
                MotionEvent.ACTION_UP -> { haupt.removeCallbacks(lang); if (tausch) { val z = o.indexOfFirst { it.contains(e.x, e.y) }; if (z >= 0 && z != griff && griff >= 0) { val a = p.felder[z]; p.felder[z] = p.felder[griff]; p.felder[griff] = a; val l = p.laut[z]; p.laut[z] = p.laut[griff]; p.laut[griff] = l; wahl = z; tausch = false; neu(); if (teil == 1) zeigeTeil(1) } } else if (!bewegt && !zoomt && griff >= 0) { val schon = wahl == griff && teil == 1; wahl = griff; if (p.felder[griff] == null) inFeld(griff) else if (!schon) zeigeTeil(1) }; tausch = false; griff = -1; invalidate(); merkenBald() }
                MotionEvent.ACTION_CANCEL -> { haupt.removeCallbacks(lang); tausch = false; griff = -1; invalidate() } }
            return true }
    }

    /** Das ganze Video als Bilderstreifen; der goldene Rahmen zeigt den Teil, der zu sehen ist, und lässt sich schieben */
    private class StelleBand(c: Context, private val m: Medium, private val von: () -> Long, private val lang: () -> Long, private val setzen: (Long, Boolean) -> Unit) : View(c) {
        private val pi = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private var bilder = arrayOfNulls<Bitmap>(0); private var weg = false; private var x0 = 0f; private var v0 = 0L; private var bewegt = false; private val r = RectF()
        init { contentDescription = "Ausschnitt des Videos, schieben wählt die Stelle" }
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); weg = true }
        private fun laden() { if (bilder.isNotEmpty() || width == 0) return; val n = maxOf(4, (width / dpf(44f)).toInt()); bilder = arrayOfNulls(n); val app = context.applicationContext; Thread { val q = MediaMetadataRetriever(); runCatching { q.setDataSource(app, m.uri); for (i in 0 until n) { if (weg) break; val b = q.getScaledFrameAtTime(m.dauer * 1000 * (2 * i + 1) / (2 * n), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 140, 140); haupt.post { bilder[i] = b; invalidate() } } }; runCatching { q.release() } }.start() }
        private val rest get() = maxOf(0L, m.dauer - lang())
        override fun onDraw(cv: Canvas) { laden(); val w = width.toFloat(); val h = height.toFloat(); val b = w / maxOf(1, bilder.size); pi.color = Stil.LINIE; cv.drawRect(0f, 0f, w, h, pi); pi.color = 0xFFFFFFFF.toInt()
            for ((i, q) in bilder.withIndex()) if (q != null) { cv.save(); cv.clipRect(b * i, 0f, b * (i + 1), h); val f = maxOf(b / q.width, h / q.height); val mx = b * (i + .5f); r.set(mx - q.width * f / 2, h / 2 - q.height * f / 2, mx + q.width * f / 2, h / 2 + q.height * f / 2); cv.drawBitmap(q, null, r, pi); cv.restore() }
            val a = w * von() / maxOf(1, m.dauer); val e = minOf(w, maxOf(a + dpf(8f), w * (von() + lang()) / maxOf(1, m.dauer))); pi.color = 0xB3000000.toInt(); cv.drawRect(0f, 0f, a, h, pi); cv.drawRect(e, 0f, w, h, pi); pi.color = Stil.GOLD; val d = dpf(2f); cv.drawRect(a, 0f, e, d, pi); cv.drawRect(a, h - d, e, h, pi); cv.drawRect(a, 0f, a + d, h, pi); cv.drawRect(e - d, 0f, e, h, pi) }
        override fun onTouchEvent(e: MotionEvent): Boolean { val je = m.dauer.toDouble() / width; fun z(v: Long) = v.coerceIn(0, rest) / 100 * 100
            when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { x0 = e.x; v0 = von(); bewegt = false }
                MotionEvent.ACTION_MOVE -> { if (!bewegt && Math.abs(e.x - x0) < dpf(5f)) return true; if (!bewegt) { bewegt = true; parent.requestDisallowInterceptTouchEvent(true) }; setzen(z(v0 + ((e.x - x0) * je).toLong()), false); invalidate() }
                MotionEvent.ACTION_UP -> { setzen(if (bewegt) von() else z((e.x * je).toLong() - lang() / 2), true); invalidate() }
                MotionEvent.ACTION_CANCEL -> if (bewegt) setzen(von(), true) }
            return true }
    }
}
