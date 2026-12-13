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
 * Rodina to může vypnout v Nastavení.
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
            // Staňův obrázek zajíčka s kraslicí, vykoukne zprava, zespodu i zleva
            R.drawable.vyzdoba_velikonoce_scena, false, figure(R.drawable.vyzdoba_zajic)),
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
     * Kdo vykukuje a radí (po celý rok, viz [peekersOf]). Null, když rodina výzdobu vypnula.
     */
    fun peekers(ctx: Context): List<Peeker>? = if (enabled(ctx)) peekersOf(LocalDate.now()) else null

    /**
     * Každé období má svou figurku (Staňovy obrázky, schváleno 13. 12. 2026): Vánoce Mikuláš, andělíček a čert,
     * Velikonoce zajíček, jinak zima (po Třech králích do února) sněhulák, jaro (březen až květen) ježek se sněženkami,
     * léto (červen až srpen) medvídek ve slamáku, podzim (září až do adventu) veverka s oříškem.
     * Jediná figurka vykoukne pokaždé odjinud: zprava, zespodu, zleva.
     */
    fun peekersOf(d: LocalDate): List<Peeker> = of(d)?.peekers ?: when (d.monthValue) {
        1, 2 -> ZIMA
        in 3..5 -> JARO
        in 6..8 -> LETO
        else -> PODZIM
    }

    // Stále stejné seznamy (ne nové při každém vykreslení), jinak by se vykukování pořád restartovalo
    private val ZIMA = figure(R.drawable.vyzdoba_snehulak)
    private val JARO = figure(R.drawable.vyzdoba_jezek)
    private val LETO = figure(R.drawable.vyzdoba_medvidek)
    private val PODZIM = figure(R.drawable.vyzdoba_veverka)


    /** Pořadí rady, která přijde na řadu (pamatuje se, ať se rady střídají i po zavření aplikace). */
    private fun nextTip(ctx: Context, tips: List<String>): String {
        val i = prefs(ctx).getInt("rada", 0)
        prefs(ctx).edit().putInt("rada", i + 1).apply()
        return tips[i % tips.size]
    }

    /**
     * Občas (poprvé 5 s po otevření úvodní obrazovky, pak každých 40 s, postupně všechny) vykoukne z kraje obrazovky
     * postavička, pozdraví a zase zaleze (asi 4 vteřiny, na dotyky nereaguje, tlačítka pod ní fungují dál).
     * Každé třetí vykouknutí (druhé, páté, osmé…) navíc v bublině krátce poradí, co aplikace umí (přání Staňi):
     * pak zůstane déle, asi 10 vteřin, a ťuknutím na bublinu nebo na postavičku hned zmizí.
     * Když obrazovka není vidět, nic neplánuje.
     */
    class Peek(private val content: android.widget.FrameLayout, private val peekers: List<Peeker>, private val tips: () -> List<String>) {
        private val ctx = content.context
        private val handler = android.os.Handler(android.os.Looper.getMainLooper())
        private var last = -1
        private var shown = 0
        private var actor: View? = null
        private var bubble: View? = null
        private val next = Runnable { show(); schedule(GAP_MS) }

        fun start() { stop(); schedule(FIRST_MS) }
        fun stop() {
            handler.removeCallbacksAndMessages(null)
            clear()
        }
        private fun schedule(ms: Long) { handler.postDelayed(next, ms) }

        /** Je vykukování naplánované? (aktivita se při návratu ptá, jestli běží) */
        val running: Boolean get() = handler.hasCallbacks(next)

        private fun clear() {
            actor?.let { it.animate().cancel(); content.removeView(it) }
            bubble?.let { it.animate().cancel(); content.removeView(it) }
            actor = null; bubble = null
        }

        private fun show() {
            // Zbytek po minulé postavičce (třeba se přerušila animace) uklidit, nikdy nesmí zůstat viset
            clear()
            if (!content.isShown || content.width == 0 || peekers.isEmpty()) return
            // Postupně všechny po řadě, začíná se pokaždé jinou
            val i = if (last < 0) Random.nextInt(peekers.size) else (last + 1) % peekers.size
            last = i
            val p = peekers[i]
            // Ne pokaždé mluví: poprvé jen vykoukne, podruhé poradí, pak dvakrát zase jen vykoukne…
            val tipList = tips()
            val tip = if (shown++ % 3 == 1 && tipList.isNotEmpty()) nextTip(ctx, tipList) else null
            val d = ctx.resources.displayMetrics.density
            val w = content.width.toFloat(); val h = content.height.toFloat()

            // Postavička: celá postava (Staňovy obrázky), nebo čtvercový obrázek se zvlášť mávající ručičkou
            val view: View; val bw: Float; val bh: Float; var hand: View? = null
            if (p.figure) {
                val dr = ctx.getDrawable(p.body) ?: return
                bh = (h * 0.5f).coerceAtMost(380 * d)
                bw = bh * dr.intrinsicWidth / dr.intrinsicHeight
                view = android.widget.ImageView(ctx).apply {
                    setImageDrawable(dr); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    pivotX = bw / 2; pivotY = bh
                }
            } else {
                bw = (minOf(w, h) * 0.5f).coerceAtMost(230 * d); bh = bw
                val size = bw.toInt()
                fun img(res: Int) = android.widget.ImageView(ctx).apply { setImageResource(res); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER }
                val frame = android.widget.FrameLayout(ctx).apply { if (p.edge == Edge.LEFT) scaleX = -1f }
                view = frame
                frame.addView(img(p.body), android.widget.FrameLayout.LayoutParams(size, size))
                hand = p.hand?.let { r -> img(r).also {
                    frame.addView(it, android.widget.FrameLayout.LayoutParams(size, size))
                    it.pivotX = size * p.pivotX; it.pivotY = size * p.pivotY
                } }
            }
            view.isClickable = false; view.isFocusable = false
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            content.addView(view, android.widget.FrameLayout.LayoutParams(bw.toInt(), bh.toInt()))
            actor = view

            // Kde začne (schovaná za krajem) a kam vykoukne; lean = náklon celé postavy do obrazovky
            val (fromX, fromY, toX, toY) = if (p.figure) when (p.edge) {
                Edge.RIGHT -> listOf(w, h * 0.36f, w - bw * 0.88f, h * 0.36f)
                Edge.LEFT -> listOf(-bw, h * 0.3f, -bw * 0.22f, h * 0.3f)
                else -> listOf(w * 0.55f - bw / 2, h, w * 0.55f - bw / 2, h - bh * 0.62f)
            } else when (p.edge) {
                Edge.RIGHT -> listOf(w, h * 0.42f, w - bw * 0.68f, h * 0.42f)
                Edge.LEFT -> listOf(-bw, h * 0.3f, -bw * 0.32f, h * 0.3f)
                else -> listOf((w - bw) / 2, h, (w - bw) / 2, h - bh * 0.78f)
            }
            val lean = if (!p.figure) 0f else when (p.edge) { Edge.RIGHT -> -7f; Edge.LEFT -> 7f; else -> 0f }
            view.translationX = fromX; view.translationY = fromY
            val ease = android.view.animation.AccelerateDecelerateInterpolator()

            // Pevný časový plán přes handler (ne přes konec animace, ten se na telefonu nemusí zavolat):
            // vyleze (0,8 s), pozdraví, zůstane (bez rady 2,6 s, s radou 10 s), zaleze (0,8 s), zmizí.
            var gone = false
            fun leave() {
                if (gone || actor !== view) return
                gone = true
                bubble?.let { b -> bubble = null; b.animate().cancel(); content.removeView(b) }
                view.animate().translationX(fromX).translationY(fromY).rotation(0f).setDuration(800).setInterpolator(ease).start()
                handler.postDelayed({
                    view.animate().cancel(); content.removeView(view)
                    if (actor === view) actor = null
                }, 900)
            }
            view.animate().translationX(toX).translationY(toY).rotation(lean).setDuration(800).setInterpolator(ease).start()
            handler.postDelayed({
                if (actor !== view || gone) return@postDelayed
                view.translationX = toX; view.translationY = toY; view.rotation = lean
                hand?.let { android.animation.ObjectAnimator.ofFloat(it, View.ROTATION, 0f, -15f, 14f, -14f, 13f, -12f, 8f, 0f).apply { duration = 2400; start() } }
                if (p.figure) {
                    val nod = if (lean == 0f) 5f else lean * 0.6f
                    android.animation.ObjectAnimator.ofFloat(view, View.ROTATION, lean, lean + nod, lean, lean + nod, lean).apply {
                        duration = 2400; interpolator = ease; start()
                    }
                }
                if (p.look) { handler.postDelayed({ if (!gone) view.scaleX = -1f }, 900); handler.postDelayed({ if (!gone) view.scaleX = 1f }, 1900) }
                if (tip != null) {
                    // Ťuknutí na postavičku nebo na bublinu: obojí hned zmizí
                    view.isClickable = true
                    view.setOnClickListener { leave() }
                    showBubble(tip, toX, toY, bw, ::leave)
                }
            }, 800)
            handler.postDelayed({ leave() }, if (tip != null) 10_800L else 3_400L)
        }

        /** Bublina s radou nad postavičkou, velkým písmem, s cípkem dolů k postavičce. */
        private fun showBubble(text: String, figX: Float, figY: Float, figW: Float, onTap: () -> Unit) {
            val d = ctx.resources.displayMetrics.density
            val w = content.width.toFloat()
            val margin = 12 * d
            val maxW = (w - 2 * margin).coerceAtMost(420 * d)
            val label = android.widget.TextView(ctx).apply {
                this.text = text
                textSize = 21f
                setTextColor(Ui.INK)
                setLineSpacing(0f, 1.1f)
                setPadding((18 * d).toInt(), (14 * d).toInt(), (18 * d).toInt(), (14 * d).toInt())
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(android.graphics.Color.WHITE); cornerRadius = 22 * d
                    setStroke((3 * d).toInt(), Ui.ACCENT)
                }
            }
            // Viditelná část postavičky (u kraje obrazovky je kus schovaný), nad její střed míří cípek
            val visL = figX.coerceAtLeast(0f); val visR = (figX + figW).coerceAtMost(w)
            val tipX = (visL + visR) / 2
            val tail = object : View(ctx) {
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                override fun onDraw(c: android.graphics.Canvas) {
                    val path = android.graphics.Path().apply {
                        moveTo(0f, 0f); lineTo(width.toFloat(), 0f); lineTo(width / 2f, height.toFloat()); close()
                    }
                    paint.color = Ui.ACCENT; c.drawPath(path, paint)
                    val inset = 3 * d
                    val inner = android.graphics.Path().apply {
                        moveTo(inset * 1.6f, 0f); lineTo(width - inset * 1.6f, 0f); lineTo(width / 2f, height - inset * 1.8f); close()
                    }
                    paint.color = android.graphics.Color.WHITE; c.drawPath(inner, paint)
                }
            }
            val box = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                isClickable = true
                contentDescription = text
                setOnClickListener { onTap() }
            }
            box.addView(label, android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
            val tailW = (26 * d).toInt(); val tailH = (16 * d).toInt()
            box.addView(tail, android.widget.LinearLayout.LayoutParams(tailW, tailH).apply { topMargin = (-3 * d).toInt() })
            box.measure(View.MeasureSpec.makeMeasureSpec(maxW.toInt(), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            val bubW = box.measuredWidth.toFloat(); val bubH = box.measuredHeight.toFloat()
            val x = (tipX - bubW / 2).coerceIn(margin, w - margin - bubW)
            val y = (figY - bubH + 6 * d).coerceAtLeast(margin)
            (tail.layoutParams as android.widget.LinearLayout.LayoutParams).leftMargin =
                (tipX - x - tailW / 2).coerceIn(18 * d, maxOf(18 * d, bubW - 18 * d - tailW)).toInt()
            content.addView(box, android.widget.FrameLayout.LayoutParams(bubW.toInt(), android.widget.FrameLayout.LayoutParams.WRAP_CONTENT))
            box.translationX = x; box.translationY = y
            box.alpha = 0f; box.scaleX = 0.85f; box.scaleY = 0.85f
            box.pivotX = tipX - x; box.pivotY = bubH
            box.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(300).start()
            bubble = box
        }
    }
}

/** Jedna celá postava (Staňův obrázek), která vykoukne pokaždé odjinud: zprava, zespodu, zleva. */
private fun figure(res: Int) = listOf(Season.Edge.RIGHT, Season.Edge.BOTTOM, Season.Edge.LEFT).map { Season.Peeker(res, null, 0f, 0f, it, figure = true) }
