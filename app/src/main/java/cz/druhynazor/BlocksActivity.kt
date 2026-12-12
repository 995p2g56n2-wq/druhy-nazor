package cz.druhynazor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import cz.druhynazor.Ui.dp

/**
 * Padající kostky: dílky pomalu padají, senior je posouvá a otáčí velkými tlačítky dole
 * a skládá plné řady. Hra nikam nespěchá: začíná až po ťuknutí na „Začít“, při odchodu se sama zastaví.
 */
class BlocksActivity : SeniorActivity() {
    // Zvuk tu není důležitý: ztlumení vydrží i přes ráno (Mute)
    override val importantSound: Boolean get() = false

    companion object {
        /** Vlastní barvy dílků (syté, dobře rozlišitelné i na starém displeji). */
        val COLORS = intArrayOf(
            Color.rgb(0x1F, 0x6F, 0xEB), Color.rgb(0xE0, 0x4F, 0x2F), Color.rgb(0x2E, 0x9E, 0x4F),
            Color.rgb(0xF2, 0xA9, 0x00), Color.rgb(0x8E, 0x44, 0xAD), Color.rgb(0x16, 0xA0, 0xA8),
            Color.rgb(0xD8, 0x3A, 0x8A), Color.rgb(0x6D, 0x4C, 0x41), Color.rgb(0x55, 0x8B, 0x2F),
            Color.rgb(0x3F, 0x51, 0xB5),
        )
        fun record(ctx: Context, level: Int) = ctx.getSharedPreferences("hry", Context.MODE_PRIVATE).getInt("kostky_rekord_$level", 0)
    }

    private lateinit var speaker: Speaker
    private lateinit var game: Blocks
    private var level = Puzzles.STREDNI
    private var running = false
    private var clearScheduled = false
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var board: BoardView
    private lateinit var nextView: NextView
    private lateinit var status: TextView
    private lateinit var startBtn: View
    private lateinit var controls: View

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            game.tick()
            after()
            if (running && game.clearing.isEmpty()) handler.postDelayed(this, game.delay())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)
        level = GameProgress.level(this)
        game = Blocks(level)
        build()
        speaker.say("Padající kostky. Skládejte dílky tak, aby vznikla plná řada. Plná řada zmizí a dostanete body. Začněte ťuknutím dole na Začít.")
    }

    override fun onPause() {
        super.onPause()
        speaker.stop()
        if (running) { running = false; handler.removeCallbacksAndMessages(null); update() }
    }

    override fun onDestroy() { handler.removeCallbacksAndMessages(null); speaker.shutdown(); super.onDestroy() }

    private fun build() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            setPadding(dp(10), dp(4), dp(10), dp(10))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        status = Ui.text(this, "", 20f, bold = true)
        top.addView(status, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(Ui.text(this, "Další:", 18f, color = Ui.MUTED))
        nextView = NextView(this)
        top.addView(nextView, LinearLayout.LayoutParams(dp(64), dp(64)).apply { leftMargin = dp(6) })
        root.addView(top)

        board = BoardView(this)
        root.addView(board, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(6); bottomMargin = dp(8) })

        startBtn = Ui.button(this, "▶  Začít", Ui.OK, sp = 26f) { start() }.apply { minHeight = dp(84) }
        root.addView(startBtn)

        val pad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun key(label: String, desc: String, act: () -> Unit) = FitButton(this, 0.5f).apply {
            show(label, Ui.CARD, Ui.ACCENT)
            contentDescription = desc
            setOnClickListener { act(); after() }
        }
        row.addView(key("⬅", "Doleva") { game.move(-1) }, LinearLayout.LayoutParams(0, dp(78), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        row.addView(key("⟳", "Otočit") { game.rotate() }, LinearLayout.LayoutParams(0, dp(78), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        row.addView(key("➡", "Doprava") { game.move(1) }, LinearLayout.LayoutParams(0, dp(78), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        pad.addView(row)
        pad.addView(Ui.button(this, "⬇  Shodit dolů", Ui.ACCENT, sp = 22f) {
            game.drop(); after()
        }.apply { setPadding(dp(8), dp(12), dp(8), dp(12)) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        controls = pad
        root.addView(pad)

        setContentView(root)
        update()
    }

    private fun start() {
        if (game.over) game = Blocks(level)
        clearScheduled = false
        game.finishClear()
        running = true
        update()
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed(tick, game.delay())
    }

    /** Po každém kroku: blikání plných řad, konec hry, překreslení. */
    private fun after() {
        if (game.clearing.isNotEmpty() && running && !clearScheduled) {
            clearScheduled = true
            handler.removeCallbacks(tick)
            val n = game.clearing.size
            board.invalidate()
            handler.postDelayed({
                clearScheduled = false
                game.finishClear()
                speaker.say(if (n == 1) "Řada!" else "$n řady naráz!")
                after()
                if (running) { handler.removeCallbacks(tick); handler.postDelayed(tick, game.delay()) }
            }, 400)
        }
        if (game.over && running) {
            running = false
            handler.removeCallbacksAndMessages(null)
            val p = getSharedPreferences("hry", MODE_PRIVATE)
            val rec = record(this, level)
            if (game.score > rec) p.edit().putInt("kostky_rekord_$level", game.score).apply()
            speaker.say("Konec hry. Máte ${game.score} bodů." + if (game.score > rec && rec > 0) " To je nový rekord!" else "")
        }
        update()
    }

    private fun update() {
        val rec = maxOf(record(this, level), game.score)
        status.text = when {
            game.over -> "Konec hry  ·  ⭐ ${game.score}\nrekord $rec"
            !running && (game.score > 0 || game.rows > 0) -> "⏸ Pauza  ·  ⭐ ${game.score}"
            else -> "⭐ ${game.score}  ·  řady ${game.rows}\nrekord $rec"
        }
        status.setTextColor(if (game.over) Ui.WARN else Ui.INK)
        (startBtn as TextView).text = when {
            game.over -> "▶  Hrát znovu"
            game.score > 0 || game.rows > 0 -> "▶  Pokračovat"
            else -> "▶  Začít"
        }
        startBtn.visibility = if (running) View.GONE else View.VISIBLE
        controls.visibility = if (running) View.VISIBLE else View.GONE
        board.invalidate(); nextView.invalidate()
    }

    private fun drawCell(c: Canvas, p: Paint, r: RectF, color: Int, radius: Float) {
        p.style = Paint.Style.FILL; p.color = color
        c.drawRoundRect(r, radius, radius, p)
        // Světlejší horní okraj, ať kostka vypadá plasticky
        p.color = Color.argb(70, 255, 255, 255)
        c.drawRoundRect(RectF(r.left + r.width() * 0.12f, r.top + r.height() * 0.1f, r.right - r.width() * 0.12f, r.top + r.height() * 0.32f), radius / 2, radius / 2, p)
    }

    private inner class BoardView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val g = game
            val cell = minOf(width.toFloat() / g.w, height.toFloat() / g.h)
            val ox = (width - cell * g.w) / 2; val oy = (height - cell * g.h) / 2
            p.style = Paint.Style.FILL; p.color = Ui.CARD
            c.drawRoundRect(RectF(ox - 4, oy - 4, ox + cell * g.w + 4, oy + cell * g.h + 4), 16f, 16f, p)
            p.color = Ui.BG
            for (y in 0 until g.h) for (x in 0 until g.w) {
                val r = RectF(ox + x * cell + 2, oy + y * cell + 2, ox + (x + 1) * cell - 2, oy + (y + 1) * cell - 2)
                c.drawRoundRect(r, cell * 0.15f, cell * 0.15f, p)
            }
            fun rect(x: Int, y: Int, inset: Float = 2f) = RectF(ox + x * cell + inset, oy + y * cell + inset, ox + (x + 1) * cell - inset, oy + (y + 1) * cell - inset)
            for (y in 0 until g.h) for (x in 0 until g.w) {
                val v = g.grid[y * g.w + x]
                if (v != 0) drawCell(c, p, rect(x, y), if (y in g.clearing) Color.WHITE else COLORS[(v - 1) % COLORS.size], cell * 0.18f)
                if (v != 0 && y in g.clearing) { p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.color = Ui.OK; c.drawRoundRect(rect(x, y), cell * 0.18f, cell * 0.18f, p) }
            }
            // Obrys, kam dílek dopadne
            g.ghost()?.let { gh ->
                p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.color = COLORS[gh.color % COLORS.size]
                for ((x, y) in gh.at()) c.drawRoundRect(rect(x, y, 6f), cell * 0.18f, cell * 0.18f, p)
            }
            g.piece?.let { pc -> for ((x, y) in pc.at()) drawCell(c, p, rect(x, y), COLORS[pc.color % COLORS.size], cell * 0.18f) }
        }
    }

    private inner class NextView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            p.style = Paint.Style.FILL; p.color = Ui.CARD
            c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 12f, 12f, p)
            val n = game.next
            val cw = n.cells.maxOf { it.first } + 1; val ch = n.cells.maxOf { it.second } + 1
            val most = maxOf(cw, ch, 3)
            val cell = minOf(width * 0.84f / most, height * 0.84f / most)
            val ox = (width - cell * cw) / 2; val oy = (height - cell * ch) / 2
            for ((x, y) in n.cells) drawCell(c, p, RectF(ox + x * cell + 1, oy + y * cell + 1, ox + (x + 1) * cell - 1, oy + (y + 1) * cell - 1), COLORS[n.color % COLORS.size], cell * 0.18f)
        }
    }
}
