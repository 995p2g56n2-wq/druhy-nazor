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

    /** Směry jen „čitelné“: doprava, dolů, šikmo dolů doprava. Nikdy pozpátku. */
    private val WS_DIRS = listOf(0 to 1, 1 to 0, 1 to 1)

    /** Písmena na výplň, zhruba podle toho, jak často jsou v češtině. */
    private const val FILL = "AAAAEEEEIIOOOUUBCČDDHJKKLLMMNNNPPRRŘSSŠTTTVVYZŽÁÍÉ"

    data class WordSearch(val grid: List<CharArray>, val words: List<String>)

    fun wordSearch(seed: Long): WordSearch {
        val rnd = Random(seed)
        val pool = GameWords.CLUES.map { it.first }.filter { it.length in 4..7 }.shuffled(rnd)
        while (true) {
            val grid = List(WS_SIZE) { CharArray(WS_SIZE) { ' ' } }
            val placed = mutableListOf<String>()
            for (w in pool) {
                if (placed.size == WS_WORDS) break
                if (placed.any { it.contains(w) || w.contains(it) }) continue
                if (place(grid, w, rnd)) placed += w
            }
            if (placed.size < WS_WORDS) continue
            for (r in grid) for (c in r.indices) if (r[c] == ' ') r[c] = FILL[rnd.nextInt(FILL.length)]
            return WordSearch(grid, placed.sortedBy { it.length })
        }
    }

    private fun place(grid: List<CharArray>, w: String, rnd: Random): Boolean {
        repeat(150) {
            val (dr, dc) = WS_DIRS[rnd.nextInt(WS_DIRS.size)]
            val maxR = WS_SIZE - 1 - dr * (w.length - 1)
            val maxC = WS_SIZE - 1 - dc * (w.length - 1)
            if (maxR < 0 || maxC < 0) return@repeat
            val r0 = rnd.nextInt(maxR + 1)
            val c0 = rnd.nextInt(maxC + 1)
            val ok = w.indices.all { i -> grid[r0 + dr * i][c0 + dc * i].let { it == ' ' || it == w[i] } }
            if (ok) {
                w.indices.forEach { i -> grid[r0 + dr * i][c0 + dc * i] = w[i] }
                return true
            }
        }
        return false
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
    fun snap(r0: Int, c0: Int, dCols: Float, dRows: Float): List<Pair<Int, Int>> {
        val angle = Math.atan2(dRows.toDouble(), dCols.toDouble())
        val k = Math.floorMod(Math.round(angle / (Math.PI / 4)).toInt(), 8)
        val dc = Math.round(Math.cos(k * Math.PI / 4)).toInt()
        val dr = Math.round(Math.sin(k * Math.PI / 4)).toInt()
        val along = (dCols * dc + dRows * dr) / (if (dr != 0 && dc != 0) 2f else 1f)
        var n = maxOf(0, Math.round(along))
        while (n > 0 && (r0 + dr * n !in 0 until WS_SIZE || c0 + dc * n !in 0 until WS_SIZE)) n--
        return (0..n).map { r0 + dr * it to c0 + dc * it }
    }

    /** Které z hledaných slov je na této přímce (i když senior ťukl napřed na konec)? */
    fun wordAt(ws: WordSearch, cells: List<Pair<Int, Int>>, found: Set<String>): String? {
        val s = cells.joinToString("") { ws.grid[it.first][it.second].toString() }
        return ws.words.firstOrNull { it !in found && (it == s || it == s.reversed()) }
    }

    /** Kde slovo v mřížce leží (pro nápovědu a obarvení). */
    fun locate(ws: WordSearch, w: String): List<Pair<Int, Int>>? {
        for (r in 0 until WS_SIZE) for (c in 0 until WS_SIZE) for ((dr, dc) in WS_DIRS) {
            val cells = w.indices.map { r + dr * it to c + dc * it }
            if (cells.all { (rr, cc) -> rr in 0 until WS_SIZE && cc in 0 until WS_SIZE } &&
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
        if (level <= LEHKA) GameWords.CLUES
        else GameWords.CLUES.map { (w, c) -> w to (GameWords.HARD_CLUES[w] ?: c) } + GameWords.HARD_EXTRA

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
