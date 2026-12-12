package cz.druhynazor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import cz.druhynazor.Ui.dp

/**
 * Tři v řadě: senior přejede prstem z kamínku na sousední (nebo ťukne na jeden a pak na druhý)
 * a skládá tři a víc stejných do řady. Úrovně jdou po sobě, každá má jeden cíl a omezený počet tahů.
 * Prohrát se nedá napořád: po třetím nezdaru na stejné úrovni přibudou tahy navíc.
 */
class Match3Activity : SeniorActivity() {
    // Zvuk tu není důležitý: ztlumení vydrží i přes ráno (Mute)
    override val importantSound: Boolean get() = false

    companion object {
        /** Vlastní kamínky: každá barva má i svůj tvar, ať se dají rozlišit i při horším vidění. */
        val COLORS = intArrayOf(
            Color.rgb(0xE5, 0x39, 0x35), Color.rgb(0x1E, 0x6F, 0xE8), Color.rgb(0x2E, 0xA0, 0x4F),
            Color.rgb(0xF4, 0xB4, 0x00), Color.rgb(0x8E, 0x3F, 0xB5), Color.rgb(0xF5, 0x7C, 0x00),
        )
        val NAMES = listOf("červená kolečka", "modré čtverečky", "zelené trojúhelníky", "žluté hvězdy", "fialové kosočtverce", "oranžové šestiúhelníky")
        private const val P_LEVEL = "trojice_uroven_"
        private const val P_FAILS = "trojice_nezdar_"
        private const val P_STARS = "trojice_hvezdy_"

        private fun prefs(ctx: Context) = ctx.getSharedPreferences("hry", Context.MODE_PRIVATE)
        fun currentLevel(ctx: Context, diff: Int) = prefs(ctx).getInt(P_LEVEL + diff, 1)
    }

    private lateinit var speaker: Speaker
    private var diff = Puzzles.STREDNI
    private var number = 1
    private lateinit var game: Match3
    private var finished = false

    private lateinit var title: TextView
    private lateinit var movesView: TextView
    private lateinit var goalText: TextView
    private lateinit var goalIcon: GoalIcon
    private lateinit var board: BoardView
    private lateinit var status: TextView
    private lateinit var hintBtn: View
    private lateinit var nextBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)
        diff = GameProgress.level(this)
        build()
        newGame()
    }

    override fun onPause() { super.onPause(); speaker.stop() }
    override fun onDestroy() { speaker.shutdown(); super.onDestroy() }

    private fun newGame() {
        number = currentLevel(this, diff)
        val base = Match3.level(number, diff)
        val fails = prefs(this).getInt(P_FAILS + diff, 0)
        // Po třetím nezdaru tři tahy navíc (a za každý další nezdar zase), ať senior nezůstane trčet
        val bonus = if (fails >= 3) 3 * (fails - 2) else 0
        game = Match3(base.copy(moves = base.moves + bonus))
        finished = false
        board.reset()
        update()
        speaker.say("Úroveň $number. ${goalSentence()} Máte ${game.movesLeft} tahů." +
            (if (bonus > 0) " Dostali jste $bonus tahů navíc." else "") +
            (if (number == 1) " Přejeďte prstem z jednoho kamínku na sousední a složte tři stejné do řady." else ""))
    }

    private fun goalSentence(): String = when (game.lv.goal) {
        Match3.Goal.SCORE -> "Získejte ${game.lv.target} bodů."
        Match3.Goal.COLLECT -> "Nasbírejte ${game.lv.target} kusů: ${NAMES[game.lv.collectColor]}."
        Match3.Goal.ICE -> "Rozbijte všechen led pod kamínky."
        Match3.Goal.STONES -> "Rozbijte všechny šedé kameny. Skládejte trojice hned vedle nich."
    }

    private fun build() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            setPadding(dp(10), dp(4), dp(10), dp(10))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        title = Ui.text(this, "", 22f, bold = true)
        top.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        movesView = Ui.text(this, "", 22f, bold = true, color = Ui.ACCENT)
        top.addView(movesView)
        root.addView(top)

        val goal = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            background = Ui.rounded(Ui.CARD, 14, context)
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        goalIcon = GoalIcon(this)
        goal.addView(goalIcon, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(10) })
        goalText = Ui.text(this, "", 20f)
        goal.addView(goalText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(goal, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        board = BoardView(this)
        root.addView(board, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(8); bottomMargin = dp(8) })

        status = Ui.text(this, "", 21f, bold = true, center = true)
        root.addView(status)
        hintBtn = Ui.button(this, "💡 Napovědět", Ui.CARD, Ui.ACCENT, sp = 21f) {
            if (!board.busy) board.showHint(game.hint())
        }.apply { setPadding(dp(8), dp(12), dp(8), dp(12)) }
        root.addView(hintBtn)
        nextBtn = Ui.button(this, "", Ui.OK, sp = 24f) { newGame() }.apply { minHeight = dp(84) }
        root.addView(nextBtn)
        setContentView(root)
    }

    private fun update() {
        val stars = prefs(this).getInt(P_STARS + diff, 0)
        title.text = "Úroveň $number" + if (stars > 0) "  ·  ⭐ $stars" else ""
        movesView.text = "Tahy: ${game.movesLeft}"
        movesView.setTextColor(if (game.movesLeft <= 3 && !game.won()) Ui.WARN else Ui.ACCENT)
        val p = minOf(game.progress(), game.goalTotal())
        goalText.text = when (game.lv.goal) {
            Match3.Goal.SCORE -> "Získejte ${game.lv.target} bodů\n⭐ ${game.score}"
            Match3.Goal.COLLECT -> "Nasbírejte: ${NAMES[game.lv.collectColor]}\n$p z ${game.lv.target}"
            Match3.Goal.ICE -> "Rozbijte led pod kamínky\n$p z ${game.goalTotal()}"
            Match3.Goal.STONES -> "Rozbijte šedé kameny\n$p z ${game.goalTotal()}"
        }
        goalIcon.invalidate()
        val won = game.won(); val lost = game.lost()
        status.visibility = if (won || lost) View.VISIBLE else View.GONE
        status.text = if (won) "🎉 Úroveň splněna!  " + "⭐".repeat(game.stars()) else "Došly tahy. Zkuste to znovu."
        status.setTextColor(if (won) Ui.OK else Ui.WARN)
        hintBtn.visibility = if (won || lost) View.GONE else View.VISIBLE
        nextBtn.visibility = if (won || lost) View.VISIBLE else View.GONE
        nextBtn.text = if (won) "▶  Další úroveň" else "↻  Zkusit znovu"
    }

    /** Po dohrání tahu (až doběhnou animace). */
    private fun afterMove(combo: Int) {
        if (!finished && game.won()) {
            finished = true
            val p = prefs(this)
            val st = game.stars()
            val oldBest = p.getInt("trojice_${diff}_$number", 0)
            p.edit().putInt(P_LEVEL + diff, number + 1).putInt(P_FAILS + diff, 0)
                .putInt("trojice_${diff}_$number", maxOf(st, oldBest))
                .putInt(P_STARS + diff, p.getInt(P_STARS + diff, 0) + maxOf(0, st - oldBest)).apply()
            speaker.say("Výborně! Úroveň splněna. " + when (st) { 3 -> "Tři hvězdičky!"; 2 -> "Dvě hvězdičky."; else -> "Jedna hvězdička." })
        } else if (!finished && game.lost()) {
            finished = true
            val p = prefs(this)
            p.edit().putInt(P_FAILS + diff, p.getInt(P_FAILS + diff, 0) + 1).apply()
            speaker.say("Došly tahy. Nevadí, zkuste to znovu." + if (p.getInt(P_FAILS + diff, 0) >= 3) " Příště dostanete tahy navíc." else "")
        } else if (combo >= 3) speaker.say(listOf("Výborně!", "Skvělé!", "To je řada!").random())
        update()
    }

    // ---------- Kreslení kamínků ----------

    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun drawPiece(c: Canvas, color: Int, special: Int, cx: Float, cy: Float, size: Float, alpha: Int = 255) {
        val p = shapePaint
        val r = size * 0.40f
        p.style = Paint.Style.FILL
        if (special == Match3.RAINBOW || color == Match3.RB) {
            p.shader = SweepGradient(cx, cy, COLORS + COLORS[0], null)
            p.alpha = alpha
            c.drawCircle(cx, cy, r, p)
            p.shader = null
            p.color = Color.WHITE; p.alpha = alpha
            c.drawCircle(cx, cy, r * 0.35f, p)
            return
        }
        p.color = COLORS[color % COLORS.size]; p.alpha = alpha
        val path = Path()
        when (color % 6) {
            0 -> c.drawCircle(cx, cy, r, p)
            1 -> c.drawRoundRect(RectF(cx - r * 0.9f, cy - r * 0.9f, cx + r * 0.9f, cy + r * 0.9f), r * 0.3f, r * 0.3f, p)
            2 -> { path.moveTo(cx, cy - r); path.lineTo(cx + r, cy + r * 0.8f); path.lineTo(cx - r, cy + r * 0.8f); path.close(); c.drawPath(path, p) }
            3 -> {
                for (k in 0 until 10) {
                    val a = Math.PI / 2 + k * Math.PI / 5
                    val rr = if (k % 2 == 0) r * 1.05f else r * 0.45f
                    val x = cx + (rr * Math.cos(a)).toFloat(); val y = cy - (rr * Math.sin(a)).toFloat()
                    if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close(); c.drawPath(path, p)
            }
            4 -> { path.moveTo(cx, cy - r * 1.05f); path.lineTo(cx + r * 0.8f, cy); path.lineTo(cx, cy + r * 1.05f); path.lineTo(cx - r * 0.8f, cy); path.close(); c.drawPath(path, p) }
            else -> {
                for (k in 0 until 6) {
                    val a = Math.PI / 6 + k * Math.PI / 3
                    val x = cx + (r * Math.cos(a)).toFloat(); val y = cy + (r * Math.sin(a)).toFloat()
                    if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close(); c.drawPath(path, p)
            }
        }
        // Lesk
        p.color = Color.WHITE; p.alpha = alpha * 90 / 255
        c.drawCircle(cx - r * 0.3f, cy - r * 0.35f, r * 0.18f, p)
        p.alpha = alpha
        // Speciality: šipka (bílé pruhy ve směru, který smaže), bomba (bílý kruh kolem)
        p.style = Paint.Style.STROKE; p.strokeWidth = size * 0.07f; p.color = Color.WHITE; p.alpha = alpha
        when (special) {
            Match3.ROW -> {
                c.drawLine(cx - r * 0.9f, cy - r * 0.25f, cx + r * 0.9f, cy - r * 0.25f, p)
                c.drawLine(cx - r * 0.9f, cy + r * 0.25f, cx + r * 0.9f, cy + r * 0.25f, p)
            }
            Match3.COL -> {
                c.drawLine(cx - r * 0.25f, cy - r * 0.9f, cx - r * 0.25f, cy + r * 0.9f, p)
                c.drawLine(cx + r * 0.25f, cy - r * 0.9f, cx + r * 0.25f, cy + r * 0.9f, p)
            }
            Match3.BOMB -> {
                c.drawCircle(cx, cy, r * 0.55f, p)
                p.color = Ui.INK; p.alpha = alpha; p.strokeWidth = size * 0.05f
                c.drawCircle(cx, cy, r * 1.12f, p)
            }
        }
        p.style = Paint.Style.FILL
    }

    private inner class GoalIcon(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val s = minOf(width, height).toFloat()
            when (game.lv.goal) {
                Match3.Goal.SCORE -> { p.textSize = s * 0.8f; p.textAlign = Paint.Align.CENTER; c.drawText("⭐", width / 2f, height / 2f + s * 0.28f, p) }
                Match3.Goal.COLLECT -> drawPiece(c, game.lv.collectColor, Match3.NONE, width / 2f, height / 2f, s)
                Match3.Goal.ICE -> board.drawIce(c, RectF(2f, 2f, s - 2, s - 2), 1)
                Match3.Goal.STONES -> board.drawStone(c, RectF(2f, 2f, s - 2, s - 2), 1)
            }
        }
    }

    // ---------- Deska ----------

    private sealed class Phase(val ms: Long) {
        class Swap(val a: Int, val b: Int, val back: Boolean, val snap: Match3.Snap) : Phase(if (back) 420 else 230)
        class Clear(val step: Match3.Step) : Phase(260)
        class Fall(val step: Match3.Step) : Phase(330)
    }

    private inner class BoardView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val phases = ArrayDeque<Phase>()
        private var phaseStart = 0L
        private var lastCombo = 1
        private var selected: Int? = null
        private var hint: Pair<Int, Int>? = null
        private var downCell = -1
        private var downX = 0f
        private var downY = 0f
        private var dragged = false

        val busy get() = phases.isNotEmpty()

        fun reset() { phases.clear(); selected = null; hint = null; invalidate() }

        fun showHint(h: Pair<Int, Int>?) {
            hint = h; selected = null; invalidate()
            speaker.say("Prohoďte dva kamínky ve žlutém rámečku.")
        }

        private fun cell() = minOf(width.toFloat() / game.w, height.toFloat() / game.h)
        private fun ox() = (width - cell() * game.w) / 2
        private fun oy() = (height - cell() * game.h) / 2

        private fun cellAt(x: Float, y: Float): Int {
            val cx = ((x - ox()) / cell()).toInt(); val cy = ((y - oy()) / cell()).toInt()
            return if (x < ox() || y < oy() || cx !in 0 until game.w || cy !in 0 until game.h) -1 else cy * game.w + cx
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (busy || game.won() || game.lost()) return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downCell = cellAt(e.x, e.y); downX = e.x; downY = e.y; dragged = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> if (!dragged && downCell >= 0) {
                    val dx = e.x - downX; val dy = e.y - downY
                    if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) > cell() * 0.4f) {
                        dragged = true
                        val x = downCell % game.w; val y = downCell / game.w
                        val target = if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                            if (dx > 0 && x < game.w - 1) downCell + 1 else if (dx < 0 && x > 0) downCell - 1 else -1
                        } else {
                            if (dy > 0 && y < game.h - 1) downCell + game.w else if (dy < 0 && y > 0) downCell - game.w else -1
                        }
                        if (target >= 0) attempt(downCell, target)
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragged && downCell >= 0) {
                    val s = selected
                    when {
                        s == null -> selected = downCell
                        s == downCell -> selected = null
                        game.adjacent(s, downCell) -> { selected = null; attempt(s, downCell) }
                        else -> selected = downCell
                    }
                    invalidate()
                }
            }
            return true
        }

        private fun attempt(a: Int, b: Int) {
            if (!game.isPiece(a) || !game.isPiece(b)) return
            selected = null; hint = null
            val before = game.snap()
            val res = game.swap(a, b)
            if (res == null) {
                phases += Phase.Swap(a, b, true, before)
                lastCombo = 0
            } else {
                phases += Phase.Swap(a, b, false, before)
                for (s in res.steps) { phases += Phase.Clear(s); phases += Phase.Fall(s) }
                lastCombo = res.steps.size
                movesView.text = "Tahy: ${game.movesLeft}"
            }
            phaseStart = SystemClock.uptimeMillis()
            invalidate()
        }

        fun drawIce(c: Canvas, r: RectF, layers: Int) {
            p.style = Paint.Style.FILL
            p.color = if (layers >= 2) Color.rgb(0x7F, 0xC4, 0xF0) else Color.rgb(0xC6, 0xE8, 0xFB)
            c.drawRoundRect(r, r.width() * 0.16f, r.width() * 0.16f, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = r.width() * 0.05f; p.color = Color.WHITE
            c.drawRoundRect(r, r.width() * 0.16f, r.width() * 0.16f, p)
            c.drawLine(r.left + r.width() * 0.2f, r.top + r.height() * 0.3f, r.left + r.width() * 0.4f, r.top + r.height() * 0.15f, p)
            p.style = Paint.Style.FILL
        }

        fun drawStone(c: Canvas, r: RectF, hp: Int) {
            p.style = Paint.Style.FILL
            p.color = if (hp >= 2) Color.rgb(0x5E, 0x63, 0x6E) else Color.rgb(0x8F, 0x95, 0xA0)
            c.drawRoundRect(r, r.width() * 0.2f, r.width() * 0.2f, p)
            p.color = Color.argb(60, 255, 255, 255)
            c.drawRoundRect(RectF(r.left + r.width() * 0.12f, r.top + r.height() * 0.1f, r.right - r.width() * 0.12f, r.top + r.height() * 0.35f), r.width() * 0.1f, r.width() * 0.1f, p)
            if (hp == 1) {
                // Prasklina: ještě jedna rána a kámen zmizí
                p.style = Paint.Style.STROKE; p.strokeWidth = r.width() * 0.05f; p.color = Color.rgb(0x3A, 0x3E, 0x46)
                val path = Path().apply {
                    moveTo(r.left + r.width() * 0.3f, r.top + r.height() * 0.2f); lineTo(r.left + r.width() * 0.5f, r.top + r.height() * 0.5f)
                    lineTo(r.left + r.width() * 0.4f, r.top + r.height() * 0.65f); lineTo(r.left + r.width() * 0.62f, r.top + r.height() * 0.85f)
                }
                c.drawPath(path, p)
                p.style = Paint.Style.FILL
            }
        }

        override fun onDraw(c: Canvas) {
            val now = SystemClock.uptimeMillis()
            var ph = phases.firstOrNull()
            while (ph != null && now - phaseStart >= ph.ms) {
                phases.removeFirst(); phaseStart += ph.ms
                ph = phases.firstOrNull()
                if (ph == null) { val k = lastCombo; post { afterMove(k) } }
            }
            if (ph == null) phaseStart = now
            val t = if (ph == null) 1f else ((now - phaseStart).toFloat() / ph.ms).coerceIn(0f, 1f)
            val snap = when (ph) {
                is Phase.Swap -> ph.snap
                is Phase.Clear -> ph.step.before
                is Phase.Fall -> ph.step.after
                null -> game.snap()
            }
            val cs = cell(); val ox = ox(); val oy = oy()
            c.save()
            c.clipRect(ox, oy, ox + cs * game.w, oy + cs * game.h)
            p.style = Paint.Style.FILL; p.color = Ui.CARD
            c.drawRect(ox, oy, ox + cs * game.w, oy + cs * game.h, p)
            for (i in 0 until game.w * game.h) {
                val x = i % game.w; val y = i / game.w
                val r = RectF(ox + x * cs + 2, oy + y * cs + 2, ox + (x + 1) * cs - 2, oy + (y + 1) * cs - 2)
                p.color = if ((x + y) % 2 == 0) Color.rgb(0xE6, 0xEC, 0xF7) else Color.rgb(0xF2, 0xF5, 0xFB)
                c.drawRoundRect(r, cs * 0.14f, cs * 0.14f, p)
                if (snap.ice[i] > 0) drawIce(c, r, snap.ice[i])
                if (snap.stone[i] > 0 && !(ph is Phase.Clear && i in ph.step.cleared && snap.stone[i] == 1 && t > 0.5f)) drawStone(c, r, snap.stone[i])
            }
            for (i in 0 until game.w * game.h) {
                if (snap.stone[i] > 0 || snap.col[i] == Match3.EMPTY) continue
                var x = (i % game.w).toFloat(); var y = (i / game.w).toFloat()
                var size = cs; var alpha = 255
                when (ph) {
                    is Phase.Swap -> {
                        val other = if (i == ph.a) ph.b else if (i == ph.b) ph.a else -1
                        if (other >= 0) {
                            val k = if (ph.back) (if (t < 0.5f) t * 2 else (1 - t) * 2) else t
                            x += ((other % game.w) - x) * k; y += ((other / game.w) - y) * k
                        }
                    }
                    is Phase.Clear -> if (i in ph.step.cleared) { size = cs * (1f + 0.3f * t); alpha = (255 * (1 - t)).toInt() }
                    is Phase.Fall -> y -= ph.step.falls[i] * (1 - t) * (1 - t)
                    null -> {}
                }
                drawPiece(c, snap.col[i], snap.sp[i], ox + (x + 0.5f) * cs, oy + (y + 0.5f) * cs, size, alpha)
            }
            c.restore()
            // Výběr a nápověda
            p.style = Paint.Style.STROKE; p.strokeWidth = cs * 0.08f
            selected?.let { s -> p.color = Ui.ACCENT; c.drawRoundRect(rectOf(s), cs * 0.16f, cs * 0.16f, p) }
            if (ph == null) hint?.let { (a, b) ->
                p.color = Color.rgb(0xF4, 0xB4, 0x00)
                val ra = rectOf(a); val rb = rectOf(b)
                c.drawRoundRect(RectF(minOf(ra.left, rb.left), minOf(ra.top, rb.top), maxOf(ra.right, rb.right), maxOf(ra.bottom, rb.bottom)), cs * 0.2f, cs * 0.2f, p)
            }
            p.style = Paint.Style.FILL
            if (phases.isNotEmpty()) postInvalidateOnAnimation()
        }

        private fun rectOf(i: Int): RectF {
            val cs = cell(); val x = i % game.w; val y = i / game.w
            return RectF(ox() + x * cs + 3, oy() + y * cs + 3, ox() + (x + 1) * cs - 3, oy() + (y + 1) * cs - 3)
        }
    }
}
