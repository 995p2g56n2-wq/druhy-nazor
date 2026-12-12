package cz.druhynazor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewGamesTest {

    // ---------- Padající kostky ----------

    @Test fun blocksRowClears() {
        val g = Blocks(Puzzles.LEHKA, seed = 1)
        // Spodní řada plná až na jedno políčko, pak se doplní
        for (x in 0 until g.w - 1) g.grid[(g.h - 1) * g.w + x] = 1
        var guard = 0
        while (g.rows == 0 && !g.over && guard++ < 200) {
            if (g.piece == null) { g.finishClear(); continue }
            // Dílek posunout co nejvíc doprava a shodit
            while (g.move(1)) {}
            g.drop()
            if (g.clearing.isNotEmpty()) g.finishClear()
        }
        assertTrue("řada se smazala", g.rows >= 1)
        assertTrue(g.score >= Blocks.rowPoints(1))
    }

    @Test fun blocksRandomPlayEndsCleanly() {
        for (level in Puzzles.LEHKA..Puzzles.TEZKA) for (seed in 0L until 30L) {
            val g = Blocks(level, seed)
            val r = kotlin.random.Random(seed)
            var steps = 0
            while (!g.over && steps++ < 20000) {
                if (g.clearing.isNotEmpty()) { g.finishClear(); continue }
                when (r.nextInt(6)) { 0 -> g.move(-1); 1 -> g.move(1); 2 -> g.rotate(); 3 -> g.drop(); else -> g.tick() }
                // Padající dílek nikdy nezasahuje do položených kostek ani mimo desku
                g.piece?.let { assertTrue(g.fits(it)) }
            }
            assertTrue("$level $seed", g.over)
            assertTrue(g.delay() >= 300)
        }
    }

    @Test fun blocksShapesRotateBack() {
        for (level in Puzzles.LEHKA..Puzzles.TEZKA) for (s in Blocks.shapes(level)) {
            var c = Blocks.normalize(s)
            repeat(4) { c = Blocks.rotate(c) }
            assertEquals(Blocks.normalize(s), c)
        }
    }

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
