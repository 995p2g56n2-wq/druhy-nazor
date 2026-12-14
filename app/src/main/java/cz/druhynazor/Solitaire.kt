package cz.druhynazor

import kotlin.random.Random

/**
 * Solitér (Klondike) pro seniory (přání Staňi a pana dědy testera 14. 12.). Žádné přesné tahání:
 * stačí ťuknout na kartu a sama skočí na nejlepší volné místo. Logika je bez Androidu, ať jde otestovat.
 *
 * Lehká: bere se po jedné kartě a rozdání je vždy takové, které jde dohrát. Střední: po jedné, náhodné rozdání.
 * Těžká: bere se po třech kartách.
 */
class Solitaire(val drawCount: Int) {

    /** Hodnota 1 (eso) až 13 (král), barva 0 ♠, 1 ♥, 2 ♦, 3 ♣. */
    class Card(val rank: Int, val suit: Int, var up: Boolean = false) {
        val red get() = suit == 1 || suit == 2
        fun copy() = Card(rank, suit, up)
        override fun toString() = "$rank,$suit,${if (up) 1 else 0}"
    }

    companion object {
        val SUITS = listOf("♠", "♥", "♦", "♣")
        val RANKS = listOf("", "A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K")
        val SUIT_NAMES = listOf("piky", "srdce", "káry", "kříže")

        fun drawCount(level: Int) = if (level >= Puzzles.TEZKA) 3 else 1

        /** Nová hra pro obtížnost. Na Lehké se hledá rozdání, které jednoduchý hráč dohraje. */
        fun deal(level: Int, seed: Long = System.nanoTime()): Solitaire {
            val r = Random(seed)
            if (level <= Puzzles.LEHKA) {
                repeat(300) {
                    val s = r.nextLong()
                    val test = Solitaire(1).also { it.shuffleDeal(s) }
                    if (test.copyGame().autoPlay()) return Solitaire(1).also { it.shuffleDeal(s) }
                }
            }
            return Solitaire(drawCount(level)).also { it.shuffleDeal(r.nextLong()) }
        }

        fun restore(s: String): Solitaire? = runCatching {
            val parts = s.split("|")
            val g = Solitaire(parts[0].toInt())
            g.moves = parts[1].toInt()
            fun pile(t: String) = if (t.isEmpty()) emptyList() else t.split(".").map { c ->
                val (rk, su, up) = c.split(",").map { it.toInt() }
                Card(rk, su, up == 1)
            }
            g.stock.addAll(pile(parts[2])); g.waste.addAll(pile(parts[3]))
            for (i in 0 until 4) g.found[i].addAll(pile(parts[4 + i]))
            for (i in 0 until 7) g.tab[i].addAll(pile(parts[8 + i]))
            require(g.allCards() == 52)
            g
        }.getOrNull()
    }

    val stock = ArrayList<Card>()
    val waste = ArrayList<Card>()
    /** Odkládací balíčky: každá barva má svůj (index = barva). */
    val found = List(4) { ArrayList<Card>() }
    val tab = List(7) { ArrayList<Card>() }
    var moves = 0; private set
    private val history = ArrayList<String>()

    private fun allCards() = stock.size + waste.size + found.sumOf { it.size } + tab.sumOf { it.size }

    private fun shuffleDeal(seed: Long) {
        val deck = (0 until 4).flatMap { s -> (1..13).map { Card(it, s) } }.shuffled(Random(seed))
        var k = 0
        for (c in 0 until 7) for (i in 0..c) tab[c] += deck[k++].also { it.up = i == c }
        while (k < deck.size) stock += deck[k++]
    }

    fun save(): String {
        fun p(l: List<Card>) = l.joinToString(".")
        return (listOf(drawCount.toString(), moves.toString(), p(stock), p(waste)) + found.map { p(it) } + tab.map { p(it) }).joinToString("|")
    }

    fun copyGame(): Solitaire = restore(save())!!

    private fun remember() { history += save(); if (history.size > 200) history.removeAt(0) }

    fun canUndo() = history.isNotEmpty()

    fun undo(): Boolean {
        val s = history.removeLastOrNull() ?: return false
        val g = restore(s) ?: return false
        stock.clear(); stock.addAll(g.stock); waste.clear(); waste.addAll(g.waste)
        for (i in 0 until 4) { found[i].clear(); found[i].addAll(g.found[i]) }
        for (i in 0 until 7) { tab[i].clear(); tab[i].addAll(g.tab[i]) }
        moves = g.moves
        return true
    }

    fun won() = found.all { it.size == 13 }

    // ---------- Pravidla ----------

    fun canFound(c: Card): Boolean {
        val f = found[c.suit]
        return if (f.isEmpty()) c.rank == 1 else f.last().rank == c.rank - 1
    }

    fun canTab(c: Card, col: Int): Boolean {
        val t = tab[col]
        if (t.isEmpty()) return c.rank == 13
        val top = t.last()
        return top.up && top.red != c.red && top.rank == c.rank + 1
    }

    private fun flipTops() { for (t in tab) if (t.isNotEmpty() && !t.last().up) t.last().up = true }

    /** Ťuknutí na balíček: vzít kartu (nebo tři). Prázdný balíček se obrátí z odložených. */
    fun draw(): Boolean {
        if (stock.isEmpty() && waste.isEmpty()) return false
        remember()
        if (stock.isEmpty()) {
            for (c in waste.reversed()) { c.up = false; stock += c }
            waste.clear()
        } else repeat(minOf(drawCount, stock.size)) { waste += stock.removeAt(stock.size - 1).also { it.up = true } }
        moves++
        return true
    }

    /** Kam by šla karta (nejdřív na odkládací balíček, pak do sloupce s kartou, nakonec krále do prázdného). */
    private fun target(c: Card, single: Boolean, from: Int, fromIndex: Int): Pair<Boolean, Int>? {
        if (single && canFound(c)) return true to c.suit
        val cols = (0 until 7).filter { it != from }
        cols.firstOrNull { tab[it].isNotEmpty() && canTab(c, it) }?.let { return false to it }
        // Krále do prázdného sloupce jen když tím něco odkryjeme (z dolu sloupce to nemá smysl)
        if (c.rank == 13 && !(from >= 0 && fromIndex == 0)) cols.firstOrNull { tab[it].isEmpty() }?.let { return false to it }
        return null
    }

    /** Ťuknutí na kartu ve sloupci: karta (i se vším pod ní) skočí na volné místo. */
    fun tapTab(col: Int, index: Int): Boolean {
        val t = tab[col]
        if (index !in t.indices || !t[index].up) return false
        val c = t[index]
        val single = index == t.size - 1
        val (toFound, dest) = target(c, single, col, index) ?: return false
        remember()
        val moving = t.subList(index, t.size).toList()
        repeat(moving.size) { t.removeAt(t.size - 1) }
        if (toFound) found[dest] += moving else tab[dest] += moving
        flipTops(); moves++
        return true
    }

    /** Ťuknutí na vrchní odloženou kartu. */
    fun tapWaste(): Boolean {
        val c = waste.lastOrNull() ?: return false
        val (toFound, dest) = target(c, true, -1, -1) ?: return false
        remember()
        waste.removeAt(waste.size - 1)
        if (toFound) found[dest] += c else tab[dest] += c
        moves++
        return true
    }

    /** Ťuknutí na odkládací balíček: vrchní karta zpět do sloupce (občas se hodí). */
    fun tapFound(suit: Int): Boolean {
        val c = found[suit].lastOrNull() ?: return false
        val col = (0 until 7).firstOrNull { canTab(c, it) } ?: return false
        remember()
        found[suit].removeAt(found[suit].size - 1)
        tab[col] += c
        moves++
        return true
    }

    /** Všechny karty jsou otočené a balíček je prázdný: zbytek jde dohrát sám. */
    fun canFinish() = !won() && stock.isEmpty() && waste.isEmpty() && tab.all { t -> t.all { it.up } }

    /** Jeden krok samodohrání: nejnižší karta na odkládací balíček. */
    fun finishStep(): Boolean {
        val col = (0 until 7).filter { tab[it].isNotEmpty() && canFound(tab[it].last()) }.minByOrNull { tab[it].last().rank }
            ?: return false
        return tapTab(col, tab[col].size - 1)
    }

    /**
     * Nápověda: rozumný tah. Vrací (kde, index): "w" = odložená karta, "t" = sloupec, "s" = balíček.
     */
    fun hint(): Pair<String, Int>? {
        // Na odkládací balíček
        for (i in 0 until 7) if (tab[i].isNotEmpty() && canFound(tab[i].last())) return "t$i" to tab[i].size - 1
        waste.lastOrNull()?.let { if (canFound(it)) return "w" to 0 }
        // Přesun, který odkryje otočenou kartu nebo uvolní sloupec pro krále
        for (i in 0 until 7) {
            val t = tab[i]
            val first = t.indexOfFirst { it.up }
            if (first < 0) continue
            if (first == 0 && t[0].rank == 13) continue
            if (target(t[first], first == t.size - 1, i, first)?.first == false) return "t$i" to first
        }
        waste.lastOrNull()?.let { if (target(it, true, -1, -1) != null) return "w" to 0 }
        if (stock.isNotEmpty() || waste.isNotEmpty()) return "s" to 0
        return null
    }

    /** Jednoduchý počítačový hráč (pro výběr rozdání na Lehké a pro testy). Vrátí true, když dohraje. */
    fun autoPlay(limit: Int = 2000): Boolean {
        var idle = 0
        var steps = 0
        while (!won() && steps++ < limit) {
            if (canFinish()) { finishStep(); continue }
            val h = hint() ?: return false
            val ok = when {
                h.first == "w" -> tapWaste()
                h.first == "s" -> draw()
                else -> tapTab(h.first.drop(1).toInt(), h.second)
            }
            if (!ok) return false
            if (h.first == "s") { if (++idle > stock.size + waste.size + 2) return false } else idle = 0
        }
        return won()
    }
}
