package de.gansklebrig.piks

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Aussehen: zwei Designs (A „Goldfaden“, B „Passepartout“), beide Schwarz-Gold. */
object Stil {
    const val GOLD = 0xFFC9A24A.toInt()
    const val GOLD_HELL = 0xFFE4C77A.toInt()
    const val GOLD_DUNKEL = 0xFF6E5A2C.toInt()
    const val GOLD_TON = 0xFF1C170B.toInt()
    const val TEXT = 0xFFF2EBDD.toInt()
    const val MATT = 0xFFB8B2A6.toInt()
    const val LINIE = 0xFF2E2C28.toInt()
    const val RAHMEN = 0xFF1A1814.toInt()
    const val BLATT = 0xFF151412.toInt()
    const val WARN = 0xFFE0705A.toInt()

    /** true = Design B „Passepartout“ */
    @Volatile var b = false
    val grund get() = if (b) 0xFF0B0B0B.toInt() else Color.BLACK

    private val cache = HashMap<String, Typeface>()
    fun schrift(c: Context, w: Int = 400): Typeface {
        val datei = if (b) "Mulish" else "InstrumentSans"
        return cache.getOrPut("$datei$w") {
            runCatching {
                Typeface.Builder(c.assets, "schrift/$datei.ttf").setFontVariationSettings("'wght' $w").setWeight(w).build()
            }.getOrNull() ?: Typeface.create("sans-serif", if (w >= 500) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    fun titelSchrift(c: Context): Typeface = if (!b) schrift(c, 500) else cache.getOrPut("Marcellus") {
        runCatching { Typeface.createFromAsset(c.assets, "schrift/Marcellus.ttf") }.getOrDefault(Typeface.SERIF)
    }

    fun laden(c: Context) { b = Einst.p(c).getString("design", "A") == "B" }
}

/** Einstellungen */
object Einst {
    fun p(c: Context) = c.applicationContext.getSharedPreferences("einstellungen", Context.MODE_PRIVATE)
    fun an(c: Context, k: String, std: Boolean) = p(c).getBoolean(k, std)
    fun setze(c: Context, k: String, v: Boolean) = p(c).edit().putBoolean(k, v).apply()
}

val haupt = Handler(Looper.getMainLooper())
val sanft = PathInterpolator(0.2f, 0f, 0f, 1f)

fun Context.dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dp(v: Int): Int = dp(v.toFloat())
fun View.dp(v: Int): Int = context.dp(v)
fun View.dpf(v: Float): Float = v * resources.displayMetrics.density

const val VOLL = ViewGroup.LayoutParams.MATCH_PARENT
const val INHALT = ViewGroup.LayoutParams.WRAP_CONTENT

fun lin(b: Int = VOLL, h: Int = INHALT, gew: Float = 0f) = LinearLayout.LayoutParams(b, h, gew)
fun rahmen(b: Int = VOLL, h: Int = VOLL, g: Int = Gravity.TOP or Gravity.START) = FrameLayout.LayoutParams(b, h, g)

fun Context.text(s: CharSequence, gr: Float = 15f, farbe: Int = Stil.TEXT, w: Int = 400): TextView = TextView(this).apply {
    text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, gr); setTextColor(farbe); typeface = Stil.schrift(context, w)
    includeFontPadding = true
}

fun Context.titel(s: CharSequence, gr: Float = 28f): TextView = text(s, gr).apply {
    typeface = Stil.titelSchrift(context); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
}

fun welle(farbe: Int = 0x33C9A24A, form: android.graphics.drawable.Drawable? = null) =
    RippleDrawable(ColorStateList.valueOf(farbe), form, form ?: ColorDrawable(Color.WHITE))

/** Symbol-Knopf, 48 dp groß; [label] wird vorgelesen und dient dem automatischen Test. */
fun Context.symbol(res: Int, label: String, farbe: Int = Stil.TEXT, tun: (View) -> Unit): ImageView = ImageView(this).apply {
    setImageResource(res); imageTintList = ColorStateList.valueOf(farbe); contentDescription = label
    scaleType = ImageView.ScaleType.CENTER
    background = RippleDrawable(ColorStateList.valueOf(0x33C9A24A), null, null)
    layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
    setOnClickListener(tun)
}

/** Symbol mit Wort darunter */
fun Context.symbolText(res: Int, wort: String, farbe: Int = Stil.TEXT, tun: (View) -> Unit): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
    minimumHeight = dp(56); contentDescription = wort
    background = RippleDrawable(ColorStateList.valueOf(0x33C9A24A), null, null)
    addView(ImageView(context).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(farbe) }, lin(dp(24), dp(24)))
    addView(context.text(wort, 12.5f, if (farbe == Stil.TEXT) Stil.MATT else farbe).apply { gravity = Gravity.CENTER; maxLines = 1 }, lin(INHALT).apply { topMargin = dp(3) })
    setOnClickListener(tun)
}

fun Context.knopf(s: String, voll: Boolean = false, tun: (View) -> Unit): TextView = text(s, 15f, if (voll) 0xFF0B0B0B.toInt() else Stil.GOLD, 600).apply {
    gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(18), dp(8), dp(18), dp(8))
    val f = GradientDrawable().apply { if (voll) setColor(Stil.GOLD) else setStroke(dp(1), Stil.GOLD_DUNKEL) }
    background = RippleDrawable(ColorStateList.valueOf(if (voll) 0x33000000 else 0x33C9A24A), f, if (voll) null else ColorDrawable(Color.WHITE))
    setOnClickListener(tun)
}

/** Zeile in Listen und Menüs: Symbol, Titel, Zusatz, rechts ein Wert */
fun Context.zeile(res: Int?, t: String, zusatz: String = "", rechts: String = "", farbe: Int = Stil.TEXT, tun: ((View) -> Unit)? = null): LinearLayout =
    LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(54); setPadding(dp(20), dp(6), dp(20), dp(6))
        if (res != null) addView(ImageView(context).apply { setImageResource(res); imageTintList = ColorStateList.valueOf(if (farbe == Stil.TEXT) Stil.GOLD else farbe) },
            lin(dp(24), dp(24)).apply { marginEnd = dp(16) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.text(t, 16f, farbe).apply { tag = "t" })
            if (zusatz.isNotEmpty()) addView(context.text(zusatz, 13f, Stil.MATT).apply { tag = "z" })
        }, lin(0, INHALT, 1f))
        if (rechts.isNotEmpty()) addView(context.text(rechts, 15f, Stil.MATT).apply { tag = "r" }, lin(INHALT).apply { marginStart = dp(12) })
        if (tun != null) { background = RippleDrawable(ColorStateList.valueOf(0x22C9A24A), null, ColorDrawable(Color.WHITE)); setOnClickListener(tun) }
    }

/** Rechts an einer wiederverwendeten Listenzeile ein Teilen-Zeichen; null = keins. Nicht fokussierbar, sonst ließe sich die Zeile selbst nicht mehr antippen. */
fun LinearLayout.teilenKnopf(name: String, tun: (() -> Unit)?) { var v = findViewWithTag<ImageView>("s"); if (v == null) { if (tun == null) return; v = context.symbol(R.drawable.ic_teilen, "", Stil.MATT) {}.apply { tag = "s"; isFocusable = false }; addView(v, lin(dp(44), dp(48)).apply { marginStart = dp(4); marginEnd = -dp(12) }) }
    v.visibility = if (tun == null) View.GONE else View.VISIBLE; v.contentDescription = "Teilen: $name"; v.setOnClickListener { tun?.invoke() }; v.isFocusable = false }

/** Pfeil zum Auf- und Zuklappen hinter einer Listenzeile, null = nichts aufzuklappen */
fun LinearLayout.klappKnopf(name: String, auf: Boolean, tun: (() -> Unit)?) { var v = findViewWithTag<ImageView>("k"); if (v == null) { if (tun == null) return; v = context.symbol(R.drawable.ic_zurueck, "", Stil.MATT) {}.apply { tag = "k" }; addView(v, lin(dp(48), dp(48)).apply { marginStart = dp(4); marginEnd = -dp(12) }) }
    v.visibility = if (tun == null) View.GONE else View.VISIBLE; v.rotation = if (auf) 270f else 180f; v.contentDescription = (if (auf) "Zuklappen: " else "Aufklappen: ") + name; v.setOnClickListener { tun?.invoke() }; v.isFocusable = false }

/** Zeile mit Schalter */
fun Context.schalter(t: String, zusatz: String, an: Boolean, tun: (Boolean) -> Unit): LinearLayout {
    val s = SchalterBild(this).apply { this.an = an; stand = if (an) 1f else 0f }
    val z = zeile(null, t, zusatz) { s.wechsel(); tun(s.an) }
    z.contentDescription = t
    z.addView(s, lin(dp(44), dp(26)).apply { marginStart = dp(14) })
    return z
}

class SchalterBild(c: Context) : View(c) {
    var an = false; var stand = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun wechsel() {
        an = !an
        ValueAnimator.ofFloat(stand, if (an) 1f else 0f).apply { duration = 160; addUpdateListener { stand = it.animatedValue as Float; invalidate() }; start() }
    }
    override fun onDraw(cv: Canvas) {
        val h = height.toFloat(); val r = h / 2
        p.style = Paint.Style.FILL; p.color = misch(Stil.LINIE, Stil.GOLD_DUNKEL, stand); cv.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, p)
        p.color = misch(Stil.MATT, Stil.GOLD_HELL, stand); cv.drawCircle(r + (width - h) * stand, r, r - dpf(4f), p)
    }
}

fun misch(a: Int, b: Int, t: Float): Int {
    fun k(s: Int) = (((a ushr s) and 255) + (((b ushr s) and 255) - ((a ushr s) and 255)) * t).toInt().coerceIn(0, 255) shl s
    return k(24) or k(16) or k(8) or k(0)
}

/** Überschrift eines Bereichs */
fun Context.bereich(s: String, rechts: String = "", tun: ((View) -> Unit)? = null): LinearLayout = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(24), dp(12), dp(8))
    addView(context.text(s, 20f).apply { typeface = Stil.titelSchrift(context) }, lin(0, INHALT, 1f))
    if (rechts.isNotEmpty()) addView(context.text(rechts, 15f, Stil.GOLD).apply {
        gravity = Gravity.CENTER; minHeight = dp(44); setPadding(dp(8), 0, dp(8), 0); if (tun != null) setOnClickListener(tun)
    }, lin(INHALT))
}

fun Context.spalte(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

/** Abstände zu Status- und Navigationsleiste, vom Fenster gemeldet */
object Rand { var oben = 0; var unten = 0 }

val Context.act: MainActivity get() {
    var c: Context? = this
    while (c is android.content.ContextWrapper) { if (c is MainActivity) return c; c = c.baseContext }
    throw IllegalStateException("keine MainActivity")
}

fun Activity.leisten(sichtbar: Boolean) {
    val w = window.insetsController ?: return
    w.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    if (sichtbar) w.show(android.view.WindowInsets.Type.systemBars()) else w.hide(android.view.WindowInsets.Type.systemBars())
}

fun zahl(n: Int): String = String.format(java.util.Locale.GERMAN, "%,d", n)
fun bytes(n: Long): String = when {
    n >= 1L shl 30 -> String.format(java.util.Locale.GERMAN, "%.1f GB", n / 1073741824.0)
    n >= 1L shl 20 -> String.format(java.util.Locale.GERMAN, "%.1f MB", n / 1048576.0)
    else -> "${n / 1024} KB"
}
fun dauer(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
