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
}
