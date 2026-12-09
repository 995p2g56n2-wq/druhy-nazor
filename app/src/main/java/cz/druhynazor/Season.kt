package cz.druhynazor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay
import java.time.temporal.TemporalAdjusters
import kotlin.random.Random

/**
 * Výzdoba podle ročního období (přání Staňi 9. 12. 2026). Mění se úplně sama podle data v telefonu,
 * nikdo nic nepřeinstalovává ani nenastavuje. Malý obrázek v levém horním rohu dlaždic, na ikonce
 * na ploše a na úvodní obrazovce jemně padá sníh, listí nebo okvětní lístky.
 * Obrázky jsou vlastní (ne Josef Lada, ten je chráněný autorským právem do konce roku 2027).
 * Rodina to může vypnout v Pro rodinu.
 */
object Season {
    enum class Kind(val tile: Int, val fall: Fall) {
        JARO(R.drawable.vyzdoba_jaro, Fall.PETALS),
        VELIKONOCE(R.drawable.vyzdoba_velikonoce, Fall.PETALS),
        LETO(R.drawable.vyzdoba_leto, Fall.NONE),
        PODZIM(R.drawable.vyzdoba_podzim, Fall.LEAVES),
        ZIMA(R.drawable.vyzdoba_zima, Fall.SNOW),
        VANOCE(R.drawable.vyzdoba_vanoce, Fall.SNOW),
    }

    enum class Fall { NONE, SNOW, LEAVES, PETALS }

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
     * Jinak jaro březen až květen, léto červen až srpen, podzim září až listopad, zima prosinec až únor.
     */
    fun of(d: LocalDate): Kind {
        val advent = firstAdvent(d.year)
        if (!d.isBefore(advent) || MonthDay.from(d) <= MonthDay.of(1, 6)) return Kind.VANOCE
        val easter = easterSunday(d.year)
        if (!d.isBefore(easter.minusDays(7)) && !d.isAfter(easter.plusDays(1))) return Kind.VELIKONOCE
        return when (d.monthValue) {
            3, 4, 5 -> Kind.JARO
            6, 7, 8 -> Kind.LETO
            9, 10, 11 -> Kind.PODZIM
            else -> Kind.ZIMA
        }
    }

    /** 1. adventní neděle = čtvrtá neděle před Štědrým dnem (neděle mezi 27. 11. a 3. 12.). */
    fun firstAdvent(year: Int): LocalDate =
        LocalDate.of(year, 12, 24).with(TemporalAdjusters.previous(DayOfWeek.SUNDAY)).minusWeeks(3)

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
     * Průhledná vrstva přes úvodní obrazovku: pomalu padá sníh, listí nebo lístky. Na dotyky nereaguje
     * (ťuknutí projde na dlaždice). Šetří baterii: padá jen chvíli po otevření (40 s), pak se zastaví
     * a nechá pár vloček ležet; když obrazovka není vidět, nekreslí vůbec.
     */
    class FallView(ctx: Context, private val fall: Fall) : View(ctx) {
        private class P(var x: Float, var y: Float, val r: Float, val speed: Float, val drift: Float, var angle: Float, val spin: Float, val phase: Float)

        private val rnd = Random(System.nanoTime())
        private val parts = mutableListOf<P>()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val leaf: Bitmap? = if (fall == Fall.LEAVES) BitmapFactory.decodeResource(resources, R.drawable.vyzdoba_podzim) else null
        private val rect = RectF()
        private var started = 0L
        private var last = 0L
        private val density = resources.displayMetrics.density

        init {
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        private fun count() = when (fall) { Fall.SNOW -> 26; Fall.LEAVES -> 6; Fall.PETALS -> 9; Fall.NONE -> 0 }

        private fun spawn(anywhere: Boolean): P {
            val r = when (fall) {
                Fall.SNOW -> (2.5f + rnd.nextFloat() * 3f) * density
                Fall.LEAVES -> (9f + rnd.nextFloat() * 5f) * density
                else -> (4f + rnd.nextFloat() * 3f) * density
            }
            val speed = when (fall) { Fall.SNOW -> 18f + rnd.nextFloat() * 20f; Fall.LEAVES -> 22f + rnd.nextFloat() * 14f; else -> 16f + rnd.nextFloat() * 12f } * density
            return P(rnd.nextFloat() * width, if (anywhere) rnd.nextFloat() * height else -r * 2, r, speed,
                (6f + rnd.nextFloat() * 10f) * density, rnd.nextFloat() * 360f, -40f + rnd.nextFloat() * 80f, rnd.nextFloat() * 6.28f)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            started = System.currentTimeMillis(); last = 0L
        }

        override fun onDraw(canvas: Canvas) {
            if (fall == Fall.NONE || width == 0) return
            val now = System.currentTimeMillis()
            if (parts.isEmpty()) repeat(count()) { parts += spawn(true) }
            val dt = if (last == 0L) 0f else ((now - last).coerceAtMost(100)) / 1000f
            last = now
            val running = now - started < RUN_MS
            for (p in parts) {
                if (running) {
                    p.y += p.speed * dt
                    p.angle += p.spin * dt
                    if (p.y - p.r > height) { val n = spawn(false); p.x = n.x; p.y = n.y }
                }
                val x = p.x + kotlin.math.sin(p.phase + p.y / (60f * density)) * p.drift
                when (fall) {
                    Fall.SNOW -> { paint.color = 0xB39DBBE3.toInt(); canvas.drawCircle(x, p.y, p.r, paint) }
                    Fall.PETALS -> {
                        paint.color = 0x99F2B6C8.toInt()
                        canvas.save(); canvas.rotate(p.angle, x, p.y)
                        rect.set(x - p.r, p.y - p.r * 0.6f, x + p.r, p.y + p.r * 0.6f); canvas.drawOval(rect, paint)
                        canvas.restore()
                    }
                    Fall.LEAVES -> leaf?.let {
                        paint.alpha = 140
                        canvas.save(); canvas.rotate(p.angle, x, p.y)
                        rect.set(x - p.r, p.y - p.r, x + p.r, p.y + p.r); canvas.drawBitmap(it, null, rect, paint)
                        canvas.restore()
                    }
                    Fall.NONE -> {}
                }
            }
            // Asi 30 snímků za vteřinu stačí na klidné padání a šetří baterii
            if (running && isShown) postInvalidateDelayed(33)
        }

        /** Znovu rozpohybovat (třeba když se senior vrátí na úvodní obrazovku). */
        fun restart() { started = System.currentTimeMillis(); last = 0L; invalidate() }
    }

    const val RUN_MS = 40_000L
}
