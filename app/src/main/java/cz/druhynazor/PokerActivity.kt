package cz.druhynazor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import cz.druhynazor.Ui.dp
import java.util.concurrent.Executors

/**
 * Poker jen o žetony: senior si vybere, s kolika protihráči hraje (4 až 8), a hraje Texas Hold'em
 * velkými tlačítky Složit, Dorovnat, Přihodit a Vše. Protihráči přemýšlejí chvilku, ať se dá sledovat, co dělají.
 */
class PokerActivity : SeniorActivity() {

    companion object {
        private fun prefs(ctx: Context) = ctx.getSharedPreferences("hry", Context.MODE_PRIVATE)
        fun tablesWon(ctx: Context) = prefs(ctx).getInt("poker_stoly", 0)
        val FELT = Color.rgb(0x1E, 0x6B, 0x45)
    }

    private lateinit var speaker: Speaker
    private var level = Puzzles.STREDNI
    private var game: Poker? = null
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var thinking = false
    private var paused = false
    private var tableCounted = false

    private val oppViews = mutableListOf<OppView>()
    private var boardView: BoardView? = null
    private var meView: MeView? = null
    private var status: TextView? = null
    private var bFold: Button? = null
    private var bCall: Button? = null
    private var bRaise: Button? = null
    private var bAll: Button? = null
    private var actions: View? = null
    private var nextBtn: Button? = null

    override val innerStep: Boolean get() = game != null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)
        level = GameProgress.level(this)
        pickTable()
        speaker.say("Poker. Hraje se jen o žetony, žádné peníze. Vyberte, s kolika protihráči chcete hrát.")
    }

    override fun onPause() { super.onPause(); speaker.stop(); paused = true; handler.removeCallbacksAndMessages(null) }
    override fun onResume() { super.onResume(); if (paused) { paused = false; loop() } }
    override fun onDestroy() { handler.removeCallbacksAndMessages(null); worker.shutdownNow(); speaker.shutdown(); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (game != null) { game = null; handler.removeCallbacksAndMessages(null); pickTable() } else { @Suppress("DEPRECATION") super.onBackPressed() }
    }

    // ---------- Výběr stolu ----------

    private fun pickTable() {
        val root = Ui.column(this, 20, 16).apply { setBackgroundColor(Ui.BG) }
        root.addView(Ui.text(this, "♠️ Poker", 30f, bold = true, center = true))
        root.addView(Ui.text(this, "Hraje se jen o žetony, žádné peníze. Každý začíná s ${Poker.START_CHIPS} žetony.", 20f, center = true, color = Ui.MUTED))
        root.addView(Ui.text(this, "Kolik protihráčů u stolu?", 24f, bold = true, center = true))
        val last = prefs(this).getInt("poker_hraci", 4)
        for (n in 4..8) {
            val on = n == last
            root.addView(Ui.button(this, "$n protihráčů", if (on) Ui.ACCENT else Ui.CARD, if (on) Color.WHITE else Ui.ACCENT, sp = 24f) {
                prefs(this).edit().putInt("poker_hraci", n).apply()
                startTable(n)
            })
        }
        val won = tablesWon(this)
        if (won > 0) root.addView(Ui.text(this, "🏆 Vyhraných stolů: $won", 20f, center = true))
        root.addView(Ui.helpLink(this, "Poker",
            "Každý dostane dvě karty, které vidí jen on. Na stůl se postupně vyloží pět společných karet.",
            "Vyhrává nejlepší pětice z vašich dvou karet a pěti karet na stole: od nejslabší pár, dva páry, trojice, postupka, barva, full house, čtveřice, až po postupku v barvě.",
            "Složit = vzdát tuhle hru. Dorovnat = dát tolik, kolik vsadili ostatní (když nikdo nevsadil, je to Čekat). Přihodit = vsadit víc. Vše = vsadit všechny žetony.",
            "Stůl vyhrajete, když získáte žetony všech protihráčů. Hraje se jen pro zábavu, o žádné peníze."))
        Ui.show(this, root, keep = false)
        refreshNav()
    }

    private fun startTable(n: Int) {
        game = Poker(n, level)
        tableCounted = false
        buildTable(n)
        refreshNav()
        newHand()
    }

    // ---------- Stůl ----------

    private fun buildTable(n: Int) {
        oppViews.clear()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(FELT)
            setPadding(dp(6), dp(4), dp(6), dp(8))
        }
        val perRow = if (n <= 4) 2 else if (n <= 6) 3 else 4
        (1..n).chunked(perRow).forEach { idxs ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            idxs.forEach { i ->
                val v = OppView(this, i)
                oppViews += v
                row.addView(v, LinearLayout.LayoutParams(0, dp(if (perRow == 4) 92 else 100), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
            }
            repeat(perRow - idxs.size) { row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
            root.addView(row)
        }
        boardView = BoardView(this)
        root.addView(boardView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(4) })
        status = Ui.text(this, "", 19f, bold = true, center = true, color = Color.WHITE).apply { maxLines = 2 }
        root.addView(status)
        meView = MeView(this)
        root.addView(meView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(120)).apply { topMargin = dp(4) })

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun btn(bg: Int, fg: Int, act: () -> Unit) = Ui.button(this, "", bg, fg, sp = 20f) { act() }.apply { setPadding(dp(4), dp(12), dp(4), dp(12)) }
        val r1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val r2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun lp() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        bFold = btn(Ui.CARD, Color.rgb(0xC6, 0x28, 0x28)) { human(Poker.Act.FOLD) }.also { r1.addView(it, lp()) }
        bCall = btn(Ui.ACCENT, Color.WHITE) { human(Poker.Act.CALL) }.also { r1.addView(it, lp()) }
        bRaise = btn(Ui.CARD, Ui.ACCENT) { human(Poker.Act.RAISE) }.also { r2.addView(it, lp()) }
        bAll = btn(Ui.CARD, Ui.WARN) { human(Poker.Act.ALLIN) }.also { r2.addView(it, lp()) }
        box.addView(r1); box.addView(r2)
        actions = box
        root.addView(box)
        nextBtn = Ui.button(this, "▶  Další hra", Ui.OK, sp = 24f) { nextPressed() }.apply { minHeight = dp(80) }
        root.addView(nextBtn)
        setContentView(root)
    }

    private fun newHand() {
        val g = game ?: return
        g.startHand()
        update()
        loop()
    }

    private fun nextPressed() {
        val g = game ?: return
        if (g.humanBusted() || g.tableWon()) { startTable(g.opponents) } else newHand()
    }

    private fun human(a: Poker.Act) {
        val g = game ?: return
        if (g.toAct != 0 || thinking) return
        if (a == Poker.Act.ALLIN) {
            Ui.confirm(this, "Opravdu vsadit všechny žetony (${g.human.chips})?", "Ano, vsadit vše") { g.act(a); update(); loop() }
            return
        }
        g.act(a, g.raiseTo())
        update(); loop()
    }

    /** Hraje počítač, dokud není na tahu senior nebo není konec hry. */
    private fun loop() {
        val g = game ?: return
        if (paused || thinking) return
        if (g.stage == Poker.Stage.OVER) { finishHand(); return }
        if (g.toAct == 0) { update(); return }
        thinking = true
        update()
        val delay = if (g.human.folded) 450L else 850L
        val started = System.currentTimeMillis()
        worker.execute {
            val decision = runCatching { g.aiDecide() }.getOrElse { Poker.Act.CALL to 0 }
            val wait = maxOf(0L, delay - (System.currentTimeMillis() - started))
            handler.postDelayed({
                thinking = false
                if (game !== g || paused) return@postDelayed
                g.act(decision.first, decision.second)
                update()
                loop()
            }, wait)
        }
    }

    private fun finishHand() {
        val g = game ?: return
        update()
        when {
            g.tableWon() -> {
                if (!tableCounted) { tableCounted = true; prefs(this).edit().putInt("poker_stoly", tablesWon(this) + 1).apply() }
                speaker.say("Gratuluji! Vyhráli jste celý stůl.")
            }
            g.humanBusted() -> speaker.say("Došly vám žetony. Nevadí, můžete začít u nového stolu.")
            g.humanWon > 0 -> speaker.say("Vyhráli jste ${g.humanWon} žetonů.")
            else -> {}
        }
    }

    private fun update() {
        val g = game ?: return
        oppViews.forEach { it.invalidate() }
        boardView?.invalidate(); meView?.invalidate()
        val over = g.stage == Poker.Stage.OVER
        status?.text = when {
            g.tableWon() -> "🏆 Vyhráli jste celý stůl!"
            g.humanBusted() -> "Došly vám žetony."
            over -> g.result
            g.toAct == 0 -> "Jste na tahu."
            g.toAct > 0 -> "Hraje ${g.players[g.toAct].name}…"
            else -> ""
        }
        val mine = g.toAct == 0 && !over && !thinking
        actions?.visibility = if (over) View.GONE else View.VISIBLE
        nextBtn?.visibility = if (over) View.VISIBLE else View.GONE
        nextBtn?.text = if (g.humanBusted() || g.tableWon()) "▶  Nový stůl" else "▶  Další hra"
        val call = g.toCall()
        bFold?.text = "Složit"
        bCall?.text = if (call == 0) "Čekat" else if (call >= g.human.chips) "Dorovnat vše" else "Dorovnat $call"
        bRaise?.text = "Přihodit na ${g.raiseTo()}"
        bAll?.text = "Vše (${g.human.chips + g.human.bet})"
        for (b in listOf(bFold, bCall, bRaise, bAll)) { b?.isEnabled = mine; b?.alpha = if (mine) 1f else 0.45f }
        if (mine && !g.canRaise()) { bRaise?.isEnabled = false; bRaise?.alpha = 0.45f; bAll?.isEnabled = false; bAll?.alpha = 0.45f }
        if (mine && call == 0) { bFold?.isEnabled = false; bFold?.alpha = 0.45f } // když jde čekat, skládat nemá smysl
    }

    // ---------- Kreslení karet ----------

    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun drawCard(c: Canvas, card: Int?, r: RectF) {
        val p = cardPaint
        val rad = r.width() * 0.12f
        if (card == null) {
            p.style = Paint.Style.FILL; p.color = Color.rgb(0x1E, 0x4F, 0xB0); c.drawRoundRect(r, rad, rad, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(2f, r.width() * 0.04f); p.color = Color.WHITE
            val i = r.width() * 0.12f
            c.drawRoundRect(RectF(r.left + i, r.top + i, r.right - i, r.bottom - i), rad * 0.6f, rad * 0.6f, p)
            return
        }
        p.style = Paint.Style.FILL; p.color = Color.WHITE; c.drawRoundRect(r, rad, rad, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = Color.rgb(0x99, 0x99, 0x99); c.drawRoundRect(r, rad, rad, p)
        p.style = Paint.Style.FILL; p.color = if (Poker.red(card)) Color.rgb(0xD3, 0x1F, 0x1F) else Color.rgb(0x11, 0x11, 0x11)
        p.typeface = Typeface.DEFAULT_BOLD; p.textAlign = Paint.Align.CENTER
        val rank = Poker.rankText(card)
        p.textSize = r.width() * (if (rank.length > 1) 0.42f else 0.5f)
        c.drawText(rank, r.centerX(), r.top + r.height() * 0.42f, p)
        p.textSize = r.width() * 0.55f
        c.drawText(Poker.suitText(card), r.centerX(), r.top + r.height() * 0.86f, p)
    }

    private fun slot(c: Canvas, r: RectF) {
        val p = cardPaint
        p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.color = Color.argb(100, 255, 255, 255)
        c.drawRoundRect(r, r.width() * 0.12f, r.width() * 0.12f, p)
    }

    private inner class OppView(ctx: Context, val idx: Int) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val g = game ?: return
            val pl = g.players[idx]
            val w = width.toFloat(); val h = height.toFloat()
            val r = RectF(2f, 2f, w - 2, h - 2)
            p.style = Paint.Style.FILL
            p.color = if (pl.out) Color.argb(60, 0, 0, 0) else Color.argb(70, 255, 255, 255)
            c.drawRoundRect(r, dp(10).toFloat(), dp(10).toFloat(), p)
            if (g.toAct == idx && g.stage != Poker.Stage.OVER) {
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(3).toFloat(); p.color = Color.rgb(0xF4, 0xB4, 0x00)
                c.drawRoundRect(r, dp(10).toFloat(), dp(10).toFloat(), p)
            }
            val dim = pl.out || pl.folded
            p.style = Paint.Style.FILL; p.typeface = Typeface.DEFAULT_BOLD; p.textAlign = Paint.Align.LEFT
            p.color = if (dim) Color.argb(150, 255, 255, 255) else Color.WHITE
            p.textSize = h * 0.19f
            c.drawText(pl.name + if (g.dealer == idx && !pl.out) " Ⓓ" else "", w * 0.06f, h * 0.24f, p)
            p.typeface = Typeface.DEFAULT; p.textSize = h * 0.16f
            c.drawText(if (pl.out) "mimo hru" else "💰 ${pl.chips}", w * 0.06f, h * 0.46f, p)
            p.color = Color.rgb(0xFF, 0xE0, 0x82)
            val last = pl.last
            if (last.isNotEmpty()) {
                p.textSize = h * 0.15f
                c.drawText(ellipsize(last, w * 0.9f, p), w * 0.06f, h * 0.66f, p)
            }
            // Dvě karty vpravo dole: rubem, při porovnání lícem
            if (pl.hole.isNotEmpty() && !pl.folded) {
                val ch = h * 0.42f; val cw = ch / 1.4f
                val show = g.showdown && pl.inHand
                for (k in 0..1) {
                    val x = w - (2 - k) * (cw + 3) - 4
                    drawCard(c, if (show) pl.hole[k] else null, RectF(x, h - ch - 4, x + cw, h - 4))
                }
            }
        }
    }

    private fun ellipsize(s: String, max: Float, p: Paint): String {
        if (p.measureText(s) <= max) return s
        var t = s
        while (t.length > 1 && p.measureText("$t…") > max) t = t.dropLast(1)
        return "$t…"
    }

    private inner class BoardView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val g = game ?: return
            val w = width.toFloat(); val h = height.toFloat()
            val gap = dp(4).toFloat()
            var cw = (w - gap * 6) / 5
            var ch = cw * 1.4f
            if (ch > h * 0.72f) { ch = h * 0.72f; cw = ch / 1.4f }
            val x0 = (w - (cw * 5 + gap * 4)) / 2
            val y0 = (h - ch) / 2 + h * 0.08f
            for (k in 0 until 5) {
                val r = RectF(x0 + k * (cw + gap), y0, x0 + k * (cw + gap) + cw, y0 + ch)
                if (k < g.board.size) drawCard(c, g.board[k], r) else slot(c, r)
            }
            p.color = Color.WHITE; p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.DEFAULT_BOLD
            p.textSize = minOf(h * 0.16f, dp(22).toFloat())
            c.drawText("Bank: ${g.pot}", w / 2, y0 - h * 0.05f, p)
        }
    }

    private inner class MeView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val g = game ?: return
            val me = g.human
            val w = width.toFloat(); val h = height.toFloat()
            val ch = h - 6; val cw = ch / 1.4f
            if (me.hole.isNotEmpty()) for (k in 0..1) {
                val x = 4 + k * (cw + 6)
                drawCard(c, me.hole[k], RectF(x, 3f, x + cw, 3 + ch))
                if (me.folded) { p.style = Paint.Style.FILL; p.color = Color.argb(140, 0, 0, 0); c.drawRoundRect(RectF(x, 3f, x + cw, 3 + ch), cw * 0.12f, cw * 0.12f, p) }
            }
            val tx = 4 + 2 * (cw + 6) + 8
            p.style = Paint.Style.FILL; p.color = Color.WHITE; p.textAlign = Paint.Align.LEFT
            p.typeface = Typeface.DEFAULT_BOLD; p.textSize = minOf(h * 0.2f, dp(22).toFloat())
            c.drawText("💰 ${me.chips}" + if (g.dealer == 0) "  Ⓓ" else "", tx, h * 0.28f, p)
            p.typeface = Typeface.DEFAULT; p.textSize = minOf(h * 0.17f, dp(19).toFloat())
            val hand = when {
                me.hole.isEmpty() -> ""
                g.board.size >= 3 -> "Máte: " + Poker.handName(Poker.best(me.hole.toList() + g.board))
                Poker.rankOf(me.hole[0]) == Poker.rankOf(me.hole[1]) -> "Máte: Pár"
                else -> ""
            }
            if (hand.isNotEmpty()) c.drawText(hand, tx, h * 0.56f, p)
            p.color = Color.rgb(0xFF, 0xE0, 0x82)
            if (me.last.isNotEmpty()) c.drawText(ellipsize(me.last, w - tx - 4, p), tx, h * 0.84f, p)
        }
    }
}
