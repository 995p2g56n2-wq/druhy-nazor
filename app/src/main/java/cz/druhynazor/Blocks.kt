package cz.druhynazor

import kotlin.random.Random

/**
 * Padající kostky: vlastní hra na skládání plných řad (přání Staňi 12. 12.). Pomalá, velká políčka,
 * vlastní sada dílků podle obtížnosti: Lehká malé dílky (1 až 3 kostky), Střední i čtyřky,
 * Těžká všechny čtyřky a k tomu pár pětek. Logika je bez Androidu, ať jde otestovat.
 */
class Blocks(val level: Int, seed: Long = System.nanoTime(), val w: Int = 8, val h: Int = 12) {

    companion object {
        private fun s(vararg rows: String): List<Pair<Int, Int>> =
            rows.flatMapIndexed { y, r -> r.mapIndexedNotNull { x, ch -> if (ch == '#') x to y else null } }

        private val ONE = s("#")
        private val TWO = s("##")
        private val THREE = s("###")
        private val CORNER = s("##", "#.")
        private val LINE4 = s("####")
        private val SQUARE = s("##", "##")
        private val TEE = s("###", ".#.")
        private val ELL = s("###", "#..")
        private val JAY = s("###", "..#")
        private val ESS = s(".##", "##.")
        private val ZED = s("##.", ".##")
        private val PLUS = s(".#.", "###", ".#.")
        private val CUP = s("#.#", "###")
        private val BIGCORNER = s("###", "#..", "#..")

        /** Dílky podle obtížnosti. */
        fun shapes(level: Int): List<List<Pair<Int, Int>>> = when {
            level <= Puzzles.LEHKA -> listOf(ONE, TWO, THREE, CORNER, SQUARE)
            level == Puzzles.STREDNI -> listOf(THREE, CORNER, LINE4, SQUARE, TEE, ELL, JAY)
            else -> listOf(LINE4, SQUARE, TEE, ELL, JAY, ESS, ZED, PLUS, CUP, BIGCORNER)
        }

        /** Jak rychle kostka padá (ms na jedno políčko) na začátku hry. */
        fun startDelay(level: Int) = when { level <= Puzzles.LEHKA -> 1100L; level == Puzzles.STREDNI -> 850L; else -> 650L }

        /** Body za naráz složené řady: 1 = 100, 2 = 400, 3 = 900, 4 = 1600. */
        fun rowPoints(n: Int) = 100 * n * n

        fun normalize(cells: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
            val mx = cells.minOf { it.first }; val my = cells.minOf { it.second }
            return cells.map { (x, y) -> x - mx to y - my }.sortedWith(compareBy({ it.second }, { it.first }))
        }

        fun rotate(cells: List<Pair<Int, Int>>): List<Pair<Int, Int>> = normalize(cells.map { (x, y) -> -y to x })
    }

    private val rnd = Random(seed)
    private val pool = shapes(level)

    /** 0 = prázdné, jinak číslo barvy + 1. */
    val grid = IntArray(w * h)

    class Piece(val cells: List<Pair<Int, Int>>, val color: Int, val x: Int, val y: Int) {
        fun at() = cells.map { (cx, cy) -> x + cx to y + cy }
        fun moved(dx: Int, dy: Int) = Piece(cells, color, x + dx, y + dy)
    }

    var piece: Piece? = null; private set
    var next: Piece = newPiece(); private set
    var score = 0; private set
    var rows = 0; private set
    var over = false; private set
    /** Plné řady, které se právě mažou (bliknou a pak zmizí přes [finishClear]). */
    var clearing: List<Int> = emptyList(); private set

    init { spawn() }

    private fun newPiece(): Piece {
        val i = rnd.nextInt(pool.size)
        var cells = normalize(pool[i])
        repeat(rnd.nextInt(4)) { cells = rotate(cells) }
        return Piece(cells, i, 0, 0)
    }

    private fun spawn() {
        val n = next
        next = newPiece()
        val pw = n.cells.maxOf { it.first } + 1
        val p = Piece(n.cells, n.color, (w - pw) / 2, 0)
        if (!fits(p)) { over = true; piece = null; return }
        piece = p
    }

    fun fits(p: Piece) = p.at().all { (x, y) -> x in 0 until w && y in 0 until h && grid[y * w + x] == 0 }

    private val busy get() = over || clearing.isNotEmpty() || piece == null

    fun move(dx: Int): Boolean {
        if (busy) return false
        val m = piece!!.moved(dx, 0)
        return if (fits(m)) { piece = m; true } else false
    }

    /** Otočení s malým posunem od stěny, když se otočený dílek nevejde. */
    fun rotate(): Boolean {
        if (busy) return false
        val p = piece!!
        val r = rotate(p.cells)
        for (dx in listOf(0, -1, 1, -2, 2)) {
            val c = Piece(r, p.color, p.x + dx, p.y)
            if (fits(c)) { piece = c; return true }
        }
        return false
    }

    /** Kam by dílek dopadl (obrys pro nápovědu). */
    fun ghost(): Piece? {
        var p = piece ?: return null
        while (fits(p.moved(0, 1))) p = p.moved(0, 1)
        return p
    }

    /** Jeden krok dolů. Když už nejde, dílek se položí. Vrátí true, když se dílek položil. */
    fun tick(): Boolean {
        if (busy) return false
        val m = piece!!.moved(0, 1)
        if (fits(m)) { piece = m; return false }
        lock(); return true
    }

    /** Shodit dílek rovnou dolů. */
    fun drop() {
        if (busy) return
        val g = ghost()!!
        score += 2 * (g.y - piece!!.y)
        piece = g
        lock()
    }

    private fun lock() {
        val p = piece ?: return
        for ((x, y) in p.at()) grid[y * w + x] = p.color + 1
        piece = null
        clearing = (0 until h).filter { y -> (0 until w).all { grid[y * w + it] != 0 } }
        if (clearing.isEmpty()) spawn()
    }

    /** Po bliknutí: smazat plné řady, zbytek spadne dolů, a přijde další dílek. */
    fun finishClear() {
        if (clearing.isEmpty()) return
        val keep = (0 until h).filter { it !in clearing }
        val old = grid.copyOf()
        grid.fill(0)
        keep.reversed().forEachIndexed { i, y ->
            val ny = h - 1 - i
            for (x in 0 until w) grid[ny * w + x] = old[y * w + x]
        }
        score += rowPoints(clearing.size)
        rows += clearing.size
        clearing = emptyList()
        spawn()
    }

    /** Rychlost: každých 8 řad o kousek rychlejší, ale nikdy zběsile. */
    fun delay(): Long = maxOf(300L, (startDelay(level) * Math.pow(0.9, (rows / 8).toDouble())).toLong())
}
