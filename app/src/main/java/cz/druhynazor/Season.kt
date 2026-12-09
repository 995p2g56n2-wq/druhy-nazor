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
    /** tile = obrázek do rohu dlaždic a ikonky, scene = velký obrázek dole pod dlaždicemi. */
    enum class Kind(val tile: Int, val scene: Int, val snow: Boolean) {
        VELIKONOCE(R.drawable.vyzdoba_velikonoce, R.drawable.vyzdoba_velikonoce_scena, false),
        VANOCE(R.drawable.vyzdoba_vanoce, R.drawable.vyzdoba_vanoce_scena, true),
    }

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
}
