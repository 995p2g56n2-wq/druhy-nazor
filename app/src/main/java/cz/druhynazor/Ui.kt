package cz.druhynazor

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.ScrollView
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Jednoduché stavební kostky obrazovek: velké písmo, velká tlačítka. */
object Ui {
    val BG = Color.rgb(0xEE, 0xF2, 0xFA)
    val CARD = Color.WHITE
    val INK = Color.rgb(0x12, 0x22, 0x3D)
    val MUTED = Color.rgb(0x55, 0x63, 0x7E)
    /** Modrá podle ikonky s podáním rukou. */
    val ACCENT = Color.rgb(0x0A, 0x4B, 0xC8)
    val ACCENT_SOFT = Color.rgb(0xDC, 0xE8, 0xFC)
    val OK_SOFT = Color.rgb(0xE1, 0xF3, 0xE6)
    val WARN_SOFT = Color.rgb(0xFB, 0xEE, 0xD9)
    val BAD_SOFT = Color.rgb(0xFB, 0xE3, 0xE0)
    val LINE = Color.rgb(0xCB, 0xD6, 0xEA)
    val OK = Color.rgb(0x1D, 0x7A, 0x3A)
    val WARN = Color.rgb(0xA8, 0x5D, 0x00)
    val BAD = Color.rgb(0xB3, 0x26, 0x1E)
    /** Jen pro tlačítko WhatsApp: zelená jako WhatsApp, ať se neplete s modrými tlačítky. */
    val BLUE = Color.rgb(0x1E, 0x8E, 0x4E)

    fun color(level: ScamCheck.Level) = when (level) {
        ScamCheck.Level.SCAM -> BAD
        ScamCheck.Level.WARN -> WARN
        ScamCheck.Level.OK -> OK
    }

    fun Context.dp(v: Int): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    fun rounded(color: Int, radiusDp: Int, ctx: Context, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = ctx.dp(radiusDp).toFloat()
            if (stroke != null) setStroke(ctx.dp(2), stroke)
        }

    /**
     * Pozadí tlačítka, které při zmáčknutí viditelně ztmavne (Staňa 14. 12.: u děda nešlo poznat, jestli tlačítko zmáčkl).
     */
    fun pressable(color: Int, radiusDp: Int, ctx: Context, stroke: Int? = null): android.graphics.drawable.StateListDrawable =
        android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), rounded(pressedColor(color), radiusDp, ctx, stroke))
            addState(intArrayOf(), rounded(color, radiusDp, ctx, stroke))
            setExitFadeDuration(150)
        }

    /** Tmavé barvy při zmáčknutí ztmavnou, světlé (bílá, světle modrá) zmodrají, aby byl rozdíl vidět. */
    fun pressedColor(c: Int): Int {
        val light = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000 > 160
        return if (light) blend(c, ACCENT, 0.30f) else blend(c, Color.BLACK, 0.35f)
    }

    private fun blend(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())

    fun column(ctx: Context, padDp: Int = 0, gapDp: Int = 12): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(padDp), ctx.dp(padDp), ctx.dp(padDp), ctx.dp(padDp))
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            dividerDrawable = GradientDrawable().apply { setSize(1, ctx.dp(gapDp)); setColor(Color.TRANSPARENT) }
        }

    fun card(ctx: Context, gapDp: Int = 10): LinearLayout =
        column(ctx, 18, gapDp).apply { background = rounded(CARD, 20, ctx) }

    fun text(ctx: Context, s: CharSequence, sp: Float = 19f, bold: Boolean = false, color: Int = INK, center: Boolean = false): TextView =
        TextView(ctx).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            if (center) {
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            setLineSpacing(0f, 1.15f)
        }

    fun button(ctx: Context, label: String, bg: Int = ACCENT, fg: Int = Color.WHITE, sp: Float = 21f, onClick: (View) -> Unit): Button =
        PressButton(ctx).apply {
            text = label
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(fg)
            background = pressable(bg, 18, ctx, if (bg == CARD) ACCENT else null)
            setPadding(ctx.dp(16), ctx.dp(18), ctx.dp(16), ctx.dp(18))
            stateListAnimator = null
            // Text tlačítka se nikdy nezkracuje na „…“, při velkém písmu se raději zalomí
            maxLines = Int.MAX_VALUE
            ellipsize = null
            setOnClickListener(onClick)
        }

    fun input(ctx: Context, value: String, hint: String, phone: Boolean = false, multi: Boolean = false): EditText =
        EditText(ctx).apply {
            setText(value)
            this.hint = hint
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(INK)
            background = rounded(BG, 12, ctx, Color.rgb(0xCF, 0xDC, 0xD8))
            setPadding(ctx.dp(12), ctx.dp(12), ctx.dp(12), ctx.dp(12))
            inputType = when {
                phone -> InputType.TYPE_CLASS_PHONE
                multi -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                else -> InputType.TYPE_CLASS_TEXT
            }
        }

    fun matchWidth(v: View): View {
        v.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        return v
    }

    /**
     * Obrazovka, která si při překreslení pamatuje, kam byla posunutá, a pozná, že se jí zrovna někdo dotýká.
     * Dřív se při každém překreslení (třeba 3 vteřiny po otevření) celá obrazovka vrátila nahoru
     * a ťuknutí pak trefilo jiné tlačítko.
     */
    class KeepScroll(ctx: Context) : ScrollView(ctx) {
        private var touching = false
        private var lastTouch = 0L
        /** Prst je na displeji nebo byl před chvílí (obrazovka ještě dojíždí). */
        val busy: Boolean get() = touching || SystemClock.uptimeMillis() - lastTouch < 1500

        init {
            // Po překreslení si Android sám vybere nějaké textové pole (třeba Obec u Počasí) a odroluje k němu.
            // Proto má výchozí zaměření samotný posuvník, pole dostane zaměření až ťuknutím.
            descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
            isFocusable = true
            isFocusableInTouchMode = true
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            lastTouch = SystemClock.uptimeMillis()
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> touching = true
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touching = false
            }
            return super.dispatchTouchEvent(ev)
        }

        // Posouvání dlaždice prstem: obrazovka se během tahu nepřekreslí (busy) a u horního nebo dolního
        // okraje sama pomalu roluje, ať jde dlaždice dostat i na místo, které zrovna není vidět.
        private var edge = 0
        private val autoScroll = object : Runnable {
            override fun run() {
                if (edge == 0) return
                lastTouch = SystemClock.uptimeMillis()
                scrollBy(0, edge * (height / 40).coerceAtLeast(8))
                postOnAnimation(this)
            }
        }

        override fun dispatchDragEvent(ev: android.view.DragEvent): Boolean {
            lastTouch = SystemClock.uptimeMillis()
            val was = edge
            edge = when (ev.action) {
                android.view.DragEvent.ACTION_DRAG_LOCATION -> when {
                    ev.y < height * 0.15f -> -1
                    ev.y > height * 0.85f -> 1
                    else -> 0
                }
                android.view.DragEvent.ACTION_DRAG_STARTED -> 0
                android.view.DragEvent.ACTION_DRAG_ENDED, android.view.DragEvent.ACTION_DROP,
                android.view.DragEvent.ACTION_DRAG_EXITED -> 0
                else -> edge
            }
            if (edge != 0 && was == 0) postOnAnimation(autoScroll)
            return super.dispatchDragEvent(ev)
        }
    }

    private fun current(a: Activity): KeepScroll? =
        SeniorActivity.screenOf(a) as? KeepScroll

    /** Ukázat obsah. keep = stejná obrazovka, jen obnovená: zůstat na stejném místě. */
    fun show(a: Activity, root: View, bg: Int = BG, keep: Boolean = true) {
        val old = if (keep) current(a) else null
        if (old != null) {
            val y = old.scrollY
            old.removeAllViews()
            old.setBackgroundColor(bg)
            (old.parent as? SeniorActivity.NavWrap)?.setBackgroundColor(bg)
            (a as? SeniorActivity)?.refreshNav()
            old.addView(root)
            old.requestFocus()
            old.scrollTo(0, y)
            old.post { old.scrollTo(0, y) }
            return
        }
        a.setContentView(KeepScroll(a).apply { setBackgroundColor(bg); isFillViewport = true; addView(root) })
    }

    /**
     * Velký posuvník Zapnuto / Vypnuto na začátku každého pomocníka. Vypnuto = dlaždice zmizí z úvodní obrazovky.
     */
    fun onOff(a: Activity, label: String, on: Boolean, change: (Boolean) -> Unit): View {
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(if (on) OK_SOFT else BG, 14, a, LINE)
            setPadding(a.dp(14), a.dp(10), a.dp(10), a.dp(10))
        }
        val t = text(a, label + "\n" + if (on) "Zapnuto" else "Vypnuto", 19f, bold = true, color = if (on) OK else MUTED)
        row.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val sw = android.widget.Switch(a).apply {
            isChecked = on
            scaleX = 1.5f; scaleY = 1.5f
            setPadding(a.dp(8), 0, a.dp(8), 0)
            setOnCheckedChangeListener { _, v -> change(v) }
        }
        row.addView(sw, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = a.dp(12) })
        row.setOnClickListener { sw.toggle() }
        return row
    }

    /**
     * Nadpis karty s malým nenápadným tlačítkem „Nápověda“ vpravo.
     * Dlouhá vysvětlení na kartě trvale nevisí (Staňa 5. 12.: jen název a tlačítka), ukážou se až po ťuknutí.
     */
    fun title(a: Activity, title: String, vararg help: String): View {
        if (help.isEmpty()) return text(a, title, 22f, bold = true)
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(text(a, title, 22f, bold = true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(helpLink(a, title, *help), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = a.dp(8) })
        return row
    }

    /** Malé nenápadné tlačítko „ⓘ Nápověda“, po ťuknutí ukáže vysvětlení v okénku. */
    fun helpLink(a: Activity, title: String, vararg help: String): TextView =
        TextView(a).apply {
            text = "ⓘ Nápověda"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(ACCENT)
            setTypeface(typeface, Typeface.BOLD)
            background = rounded(ACCENT_SOFT, 14, a)
            setPadding(a.dp(10), a.dp(6), a.dp(10), a.dp(6))
            contentDescription = "Nápověda: $title"
            setOnClickListener { helpDialog(a, title, *help) }
        }

    /** Okénko s vysvětlením a jedním tlačítkem Rozumím. */
    fun helpDialog(a: Activity, title: String, vararg help: String) {
        val box = column(a, 20, 12)
        box.addView(text(a, title, 22f, bold = true))
        for (p in help) box.addView(text(a, p, 18f))
        val scroll = ScrollView(a).apply { addView(box) }
        val d = android.app.AlertDialog.Builder(a).setView(scroll).create()
        box.addView(button(a, "Rozumím", sp = 19f) { d.dismiss() })
        d.show()
    }

    /** Zeptat se „Opravdu…?“ s velkými tlačítkami Ano / Ne, ať omylem ťuknutí nic nesmaže. */
    fun confirm(a: Activity, question: String, yes: String = "Ano, odebrat", onYes: () -> Unit) {
        val box = column(a, 20, 14)
        box.addView(text(a, question, 24f, bold = true, center = true))
        val d = android.app.AlertDialog.Builder(a).setView(box).create()
        box.addView(button(a, yes, BAD, sp = 22f) { d.dismiss(); onYes() }.apply { minHeight = a.dp(80) })
        box.addView(button(a, "Ne, nechat", OK, sp = 22f) { d.dismiss() }.apply { minHeight = a.dp(80) })
        d.show()
    }

    /** Překreslit, až se člověk přestane dotýkat displeje (aby se mu tlačítko neposunulo pod prstem). */
    fun whenIdle(a: Activity, tries: Int = 20, action: () -> Unit) {
        if (a.isFinishing) return
        val v = current(a)
        if (v != null && v.busy && tries > 0) { v.postDelayed({ whenIdle(a, tries - 1, action) }, 700); return }
        action()
    }
}

/** Tlačítko, které se při zmáčknutí trochu zmenší, aby senior viděl, že ho opravdu zmáčkl. */
class PressButton(ctx: Context) : Button(ctx) {
    override fun setPressed(pressed: Boolean) {
        val was = isPressed
        super.setPressed(pressed)
        if (was == pressed) return
        val s = if (pressed) 0.94f else 1f
        animate().scaleX(s).scaleY(s).setDuration(if (pressed) 60 else 140).start()
    }
}
