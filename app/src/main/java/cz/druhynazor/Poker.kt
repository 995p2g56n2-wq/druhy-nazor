package cz.druhynazor

import kotlin.random.Random

/**
 * Poker (Texas Hold'em) jen o žetony, proti 4 až 8 počítačovým protihráčům (přání Staňi 14. 12.).
 * Žádné peníze, žádné nákupy. Logika je bez Androidu, ať jde otestovat.
 *
 * Karta je číslo 0..51: hodnota = karta / 4 + 2 (2 až 14 = eso), barva = karta % 4.
 */
class Poker(val opponents: Int, val level: Int, seed: Long = System.nanoTime()) {

    companion object {
        const val START_CHIPS = 1000
        const val SMALL = 10
        const val BIG = 20
        val NAMES = listOf("Pepa", "Mařena", "Franta", "Jarka", "Karel", "Božka", "Vašek", "Hanka")
        val RANKS = mapOf(11 to "J", 12 to "Q", 13 to "K", 14 to "A")
        fun rankOf(c: Int) = c / 4 + 2
        fun suitOf(c: Int) = c % 4
        fun rankText(c: Int) = RANKS[rankOf(c)] ?: rankOf(c).toString()
        /** Barvy ve stejném pořadí jako v Solitéru: ♠ ♥ ♦ ♣. */
        fun suitText(c: Int) = Solitaire.SUITS[suitOf(c)]
        fun red(c: Int) = suitOf(c) == 1 || suitOf(c) == 2

        val HAND_NAMES = listOf("Nejvyšší karta", "Pár", "Dva páry", "Trojice", "Postupka", "Barva", "Full house", "Čtveřice", "Postupka v barvě")

        /** Síla pěti karet jako jedno číslo (víc = lepší). Nejvyšší řád je druh kombinace 0..8. */
        fun eval5(cards: IntArray): Long {
            val r = cards.map { rankOf(it) }.sortedDescending()
            val flush = cards.all { suitOf(it) == suitOf(cards[0]) }
            val distinct = r.distinct()
            var straightHigh = 0
            if (distinct.size == 5) {
                if (r[0] - r[4] == 4) straightHigh = r[0]
                else if (r == listOf(14, 5, 4, 3, 2)) straightHigh = 5
            }
            val groups = r.groupBy { it }.map { it.key to it.value.size }
                .sortedWith(compareByDescending<Pair<Int, Int>> { it.second }.thenByDescending { it.first })
            val kind = when {
                straightHigh > 0 && flush -> 8
                groups[0].second == 4 -> 7
                groups[0].second == 3 && groups[1].second == 2 -> 6
                flush -> 5
                straightHigh > 0 -> 4
                groups[0].second == 3 -> 3
                groups[0].second == 2 && groups[1].second == 2 -> 2
                groups[0].second == 2 -> 1
                else -> 0
            }
            val order = if (straightHigh > 0) listOf(straightHigh) else groups.map { it.first }
            var v = kind.toLong()
            for (i in 0 until 5) v = v * 15 + (order.getOrNull(i) ?: 0)
            return v
        }

        /** Nejlepší pětice ze 5 až 7 karet. */
        fun best(cards: List<Int>): Long {
            val n = cards.size
            var bestV = -1L
            val five = IntArray(5)
            fun rec(start: Int, k: Int) {
                if (k == 5) { val v = eval5(five); if (v > bestV) bestV = v; return }
                for (i in start..n - (5 - k)) { five[k] = cards[i]; rec(i + 1, k + 1) }
            }
            rec(0, 0)
            return bestV
        }

        fun kind(v: Long): Int { var x = v; repeat(5) { x /= 15 }; return x.toInt() }
        fun handName(v: Long) = HAND_NAMES[kind(v)]
    }

    enum class Stage { PREFLOP, FLOP, TURN, RIVER, OVER }

    class Player(val name: String, var chips: Int) {
        var hole = IntArray(0)
        var folded = false
        var out = false
        var bet = 0
        var total = 0
        var last = ""
        val allIn get() = chips == 0 && !out && !folded && total > 0
        val inHand get() = !out && !folded
    }

    private val rnd = Random(seed)
    val players = listOf(Player("Vy", START_CHIPS)) + (0 until opponents).map { Player(NAMES[it], START_CHIPS) }
    val board = ArrayList<Int>()
    private var deck = ArrayList<Int>()
    var stage = Stage.OVER; private set
    var dealer = 0; private set
    var toAct = -1; private set
    var currentBet = 0; private set
    private var minRaise = BIG
    private val needAct = mutableSetOf<Int>()
    var hands = 0; private set
    /** Výsledek poslední hry (kdo co vyhrál), pro obrazovku. */
    var result = ""; private set
    var humanWon = 0; private set
    /** Kdo ukazuje karty (po skončení hry s porovnáním). */
    var showdown = false; private set

    val pot get() = players.sumOf { it.total }
    val human get() = players[0]
    fun humanBusted() = human.chips == 0 && stage == Stage.OVER
    fun tableWon() = stage == Stage.OVER && players.drop(1).all { it.chips == 0 }

    private fun next(i: Int, pred: (Player) -> Boolean): Int {
        var k = i
        repeat(players.size) { k = (k + 1) % players.size; if (pred(players[k])) return k }
        return -1
    }

    fun startHand() {
        for (p in players) {
            p.out = p.chips == 0; p.folded = false; p.bet = 0; p.total = 0; p.last = ""; p.hole = IntArray(0)
        }
        board.clear(); result = ""; humanWon = 0; showdown = false
        deck = ArrayList((0 until 52).shuffled(rnd))
        dealer = if (hands == 0) rnd.nextInt(players.size).let { d -> if (players[d].out) next(d) { !it.out } else d } else next(dealer) { !it.out }
        hands++
        for (p in players) if (!p.out) p.hole = intArrayOf(deck.removeAt(deck.size - 1), deck.removeAt(deck.size - 1))
        val active = players.count { !it.out }
        val sb = if (active == 2) dealer else next(dealer) { !it.out }
        val bb = next(sb) { !it.out }
        post(sb, SMALL, "Malý blind"); post(bb, BIG, "Velký blind")
        currentBet = BIG; minRaise = BIG
        stage = Stage.PREFLOP
        needAct.clear(); needAct += players.indices.filter { players[it].inHand && players[it].chips > 0 }
        toAct = next(bb) { it.inHand && it.chips > 0 }
        settle()
    }

    private fun post(i: Int, amount: Int, label: String) {
        val p = players[i]
        val a = minOf(amount, p.chips)
        p.chips -= a; p.bet += a; p.total += a; p.last = "$label $a"
    }

    /** Co může člověk udělat: kolik dorovnat (0 = čekat) a na kolik může přihodit. */
    fun toCall(i: Int = 0) = minOf(currentBet - players[i].bet, players[i].chips)
    fun raiseTo(i: Int = 0) = minOf(currentBet + minRaise, players[i].bet + players[i].chips)
    fun canRaise(i: Int = 0) = players[i].chips > toCall(i)

    enum class Act { FOLD, CALL, RAISE, ALLIN }

    fun act(a: Act, raiseTarget: Int = 0) {
        val i = toAct
        if (i < 0 || stage == Stage.OVER) return
        val p = players[i]
        needAct -= i
        when (a) {
            Act.FOLD -> { p.folded = true; p.last = if (i == 0) "Složili jste" else "Složil(a)" }
            Act.CALL -> {
                val c = toCall(i)
                p.chips -= c; p.bet += c; p.total += c
                p.last = when {
                    c == 0 -> if (i == 0) "Čekáte" else "Čeká"
                    p.chips == 0 -> "Vše! ${p.bet}"
                    else -> if (i == 0) "Dorovnali jste $c" else "Dorovnal(a) $c"
                }
            }
            Act.RAISE, Act.ALLIN -> {
                val target = if (a == Act.ALLIN) p.bet + p.chips
                    else maxOf(raiseTarget, raiseTo(i)).coerceAtMost(p.bet + p.chips)
                val add = target - p.bet
                p.chips -= add; p.bet += add; p.total += add
                if (target > currentBet) {
                    if (target - currentBet >= minRaise) minRaise = target - currentBet
                    currentBet = target
                    needAct.clear(); needAct += players.indices.filter { it != i && players[it].inHand && players[it].chips > 0 }
                }
                p.last = if (p.chips == 0) "Vše! ${p.bet}" else if (i == 0) "Přihodili jste na ${p.bet}" else "Přihodil(a) na ${p.bet}"
            }
        }
        toAct = next(i) { it.inHand && it.chips > 0 }
        settle()
    }

    /** Posune hru dál: konec kola sázek, další karty, vyhodnocení. */
    private fun settle() {
        while (true) {
            val inHand = players.indices.filter { players[it].inHand }
            if (inHand.size == 1) { award(listOf(inHand[0]), false); return }
            val canAct = inHand.filter { players[it].chips > 0 }
            val roundDone = needAct.none { players[it].inHand && players[it].chips > 0 } ||
                (canAct.size <= 1 && canAct.all { players[it].bet >= currentBet })
            if (!roundDone) {
                if (toAct < 0 || toAct !in needAct) {
                    val from = toAct.coerceAtLeast(0)
                    toAct = next(from) { pl -> players.indexOf(pl) in needAct && pl.inHand && pl.chips > 0 }
                }
                if (toAct >= 0) return
            }
            // Další ulice
            for (p in players) p.bet = 0
            currentBet = 0; minRaise = BIG
            when (stage) {
                Stage.PREFLOP -> { repeat(3) { board += deck.removeAt(deck.size - 1) }; stage = Stage.FLOP }
                Stage.FLOP -> { board += deck.removeAt(deck.size - 1); stage = Stage.TURN }
                Stage.TURN -> { board += deck.removeAt(deck.size - 1); stage = Stage.RIVER }
                Stage.RIVER -> { showdownNow(); return }
                Stage.OVER -> return
            }
            for (p in players) if (p.inHand && p.chips > 0) p.last = ""
            needAct.clear(); needAct += players.indices.filter { players[it].inHand && players[it].chips > 0 }
            if (needAct.size <= 1) { needAct.clear(); continue } // ostatní jsou všichni „vše“: dojet karty
            toAct = next(dealer) { it.inHand && it.chips > 0 }
            return
        }
    }

    private fun showdownNow() {
        showdown = true
        val inHand = players.indices.filter { players[it].inHand }
        award(inHand, true)
    }

    /** Rozdělí bank (i vedlejší banky, když někdo hrál „vše“). */
    private fun award(contenders: List<Int>, compare: Boolean) {
        stage = Stage.OVER; toAct = -1
        val score = contenders.associateWith { if (compare) best(players[it].hole.toList() + board) else 0L }
        val levels = players.map { it.total }.filter { it > 0 }.distinct().sorted()
        var prev = 0
        val won = IntArray(players.size)
        for (lv in levels) {
            val pot = players.sumOf { minOf(it.total, lv) - minOf(it.total, prev) }
            val eligible = contenders.filter { players[it].total >= lv }
            prev = lv
            if (pot == 0) continue
            if (eligible.isEmpty()) { // nikdo ze hry nedal tolik: vrátit tomu, kdo vsadil nejvíc
                val top = players.indices.maxBy { players[it].total }; won[top] += pot; continue
            }
            val bestV = eligible.maxOf { score[it]!! }
            val winners = eligible.filter { score[it] == bestV }
            val share = pot / winners.size
            winners.forEach { won[it] += share }
            won[winners[0]] += pot - share * winners.size
        }
        for (i in players.indices) players[i].chips += won[i]
        humanWon = won[0]
        val w = players.indices.filter { won[it] > 0 }
        result = w.joinToString(", ") { i ->
            val who = if (i == 0) "Vyhráli jste" else "Vyhrál(a) ${players[i].name}"
            "$who ${won[i]}" + if (compare) " (${handName(score[i]!!)})" else ""
        }
    }

    // ---------- Počítačoví protihráči ----------

    /** Odhad šance na výhru (náhodné dohrání karet). */
    fun equity(i: Int, sims: Int): Double {
        val others = players.indices.count { it != i && players[it].inHand }
        if (others == 0) return 1.0
        val known = players[i].hole.toList() + board
        val rest = (0 until 52).filter { it !in known }
        var score = 0.0
        val r = Random(rnd.nextLong())
        repeat(sims) {
            val d = rest.shuffled(r)
            var k = 0
            val full = board + List(5 - board.size) { d[k++] }
            val mine = best(players[i].hole.toList() + full)
            var beaten = false; var ties = 0
            repeat(others) {
                val v = best(listOf(d[k++], d[k++]) + full)
                if (v > mine) beaten = true else if (v == mine) ties++
            }
            if (!beaten) score += 1.0 / (ties + 1)
        }
        return score / sims
    }

    /** Rozhodnutí protihráče. Lehká: hraje opatrně a často jen dorovná. Těžká: hraje chytřeji a občas blafuje. */
    fun aiDecide(): Pair<Act, Int> {
        val i = toAct
        val p = players[i]
        val others = players.indices.count { it != i && players[it].inHand }
        // U plného stolu méně pokusů, ať telefon nepřemýšlí dlouho
        val base = when { level <= Puzzles.LEHKA -> 60; level == Puzzles.STREDNI -> 120; else -> 200 }
        val eq = equity(i, maxOf(40, base * 3 / maxOf(3, others)))
        val strength = eq * (others + 1) // 1 = průměrná šance u stolu
        val call = toCall(i)
        val potOdds = if (call == 0) 0.0 else call.toDouble() / (pot + call)
        val bluff = when { level <= Puzzles.LEHKA -> 0.02; level == Puzzles.STREDNI -> 0.05; else -> 0.08 }
        val careful = when { level <= Puzzles.LEHKA -> 0.75; level == Puzzles.STREDNI -> 0.9; else -> 1.0 }
        val raiseSize = maxOf(raiseTo(i), currentBet + ((pot / 2) / 10) * 10)
        val wantRaise = (strength > 1.9 && rnd.nextDouble() < 0.6) || rnd.nextDouble() < bluff
        return when {
            wantRaise && canRaise(i) && p.chips > call -> {
                if (strength > 3.0 && rnd.nextDouble() < 0.3) Act.ALLIN to 0 else Act.RAISE to raiseSize
            }
            call == 0 -> Act.CALL to 0
            eq * careful + (if (level <= Puzzles.LEHKA) 0.08 else 0.0) >= potOdds -> Act.CALL to 0
            else -> Act.FOLD to 0
        }
    }

    /** Šance člověka na výhru teď (pro nápovědu). */
    fun humanEquity() = equity(0, 150)
}
