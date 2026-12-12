package cz.druhynazor

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button

/**
 * Tlačítko (kartička pexesa, písmeno v osmisměrce nebo křížovce), jehož znak se zvětší podle místa,
 * které tlačítko dostalo. Nezávisí na velikosti písma v telefonu, takže se hra vždy vejde.
 */
class FitButton(ctx: Context, private val factor: Float = 0.6f) : Button(ctx) {
    private var shownBg: Int? = null
    private var shownFg: Int? = null
    init {
        isAllCaps = false
        gravity = Gravity.CENTER
        setPadding(0, 0, 0, 0)
        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
        includeFontPadding = false
        stateListAnimator = null
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        setTextColor(Ui.INK)
    }

    /** Změní jen to, co se opravdu změnilo (nic nebliká). */
    fun show(face: String, bg: Int, fg: Int = Ui.INK, stroke: Int? = Ui.ACCENT, radiusDp: Int = 14) {
        if (text.toString() != face) text = face
        if (shownBg != bg) { shownBg = bg; background = Ui.rounded(bg, radiusDp, context, stroke) }
        if (shownFg != fg) { shownFg = fg; setTextColor(fg) }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, minOf(w, h) * factor)
    }
}

/** Co si Osmisměrka a Křížovka pamatují (jen v telefonu, nikam se neposílá). */
object GameProgress {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("hry", Context.MODE_PRIVATE)

    /** Kolikáté zadání navíc dnes (0 = to dnešní). */
    fun extra(ctx: Context, game: String): Int = prefs(ctx).let {
        if (it.getString("${game}_den", "") == Quiz.today()) it.getInt("${game}_navic", 0) else 0
    }

    /** Uložený stav dnešní hry (prázdný, když je nový den nebo nové zadání). */
    fun state(ctx: Context, game: String): String = prefs(ctx).let {
        if (it.getString("${game}_den", "") == Quiz.today()) it.getString("${game}_stav", "") ?: "" else ""
    }

    fun save(ctx: Context, game: String, state: String) {
        val p = prefs(ctx)
        val today = Quiz.today()
        val e = if (p.getString("${game}_den", "") == today) p.getInt("${game}_navic", 0) else 0
        p.edit().putString("${game}_den", today).putInt("${game}_navic", e).putString("${game}_stav", state).apply()
    }

    fun setDone(ctx: Context, game: String) {
        prefs(ctx).edit().putString("${game}_hotovo", Quiz.today()).apply()
    }

    /** Dnešní zadání je hotové (stačí to první, zadání navíc se nepočítají). */
    fun doneToday(ctx: Context, game: String) = prefs(ctx).getString("${game}_hotovo", "") == Quiz.today()

    fun nextExtra(ctx: Context, game: String) {
        val p = prefs(ctx)
        p.edit().putString("${game}_den", Quiz.today()).putInt("${game}_navic", extra(ctx, game) + 1)
            .putString("${game}_stav", "").apply()
    }

    const val OSM = "osm"
    const val KRIZ = "kriz"

    /**
     * Jedna obtížnost pro celou Zábavu (Hádanka, Křížovka, Osmisměrka, Pexeso). Výchozí Střední:
     * Staňa 7. a 12. 12. „je to pro malé děcka, ať je to pro dospělé“. Dřívější volba u křížovky se převezme.
     */
    fun level(ctx: Context): Int = prefs(ctx).let { it.getInt("uroven", it.getInt("kriz_uroven", Puzzles.STREDNI)) }
    fun setLevel(ctx: Context, level: Int) = prefs(ctx).edit().putInt("uroven", level).apply()
    fun krizLevel(ctx: Context) = level(ctx)
    fun setKrizLevel(ctx: Context, level: Int) = setLevel(ctx, level)
    val LEVEL_NAMES = listOf(Puzzles.LEHKA to "Lehká", Puzzles.STREDNI to "Střední", Puzzles.TEZKA to "Těžká")

    /** Osmisměrka má dnešní stav pro každou obtížnost zvlášť. */
    fun osmGame(level: Int) = if (level == Puzzles.LEHKA) OSM else "$OSM$level"
    fun osmDoneToday(ctx: Context) = (Puzzles.LEHKA..Puzzles.TEZKA).any { doneToday(ctx, osmGame(it)) }

    /** Každá obtížnost má svůj dnešní stav (přepnutím se nic neztratí). */
    fun krizGame(level: Int) = if (level == Puzzles.LEHKA) KRIZ else "$KRIZ$level"

    /** Dnes vyluštěná křížovka v jakékoli obtížnosti. */
    fun krizDoneToday(ctx: Context) = (Puzzles.LEHKA..Puzzles.TEZKA).any { doneToday(ctx, krizGame(it)) }

    // ---------- Body a série dnů (osmisměrka) ----------

    /** Body za jedno slovo: 10 / 20 / 30 podle obtížnosti, s nápovědou polovina. */
    fun wordPoints(level: Int, hinted: Boolean) = 10 * level / (if (hinted) 2 else 1)

    /** Bonus za celou osmisměrku (odkrytá tajenka). */
    fun bonusPoints(level: Int) = 25 * level

    fun points(ctx: Context): Int = prefs(ctx).getInt("body", 0)
    fun addPoints(ctx: Context, n: Int) = prefs(ctx).edit().putInt("body", points(ctx) + n).apply()

    /** Kolik dní v řadě je osmisměrka hotová (0, když včera ani dnes nebyla). */
    fun streak(ctx: Context): Int {
        val p = prefs(ctx)
        val last = p.getString("serie_den", "") ?: ""
        val today = java.time.LocalDate.parse(Quiz.today())
        return if (last == today.toString() || last == today.minusDays(1).toString()) p.getInt("serie", 0) else 0
    }

    fun bestStreak(ctx: Context): Int = prefs(ctx).getInt("serie_rekord", 0)

    /** Zapíše dnešní hotovou osmisměrku do série. Vrátí novou délku série. */
    fun markStreak(ctx: Context): Int {
        val p = prefs(ctx)
        val today = java.time.LocalDate.parse(Quiz.today())
        val last = p.getString("serie_den", "") ?: ""
        if (last == today.toString()) return p.getInt("serie", 1)
        val n = if (last == today.minusDays(1).toString()) p.getInt("serie", 0) + 1 else 1
        p.edit().putString("serie_den", today.toString()).putInt("serie", n)
            .putInt("serie_rekord", maxOf(n, bestStreak(ctx))).apply()
        return n
    }

    /** Pochvala podle série (3, 7, 14, 30, 100 dní). */
    fun streakPraise(n: Int): String? = when (n) {
        3 -> "Tři dny v řadě, jen tak dál!"
        7 -> "Celý týden v řadě! Skvělá práce."
        14 -> "Dva týdny v řadě! To je výdrž."
        30 -> "Celý měsíc v řadě! Klobouk dolů."
        100 -> "Sto dní v řadě! Jste mistr osmisměrek."
        else -> if (n > 30 && n % 30 == 0) "$n dní v řadě! Úžasné." else null
    }

    fun days(n: Int) = when (n) { 1 -> "1 den"; in 2..4 -> "$n dny"; else -> "$n dní" }
}
