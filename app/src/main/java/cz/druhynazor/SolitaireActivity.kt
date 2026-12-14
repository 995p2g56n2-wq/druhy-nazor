package cz.druhynazor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import cz.druhynazor.Ui.dp

/**
 * Solitér: velké karty, žádné tahání. Ťuknutí na kartu ji samo přesune na nejlepší volné místo,
 * ťuknutí na balíček vlevo nahoře vezme další kartu. Rozehraná hra se uloží, když senior odejde.
 */
class SolitaireActivity : SeniorActivity() {

    companion object {
        private const val P_GAME = "solitaire_hra_"
        private const val P_BEST = "solitaire_rekord_"
        private const val P_WINS = "solitaire_vyhry_"
        private fun prefs(ctx: Context) = ctx.getSharedPreferences("hry", Context.MODE_PRIVATE)
        fun wins(ctx: Context, level: Int) = prefs(ctx).getInt(P_WINS + level, 0)
    }

    private lateinit var speaker: Speaker
    private var level = Puzzles.STREDNI
    private lateinit var game: Solitaire
    private var counted = false

    private lateinit var info: TextView
    private lateinit var status: TextView
    private lateinit var board: BoardView
    private lateinit var undoBtn: View
    private lateinit var finishBtn: View
    private lateinit var newBtn: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)
        level = GameProgress.level(this)
        val saved = prefs(this).getString(P_GAME + level, null)?.let { Solitaire.restore(it) }
        game = saved?.takeIf { !it.won() } ?: Solitaire.deal(level)
        build()
        speaker.say(if (saved != null && !saved.won()) "Pokračujeme v rozehrané hře." else
            "Solitér. Ťukněte na kartu a sama se přesune. Ťuknutím na balíček vlevo nahoře vezmete další kartu.")
    }

    override fun onPause() {
        super.onPause()
        speaker.stop()
        val p = prefs(this).edit()
        if (game.won()) p.remove(P_GAME + level) else p.putString(P_GAME + level, game.save())
        p.apply()
    }

    override fun onDestroy() { speaker.shutdown(); super.onDestroy() }

    private fun build() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(0x1E, 0x6B, 0x45))
            setPadding(dp(6), dp(4), dp(6), dp(8))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        info = Ui.text(this, "", 19f, bold = true, color = Color.WHITE)
        top.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(Ui.helpLink(this, "Solitér",
            "Cíl: dát všechny karty nahoru vpravo na čtyři balíčky, každá barva zvlášť, od esa po krále.",
            "Ťukněte na kartu a sama skočí, kam patří. Do sloupců se karty skládají od krále dolů a střídají se červená a černá.",
            "Ťuknutím na balíček vlevo nahoře vezmete další kartu" + (if (game.drawCount == 3) " (na Těžké tři najednou, hrát jde ta vrchní)." else ".") +
                " Když balíček dojde, ťukněte na prázdné místo a karty se obrátí znovu.",
            "Do prázdného sloupce patří jen král.",
            "Tlačítko Zpět tah vrátí poslední tah. Nápověda ukáže žlutě, čím táhnout."))
        root.addView(top)

        board = BoardView(this)
        root.addView(board, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(4); bottomMargin = dp(4) })

        status = Ui.text(this, "", 20f, bold = true, center = true, color = Color.WHITE).apply {
            maxLines = 2
        }
        root.addView(status)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun btn(label: String, act: () -> Unit) = Ui.button(this, label, Ui.CARD, Ui.ACCENT, sp = 19f) { act() }.apply {
            setPadding(dp(4), dp(12), dp(4), dp(12))
        }
        undoBtn = btn("↶ Zpět tah") { if (game.undo()) { board.hint = null; update() } }
        row.addView(undoBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        row.addView(btn("💡 Rada") { showHint() }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        newBtn = btn("🃏 Nová hra") { newGame() }
        row.addView(newBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        root.addView(row)
        finishBtn = Ui.button(this, "✨ Dokončit samo", Ui.OK, sp = 22f) { autoFinish() }
        root.addView(finishBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        setContentView(root)
        update()
    }

    private fun newGame() {
        if (!game.won() && game.moves > 0) {
            Ui.confirm(this, "Začít novou hru? Rozehraná hra se zahodí.", "Ano, nová hra") { startNew() }
        } else startNew()
    }

    private fun startNew() {
        game = Solitaire.deal(level)
        counted = false
        board.hint = null
        update()
        speaker.say("Nová hra.")
    }

    private fun showHint() {
        val h = game.hint()
        board.hint = h
        board.invalidate()
        speaker.say(when {
            h == null -> "Teď už žádný tah nevidím. Zkuste vrátit pár tahů zpět, nebo začněte novou hru."
            h.first == "s" -> "Vezměte další kartu z balíčku vlevo nahoře."
            else -> "Ťukněte na kartu ve žlutém rámečku."
        })
    }

    private fun autoFinish() {
        val step = object : Runnable {
            override fun run() {
                if (game.finishStep()) { update(); board.postDelayed(this, 120) } else update()
            }
        }
        board.post(step)
    }

    private fun afterMove(ok: Boolean) {
        board.hint = null
        if (!ok) {
            speaker.say("Pro tuhle kartu teď není volné místo.")
            status.text = "Pro tuhle kartu teď není volné místo."
            return
        }
        update()
    }

    private fun update() {
        val best = prefs(this).getInt(P_BEST + level, 0)
        info.text = "Tahy: ${game.moves}" + if (best > 0) "  ·  🏆 $best" else ""
        if (game.won() && !counted) {
            counted = true
            val p = prefs(this)
            val newBest = best == 0 || game.moves < best
            p.edit().putInt(P_WINS + level, p.getInt(P_WINS + level, 0) + 1).remove(P_GAME + level)
                .apply { if (newBest) putInt(P_BEST + level, game.moves) }.apply()
            speaker.say("Výborně! Solitér je dohraný za ${game.moves} tahů." + if (newBest && best > 0) " To je nový rekord!" else "")
            info.text = "Tahy: ${game.moves}  ·  🏆 ${if (newBest) game.moves else best}"
        }
        status.text = when {
            game.won() -> "🎉 Dohráno! Výhry celkem: ${wins(this, level)}"
            game.canFinish() -> "Všechno je odkryté, zbytek dohraju sám."
            else -> ""
        }
        status.visibility = if (status.text.isEmpty()) View.GONE else View.VISIBLE
        finishBtn.visibility = if (game.canFinish()) View.VISIBLE else View.GONE
        undoBtn.isEnabled = game.canUndo() && !game.won()
        undoBtn.alpha = if (undoBtn.isEnabled) 1f else 0.5f
        board.invalidate()
    }

    // ---------- Stůl s kartami ----------

    private inner class BoardView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        var hint: Pair<String, Int>? = null
        private var shake: Pair<String, Int>? = null
        private var shakeAt = 0L

        private val gap get() = dp(4).toFloat()
        private val cw get() = (width - gap * 8) / 7
        private val ch get() = cw * 1.42f
        private fun colX(i: Int) = gap + i * (cw + gap)
        private val tabY get() = ch + gap * 3

        /** Odstup karet ve sloupci: zmenší se, když by se dlouhý sloupec nevešel. */
        private fun steps(col: Int): Pair<Float, Float> {
            val t = game.tab[col]
            var down = ch * 0.16f; var up = ch * 0.34f
            val nDown = t.count { !it.up }; val nUp = maxOf(0, t.count { it.up } - 1)
            val need = nDown * down + nUp * up + ch
            val room = height - tabY - gap
            if (need > room && nDown + nUp > 0) {
                val k = ((room - ch) / (nDown * down + nUp * up)).coerceAtLeast(0.2f)
                down *= k; up *= k
            }
            return down to up
        }

        private fun cardY(col: Int, index: Int): Float {
            val (down, up) = steps(col)
            var y = tabY
            for (i in 0 until index) y += if (game.tab[col][i].up) up else down
            return y
        }

        private fun wasteShown(): List<Solitaire.Card> = game.waste.takeLast(if (game.drawCount == 3) 3 else 1)

        private fun wasteX(k: Int) = colX(1) + k * cw * 0.28f

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked != MotionEvent.ACTION_UP) return true
            if (game.won()) return true
            val x = e.x; val y = e.y
            if (y < ch + gap * 2) {
                when {
                    x < colX(1) -> { game.draw(); afterMove(true) }
                    x < colX(3) -> if (game.waste.isNotEmpty()) tap("w", 0) { game.tapWaste() }
                    else -> {
                        val s = ((x - colX(3)) / (cw + gap)).toInt().coerceIn(0, 3)
                        tap("f$s", 0) { game.tapFound(s) }
                    }
                }
                return true
            }
            val col = ((x - gap / 2) / (cw + gap)).toInt().coerceIn(0, 6)
            val t = game.tab[col]
            if (t.isEmpty()) return true
            // Nejspodnější karta, která je pod prstem
            var idx = -1
            for (i in t.indices.reversed()) if (y >= cardY(col, i)) { idx = i; break }
            if (idx < 0 || y > cardY(col, t.size - 1) + ch) return true
            if (!t[idx].up) return true
            tap("t$col", idx) { game.tapTab(col, idx) }
            return true
        }

        private fun tap(where: String, index: Int, act: () -> Boolean) {
            val ok = act()
            if (!ok) { shake = where to index; shakeAt = SystemClock.uptimeMillis(); postInvalidateOnAnimation() }
            afterMove(ok)
        }

        private fun drawSlot(c: Canvas, x: Float, y: Float, label: String = "") {
            val r = RectF(x, y, x + cw, y + ch)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.color = Color.argb(120, 255, 255, 255)
            c.drawRoundRect(r, cw * 0.12f, cw * 0.12f, p)
            if (label.isNotEmpty()) {
                p.style = Paint.Style.FILL; p.color = Color.argb(110, 255, 255, 255)
                p.textAlign = Paint.Align.CENTER; p.textSize = cw * 0.5f; p.typeface = Typeface.DEFAULT_BOLD
                c.drawText(label, x + cw / 2, y + ch / 2 + cw * 0.18f, p)
            }
        }

        private fun drawBack(c: Canvas, x: Float, y: Float) {
            val r = RectF(x, y, x + cw, y + ch)
            p.style = Paint.Style.FILL; p.color = Color.rgb(0x1E, 0x4F, 0xB0)
            c.drawRoundRect(r, cw * 0.12f, cw * 0.12f, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(2).toFloat(); p.color = Color.WHITE
            c.drawRoundRect(RectF(x + cw * 0.1f, y + cw * 0.1f, x + cw * 0.9f, y + ch - cw * 0.1f), cw * 0.08f, cw * 0.08f, p)
        }

        private fun drawCard(c: Canvas, card: Solitaire.Card, x: Float, y: Float, mark: Int? = null) {
            if (!card.up) { drawBack(c, x, y); return }
            val r = RectF(x, y, x + cw, y + ch)
            p.style = Paint.Style.FILL; p.color = Color.WHITE
            c.drawRoundRect(r, cw * 0.12f, cw * 0.12f, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1).toFloat(); p.color = Color.rgb(0x99, 0x99, 0x99)
            c.drawRoundRect(r, cw * 0.12f, cw * 0.12f, p)
            val ink = if (card.red) Color.rgb(0xD3, 0x1F, 0x1F) else Color.rgb(0x11, 0x11, 0x11)
            p.style = Paint.Style.FILL; p.color = ink; p.typeface = Typeface.DEFAULT_BOLD
            // Hodnota a barva nahoře velkým písmem: je vidět i když karta leží pod jinou
            val rank = Solitaire.RANKS[card.rank]
            p.textAlign = Paint.Align.LEFT
            p.textSize = cw * (if (rank.length > 1) 0.40f else 0.46f)
            c.drawText(rank, x + cw * 0.07f, y + cw * 0.44f, p)
            p.textAlign = Paint.Align.RIGHT; p.textSize = cw * 0.40f
            c.drawText(Solitaire.SUITS[card.suit], x + cw * 0.95f, y + cw * 0.42f, p)
            p.textAlign = Paint.Align.CENTER; p.textSize = cw * 0.78f
            c.drawText(Solitaire.SUITS[card.suit], x + cw / 2, y + ch * 0.82f, p)
            if (mark != null) {
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(4).toFloat(); p.color = mark
                c.drawRoundRect(r, cw * 0.12f, cw * 0.12f, p)
            }
        }

        private fun markFor(where: String, index: Int): Int? {
            val sh = shake
            if (sh != null && sh.first == where && sh.second == index && SystemClock.uptimeMillis() - shakeAt < 500) return Color.rgb(0xE0, 0x30, 0x30)
            val h = hint
            if (h != null && h.first == where && h.second == index) return Color.rgb(0xF4, 0xB4, 0x00)
            return null
        }

        override fun onDraw(c: Canvas) {
            val y0 = gap
            // Balíček
            if (game.stock.isNotEmpty()) {
                drawBack(c, colX(0), y0)
                if (hint?.first == "s") { p.style = Paint.Style.STROKE; p.strokeWidth = dp(4).toFloat(); p.color = Color.rgb(0xF4, 0xB4, 0x00); c.drawRoundRect(RectF(colX(0), y0, colX(0) + cw, y0 + ch), cw * 0.12f, cw * 0.12f, p) }
            } else drawSlot(c, colX(0), y0, if (game.waste.isNotEmpty()) "↻" else "")
            // Odložené karty
            val shown = wasteShown()
            shown.forEachIndexed { k, card -> drawCard(c, card, wasteX(k), y0, if (k == shown.size - 1) markFor("w", 0) else null) }
            // Odkládací balíčky podle barev
            for (s in 0 until 4) {
                val x = colX(3 + s)
                val f = game.found[s]
                if (f.isEmpty()) drawSlot(c, x, y0, Solitaire.SUITS[s]) else drawCard(c, f.last(), x, y0, markFor("f$s", 0))
            }
            // Sloupce
            for (col in 0 until 7) {
                val t = game.tab[col]
                if (t.isEmpty()) { drawSlot(c, colX(col), tabY, "K"); continue }
                for (i in t.indices) drawCard(c, t[i], colX(col), cardY(col, i), markFor("t$col", i))
            }
            if (shake != null && SystemClock.uptimeMillis() - shakeAt < 500) postInvalidateOnAnimation()
        }
    }
}
