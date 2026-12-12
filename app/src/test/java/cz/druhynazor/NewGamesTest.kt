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
}
