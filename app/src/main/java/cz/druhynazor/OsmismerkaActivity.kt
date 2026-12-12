package cz.druhynazor

import android.graphics.Color
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import cz.druhynazor.Ui.dp

/**
 * Osmisměrka dne: mřížka 8 × 8 až 10 × 10 podle obtížnosti a česká slova.
 * Senior přejede prstem přes slovo, nebo ťukne na první a pak na poslední písmeno.
 * Za slova jsou body, ze zbylých písmen vyjde tajenka (přísloví) a hotové dny jdou do série.
 * Každý den nové zadání, vyrobené v telefonu bez internetu.
 */
class OsmismerkaActivity : SeniorActivity() {
    // Zvuk tu není důležitý: ztlumení vydrží i přes ráno (Mute)
    override val importantSound: Boolean get() = false

    private lateinit var speaker: Speaker
    private lateinit var ws: Puzzles.WordSearch
    private var level = Puzzles.STREDNI
    private val game get() = GameProgress.osmGame(level)
    private val found = mutableSetOf<String>()
    private var first: Pair<Int, Int>? = null
    /** Políčka, přes která teď senior táhne prstem (jako když škrtá tužkou). */
    private var drag: List<Pair<Int, Int>> = emptyList()
    private var hint: Pair<Int, Int>? = null
    /** Slova, u kterých senior použil nápovědu (za ně je polovina bodů). */
    private val hinted = mutableSetOf<String>()
    /** Body za tuhle osmisměrku. */
    private var puzzlePoints = 0

    private val cells = mutableMapOf<Pair<Int, Int>, FitButton>()
    private val wordViews = mutableMapOf<String, TextView>()
    private var status: TextView? = null
    private var reward: TextView? = null
    private var hintBtn: android.view.View? = null
    private var nextBtn: android.view.View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)
        load()
        build()
        speaker.say(if (done()) "Dnešní osmisměrka je hotová. Tajenka: ${ws.tajenka}" else "Osmisměrka. Najděte ${ws.words.size} slov. Přejeďte prstem přes slovo, jako byste ho škrtali tužkou. Nebo ťukněte na první a pak na poslední písmeno." + (if (level >= Puzzles.TEZKA) " Slova mohou být i pozpátku." else "") + " Ze zbylých písmen vyjde tajenka.")
    }

    override fun onPause() { super.onPause(); speaker.stop() }
    override fun onDestroy() { speaker.shutdown(); super.onDestroy() }

    private fun load() {
        level = GameProgress.level(this)
        ws = Puzzles.wordSearch(Puzzles.seed(Quiz.today(), GameProgress.extra(this, game)), level)
        found.clear(); hinted.clear()
        val st = GameProgress.state(this, game).split(';')
        found += st[0].split(',').filter { it in ws.words }
        puzzlePoints = st.getOrNull(1)?.toIntOrNull() ?: 0
        first = null; hint = null
    }

    private fun done() = found.size == ws.words.size

    /** Obrazovka se postaví jednou, pak se mění jen jednotlivá písmena a texty (nic neposkočí). */
    private fun build() {
        cells.clear(); wordViews.clear()
        val root = Ui.column(this, 14, 8).apply { setBackgroundColor(Ui.BG) }
        // Bez nadpisu (je na tlačítku v Zábavě), ať se celá mřížka vejde i na menší telefon
        val perRow = if (ws.words.size > 9) 4 else 3
        ws.words.chunked(perRow).forEach { chunk ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { w ->
                val t = Ui.text(this, w, 22f, bold = true).apply {
                    gravity = android.view.Gravity.CENTER
                    // Slovo vždy na jeden řádek: při velkém písmu se jen trochu zmenší
                    maxLines = 1
                    setAutoSizeTextTypeUniformWithConfiguration(12, 22, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                }
                wordViews[w] = t
                row.addView(t, LinearLayout.LayoutParams(0, dp(34), 1f))
            }
            repeat(perRow - chunk.size) { row.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
            root.addView(row)
        }

        // Jeden krátký řádek stavu, návod je schovaný pod malou Nápovědou (Staňa 12. 12.: ať se nemusí posouvat)
        val statusRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        status = Ui.text(this, "", 19f, color = Ui.MUTED).apply {
            // Vždy jen jeden řádek: mřížka se pod prstem nikdy neposune
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(12, 19, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }.also {
            statusRow.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        statusRow.addView(Ui.helpLink(this, "Osmisměrka",
            "Najděte v mřížce všechna slova ze seznamu nahoře.",
            "Přejeďte prstem přes slovo, jako byste ho škrtali tužkou. Nebo ťukněte na první a pak na poslední písmeno slova.",
            "Slova vedou doprava, dolů a šikmo." + (if (level >= Puzzles.TEZKA) " Na Těžké i pozpátku a všemi směry." else if (level == Puzzles.STREDNI) " Na Střední i šikmo nahoru." else ""),
            "Za každé slovo jsou body, s nápovědou polovina. Až najdete všechna slova, ze zbylých písmen vyjde tajenka, české přísloví.",
            "Když osmisměrku vyluštíte každý den, roste vám série dní v řadě 🔥."))
        root.addView(statusRow)
        // Odměna po dokončení: tajenka, body a série dnů
        reward = Ui.text(this, "", 22f, bold = true, center = true).apply {
            background = Ui.rounded(Ui.WARN_SOFT, 16, context, Ui.WARN)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }.also { root.addView(it) }

        // Políčka jsou čtvercová a vyplní celou šířku displeje
        // …ale i na výšku se celá mřížka vejde bez posouvání (lišta Zpět, slova a řádek stavu nad ní)
        val rows = (ws.words.size + perRow - 1) / perRow
        val fitH = (resources.displayMetrics.heightPixels - dp(190) - rows * dp(42)) / ws.size
        val side = minOf((resources.displayMetrics.widthPixels - dp(28)) / ws.size - dp(4), maxOf(dp(26), fitH))
        val grid = DragGrid().apply { orientation = LinearLayout.VERTICAL }
        for (r in 0 until ws.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until ws.size) {
                val b = FitButton(this, 0.66f).apply { setOnClickListener { tap(r, c) } }
                cells[r to c] = b
                row.addView(b, LinearLayout.LayoutParams(0, side, 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
            }
            grid.addView(row)
        }
        root.addView(grid, LinearLayout.LayoutParams((side + dp(4)) * ws.size, LinearLayout.LayoutParams.WRAP_CONTENT).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL })

        hintBtn = Ui.button(this, "💡 Napovědět", Ui.CARD, Ui.ACCENT, sp = 22f) { giveHint() }.also { root.addView(it) }
        nextBtn = Ui.button(this, "Ještě jedna osmisměrka", sp = 24f) {
            GameProgress.nextExtra(this, game)
            load(); build()
            speaker.say("Nová osmisměrka. Najděte ${ws.words.size} slov.")
        }.apply { minHeight = dp(90) }.also { root.addView(it) }

        // Obtížnost (společná pro celou Zábavu) až úplně dole
        root.addView(Ui.text(this, "Obtížnost:", 18f, center = true, color = Ui.MUTED))
        val lv = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((n, name) in GameProgress.LEVEL_NAMES) {
            val on = n == level
            lv.addView(Ui.button(this, name, if (on) Ui.ACCENT else Ui.CARD, if (on) Color.WHITE else Ui.ACCENT, sp = 18f) {
                if (n == level) return@button
                GameProgress.setLevel(this, n)
                load(); build()
                speaker.say("$name osmisměrka. Najděte ${ws.words.size} slov." + if (n == Puzzles.TEZKA) " Slova mohou být i pozpátku." else "")
            }.apply { setPadding(dp(4), dp(12), dp(4), dp(12)); contentDescription = "Obtížnost $name" },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        root.addView(lv)

        Ui.show(this, root, keep = false)
        update()
    }

    private fun update() {
        val foundCells = found.flatMap { Puzzles.locate(ws, it).orEmpty() }.toSet()
        val tajCells = ws.free.toSet()
        for ((p, b) in cells) {
            val ch = ws.grid[p.first][p.second].toString()
            when {
                p == first || p in drag -> b.show(ch, Ui.ACCENT, Color.WHITE)
                p in foundCells -> b.show(ch, Ui.OK_SOFT, Ui.OK, stroke = Ui.OK)
                done() && p in tajCells -> b.show(ch, Ui.WARN_SOFT, Ui.INK, stroke = Ui.WARN)
                p == hint -> b.show(ch, Ui.WARN_SOFT, Ui.INK, stroke = Ui.WARN)
                else -> b.show(ch, Ui.CARD, Ui.INK)
            }
            b.contentDescription = ch
        }
        for ((w, t) in wordViews) {
            val ok = w in found
            t.text = if (ok) "✓ $w" else w
            t.setTextColor(if (ok) Ui.OK else Ui.INK)
            t.paintFlags = if (ok) t.paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
                else t.paintFlags and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG.inv()
        }
        status?.apply {
            text = when {
                done() -> "🎉 Hotovo! Tajenka:"
                first != null -> "Ťukněte na poslední písmeno."
                else -> "Nalezeno ${found.size} z ${ws.words.size}  ·  ⭐ $puzzlePoints"
            }
            setTextColor(if (done()) Ui.OK else Ui.MUTED)
        }
        reward?.apply {
            visibility = if (done()) android.view.View.VISIBLE else android.view.View.GONE
            if (done()) {
                val streak = GameProgress.streak(this@OsmismerkaActivity)
                text = "„${ws.tajenka}“\n⭐ $puzzlePoints bodů  ·  celkem ${GameProgress.points(this@OsmismerkaActivity)}" +
                    (if (streak > 0) "\n🔥 ${GameProgress.days(streak)} v řadě" else "") +
                    GameProgress.bestStreak(this@OsmismerkaActivity).let { if (it > streak) "  (rekord ${GameProgress.days(it)})" else "" }
            }
        }
        hintBtn?.visibility = if (done()) android.view.View.GONE else android.view.View.VISIBLE
        nextBtn?.visibility = if (done()) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun tap(r: Int, c: Int) {
        if (done()) return
        val p = r to c
        val f = first
        if (f == null) { first = p; update(); return }
        if (f == p) { first = null; update(); return }
        val line = Puzzles.line(f.first, f.second, r, c)
        if (line == null) {
            // Neleží v jedné řadě: bereme to jako nový začátek
            first = p; update(); return
        }
        first = null
        check(line)
    }

    /** Je na vybraných políčkách (ťuknutím nebo tažením) některé hledané slovo? */
    private fun check(line: List<Pair<Int, Int>>) {
        val w = Puzzles.wordAt(ws, line, found)
        if (w != null) {
            found += w
            hint = null
            var pts = GameProgress.wordPoints(level, w in hinted)
            if (done()) pts += GameProgress.bonusPoints(level)
            puzzlePoints += pts
            GameProgress.addPoints(this, pts)
            GameProgress.save(this, game, found.joinToString(",") + ";" + puzzlePoints)
            if (done()) {
                if (GameProgress.extra(this, game) == 0) GameProgress.setDone(this, game)
                val streak = GameProgress.markStreak(this)
                val praise = GameProgress.streakPraise(streak)?.let { " $it" } ?: ""
                speaker.say("Výborně! Všechna slova nalezena. Tajenka zní: ${ws.tajenka} Získali jste $puzzlePoints bodů.$praise")
            } else speaker.say("Výborně! ${w.lowercase()}. Plus $pts bodů.")
            update()
        } else {
            update()
            status?.text = "Tohle slovo tam není."
            speaker.say("Zkuste to znovu.")
        }
    }

    /**
     * Mřížka, přes kterou jde přejet prstem. Krátké ťuknutí dál funguje jako dřív (projde na písmeno),
     * jakmile se prst pohne o kus dál, mřížka si tah vezme a ukazuje modře, co senior „škrtá“.
     */
    private inner class DragGrid : LinearLayout(this@OsmismerkaActivity) {
        private var downX = 0f
        private var downY = 0f
        private var start: Pair<Int, Int>? = null
        private var dragging = false
        private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop

        private fun cellW() = width.toFloat() / ws.size
        private fun cellH() = height.toFloat() / ws.size
        private fun cellAt(x: Float, y: Float) =
            (y / cellH()).toInt().coerceIn(0, ws.size - 1) to (x / cellW()).toInt().coerceIn(0, ws.size - 1)

        override fun onInterceptTouchEvent(ev: android.view.MotionEvent): Boolean {
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = ev.x; downY = ev.y; dragging = false
                    start = cellAt(ev.x, ev.y)
                    // Na mřížce prst škrtá, obrazovka se pod ním neposouvá
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    if (!dragging && Math.hypot((ev.x - downX).toDouble(), (ev.y - downY).toDouble()) > maxOf(slop.toFloat(), cellW() * 0.45f)) {
                        dragging = true
                        if (!done()) { first = null; hint = null }
                        return true
                    }
                }
            }
            return false
        }

        override fun onTouchEvent(ev: android.view.MotionEvent): Boolean {
            val s = start ?: return false
            if (done()) return true
            parent?.requestDisallowInterceptTouchEvent(true)
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_MOVE -> {
                    // Posun počítaný od středu políčka, kde prst začal
                    val dCols = (ev.x - (s.second + 0.5f) * cellW()) / cellW()
                    val dRows = (ev.y - (s.first + 0.5f) * cellH()) / cellH()
                    val path = Puzzles.snap(s.first, s.second, dCols, dRows, ws.size)
                    if (path != drag) { drag = path; update() }
                }
                android.view.MotionEvent.ACTION_UP -> {
                    val path = drag
                    drag = emptyList(); dragging = false; start = null
                    if (path.size >= 2) check(path) else update()
                }
                android.view.MotionEvent.ACTION_CANCEL -> {
                    drag = emptyList(); dragging = false; start = null; update()
                }
            }
            return true
        }
    }

    /** Ukáže první písmeno jednoho slova, které ještě chybí. */
    private fun giveHint() {
        val w = ws.words.firstOrNull { it !in found } ?: return
        hint = Puzzles.locate(ws, w)?.firstOrNull()
        hinted += w
        first = null
        update()
        status?.text = "$w začíná na žlutém."
        speaker.say("Slovo ${w.lowercase()} začíná na žlutém písmenu.")
    }
}
