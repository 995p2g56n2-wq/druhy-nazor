package cz.druhynazor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay
import java.time.temporal.TemporalAdjusters
import kotlin.random.Random

/**
 * Sváteční výzdoba (přání Staňi 9. 12. 2026). Mění se úplně sama podle data v telefonu,
 * nikdo nic nepřeinstalovává ani nenastavuje. Jen Vánoce a Velikonoce, jinak klasický vzhled
 * („ať to není přeplácané“). Malý obrázek v levém horním rohu dlaždic a na ikonce na ploše, dole pod dlaždicemi
 * velký obrázek (stromeček s dárky / košík s kraslicemi, „ať se důchodce cítí dobře“);
 * o Vánocích navíc sněhová čepice na některých dlaždicích a chvíli jemně sněží.
 * Obrázky jsou vlastní (ne Josef Lada, ten je chráněný autorským právem do konce roku 2027).
 * Rodina to může vypnout v Pro rodinu.
 */
object Season {
    /**
     * tile = obrázek do rohu ikonky na ploše, tiles = co je na dlaždicích popořadě (0 = nic; zvonek jen na dvou,
     * jinde sníh, vločky nebo nic, „ať to není přeplácané“), scene = velký obrázek dole pod dlaždicemi,
     * peekers = kdo občas vykoukne z kraje obrazovky.
     */
    enum class Kind(val tile: Int, val tiles: IntArray, val scene: Int, val snow: Boolean, val peekers: List<Peeker>) {
        VELIKONOCE(R.drawable.vyzdoba_velikonoce,
            intArrayOf(R.drawable.vyzdoba_vejce0, 0, R.drawable.vyzdoba_vejce2, R.drawable.vyzdoba_vejce1, 0, 0,
                R.drawable.vyzdoba_vejce4, 0, R.drawable.vyzdoba_vejce3, 0),
            R.drawable.vyzdoba_velikonoce_scena, false, listOf(
                Peeker(R.drawable.vyzdoba_zajic1, null, 0f, 0f, Edge.BOTTOM, look = true),
                Peeker(R.drawable.vyzdoba_zajic3_telo, R.drawable.vyzdoba_zajic3_ruka, 104 / 300f, 192 / 300f, Edge.RIGHT),
                Peeker(R.drawable.vyzdoba_zajic2_telo, R.drawable.vyzdoba_zajic2_ruka, 104 / 300f, 192 / 300f, Edge.LEFT),
            )),
        VANOCE(R.drawable.vyzdoba_vanoce,
            intArrayOf(R.drawable.vyzdoba_vanoce, R.drawable.vyzdoba_snih, 0, R.drawable.vyzdoba_vlocky, 0,
                R.drawable.vyzdoba_vanoce, R.drawable.vyzdoba_snih, 0, R.drawable.vyzdoba_vlocky, 0),
            R.drawable.vyzdoba_vanoce_scena, true, listOf(
                // Staňovy obrázky (celé postavy): Mikuláš zprava, andělíček zleva, čert zespodu
                Peeker(R.drawable.vyzdoba_mikulas, null, 0f, 0f, Edge.RIGHT, figure = true),
                Peeker(R.drawable.vyzdoba_andilek, null, 0f, 0f, Edge.LEFT, figure = true),
                Peeker(R.drawable.vyzdoba_cert, null, 0f, 0f, Edge.BOTTOM, figure = true),
            ));

        /** Co je na dlaždici číslo [index] (0 = nic). Za desátou dlaždicí už nic. */
        fun tileFor(index: Int): Int = tiles.getOrElse(index) { 0 }
    }

    /** Odkud postavička vykoukne. RUN = proběhne dole přes celou obrazovku. */
    enum class Edge { RIGHT, LEFT, BOTTOM, RUN }

    /** Mikuláš, andělíček, čert nebo zajíček: tělo, případně zvlášť ručička (mává kolem zápěstí pivotX/pivotY, zlomek obrázku).
     *  figure = celá postava (výška větší než šířka): vykoukne, nakloní se a pozdraví kývnutím, nezrcadlí se. */
    class Peeker(val body: Int, val hand: Int?, val pivotX: Float, val pivotY: Float, val edge: Edge, val look: Boolean = false, val figure: Boolean = false)

    /** Každý obrázek na dlaždici trochu jinak natočený, ať to nevypadá strojově (přání Staňi). */
    fun tilt(index: Int): Float = floatArrayOf(-9f, 7f, -4f, 11f, 3f, -12f, 6f, -6f)[index % 8]

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("vyzdoba", Context.MODE_PRIVATE)
    fun enabled(ctx: Context) = prefs(ctx).getBoolean("zapnuto", true)
    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("zapnuto", on).apply()
        AppIconWidget.update(ctx)
    }

    /** Výzdoba na dnešek, nebo null, když ji rodina vypnula. */
    fun current(ctx: Context): Kind? = if (enabled(ctx)) of(LocalDate.now()) else null

    /**
     * Vánoce: od 1. adventní neděle do Tří králů (6. 1.). Velikonoce: od Květné neděle do Velikonočního pondělí.
     * Jindy žádná výzdoba (null).
     */
    fun of(d: LocalDate): Kind? {
        val advent = firstAdvent(d.year)
        if (!d.isBefore(advent) || MonthDay.from(d) <= MonthDay.of(1, 6)) return Kind.VANOCE
        val easter = easterSunday(d.year)
        if (!d.isBefore(easter.minusDays(7)) && !d.isAfter(easter.plusDays(1))) return Kind.VELIKONOCE
        return null
    }

    /** 1. adventní neděle = tři týdny před 4. adventní nedělí (poslední neděle do Štědrého dne včetně), vychází mezi 27. 11. a 3. 12.. */
    fun firstAdvent(year: Int): LocalDate =
        LocalDate.of(year, 12, 24).with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)).minusWeeks(3)

    /** Velikonoční neděle (gregoriánský kalendář, výpočet podle Meeuse/Jonese/Butchera). */
    fun easterSunday(y: Int): LocalDate {
        val a = y % 19; val b = y / 100; val c = y % 100
        val d = b / 4; val e = b % 4; val f = (b + 8) / 25; val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4; val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = (h + l - 7 * m + 114) % 31 + 1
        return LocalDate.of(y, month, day)
    }

    /**
     * Průhledná vrstva přes úvodní obrazovku: o Vánocích pomalu sněží. Na dotyky nereaguje
     * (ťuknutí projde na dlaždice). Sněží plynule, dokud je obrazovka vidět (zastavené vločky vypadaly
     * na telefonu jako zamrzlá aplikace). Když obrazovka vidět není, nekreslí vůbec.
     */
    class SnowView(ctx: Context) : View(ctx) {
        private class P(var x: Float, var y: Float, val r: Float, val speed: Float, val drift: Float, val phase: Float)

        private val rnd = Random(System.nanoTime())
        private val parts = mutableListOf<P>()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB39DBBE3.toInt() }
        private var last = 0L
        private val density = resources.displayMetrics.density

        init {
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        private fun spawn(anywhere: Boolean): P {
            val r = (2.5f + rnd.nextFloat() * 3f) * density
            return P(rnd.nextFloat() * width, if (anywhere) rnd.nextFloat() * height else -r * 2, r,
                (18f + rnd.nextFloat() * 20f) * density, (6f + rnd.nextFloat() * 10f) * density, rnd.nextFloat() * 6.28f)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            last = 0L
            invalidate()
        }

        // Okno se znovu ukázalo (telefon se odemkl, rozsvítil, zavřela se lišta): sníh se zase rozběhne.
        // Dřív zůstal stát, když telefon zhasl a odemkl se bez nového spuštění obrazovky.
        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            if (visibility == VISIBLE) restart()
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (hasWindowFocus) restart()
        }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            if (isVisible) restart()
        }

        override fun onDraw(canvas: Canvas) {
            if (width == 0) return
            val now = System.currentTimeMillis()
            if (parts.isEmpty()) repeat(26) { parts += spawn(true) }
            val dt = if (last == 0L) 0f else ((now - last).coerceAtMost(100)) / 1000f
            last = now
            for (p in parts) {
                p.y += p.speed * dt
                if (p.y - p.r > height) { val n = spawn(false); p.x = n.x; p.y = n.y }
                canvas.drawCircle(p.x + kotlin.math.sin(p.phase + p.y / (60f * density)) * p.drift, p.y, p.r, paint)
            }
            // Asi 25 snímků za vteřinu stačí na klidné padání a šetří baterii. Další snímek se plánuje, dokud je
            // vrstva připojená; když okno vidět není, Android onDraw nevolá a sníh se rozběhne při návratu (viz výše).
            if (isAttachedToWindow) postInvalidateDelayed(40)
        }

        /** Znovu rozsněžit (třeba když se senior vrátí na úvodní obrazovku). */
        fun restart() { last = 0L; postInvalidateOnAnimation() }
    }

    const val FIRST_MS = 5_000L
    const val GAP_MS = 40_000L

    /**
     * Občas (poprvé 5 s po otevření úvodní obrazovky, pak každých 40 s, postupně všechny) vykoukne z kraje obrazovky
     * Mikuláš, andělíček nebo čert (Vánoce) či zajíček (Velikonoce), usměje se, zamává a zase zaleze. Trvá to asi 4 vteřiny. Na dotyky nereaguje,
     * tlačítka pod ním fungují dál. Když obrazovka není vidět, nic neplánuje.
     */
    class Peek(private val content: android.widget.FrameLayout, private val kind: Kind) {
        private val ctx = content.context
        private val handler = android.os.Handler(android.os.Looper.getMainLooper())
        private var last = -1
        private var actor: View? = null
        private val next = Runnable { show(); schedule(GAP_MS) }

        fun start() { stop(); schedule(FIRST_MS) }
        fun stop() {
            handler.removeCallbacksAndMessages(null)
            actor?.let { it.animate().cancel(); content.removeView(it) }
            actor = null
        }
        private fun schedule(ms: Long) { handler.postDelayed(next, ms) }

        /** Je postavička zrovna venku? (aktivita se při návratu ptá, jestli vykukování běží) */
        val running: Boolean get() = handler.hasCallbacks(next)

        private fun show() {
            // Zbytek po minulé postavičce (třeba se přerušila animace) uklidit, nikdy nesmí zůstat viset
            actor?.let { it.animate().cancel(); content.removeView(it) }
            actor = null
            if (!content.isShown || content.width == 0) return
            // Postupně všechny po řadě (na telefonu vylezl pořád jen čert), začíná se pokaždé jinou
            val i = if (last < 0) Random.nextInt(kind.peekers.size) else (last + 1) % kind.peekers.size
            last = i
            val p = kind.peekers[i]
            if (p.figure) { showFigure(p); return }
            val d = ctx.resources.displayMetrics.density
            val size = (minOf(content.width, content.height) * 0.5f).coerceAtMost(230 * d).toInt()
            val box = android.widget.FrameLayout(ctx).apply {
                isClickable = false; isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                if (p.edge == Edge.LEFT) scaleX = -1f
            }
            fun img(res: Int) = android.widget.ImageView(ctx).apply { setImageResource(res); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER }
            box.addView(img(p.body), android.widget.FrameLayout.LayoutParams(size, size))
            val hand = p.hand?.let { h -> img(h).also {
                box.addView(it, android.widget.FrameLayout.LayoutParams(size, size))
                it.pivotX = size * p.pivotX; it.pivotY = size * p.pivotY
            } }
            content.addView(box, android.widget.FrameLayout.LayoutParams(size, size))
            actor = box
            val w = content.width.toFloat(); val h = content.height.toFloat()
            val (fromX, fromY, toX, toY) = when (p.edge) {
                Edge.RIGHT -> listOf(w, h * 0.42f, w - size * 0.68f, h * 0.42f)
                Edge.LEFT -> listOf(-size.toFloat(), h * 0.3f, -size * 0.32f, h * 0.3f)
                else -> listOf((w - size) / 2, h, (w - size) / 2, h - size * 0.78f)
            }
            box.translationX = fromX; box.translationY = fromY
            val ease = android.view.animation.AccelerateDecelerateInterpolator()
            // Pevný časový plán přes handler (ne přes konec animace, ten se na telefonu nemusí zavolat):
            // 0 s vyleze, 0,7 s mává, 3,3 s zaleze, 4,2 s zmizí úplně.
            box.animate().translationX(toX).translationY(toY).setDuration(700).setInterpolator(ease).start()
            handler.postDelayed({
                if (actor !== box) return@postDelayed
                box.translationX = toX; box.translationY = toY
                hand?.let { android.animation.ObjectAnimator.ofFloat(it, View.ROTATION, 0f, -15f, 14f, -14f, 13f, -12f, 8f, 0f).apply { duration = 2400; start() } }
                if (p.look) { handler.postDelayed({ box.scaleX = -1f }, 900); handler.postDelayed({ box.scaleX = 1f }, 1900) }
            }, 700)
            handler.postDelayed({
                if (actor !== box) return@postDelayed
                box.animate().translationX(fromX).translationY(fromY).setDuration(700).setInterpolator(ease).start()
            }, 3300)
            handler.postDelayed({
                box.animate().cancel(); content.removeView(box)
                if (actor === box) actor = null
            }, 4200)
        }

        /** Celá postava (Staňovy obrázky): vykoukne z kraje, nakloní se k důchodci, dvakrát kývne na pozdrav a zase zaleze. */
        private fun showFigure(p: Peeker) {
            val dr = ctx.getDrawable(p.body) ?: return
            val ratio = dr.intrinsicWidth.toFloat() / dr.intrinsicHeight
            val d = ctx.resources.displayMetrics.density
            val w = content.width.toFloat(); val h = content.height.toFloat()
            val bh = (h * 0.5f).coerceAtMost(380 * d)
            val bw = bh * ratio
            val img = android.widget.ImageView(ctx).apply {
                setImageDrawable(dr); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                isClickable = false; isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                pivotX = bw / 2; pivotY = bh
            }
            content.addView(img, android.widget.FrameLayout.LayoutParams(bw.toInt(), bh.toInt()))
            actor = img
            // Kde začne (schovaný za krajem) a kam vykoukne; lean = náklon do obrazovky
            val (fromX, fromY, toX, toY) = when (p.edge) {
                Edge.RIGHT -> listOf(w, h * 0.36f, w - bw * 0.88f, h * 0.36f)
                Edge.LEFT -> listOf(-bw, h * 0.3f, -bw * 0.22f, h * 0.3f)
                else -> listOf(w * 0.55f - bw / 2, h, w * 0.55f - bw / 2, h - bh * 0.62f)
            }
            val lean = when (p.edge) { Edge.RIGHT -> -7f; Edge.LEFT -> 7f; else -> 0f }
            img.translationX = fromX; img.translationY = fromY
            val ease = android.view.animation.AccelerateDecelerateInterpolator()
            // Stejný pevný plán jako u ostatních: 0 s vyleze, 0,8 s kývá, 3,4 s zaleze, 4,4 s zmizí
            img.animate().translationX(toX).translationY(toY).rotation(lean).setDuration(800).setInterpolator(ease).start()
            handler.postDelayed({
                if (actor !== img) return@postDelayed
                img.translationX = toX; img.translationY = toY; img.rotation = lean
                val nod = if (lean == 0f) 5f else lean * 0.6f
                android.animation.ObjectAnimator.ofFloat(img, View.ROTATION, lean, lean + nod, lean, lean + nod, lean).apply {
                    duration = 2400; interpolator = ease; start()
                }
            }, 800)
            handler.postDelayed({
                if (actor !== img) return@postDelayed
                img.animate().translationX(fromX).translationY(fromY).rotation(0f).setDuration(800).setInterpolator(ease).start()
            }, 3400)
            handler.postDelayed({
                img.animate().cancel(); content.removeView(img)
                if (actor === img) actor = null
            }, 4400)
        }
    }
}
