package cz.druhynazor

import kotlin.random.Random

/**
 * Tři v řadě: vlastní hra (přání Staňi 12. 12.). Prohozením dvou sousedních kamínků senior skládá
 * tři a víc stejných do řady. Za čtyři v řadě vznikne „šipka“ (smaže celou řadu nebo sloupec),
 * za tvar L nebo T „bomba“ (smaže okolí), za pět v řadě „duha“ (smaže všechny kamínky jedné barvy).
 * Dvě speciality prohozené spolu udělají ještě větší efekt. Překážky: led pod kamínky a kameny.
 * Každá úroveň má jeden cíl a omezený počet tahů. Logika je bez Androidu, ať jde otestovat.
 */
class Match3(val lv: Level, seed: Long = System.nanoTime()) {

    enum class Goal { SCORE, COLLECT, ICE, STONES }

    data class Level(
        val number: Int,
        val difficulty: Int,
        val colors: Int,
        val moves: Int,
        val goal: Goal,
        /** Body (SCORE) nebo počet kamínků (COLLECT). U ledu a kamenů se nepoužije. */
        val target: Int,
        val collectColor: Int = 0,
        val ice: Map<Int, Int> = emptyMap(),
        val stones: Map<Int, Int> = emptyMap(),
        val w: Int = 7,
        val h: Int = 7,
    )

    /** Stav desky pro kreslení (kopie, nic se v ní nemění). */
    class Snap(val col: IntArray, val sp: IntArray, val ice: IntArray, val stone: IntArray)

    /**
     * Jeden krok po tahu: co zmizí (pro animaci), jak to pak vypadá a o kolik řádků který kamínek spadl.
     * [blasts] jsou středy výbuchů speciálů (pro efekt).
     */
    class Step(val before: Snap, val cleared: Set<Int>, val after: Snap, val falls: IntArray, val combo: Int)

    class MoveResult(val steps: List<Step>, val shuffled: Boolean)

    companion object {
        const val NONE = 0
        const val ROW = 1
        const val COL = 2
        const val BOMB = 3
        const val RAINBOW = 4
        /** Barva duhy (nepočítá se do žádné trojice). */
        const val RB = 99
        const val EMPTY = -1

        /**
         * Úroveň [n] (od 1) pro obtížnost. Cíle se střídají, čísla rostou pomalu.
         * Lehká: 4 barvy a víc tahů, Střední 5 barev, Těžká 6 barev, méně tahů a víc překážek.
         */
        fun level(n: Int, difficulty: Int): Level {
            val colors = when { difficulty <= Puzzles.LEHKA -> 4; difficulty == Puzzles.STREDNI -> 5; else -> 6 }
            val baseMoves = when { difficulty <= Puzzles.LEHKA -> 26; difficulty == Puzzles.STREDNI -> 23; else -> 21 }
            val moves = baseMoves - minOf(4, (n - 1) / 6)
            val r = Random(n * 31L + difficulty)
            val kinds = listOf(Goal.SCORE, Goal.COLLECT, Goal.ICE, Goal.COLLECT, Goal.STONES, Goal.ICE)
            val goal = if (n == 1) Goal.SCORE else kinds[(n - 2) % kinds.size]
            val grow = minOf(n, 40)
            val w = 7; val h = 7
            return when (goal) {
                Goal.SCORE -> Level(n, difficulty, colors, moves, goal,
                    target = (moves * (40 + difficulty * 8 + grow * 2) / 50) * 50)
                Goal.COLLECT -> Level(n, difficulty, colors, moves, goal,
                    target = moves * (12 + grow / 4) / 10, collectColor = r.nextInt(colors))
                Goal.ICE -> {
                    val count = if (difficulty >= Puzzles.TEZKA) minOf(14, 6 + grow / 3) else minOf(16, 6 + grow / 3 + difficulty)
                    val cells = icePattern(r, w, h, count)
                    val thick = if (difficulty >= Puzzles.TEZKA && n > 20 || difficulty == Puzzles.STREDNI && n > 12) 2 else 1
                    Level(n, difficulty, colors, moves, goal, 0, ice = cells.associateWith { if (r.nextInt(4) == 0) thick else 1 })
                }
                Goal.STONES -> {
                    val count = minOf(10, 3 + grow / 5 + difficulty)
                    val cells = icePattern(r, w, h, count).filter { it / w >= 2 } // kameny ne v horních dvou řádcích
                    val hp = if (difficulty >= Puzzles.TEZKA && n > 15) 2 else 1
                    Level(n, difficulty, colors, moves, goal, 0, stones = cells.associateWith { hp })
                }
            }
        }

        /** Souměrný vzor políček (zleva doprava stejný), ať to vypadá uspořádaně. */
        private fun icePattern(r: Random, w: Int, h: Int, count: Int): Set<Int> {
            val out = mutableSetOf<Int>()
            var guard = 0
            while (out.size < count && guard++ < 500) {
                val y = r.nextInt(h); val x = r.nextInt((w + 1) / 2)
                out += y * w + x; out += y * w + (w - 1 - x)
            }
            return out
        }
    }

    val w = lv.w
    val h = lv.h
    private val n = w * h
    private val rnd = Random(seed)

    val col = IntArray(n) { EMPTY }
    val sp = IntArray(n)
    val ice = IntArray(n)
    val stone = IntArray(n)

    var movesLeft = lv.moves; private set
    var score = 0; private set
    val collected = IntArray(8)

    init {
        for ((i, v) in lv.ice) ice[i] = v
        for ((i, v) in lv.stones) stone[i] = v
        for (i in 0 until n) if (stone[i] == 0) col[i] = freshColor(i)
        if (!hasMove()) shuffle()
    }

    /** Kopie hry (pro zkoušky a pro počítačového hráče v testech). */
    fun copy(seed: Long): Match3 = Match3(lv, seed).also {
        col.copyInto(it.col); sp.copyInto(it.sp); ice.copyInto(it.ice); stone.copyInto(it.stone)
        collected.copyInto(it.collected); it.movesLeft = movesLeft; it.score = score
    }

    fun snap() = Snap(col.copyOf(), sp.copyOf(), ice.copyOf(), stone.copyOf())

    private fun freshColor(i: Int): Int {
        val x = i % w; val y = i / w
        val bad = mutableSetOf<Int>()
        if (x >= 2 && col[i - 1] == col[i - 2]) bad += col[i - 1]
        if (y >= 2 && col[i - w] == col[i - 2 * w]) bad += col[i - w]
        val ok = (0 until lv.colors).filter { it !in bad }
        return ok[rnd.nextInt(ok.size)]
    }

    fun isPiece(i: Int) = i in 0 until n && stone[i] == 0 && col[i] != EMPTY

    fun adjacent(a: Int, b: Int) = (a / w == b / w && kotlin.math.abs(a - b) == 1) || kotlin.math.abs(a - b) == w

    // ---------- Cíl ----------

    fun progress(): Int = when (lv.goal) {
        Goal.SCORE -> score
        Goal.COLLECT -> collected[lv.collectColor]
        Goal.ICE -> lv.ice.size - ice.count { it > 0 }
        Goal.STONES -> lv.stones.size - stone.count { it > 0 }
    }

    fun goalTotal(): Int = when (lv.goal) {
        Goal.SCORE, Goal.COLLECT -> lv.target
        Goal.ICE -> lv.ice.size
        Goal.STONES -> lv.stones.size
    }

    fun won() = progress() >= goalTotal()
    fun lost() = !won() && movesLeft <= 0

    /** Hvězdičky po výhře: podle toho, kolik tahů zbylo. */
    fun stars(): Int = when {
        !won() -> 0
        movesLeft * 10 >= lv.moves * 3 -> 3
        movesLeft * 10 >= lv.moves -> 2
        else -> 1
    }

    // ---------- Tah ----------

    private fun swapCells(a: Int, b: Int) {
        col[a] = col[b].also { col[b] = col[a] }
        sp[a] = sp[b].also { sp[b] = sp[a] }
    }

    /** Délka stejné barvy přes políčko i vodorovně a svisle. */
    private fun runAt(i: Int): Boolean {
        val c = col[i]
        if (c < 0 || c == RB || stone[i] > 0) return false
        val x = i % w; val y = i / w
        var l = x; while (l > 0 && same(i - (x - l) - 1, c)) l--
        var r = x; while (r < w - 1 && same(y * w + r + 1, c)) r++
        if (r - l + 1 >= 3) return true
        var u = y; while (u > 0 && same((u - 1) * w + x, c)) u--
        var d = y; while (d < h - 1 && same((d + 1) * w + x, c)) d++
        return d - u + 1 >= 3
    }

    private fun same(i: Int, c: Int) = stone[i] == 0 && col[i] == c

    private fun special(i: Int) = sp[i] != NONE

    /** Prohození, které něco udělá (trojice, duha nebo dvě speciality). */
    fun wouldWork(a: Int, b: Int): Boolean {
        if (!isPiece(a) || !isPiece(b) || !adjacent(a, b)) return false
        if (sp[a] == RAINBOW || sp[b] == RAINBOW) return true
        if (special(a) && special(b)) return true
        swapCells(a, b)
        val ok = runAt(a) || runAt(b)
        swapCells(a, b)
        return ok
    }

    /** Nějaký tah, který funguje (pro nápovědu), nebo null. */
    fun hint(): Pair<Int, Int>? {
        for (i in 0 until n) {
            if (i % w < w - 1 && wouldWork(i, i + 1)) return i to i + 1
            if (i / w < h - 1 && wouldWork(i, i + w)) return i to i + w
        }
        return null
    }

    fun hasMove() = hint() != null

    /** Tah seniora. null = takové prohození nic nedělá (kamínky se vrátí). */
    fun swap(a: Int, b: Int): MoveResult? {
        if (movesLeft <= 0 || won() || !wouldWork(a, b)) return null
        movesLeft--
        val steps = mutableListOf<Step>()
        swapCells(a, b)
        var combo = 1
        // Dvě speciality nebo duha: velký efekt hned
        val sa = sp[a]; val sb = sp[b]
        if (sa == RAINBOW || sb == RAINBOW || (sa != NONE && sb != NONE)) {
            val blast = comboBlast(a, b)
            steps += resolve(blast, emptyMap(), combo++, preTriggered = setOf(a, b))
        }
        // Trojice a padání, dokud něco mizí
        var moved = setOf(a, b)
        while (true) {
            val groups = groups()
            if (groups.isEmpty()) break
            val clear = mutableSetOf<Int>()
            val create = mutableMapOf<Int, Pair<Int, Int>>()
            for (g in groups) {
                clear += g.cells
                val kind = when {
                    g.maxLen >= 5 -> RAINBOW
                    g.horizontal && g.vertical -> BOMB
                    g.maxLen == 4 -> if (g.longestHorizontal) ROW else COL
                    else -> NONE
                }
                if (kind != NONE) {
                    val at = g.cells.firstOrNull { it in moved } ?: g.center
                    create[at] = kind to (if (kind == RAINBOW) RB else g.color)
                }
            }
            steps += resolve(clear, create, combo++)
            moved = emptySet()
        }
        var shuffled = false
        if (!won() && movesLeft > 0 && !hasMove()) { shuffle(); shuffled = true }
        return MoveResult(steps, shuffled)
    }

    private class Group(val cells: Set<Int>, val color: Int, val horizontal: Boolean, val vertical: Boolean,
                        val maxLen: Int, val longestHorizontal: Boolean, val center: Int)

    private fun groups(): List<Group> {
        data class Run(val cells: List<Int>, val horizontal: Boolean)
        val runs = mutableListOf<Run>()
        for (y in 0 until h) {
            var x = 0
            while (x < w) {
                val c = col[y * w + x]
                var e = x
                while (e + 1 < w && c >= 0 && c != RB && same(y * w + e + 1, c) && stone[y * w + x] == 0) e++
                if (c >= 0 && c != RB && stone[y * w + x] == 0 && e - x + 1 >= 3) runs += Run((x..e).map { y * w + it }, true)
                x = e + 1
            }
        }
        for (x in 0 until w) {
            var y = 0
            while (y < h) {
                val c = col[y * w + x]
                var e = y
                while (e + 1 < h && c >= 0 && c != RB && same((e + 1) * w + x, c) && stone[y * w + x] == 0) e++
                if (c >= 0 && c != RB && stone[y * w + x] == 0 && e - y + 1 >= 3) runs += Run((y..e).map { it * w + x }, false)
                y = e + 1
            }
        }
        // Spojit běhy, které sdílejí políčko (tvar L nebo T)
        val parent = IntArray(runs.size) { it }
        fun find(i: Int): Int { var k = i; while (parent[k] != k) k = parent[k]; return k }
        for (i in runs.indices) for (j in i + 1 until runs.size)
            if (runs[i].cells.any { it in runs[j].cells }) parent[find(i)] = find(j)
        return runs.indices.groupBy { find(it) }.values.map { ids ->
            val rs = ids.map { runs[it] }
            val longest = rs.maxBy { it.cells.size }
            Group(rs.flatMap { it.cells }.toSet(), col[rs[0].cells[0]], rs.any { it.horizontal }, rs.any { !it.horizontal },
                longest.cells.size, longest.horizontal, longest.cells[longest.cells.size / 2])
        }
    }

    /** Co smaže prohození dvou specialit, nebo duhy s čímkoli. */
    private fun comboBlast(a: Int, b: Int): Set<Int> {
        val sa = sp[a]; val sb = sp[b]
        val out = mutableSetOf(a, b)
        if (sa == RAINBOW && sb == RAINBOW) return (0 until n).toSet()
        if (sa == RAINBOW || sb == RAINBOW) {
            val other = if (sa == RAINBOW) b else a
            val c = col[other]; val s = sp[other]
            for (i in 0 until n) if (isPiece(i) && col[i] == c) {
                // Duha + šipka/bomba: všechny kamínky té barvy se promění ve speciality a vybuchnou
                if (s == ROW || s == COL) sp[i] = if (rnd.nextBoolean()) ROW else COL
                else if (s == BOMB) sp[i] = BOMB
                out += i
            }
            sp[a] = NONE; sp[b] = NONE
            out += a; out += b
            if (s != NONE) { sp[other] = NONE }
            return out
        }
        val x = b % w; val y = b / w
        fun rows(r: IntRange) = r.filter { it in 0 until h }.flatMap { yy -> (0 until w).map { yy * w + it } }
        fun cols(r: IntRange) = r.filter { it in 0 until w }.flatMap { xx -> (0 until h).map { it * w + xx } }
        fun square(rad: Int) = (y - rad..y + rad).filter { it in 0 until h }.flatMap { yy -> (x - rad..x + rad).filter { it in 0 until w }.map { yy * w + it } }
        val lines = setOf(ROW, COL)
        when {
            sa in lines && sb in lines -> { out += rows(y..y); out += cols(x..x) }
            sa == BOMB && sb == BOMB -> out += square(2)
            else -> { out += rows(y - 1..y + 1); out += cols(x - 1..x + 1) } // bomba + šipka
        }
        sp[a] = NONE; sp[b] = NONE
        return out
    }

    /** Smazat políčka (speciality v nich vybuchnou), poškodit led a kameny, vytvořit nové speciality, nechat spadnout. */
    private fun resolve(initial: Set<Int>, create: Map<Int, Pair<Int, Int>>, combo: Int, preTriggered: Set<Int> = emptySet()): Step {
        val before = snap()
        val clear = LinkedHashSet<Int>()
        val queue = ArrayDeque(initial.toList())
        val triggered = preTriggered.toMutableSet()
        while (queue.isNotEmpty()) {
            val i = queue.removeFirst()
            if (!clear.add(i)) continue
            if (stone[i] > 0 || i in triggered || sp[i] == NONE) continue
            triggered += i
            val x = i % w; val y = i / w
            val blast: List<Int> = when (sp[i]) {
                ROW -> (0 until w).map { y * w + it }
                COL -> (0 until h).map { it * w + x }
                BOMB -> (y - 1..y + 1).filter { it in 0 until h }.flatMap { yy -> (x - 1..x + 1).filter { it in 0 until w }.map { yy * w + it } }
                RAINBOW -> {
                    // Duha zasažená výbuchem smaže nejčastější barvu
                    val c = (0 until lv.colors).maxBy { cc -> (0 until n).count { isPiece(it) && col[it] == cc } }
                    (0 until n).filter { isPiece(it) && col[it] == c }
                }
                else -> emptyList()
            }
            queue.addAll(blast)
        }
        // Kameny: zasažené výbuchem nebo sousedící se smazaným kamínkem dostanou jednu ránu
        val hitStones = mutableSetOf<Int>()
        for (i in clear) {
            if (stone[i] > 0) hitStones += i
            else if (col[i] != EMPTY) {
                val x = i % w
                if (x > 0) hitStones += i - 1
                if (x < w - 1) hitStones += i + 1
                if (i - w >= 0) hitStones += i - w
                if (i + w < n) hitStones += i + w
            }
        }
        for (s in hitStones) if (stone[s] > 0) { stone[s]--; if (stone[s] == 0) col[s] = EMPTY }
        var cleared = 0
        for (i in clear) {
            if (stone[i] > 0 || col[i] == EMPTY) continue
            if (col[i] in 0 until collected.size) collected[col[i]]++
            if (ice[i] > 0) ice[i]--
            col[i] = EMPTY; sp[i] = NONE
            cleared++
        }
        for ((i, k) in create) { col[i] = k.second; sp[i] = k.first }
        score += cleared * 10 * combo + create.size * 30
        val shown = clear.filter { before.stone[it] > 0 || before.col[it] != EMPTY }.toSet()
        val falls = gravity()
        return Step(before, shown, snap(), falls, combo)
    }

    /** Kamínky spadnou dolů (kameny stojí, kamínky jimi „propadnou“), shora přijdou nové. */
    private fun gravity(): IntArray {
        val falls = IntArray(n)
        for (x in 0 until w) {
            val slots = (0 until h).filter { stone[it * w + x] == 0 }
            val pieces = slots.filter { col[it * w + x] != EMPTY }
            val pc = pieces.map { col[it * w + x] to sp[it * w + x] }
            val newCount = slots.size - pieces.size
            for ((k, y) in slots.withIndex()) {
                val i = y * w + x
                if (k < newCount) {
                    col[i] = rnd.nextInt(lv.colors); sp[i] = NONE
                    falls[i] = y - (k - newCount) // z místa nad deskou
                } else {
                    val src = pieces[k - newCount]
                    col[i] = pc[k - newCount].first; sp[i] = pc[k - newCount].second
                    falls[i] = y - src
                }
            }
        }
        return falls
    }

    /** Zamíchat (když už nejde žádný tah). Speciality zůstávají na místě. */
    fun shuffle() {
        val cells = (0 until n).filter { isPiece(it) && sp[it] == NONE }
        repeat(200) {
            val colors = cells.map { col[it] }.shuffled(rnd)
            cells.forEachIndexed { k, i -> col[i] = colors[k] }
            if (groups().isEmpty() && hasMove()) return
        }
        // Výjimečně: úplně nové barvy
        repeat(200) {
            for (i in cells) col[i] = freshColor(i)
            if (groups().isEmpty() && hasMove()) return
        }
    }
}
