package cz.druhynazor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

class PuzzlesTest {
    private val days = (0L until 400L).map { LocalDate.of(2026, 12, 1).plusDays(it).toString() }

    @Test fun wordSearchEveryDay() {
        for (d in days) for (extra in 0..2) {
            val ws = Puzzles.wordSearch(Puzzles.seed(d, extra))
            assertEquals(Puzzles.WS_WORDS, ws.words.size)
            assertTrue(ws.grid.all { r -> r.size == Puzzles.WS_SIZE && r.none { it == ' ' } })
            for (w in ws.words) {
                val cells = Puzzles.locate(ws, w)
                assertNotNull("$d $w", cells)
                // Ťuknutí na začátek a konec (i obráceně) slovo najde
                val (a, b) = cells!!.first() to cells.last()
                assertEquals(w, Puzzles.wordAt(ws, Puzzles.line(a.first, a.second, b.first, b.second)!!, emptySet()))
                assertEquals(w, Puzzles.wordAt(ws, Puzzles.line(b.first, b.second, a.first, a.second)!!, emptySet()))
            }
        }
    }

    @Test fun sameDaySamePuzzle() {
        val s = Puzzles.seed("2026-12-24", 0)
        assertEquals(Puzzles.wordSearch(s).words, Puzzles.wordSearch(s).words)
        assertEquals(Puzzles.crossword(s), Puzzles.crossword(s))
    }

    @Test fun lineNeedsStraightRow() {
        assertEquals(null, Puzzles.line(0, 0, 1, 2))
        assertEquals(listOf(2 to 2, 1 to 1, 0 to 0), Puzzles.line(2, 2, 0, 0))
    }

    @Test fun crosswordEveryDay() {
        for (d in days) for (extra in 0..2) {
            val cw = Puzzles.crossword(Puzzles.seed(d, extra))
            assertEquals(cw.tajenka.length, cw.rows.size)
            assertEquals(cw.rows.size, cw.rows.map { it.word }.toSet().size)
            cw.rows.forEachIndexed { i, r ->
                assertEquals("$d ${r.word}", cw.tajenka[i], r.word[r.pos])
                assertTrue(r.start >= 0 && r.start + r.word.length <= Puzzles.CW_WIDTH)
                val keys = Puzzles.keys(r.word, Random(i))
                assertEquals(8, keys.size)
                assertTrue(keys.toSet().containsAll(r.word.toSet()))
            }
        }
    }

    @Test fun allTajenkyComeRound() {
        val seen = (0L until GameWords.TAJENKY.size.toLong())
            .map { Puzzles.crossword(Puzzles.seed(LocalDate.of(2027, 1, 1).plusDays(it).toString(), 0)).tajenka }.toSet()
        assertEquals(GameWords.TAJENKY.toSet(), seen)
    }

    @Test fun wordsAreClean() {
        val words = GameWords.CLUES.map { it.first }
        assertEquals(words.size, words.toSet().size)
        assertTrue(words.all { w -> w.all { it.isUpperCase() } })
    }
}
