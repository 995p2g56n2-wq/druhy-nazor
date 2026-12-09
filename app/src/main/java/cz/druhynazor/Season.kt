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
                Peeker(R.drawable.vyzdoba_santa_telo, R.drawable.vyzdoba_santa_ruka, 96 / 300f, 166 / 300f, Edge.RIGHT),
                Peeker(R.drawable.vyzdoba_andilek_telo, R.drawable.vyzdoba_andilek_ruka, 96 / 300f, 162 / 300f, Edge.LEFT),
                Peeker(R.drawable.vyzdoba_cert_telo, R.drawable.vyzdoba_cert_ruka, 96 / 300f, 166 / 300f, Edge.RIGHT),
            ));

        /** Co je na dlaždici číslo [index] (0 = nic). Za desátou dlaždicí už nic. */
        fun tileFor(index: Int): Int = tiles.getOrElse(index) { 0 }
    }

    /** Odkud postavička vykoukne. RUN = proběhne dole přes celou obrazovku. */
    enum class Edge { RIGHT, LEFT, BOTTOM, RUN }

    /** Santa, andělíček, čert nebo zajíček: tělo, případně zvlášť ručička (mává kolem zápěstí pivotX/pivotY, zlomek obrázku). */
    class Peeker(val body: Int, val hand: Int?, val pivotX: Float, val pivotY: Float, val edge: Edge, val look: Boolean = false)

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
     * (ťuknutí projde na dlaždice). Šetří baterii: sněží jen chvíli po otevření (40 s), pak se vločky
     * zastaví; když obrazovka není vidět, nekreslí vůbec.
     */
    class SnowView(ctx: Context) : View(ctx) {
        private class P(var x: Float, var y: Float, val r: Float, val speed: Float, val drift: Float, val phase: Float)

        private val rnd = Random(System.nanoTime())
        private val parts = mutableListOf<P>()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB39DBBE3.toInt() }
        private var started = 0L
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
            started = System.currentTimeMillis(); last = 0L
        }

        override fun onDraw(canvas: Canvas) {
            if (width == 0) return
            val now = System.currentTimeMillis()
            if (parts.isEmpty()) repeat(26) { parts += spawn(true) }
            val dt = if (last == 0L) 0f else ((now - last).coerceAtMost(100)) / 1000f
            last = now
            val running = now - started < RUN_MS
            for (p in parts) {
                if (running) {
                    p.y += p.speed * dt
                    if (p.y - p.r > height) { val n = spawn(false); p.x = n.x; p.y = n.y }
                }
                canvas.drawCircle(p.x + kotlin.math.sin(p.phase + p.y / (60f * density)) * p.drift, p.y, p.r, paint)
            }
            // Asi 30 snímků za vteřinu stačí na klidné padání a šetří baterii
            if (running && isShown) postInvalidateDelayed(33)
        }

        /** Znovu rozsněžit (třeba když se senior vrátí na úvodní obrazovku). */
        fun restart() { started = System.currentTimeMillis(); last = 0L; invalidate() }
    }

    const val RUN_MS = 40_000L

    /**
     * Občas (poprvé 8 s po otevření úvodní obrazovky, pak nejdřív za 4 minuty) vykoukne z kraje obrazovky
     * Santa Claus, andělíček nebo čert (Vánoce) či zajíček (Velikonoce), usměje se, zamává a zase zaleze. Trvá to asi 4 vteřiny. Na dotyky nereaguje,
     * tlačítka pod ním fungují dál. Když obrazovka není vidět, nic neplánuje.
     */
    class Peek(private val content: android.widget.FrameLayout, private val kind: Kind) {
        private val ctx = content.context
        private val handler = android.os.Handler(android.os.Looper.getMainLooper())
        private var last = -1
        private var actor: android.widget.FrameLayout? = null
        private val next = Runnable { show(); schedule(4 * 60_000L) }

        fun start() { stop(); schedule(8_000L) }
        fun stop() {
            handler.removeCallbacksAndMessages(null)
            actor?.let { it.animate().cancel(); content.removeView(it) }
            actor = null
        }
        private fun schedule(ms: Long) { handler.postDelayed(next, ms) }

        private fun show() {
            // Obrazovka se mezitím celá překreslila (postavička zmizela s ní): začít znovu
            if (actor?.parent == null) actor = null
            if (actor != null || !content.isShown || content.width == 0) return
            // Pokaždé jiná postavička než minule
            var i = Random.nextInt(kind.peekers.size)
            if (i == last && kind.peekers.size > 1) i = (i + 1) % kind.peekers.size
            last = i
            val p = kind.peekers[i]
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
            val ease = android.view.animation.AccelerateDecelerateInterpolator()
            fun done() { content.removeView(box); if (actor === box) actor = null }
            fun wave() = hand?.let {
                android.animation.ObjectAnimator.ofFloat(it, View.ROTATION, 0f, -22f, 20f, -20f, 18f, -16f, 12f, 0f).apply { duration = 2400; start() }
            }
            when (p.edge) {
                Edge.RUN -> {
                    // Proběhne dole zprava doleva a poskakuje
                    box.translationY = h - size * 0.95f
                    box.translationX = w
                    android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = 3800
                        addUpdateListener { a ->
                            val t = a.animatedValue as Float
                            box.translationX = w - (w + size) * t
                            box.translationY = h - size * 0.95f - kotlin.math.abs(kotlin.math.sin(t * Math.PI * 6)).toFloat() * size * 0.12f
                        }
                        addListener(object : android.animation.AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: android.animation.Animator) = done()
                        })
                        start()
                    }
                }
                else -> {
                    val (fromX, fromY, toX, toY) = when (p.edge) {
                        Edge.RIGHT -> listOf(w, h * 0.42f, w - size * 0.68f, h * 0.42f)
                        Edge.LEFT -> listOf(-size.toFloat(), h * 0.3f, -size * 0.32f, h * 0.3f)
                        else -> listOf((w - size) / 2, h, (w - size) / 2, h - size * 0.78f)
                    }
                    box.translationX = fromX; box.translationY = fromY
                    box.animate().translationX(toX).translationY(toY).setDuration(700).setInterpolator(ease).withEndAction {
                        wave()
                        // Zajíček se rozhlédne: chvíli kouká na druhou stranu
                        if (p.look) handler.postDelayed({ box.scaleX = -1f }, 900)
                        if (p.look) handler.postDelayed({ box.scaleX = 1f }, 1900)
                        box.animate().translationX(fromX).translationY(fromY).setStartDelay(2600).setDuration(700)
                            .setInterpolator(ease).withEndAction { done() }.start()
                    }.start()
                }
            }
        }
    }
}
