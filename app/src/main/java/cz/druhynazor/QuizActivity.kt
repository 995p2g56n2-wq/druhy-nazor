package cz.druhynazor

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import cz.druhynazor.Ui.dp

/**
 * Zábava: rozcestník her pro radost (přání Staňi 5. 12. 2026: jedna dlaždice Zábava, po ťuknutí výběr).
 * Hádanka dne (3 otázky denně, nikdy „špatně“, jen „Skoro! Správně je…“), Křížovka dne s tajenkou,
 * Osmisměrka dne a Pexeso. Další jednoduché hry přibydou jako další velké tlačítko v nabídce.
 */
class QuizActivity : SeniorActivity() {
    // Zvuk tu není důležitý: ztlumení vydrží i přes ráno (Mute)
    override val importantSound: Boolean get() = false

    private enum class Mode { MENU, QUIZ, SIZE, PEXESO }

    private lateinit var speaker: Speaker
    private var mode = Mode.MENU
    private var question: QuizQuestion? = null
    private var shuffled: List<String> = emptyList()
    private var picked: String? = null

    // Pexeso
    private var cards: List<String> = emptyList()
    private val open = mutableSetOf<Int>()
    private val found = mutableSetOf<Int>()
    private var tries = 0
    private var newRecord = false
    private var pxSize = 0
    private var busy = false
    private var cardViews: List<FitButton> = emptyList()
    private var pxTitle: TextView? = null
    private var pxStatus: TextView? = null
    private var pxAgain: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)
        render()
        speaker.say("Zábava. Co si zahrajete?")
    }

    override fun onPause() { super.onPause(); speaker.stop() }
    override fun onDestroy() { speaker.shutdown(); super.onDestroy() }

    // Nabídka Zábavy je první úroveň (jen Zpět), hry pod ní jsou o krok hlouběji
    override val innerStep: Boolean get() = mode != Mode.MENU

    @Deprecated("Activity API")
    override fun onBackPressed() {
        if (mode != Mode.MENU) toMenu() else { @Suppress("DEPRECATION") super.onBackPressed() }
    }

    private fun toMenu() {
        speaker.stop()
        mode = Mode.MENU
        question = null
        render()
    }

    private fun startQuiz() {
        mode = Mode.QUIZ
        if (Quiz.doneToday(this)) { question = null; render(); sayDone() } else newQuestion()
    }

    private fun newQuestion() {
        mode = Mode.QUIZ
        val q = Quiz.next(this)
        question = q
        shuffled = q.answers.shuffled()
        picked = null
        render()
        val n = Quiz.answeredToday(this) + 1
        speaker.say((if (n == 1) "Hádanka dne. " else "") + q.text + " " + shuffled.joinToString(", nebo ") + "?")
    }

    private var shownMode: String? = null

    private fun render() {
        if (mode == Mode.PEXESO) {
            // Pexeso se kreslí jednou a pak se mění jen jednotlivé kartičky (nic neposkočí)
            pexesoScreen()
            shownMode = "pexeso"
            return
        }
        val root = Ui.column(this, 20, 16).apply { setBackgroundColor(Ui.BG) }
        when (mode) {
            Mode.MENU -> menuScreen(root)
            Mode.SIZE -> sizeScreen(root)
            else -> if (question != null) questionScreen(root, question!!) else doneScreen(root)
        }
        val key = if (mode == Mode.QUIZ) (if (question != null) "otazka" else "hotovo") else mode.name
        Ui.show(this, root, keep = key == shownMode)
        shownMode = key
    }

    // ---------- Nabídka Zábavy ----------

    private fun menuScreen(root: LinearLayout) {
        root.addView(Ui.text(this, "🎲 Zábava", 30f, bold = true, center = true))
        root.addView(Ui.text(this, "Co si zahrajete?", 22f, center = true, color = Ui.MUTED))
        fun game(label: String, open: () -> Unit) =
            root.addView(Ui.button(this, label, Ui.CARD, Ui.ACCENT, sp = 25f) { open() }.apply { minHeight = dp(104) })
        game("🧩  Hádanka dne\n" + if (Quiz.doneToday(this)) "✅ dnes hotovo" else "● ${Quiz.PER_DAY} nové otázky") { startQuiz() }
        game("✏️  Křížovka dne\n" + if (GameProgress.krizDoneToday(this)) "✅ dnes hotovo" else "● nová s tajenkou") {
            startActivity(android.content.Intent(this, KrizovkaActivity::class.java))
        }
        val streak = GameProgress.streak(this).let { if (it > 0) "  ·  🔥 ${GameProgress.days(it)}" else "" }
        game("🔤  Osmisměrka dne\n" + (if (GameProgress.osmDoneToday(this)) "✅ dnes hotovo" else "● nová s tajenkou") + streak) {
            startActivity(android.content.Intent(this, OsmismerkaActivity::class.java))
        }
        game("🃏  Pexeso\nnajít dvě stejné") { askPexeso() }
        game("🔷  Tři v řadě\núroveň ${Match3Activity.currentLevel(this, GameProgress.level(this))}") {
            startActivity(android.content.Intent(this, Match3Activity::class.java))
        }
        game("♥️  Solitér\nťukněte na kartu, sama se přesune") {
            startActivity(android.content.Intent(this, SolitaireActivity::class.java))
        }
        game("♠️  Poker\njen o žetony, 4 až 8 protihráčů") {
            startActivity(android.content.Intent(this, PokerActivity::class.java))
        }

        // Jedna obtížnost pro všechny hry (Staňa 12. 12.: „ať je to pro dospělé, ne pro děcka“)
        root.addView(Ui.text(this, "Obtížnost všech her:", 19f, center = true, color = Ui.MUTED))
        val level = GameProgress.level(this)
        val lv = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((n, name) in GameProgress.LEVEL_NAMES) {
            val on = n == level
            lv.addView(Ui.button(this, name, if (on) Ui.ACCENT else Ui.CARD, if (on) Color.WHITE else Ui.ACCENT, sp = 20f) {
                if (n == level) return@button
                GameProgress.setLevel(this, n)
                render()
                speaker.say("Obtížnost $name.")
            }.apply { setPadding(dp(4), dp(16), dp(4), dp(16)); contentDescription = "Obtížnost $name" },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        root.addView(lv)
    }

    override fun onResume() {
        super.onResume()
        // Po návratu z křížovky nebo osmisměrky ukázat „✅ dnes hotovo“ (obrazovka zůstane na místě)
        if (mode == Mode.MENU && shownMode != null) render()
    }

    // ---------- Hádanka dne ----------

    private fun questionScreen(root: LinearLayout, q: QuizQuestion) {
        val answered = Quiz.answeredToday(this)
        val number = if (picked == null) answered + 1 else answered
        root.addView(Ui.text(this, "🧩 Hádanka dne", 26f, bold = true, center = true))
        if (number <= Quiz.PER_DAY) root.addView(Ui.text(this, "Otázka $number ze ${Quiz.PER_DAY}", 19f, center = true, color = Ui.MUTED))
        root.addView(Ui.text(this, q.text, 30f, bold = true, center = true))
        for (a in shuffled) {
            val bg = when {
                picked == null -> Ui.CARD
                a == q.correct -> Ui.OK
                a == picked -> Ui.WARN_SOFT
                else -> Ui.CARD
            }
            val fg = if (picked != null && a == q.correct) Color.WHITE else Ui.INK
            root.addView(Ui.button(this, a, bg, fg, sp = 26f) {
                if (picked != null) return@button
                picked = a
                val right = a == q.correct
                Quiz.record(this, right)
                render()
                speaker.say(if (right) "Správně! Výborně." else "Skoro! Správně je: ${q.correct}.")
            }.apply { minHeight = dp(96) })
        }
        if (picked != null) {
            val right = picked == q.correct
            root.addView(Ui.text(this, if (right) "✅ Správně! Výborně." else "Skoro! Správně je: ${q.correct}.", 26f, bold = true,
                center = true, color = if (right) Ui.OK else Ui.WARN))
            if (!Quiz.doneToday(this)) {
                root.addView(Ui.button(this, "Další otázka ▶", sp = 26f) { newQuestion() }.apply { minHeight = dp(100) })
            } else {
                root.addView(Ui.button(this, "Hotovo ▶", Ui.OK, sp = 26f) { question = null; render(); sayDone() }.apply { minHeight = dp(100) })
            }
        }
    }

    private fun sayDone() {
        speaker.say("Hotovo na dnešek. Správně ${Quiz.rightToday(this)} ze ${Quiz.PER_DAY}. Zítra budou nové otázky. Můžete si ještě zahrát pexeso.")
    }

    private fun doneScreen(root: LinearLayout) {
        root.addView(Ui.text(this, "🧩", 80f, center = true))
        root.addView(Ui.text(this, "Hotovo na dnešek", 32f, bold = true, center = true))
        root.addView(Ui.text(this, "Správně ${Quiz.rightToday(this)} ze ${Quiz.PER_DAY}. Zítra budou nové otázky.", 24f, center = true))
        root.addView(Ui.button(this, "🃏  Zahrát si pexeso", sp = 26f) { askPexeso() }.apply { minHeight = dp(100) })
        root.addView(Ui.button(this, "Ještě jedna otázka navíc", Ui.CARD, Ui.ACCENT, sp = 21f) { newQuestion() })
    }

    // ---------- Pexeso: 12, 16 nebo 20 kartiček ----------

    /** Na Lehké je úplně první hra malá (12). Jinak se nejdřív zeptá, jak velké pexeso. */
    private fun askPexeso() {
        val level = GameProgress.level(this)
        if (level == Puzzles.LEHKA && !Pexeso.playedOnce(this)) { startPexeso(12); return }
        mode = Mode.SIZE
        render()
        val s = Pexeso.sizes(level)
        speaker.say("Jak velké pexeso? ${s[0]}, ${s[1]}, nebo ${s[2]} kartiček?")
    }

    private fun sizeScreen(root: LinearLayout) {
        root.addView(Ui.text(this, "🃏 Jak velké pexeso?", 28f, bold = true, center = true))
        val last = Pexeso.lastSize(this)
        val sizes = Pexeso.sizes(GameProgress.level(this))
        for ((n, word) in sizes.zip(listOf("snadnější", "těžší", "nejtěžší"))) {
            val on = n == last
            val rec = Pexeso.record(this, GameProgress.level(this), n)
            root.addView(Ui.button(this, "$n kartiček\n$word" + if (rec > 0) "  ·  🏆 $rec pokusů" else "", if (on) Ui.ACCENT else Ui.CARD, if (on) Color.WHITE else Ui.ACCENT, sp = 26f) {
                startPexeso(n)
            }.apply { minHeight = dp(110) })
        }
    }

    private fun startPexeso(size: Int) {
        Pexeso.setLastSize(this, size)
        val pairs = Pexeso.symbols(GameProgress.level(this)).shuffled().take(size / 2)
        cards = (pairs + pairs).shuffled()
        open.clear(); found.clear(); tries = 0; busy = false; newRecord = false; pxSize = size
        mode = Mode.PEXESO
        shownMode = null
        render()
        speaker.say("Pexeso. Ťukněte na dvě kartičky. Když jsou stejné, zůstanou otočené.")
    }

    /**
     * Celé pexeso se vždy vejde na obrazovku bez posouvání: mřížka zabere všechno místo pod nadpisem
     * a obrázek na kartičce se zvětší podle velikosti kartičky (ne podle velikosti písma v telefonu).
     */
    private fun pexesoScreen() {
        if (shownMode == "pexeso" && cardViews.size == cards.size) { updatePexeso(); return }
        val cols = when { cards.size <= 12 -> 3; cards.size <= 24 -> 4; else -> 5 }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            setPadding(dp(12), dp(4), dp(12), dp(12))
        }
        val title = Ui.text(this, "🃏 Pexeso", 24f, bold = true, center = true)
        val status = Ui.text(this, "", 20f, center = true, color = Ui.MUTED)
        root.addView(title); root.addView(status)
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
        val views = mutableListOf<FitButton>()
        cards.indices.chunked(cols).forEach { rowIdx ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowIdx.forEach { i ->
                val c = FitButton(this, 0.6f).apply { setOnClickListener { flip(i) } }
                views += c
                row.addView(c, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            }
            grid.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        root.addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        val again = Ui.button(this, "Hrát znovu", sp = 24f) { askPexeso() }
        root.addView(again)
        cardViews = views; pxTitle = title; pxStatus = status; pxAgain = again
        setContentView(root)
        updatePexeso()
    }

    private fun updatePexeso() {
        val done = found.size == cards.size
        // U většího pexesa a po dohrání (kvůli „Hrát znovu“) nadpis uvolní místo, ať kartičky zůstanou velké
        pxTitle?.visibility = if (done || cards.size > 12) View.GONE else View.VISIBLE
        pxStatus?.apply {
            val rec = Pexeso.record(this@QuizActivity, GameProgress.level(this@QuizActivity), pxSize)
            text = when {
                done && newRecord -> "🎉 Hotovo za $tries pokusů.\n🏆 Nový rekord!"
                done -> "🎉 Hotovo za $tries pokusů.\n🏆 Rekord: $rec"
                else -> "Pokusů: $tries" + if (rec > 0) "  ·  🏆 rekord $rec" else ""
            }
            setTextColor(if (done) Ui.OK else Ui.MUTED)
            setTypeface(null, if (done) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        pxAgain?.visibility = if (done) View.VISIBLE else View.GONE
        cardViews.forEachIndexed { i, v ->
            val face = if (i in open || i in found) cards[i] else "❓"
            v.show(face, if (i in found) Ui.OK_SOFT else Ui.CARD)
            v.contentDescription = if (face == "❓") "Zakrytá kartička" else face
        }
    }

    private fun flip(i: Int) {
        if (busy || i in found || i in open || mode != Mode.PEXESO) return
        open += i
        if (open.size == 2) {
            tries++
            val (a, b) = open.toList()
            if (cards[a] == cards[b]) {
                found += open; open.clear()
                updatePexeso()
                if (found.size == cards.size) {
                    Pexeso.markPlayed(this)
                    val level = GameProgress.level(this)
                    val old = Pexeso.record(this, level, pxSize)
                    newRecord = old == 0 || tries < old
                    if (newRecord) Pexeso.setRecord(this, level, pxSize, tries)
                    updatePexeso()
                    speaker.say("Výborně! Všechno nalezeno za $tries pokusů." + when {
                        newRecord && old > 0 -> " To je nový rekord!"
                        !newRecord -> " Váš rekord je $old."
                        else -> ""
                    })
                } else speaker.say("Dvojice!")
            } else {
                busy = true
                updatePexeso()
                window.decorView.postDelayed({ open.clear(); busy = false; if (!isFinishing && mode == Mode.PEXESO) updatePexeso() }, 1300)
            }
        } else updatePexeso()
    }
}

/** Co si pexeso pamatuje: jestli už senior jednou dohrál a jakou velikost vybral naposledy. */
object Pexeso {
    /** Lehká: 10 dobře rozlišitelných obrázků (nejvíc 20 kartiček = 10 dvojic). */
    val SYMBOLS = listOf("🍎", "🌻", "🐱", "🚂", "☕", "🎈", "🐟", "🏠", "🌙", "🍇")

    /** Střední: podobná zvířátka (hlavičky), hůř se pamatují. Nejvíc 24 kartiček. */
    val ANIMALS = listOf("🐶", "🐱", "🐭", "🐹", "🐰", "🦊", "🐻", "🐼", "🐨", "🐯", "🦁", "🐮")

    /** Těžká: samé ovoce, hodně podobné barvy. Nejvíc 30 kartiček. */
    val FRUITS = listOf("🍎", "🍏", "🍐", "🍊", "🍋", "🍌", "🍉", "🍇", "🍓", "🍒", "🍑", "🥭", "🍍", "🥝", "🥥")

    fun symbols(level: Int) = when { level <= Puzzles.LEHKA -> SYMBOLS; level == Puzzles.STREDNI -> ANIMALS; else -> FRUITS }

    /** Nabízené velikosti podle obtížnosti Zábavy. */
    fun sizes(level: Int) = when { level <= Puzzles.LEHKA -> listOf(12, 16, 20); level == Puzzles.STREDNI -> listOf(16, 20, 24); else -> listOf(20, 24, 30) }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("hadanka", Context.MODE_PRIVATE)
    fun playedOnce(ctx: Context) = prefs(ctx).getBoolean("pexeso_dohrano", false)
    fun markPlayed(ctx: Context) = prefs(ctx).edit().putBoolean("pexeso_dohrano", true).apply()
    fun lastSize(ctx: Context) = prefs(ctx).getInt("pexeso_velikost", 16)
    fun setLastSize(ctx: Context, n: Int) = prefs(ctx).edit().putInt("pexeso_velikost", n).apply()

    /** Nejméně pokusů pro obtížnost a velikost (0 = ještě nedohráno). Staňa 12. 12.: „ať jsou tam rekordy“. */
    fun record(ctx: Context, level: Int, size: Int) = prefs(ctx).getInt("pexeso_rekord_${level}_$size", 0)
    fun setRecord(ctx: Context, level: Int, size: Int, tries: Int) = prefs(ctx).edit().putInt("pexeso_rekord_${level}_$size", tries).apply()
}
