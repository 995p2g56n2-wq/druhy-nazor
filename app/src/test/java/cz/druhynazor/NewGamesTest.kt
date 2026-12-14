package cz.druhynazor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewGamesTest {

    // ---------- Tři v řadě ----------

    private fun moves(g: Match3) = (0 until g.w * g.h).flatMap { i ->
        listOfNotNull(if (i % g.w < g.w - 1) i to i + 1 else null, if (i / g.w < g.h - 1) i to i + g.w else null)
    }.filter { g.wouldWork(it.first, it.second) }

    @Test fun match3LevelsArePlayable() {
        for (d in Puzzles.LEHKA..Puzzles.TEZKA) for (n in 1..40) {
            val lv = Match3.level(n, d)
            assertTrue(lv.moves >= 15)
            val g = Match3(lv, n * 7L + d)
            // Na začátku žádná hotová trojice a vždy jde nějaký tah
            assertNotNull(g.hint())
            var k = 0
            while (!g.won() && !g.lost()) {
                val ms = moves(g)
                assertTrue("$d $n bez tahu", ms.isNotEmpty())
                val (a, b) = ms[(k++ * 7) % ms.size]
                val res = g.swap(a, b)
                assertNotNull(res)
                assertTrue(res!!.steps.isNotEmpty())
                // Po tahu je deska plná (kromě kamenů)
                for (i in 0 until g.w * g.h) assertTrue(g.stone[i] > 0 || g.col[i] != Match3.EMPTY)
            }
        }
    }

    @Test fun match3UselessSwapIsRefused() {
        val g = Match3(Match3.level(1, Puzzles.STREDNI), 5)
        val bad = (0 until g.w * g.h - 1).map { it to it + 1 }.firstOrNull { (a, b) -> a % g.w < g.w - 1 && !g.wouldWork(a, b) }!!
        val moves = g.movesLeft
        assertNull(g.swap(bad.first, bad.second))
        assertEquals(moves, g.movesLeft)
        assertFalse(g.won())
    }

    @Test fun match3GreedyWinsEasyLevels() {
        // Rozumný hráč (vybere tah, který nejvíc pomůže) Lehkou obtížnost skoro vždy dohraje
        var wins = 0
        for (n in 1..20) {
            val g = Match3(Match3.level(n, Puzzles.LEHKA), n.toLong())
            var k = 0L
            while (!g.won() && !g.lost()) {
                val (a, b) = moves(g).maxBy { (a, b) -> val c = g.copy(k++); c.swap(a, b); c.progress() * 1000 + c.score }
                g.swap(a, b)
            }
            if (g.won()) wins++
        }
        assertTrue("výher $wins", wins >= 18)
    }

    // ---------- Solitér ----------

    @Test fun solitaireEasyDealsAreWinnable() {
        for (seed in 0L until 30L) {
            val g = Solitaire.deal(Puzzles.LEHKA, seed)
            assertEquals(1, g.drawCount)
            assertTrue("rozdání $seed", g.copyGame().autoPlay())
        }
        assertEquals(3, Solitaire.deal(Puzzles.TEZKA, 1).drawCount)
    }

    @Test fun solitaireSaveUndoAndRules() {
        val g = Solitaire.deal(Puzzles.STREDNI, 7)
        assertEquals(g.save(), Solitaire.restore(g.save())!!.save())
        val before = g.save()
        assertTrue(g.draw())
        assertTrue(g.undo())
        assertEquals(before, g.save())
        // Na odkládací balíček jen eso a pak po jedné nahoru ve stejné barvě
        assertTrue(g.canFound(Solitaire.Card(1, 2, true)))
        assertFalse(g.canFound(Solitaire.Card(2, 2, true)))
        // Dohrání počítačem nikdy neztratí kartu
        val c = g.copyGame(); c.autoPlay()
        val all = c.stock.size + c.waste.size + c.found.sumOf { it.size } + c.tab.sumOf { it.size }
        assertEquals(52, all)
    }

    // ---------- Poker ----------

    @Test fun pokerHandRanks() {
        fun c(s: String) = "23456789TJQKA".indexOf(s[0]) * 4 + "shdc".indexOf(s[1])
        fun v(vararg x: String) = Poker.best(x.map { c(it) })
        assertEquals(8, Poker.kind(v("As", "Ks", "Qs", "Js", "Ts", "2d", "3c")))
        assertEquals(4, Poker.kind(v("Ah", "2s", "3d", "4c", "5s", "9d", "Kc")))
        assertTrue(v("6h", "2s", "3d", "4c", "5s", "9d", "Kc") > v("Ah", "2s", "3d", "4c", "5s", "9d", "Kc"))
        assertEquals(6, Poker.kind(v("Ah", "As", "Ad", "Kc", "Ks", "2d", "3c")))
        assertTrue(v("Ah", "Ad", "Kc", "Ks", "2d") > v("Qh", "Qd", "Jc", "Js", "Ad"))
        assertEquals("Dva páry", Poker.handName(v("Ah", "Ad", "Kc", "Ks", "2d")))
    }

    @Test fun pokerChipsNeverLost() {
        for (n in listOf(4, 8)) for (seed in 0L until 3L) {
            val g = Poker(n, Puzzles.LEHKA, seed)
            val r = kotlin.random.Random(seed)
            var hands = 0
            while (!g.humanBusted() && !g.tableWon() && hands++ < 8) {
                g.startHand()
                var steps = 0
                while (g.stage != Poker.Stage.OVER && steps++ < 400) {
                    if (g.toAct == 0) g.act(listOf(Poker.Act.FOLD, Poker.Act.CALL, Poker.Act.CALL, Poker.Act.RAISE)[r.nextInt(4)], g.raiseTo())
                    else { val (a, t) = g.aiDecide(); g.act(a, t) }
                }
                assertEquals(Poker.Stage.OVER, g.stage)
                assertEquals(Poker.START_CHIPS * (n + 1), g.players.sumOf { it.chips })
                assertTrue(g.players.all { it.chips >= 0 })
            }
        }
    }
}
