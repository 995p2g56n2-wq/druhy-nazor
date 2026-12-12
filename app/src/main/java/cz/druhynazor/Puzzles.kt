package cz.druhynazor

import kotlin.random.Random

/**
 * Osmisměrka a Křížovka s tajenkou: zadání se vyrobí přímo v telefonu z vlastních českých slov (GameWords).
 * Žádný internet, žádné cizí zdroje. Stejný den = stejné zadání (seed z data), druhý den nové.
 */
object Puzzles {

    /** Den (yyyy-MM-dd) jako pořadové číslo dne × 100 + kolikáté zadání navíc ten den. */
    fun seed(day: String, extra: Int): Long = java.time.LocalDate.parse(day).toEpochDay() * 100 + extra

    // ---------- Osmisměrka ----------

    const val WS_SIZE = 8
    const val WS_WORDS = 6

    /** Směry slov. Lehká: jen doprava, dolů, šikmo dolů. Střední: i šikmo nahoru. Těžká: všech 8 směrů, i pozpátku. */
    private val DIRS_EASY = listOf(0 to 1, 1 to 0, 1 to 1)
    private val DIRS_MED = DIRS_EASY + listOf(-1 to 1)
    private val DIRS_ALL = listOf(0 to 1, 1 to 0, 1 to 1, -1 to 1, 0 to -1, -1 to 0, -1 to -1, 1 to -1)

    fun wsSize(level: Int) = when { level <= LEHKA -> 8; level == STREDNI -> 9; else -> 10 }
    fun wsWords(level: Int) = when { level <= LEHKA -> 6; level == STREDNI -> 8; else -> 10 }
    private fun wsDirs(level: Int) = when { level <= LEHKA -> DIRS_EASY; level == STREDNI -> DIRS_MED; else -> DIRS_ALL }

    /** Písmena na výplň, zhruba podle toho, jak často jsou v češtině. */
    private const val FILL = "AAAAEEEEIIOOOUUBCČDDHJKKLLMMNNNPPRRŘSSŠTTTVVYZŽÁÍÉ"

    data class WordSearch(
        val grid: List<CharArray>,
        val words: List<String>,
        val size: Int = WS_SIZE,
        val dirs: List<Pair<Int, Int>> = DIRS_EASY,
        /** Přísloví, které se složí ze zbylých písmen (prázdné = bez tajenky). */
        val tajenka: String = "",
        /** Políčka tajenky po řádcích zleva doprava. */
        val free: List<Pair<Int, Int>> = emptyList(),
        /** Kde které slovo leží (jak bylo vloženo). */
        val paths: Map<String, List<Pair<Int, Int>>> = emptyMap(),
    )

    /** Kolik slov nejvýš a kolik písmen má zbýt na tajenku (víc slov = kratší tajenka). */
    private fun wsMaxWords(level: Int) = wsWords(level) + 6
    private fun wsFree(level: Int) = when { level <= LEHKA -> 16..26; level == STREDNI -> 18..28; else -> 20..30 }

    /**
     * Slova se skládají do mřížky, dokud zbylých políček není přesně tolik, kolik písmen má některé
     * přísloví. To se pak napíše do zbylých políček (po řádcích), takže po nalezení všech slov se dá přečíst.
     */
    fun wordSearch(seed: Long, level: Int = LEHKA): WordSearch {
        val rnd = Random(seed + 1000L * (level - 1))
        val size = wsSize(level)
        val min = wsWords(level)
        val max = wsMaxWords(level)
        val freeRange = wsFree(level)
        val dirs = wsDirs(level)
        val pool = cluePool(level).map { it.first }.filter { it.length in 4..minOf(7, size) }.distinct()
        while (true) {
            val words = pool.shuffled(rnd)
            val grid = List(size) { CharArray(size) { ' ' } }
            val placed = mutableListOf<String>()
            val paths = mutableMapOf<String, List<Pair<Int, Int>>>()
            for (w in words) {
                if (placed.size == max) break
                if (placed.any { it.contains(w) || w.contains(it) || it.contains(w.reversed()) }) continue
                paths[w] = place(grid, w, rnd, dirs) ?: continue
                placed += w
                if (placed.size < min) continue
                val free = grid.indices.flatMap { r -> (0 until size).filter { grid[r][it] == ' ' }.map { r to it } }
                if (free.size !in freeRange) continue
                val phrases = OsmTajenky.BY_LENGTH[free.size] ?: continue
                // Den po dni se přísloví stejné délky střídají (neopakuje se hned zítra)
                val phrase = phrases[Math.floorMod(seed / 100 + seed % 100 * 7 + level * 3, phrases.size.toLong()).toInt()]
                val letters = OsmTajenky.letters(phrase)
                free.forEachIndexed { i, (r, c) -> grid[r][c] = letters[i] }
                return WordSearch(grid, placed.sortedBy { it.length }, size, dirs, phrase, free, paths)
            }
        }
    }

    private fun range(step: Int, len: Int, size: Int): IntRange =
        if (step >= 0) 0..(size - 1 - step * (len - 1)) else (len - 1) until size

    private fun place(grid: List<CharArray>, w: String, rnd: Random, dirs: List<Pair<Int, Int>>): List<Pair<Int, Int>>? {
        val size = grid.size
        repeat(200) {
            val (dr, dc) = dirs[rnd.nextInt(dirs.size)]
            val rr = range(dr, w.length, size)
            val cr = range(dc, w.length, size)
            if (rr.isEmpty() || cr.isEmpty()) return@repeat
            val r0 = rr.first + rnd.nextInt(rr.last - rr.first + 1)
            val c0 = cr.first + rnd.nextInt(cr.last - cr.first + 1)
            val ok = w.indices.all { i -> grid[r0 + dr * i][c0 + dc * i].let { it == ' ' || it == w[i] } }
            if (ok) {
                w.indices.forEach { i -> grid[r0 + dr * i][c0 + dc * i] = w[i] }
                return w.indices.map { i -> r0 + dr * i to c0 + dc * i }
            }
        }
        return null
    }

    /**
     * Políčka mezi dvěma ťuknutími (v jakémkoli z 8 směrů), nebo null, když neleží na jedné přímce.
     * Pořadí ťuknutí nevadí: vrací se od prvního k poslednímu.
     */
    fun line(r1: Int, c1: Int, r2: Int, c2: Int): List<Pair<Int, Int>>? {
        val dr = r2 - r1; val dc = c2 - c1
        if (dr != 0 && dc != 0 && kotlin.math.abs(dr) != kotlin.math.abs(dc)) return null
        val n = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc))
        val sr = Integer.signum(dr); val sc = Integer.signum(dc)
        return (0..n).map { r1 + sr * it to c1 + sc * it }
    }

    /**
     * Přejetí prstem: z políčka, kde prst začal, a posunu prstu (v políčkách, může být nepřesný)
     * vybere nejbližší z 8 směrů a délku. Senior nemusí táhnout přesně, šikmo stačí „zhruba šikmo“.
     */
    fun snap(r0: Int, c0: Int, dCols: Float, dRows: Float, size: Int = WS_SIZE): List<Pair<Int, Int>> {
        val angle = Math.atan2(dRows.toDouble(), dCols.toDouble())
        val k = Math.floorMod(Math.round(angle / (Math.PI / 4)).toInt(), 8)
        val dc = Math.round(Math.cos(k * Math.PI / 4)).toInt()
        val dr = Math.round(Math.sin(k * Math.PI / 4)).toInt()
        val along = (dCols * dc + dRows * dr) / (if (dr != 0 && dc != 0) 2f else 1f)
        var n = maxOf(0, Math.round(along))
        while (n > 0 && (r0 + dr * n !in 0 until size || c0 + dc * n !in 0 until size)) n--
        return (0..n).map { r0 + dr * it to c0 + dc * it }
    }

    /** Které z hledaných slov je na této přímce (i když senior ťukl napřed na konec)? */
    fun wordAt(ws: WordSearch, cells: List<Pair<Int, Int>>, found: Set<String>): String? {
        val s = cells.joinToString("") { ws.grid[it.first][it.second].toString() }
        return ws.words.firstOrNull { it !in found && (it == s || it == s.reversed()) }
    }

    /** Kde slovo v mřížce leží (pro nápovědu a obarvení). */
    fun locate(ws: WordSearch, w: String): List<Pair<Int, Int>>? {
        ws.paths[w]?.let { return it }
        val n = ws.size
        for (r in 0 until n) for (c in 0 until n) for ((dr, dc) in ws.dirs) {
            val cells = w.indices.map { r + dr * it to c + dc * it }
            if (cells.all { (rr, cc) -> rr in 0 until n && cc in 0 until n } &&
                cells.withIndex().all { (i, p) -> ws.grid[p.first][p.second] == w[i] }) return cells
        }
        return null
    }

    // ---------- Křížovka s tajenkou ----------

    /** Sloupec tajenky a šířka křížovky: vlevo i vpravo od tajenky nejvýš 4 písmena (9 políček, vejde se). */
    const val CW_COL = 4
    const val CW_WIDTH = 9

    /** Jeden řádek: slovo, nápověda a kolikáté písmeno slova je v tajence. */
    data class Row(val word: String, val clue: String, val pos: Int) {
        val start get() = CW_COL - pos
    }

    data class Crossword(val tajenka: String, val rows: List<Row>)

    /** Obtížnost křížovky (přání Staňi 7. 12.: „není to pro malé děcka“). */
    const val LEHKA = 1
    const val STREDNI = 2
    const val TEZKA = 3

    /** Slova s nápovědami podle obtížnosti: Lehká = jednoduché popisy, Střední a Těžká = těžší nápovědy a další slova. */
    fun cluePool(level: Int): List<Pair<String, String>> =
        // Staňa 12. 12. („primitivní“): Lehká = dřívější Střední, Střední a Těžká = legendy jako pro luštitele
        if (level <= LEHKA) GameWords.CLUES.map { (w, c) -> w to (GameWords.HARD_CLUES[w] ?: c) }
        else (GameWords.CLUES + GameWords.HARD_EXTRA).map { (w, c) -> w to (GameWords.CRYPTIC_CLUES[w] ?: c) }

    /** Kolik písmen je na výběr: u Těžké víc, ať se nedá hádat. */
    fun keyCount(level: Int) = if (level >= TEZKA) 12 else 8

    fun crossword(seed: Long, level: Int = LEHKA): Crossword {
        val rnd = Random(seed * 3 + level)
        val tajenky = if (level >= TEZKA) GameWords.TAJENKY_LONG + GameWords.TAJENKY.filter { it.length >= 6 } else GameWords.TAJENKY
        val list = tajenky.shuffled(Random(7L + level)) // pevné zamíchané pořadí tajenek
        // Každý den další tajenka v pořadí (opakují se až po projití všech), zadání navíc berou další v řadě
        var k = Math.floorMod(seed / 100 + seed % 100, list.size.toLong()).toInt()
        repeat(list.size) {
            val t = list[k]
            build(t, rnd, cluePool(level))?.let { return Crossword(t, it) }
            k = (k + 1) % list.size
        }
        error("Žádná tajenka nejde postavit")
    }

    private fun build(t: String, rnd: Random, pool: List<Pair<String, String>>): List<Row>? {
        val used = mutableSetOf<String>()
        val rows = mutableListOf<Row>()
        fun rec(i: Int): Boolean {
            if (i == t.length) return true
            val cands = pool.flatMap { (w, c) ->
                if (w == t || w in used || w.length !in 3..7) emptyList<Row>()
                else w.indices.filter { p -> w[p] == t[i] && p <= CW_COL && w.length - 1 - p <= CW_WIDTH - 1 - CW_COL }
                    .map { p -> Row(w, c, p) }
            }.shuffled(rnd)
            for (r in cands.take(30)) {
                used += r.word; rows += r
                if (rec(i + 1)) return true
                used -= r.word; rows.removeAt(rows.size - 1)
            }
            return false
        }
        return if (rec(0)) rows.toList() else null
    }

    /** Písmena na tlačítka: všechna písmena slova a pár dalších, dohromady [count], zamíchaná. */
    fun keys(word: String, rnd: Random, count: Int = 8): List<Char> {
        val need = word.toSet().toMutableList()
        val extra = FILL.toSet().filter { it !in need }.shuffled(rnd)
        val all = (need + extra.take(maxOf(0, count - need.size))).take(maxOf(count, need.size))
        return all.shuffled(rnd)
    }
}
