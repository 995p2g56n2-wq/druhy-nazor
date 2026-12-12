package cz.druhynazor

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import cz.druhynazor.Ui.dp
import kotlin.random.Random

/**
 * Křížovka dne s tajenkou, jako v novinách: řádky s nápovědou, ve žlutém sloupci vyjde tajenka.
 * Bez klávesnice: písmena se ťukají z 8 velkých tlačítek. Špatné písmeno se nezapíše, jen řekne
 * „Zkuste jiné písmeno“, takže se nic nemusí mazat. Každý den nová, vyrobená v telefonu bez internetu.
 */
class KrizovkaActivity : SeniorActivity() {
    // Zvuk tu není důležitý: ztlumení vydrží i přes ráno (Mute)
    override val importantSound: Boolean get() = false

    private lateinit var speaker: Speaker
    private lateinit var cw: Puzzles.Crossword
    private var seed = 0L
    private var level = Puzzles.STREDNI
    private val game get() = GameProgress.krizGame(level)
    /** Kolik písmen má senior v každém řádku už vyplněno. */
    private lateinit var filled: IntArray
    private var active = 0

    private val cellViews = mutableMapOf<Pair<Int, Int>, FitButton>()
    private val keyViews = mutableListOf<FitButton>()
    private var keys: List<Char> = emptyList()
    private var clue: TextView? = null
    private var status: TextView? = null
    private var keyRow: View? = null
    private var hintBtn: View? = null
    private var nextBtn: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)
        load()
        build()
        if (done()) speaker.say("Dnešní křížovka je hotová. Tajenka je ${cw.tajenka.lowercase()}.")
        else { speaker.say("Křížovka. Ve žlutém sloupci vyjde tajenka."); sayClue() }
    }

    override fun onPause() { super.onPause(); speaker.stop() }
    override fun onDestroy() { speaker.shutdown(); super.onDestroy() }

    private fun load() {
        level = GameProgress.krizLevel(this)
        seed = Puzzles.seed(Quiz.today(), GameProgress.extra(this, game))
        cw = Puzzles.crossword(seed, level)
        filled = IntArray(cw.rows.size)
        GameProgress.state(this, game).split(',').forEachIndexed { i, s ->
            if (i < filled.size) filled[i] = (s.toIntOrNull() ?: 0).coerceIn(0, cw.rows[i].word.length)
        }
        active = firstUnsolved() ?: 0
        keys = keysFor(active)
    }

    private fun solved(i: Int) = filled[i] >= cw.rows[i].word.length
    private fun done() = cw.rows.indices.all { solved(it) }
    private fun firstUnsolved(from: Int = 0): Int? =
        (cw.rows.indices.drop(from) + cw.rows.indices.take(from)).firstOrNull { !solved(it) }

    /** Tlačítka pro řádek jsou pořád stejná (nezamíchají se při každém ťuknutí). */
    private fun keysFor(row: Int) = Puzzles.keys(cw.rows[row].word, Random(seed * 31 + row), Puzzles.keyCount(level))

    private fun build() {
        cellViews.clear(); keyViews.clear()
        val root = Ui.column(this, 14, 10).apply { setBackgroundColor(Ui.BG) }
        // Bez nadpisu (je na tlačítku v Zábavě): mřížka, nápověda i písmena se vejdou na obrazovku najednou

        // Mřížka: 9 sloupců, tajenka v prostředním (žluté). Řádek se dá vybrat ťuknutím.
        val side = (resources.displayMetrics.widthPixels - dp(28)) / Puzzles.CW_WIDTH
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cw.rows.forEachIndexed { i, row ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until Puzzles.CW_WIDTH) {
                val k = c - row.start
                val lp = LinearLayout.LayoutParams(0, side, 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
                if (k in row.word.indices) {
                    val b = FitButton(this, 0.66f).apply { setOnClickListener { select(i) } }
                    cellViews[i to k] = b
                    line.addView(b, lp)
                } else line.addView(View(this), lp)
            }
            grid.addView(line)
        }
        root.addView(grid)

        status = Ui.text(this, "", 24f, bold = true, center = true, color = Ui.OK).also { root.addView(it) }
        clue = Ui.text(this, "", 22f, bold = true, center = true).also { root.addView(it) }

        // 8 písmen v jedné řadě, u Těžké 12 ve dvou řadách po 6
        val count = Puzzles.keyCount(level)
        val perRow = if (count > 8) count / 2 else count
        val kr = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        (0 until count).chunked(perRow).forEach { idx ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            idx.forEach { n ->
                val b = FitButton(this, 0.72f).apply { setOnClickListener { press(n) } }
                keyViews += b
                line.addView(b, LinearLayout.LayoutParams(0, dp(64), 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
            }
            kr.addView(line)
        }
        keyRow = kr
        root.addView(kr)

        hintBtn = Ui.button(this, "💡 Napovědět písmeno", Ui.CARD, Ui.ACCENT, sp = 20f) { hintLetter() }.also { root.addView(it) }
        nextBtn = Ui.button(this, "Ještě jedna křížovka", sp = 24f) {
            GameProgress.nextExtra(this, game)
            load(); build()
            speaker.say("Nová křížovka."); sayClue()
        }.apply { minHeight = dp(90) }.also { root.addView(it) }

        // Obtížnost až úplně dole, mění se jen občas
        root.addView(Ui.text(this, "Obtížnost:", 18f, center = true, color = Ui.MUTED))
        // Obtížnost: tři tlačítka, vybrané je modré
        val lv = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((n, name) in listOf(Puzzles.LEHKA to "Lehká", Puzzles.STREDNI to "Střední", Puzzles.TEZKA to "Těžká")) {
            val on = n == level
            lv.addView(Ui.button(this, name, if (on) Ui.ACCENT else Ui.CARD, if (on) Color.WHITE else Ui.ACCENT, sp = 18f) {
                if (n == level) return@button
                GameProgress.setKrizLevel(this, n)
                load(); build()
                speaker.say("$name křížovka."); sayClue()
            }.apply { setPadding(dp(4), dp(12), dp(4), dp(12)); contentDescription = "Obtížnost $name" },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        root.addView(lv)

        Ui.show(this, root, keep = false)
        update()
    }

    private fun update() {
        val allDone = done()
        cw.rows.forEachIndexed { i, row ->
            for (k in row.word.indices) {
                val b = cellViews[i to k] ?: continue
                val shown = k < filled[i]
                val isTaj = k == row.pos
                val isActive = i == active && !allDone
                val bg = when {
                    solved(i) && !isTaj -> Ui.OK_SOFT
                    isTaj -> Ui.WARN_SOFT
                    isActive -> Color.rgb(0xDC, 0xE7, 0xFB)
                    else -> Ui.CARD
                }
                val stroke = when { isTaj -> Ui.WARN; isActive -> Ui.ACCENT; solved(i) -> Ui.OK; else -> Ui.LINE }
                b.show(if (shown) row.word[k].toString() else "", bg, Ui.INK, stroke = stroke, radiusDp = 8)
                b.contentDescription = if (shown) row.word[k].toString() else "prázdné políčko, řádek ${i + 1}"
            }
        }
        val row = cw.rows[active]
        clue?.text = if (allDone) "" else "${active + 1}. ${row.clue} (${letters(row.word.length)})"
        clue?.visibility = if (allDone) View.GONE else View.VISIBLE
        status?.text = if (allDone) "🎉 Tajenka: ${cw.tajenka}" else ""
        status?.visibility = if (allDone) View.VISIBLE else View.GONE
        keyRow?.visibility = if (allDone) View.GONE else View.VISIBLE
        hintBtn?.visibility = if (allDone) View.GONE else View.VISIBLE
        nextBtn?.visibility = if (allDone) View.VISIBLE else View.GONE
        keyViews.forEachIndexed { n, b ->
            val ch = keys.getOrNull(n)?.toString() ?: ""
            b.show(ch, Ui.CARD, Ui.ACCENT)
            b.visibility = if (ch.isEmpty()) View.INVISIBLE else View.VISIBLE
            b.contentDescription = ch
        }
    }

    private fun sayClue() {
        if (done()) return
        val row = cw.rows[active]
        speaker.say("${row.clue}. ${letters(row.word.length)}.")
    }

    private fun select(i: Int) {
        if (done() || i == active) return
        active = i
        keys = keysFor(i)
        update()
        sayClue()
    }

    private fun press(n: Int) {
        if (done()) return
        val ch = keys.getOrNull(n) ?: return
        val row = cw.rows[active]
        if (solved(active)) return
        if (row.word[filled[active]] != ch) {
            // Špatné písmeno se nezapíše, tlačítko jen na chvilku zežloutne
            val b = keyViews[n]
            b.show(ch.toString(), Ui.WARN_SOFT, Ui.WARN, stroke = Ui.WARN)
            b.postDelayed({ if (!isFinishing) b.show(ch.toString(), Ui.CARD, Ui.ACCENT) }, 700)
            speaker.say("Zkuste jiné písmeno.")
            return
        }
        fill()
    }

    /** Zapíše další správné písmeno do vybraného řádku. */
    private fun fill() {
        val row = cw.rows[active]
        filled[active]++
        GameProgress.save(this, game, filled.joinToString(","))
        if (!solved(active)) { update(); return }
        if (done()) {
            if (GameProgress.extra(this, game) == 0) GameProgress.setDone(this, game)
            update()
            speaker.say("Výborně! Tajenka je ${cw.tajenka.lowercase()}.")
            return
        }
        val next = firstUnsolved(active + 1) ?: 0
        active = next
        keys = keysFor(next)
        update()
        speaker.say("Správně, ${row.word.lowercase()}! Další: ${cw.rows[next].clue}. ${letters(cw.rows[next].word.length)}.")
    }

    private fun letters(n: Int) = "$n " + if (n in 2..4) "písmena" else "písmen"

    private fun hintLetter() {
        if (done() || solved(active)) return
        fill()
    }
}
