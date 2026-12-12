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
        for (level in Puzzles.LEHKA..Puzzles.TEZKA) for (d in days.take(200)) for (extra in 0..1) {
            val ws = Puzzles.wordSearch(Puzzles.seed(d, extra), level)
            assertTrue("$level $d", ws.words.size in Puzzles.wsWords(level)..Puzzles.wsWords(level) + 6)
            assertEquals(Puzzles.wsSize(level), ws.size)
            // Zbylá písmena po řádcích dají přesně tajenku a nepřekrývají se se slovy
            assertTrue(ws.tajenka in OsmTajenky.LIST)
            assertEquals(OsmTajenky.letters(ws.tajenka), ws.free.joinToString("") { ws.grid[it.first][it.second].toString() })
            assertEquals(ws.free, ws.free.sortedWith(compareBy({ it.first }, { it.second })))
            val wordCells = ws.paths.values.flatten().toSet()
            assertTrue(ws.free.none { it in wordCells })
            assertEquals(ws.size * ws.size, ws.free.size + wordCells.size)
            assertTrue(ws.grid.size == ws.size && ws.grid.all { r -> r.size == ws.size && r.none { it == ' ' } })
            for (w in ws.words) {
                val cells = Puzzles.locate(ws, w)
                assertNotNull("$level $d $w", cells)
                // Ťuknutí na začátek a konec (i obráceně) slovo najde
                val (a, b) = cells!!.first() to cells.last()
                assertEquals(w, Puzzles.wordAt(ws, Puzzles.line(a.first, a.second, b.first, b.second)!!, emptySet()))
                assertEquals(w, Puzzles.wordAt(ws, Puzzles.line(b.first, b.second, a.first, a.second)!!, emptySet()))
                // Přejetí prstem taky
                val path = Puzzles.snap(a.first, a.second, (b.second - a.second) + 0.2f, (b.first - a.first) - 0.2f, ws.size)
                assertEquals(w, Puzzles.wordAt(ws, path, emptySet()))
            }
        }
    }

    @Test fun osmTajenkyAreClean() {
        assertEquals(OsmTajenky.LIST.size, OsmTajenky.LIST.toSet().size)
        for (t in OsmTajenky.LIST) {
            val l = OsmTajenky.letters(t)
            assertTrue(t, l.length in 12..46 && l.all { it in 'A'..'Z' || it in "ÁČĎÉĚÍŇÓŘŠŤÚŮÝŽ" })
        }
    }

    @Test fun quizBanksAreClean() {
        for (level in Puzzles.LEHKA..Puzzles.TEZKA) {
            val b = Quiz.bank(level)
            assertTrue(b.size >= 60)
            assertEquals(b.size, b.map { it.text }.toSet().size)
            assertTrue(b.all { it.answers.size == 3 && it.answers.toSet().size == 3 })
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

    @Test fun dragSnapsToNearestDirection() {
        // Doprava o 3 políčka, prst trochu ujel nahoru
        assertEquals(listOf(2 to 1, 2 to 2, 2 to 3, 2 to 4), Puzzles.snap(2, 1, 3.2f, -0.4f))
        // Zhruba šikmo dolů doprava
        assertEquals(listOf(0 to 0, 1 to 1, 2 to 2, 3 to 3), Puzzles.snap(0, 0, 2.6f, 3.3f))
        // Dolů
        assertEquals(listOf(1 to 5, 2 to 5, 3 to 5), Puzzles.snap(1, 5, 0.3f, 2.1f))
        // Obráceně (od konce slova) doleva
        assertEquals(listOf(4 to 6, 4 to 5, 4 to 4), Puzzles.snap(4, 6, -2f, 0f))
        // Za okraj mřížky nevyjede
        assertEquals(Puzzles.WS_SIZE - 6, Puzzles.snap(3, 6, 5f, 0f).size)
        // Malý pohyb = jen jedno políčko
        assertEquals(1, Puzzles.snap(3, 3, 0.3f, 0.2f).size)
    }

    @Test fun dragOverEveryWordFindsIt() {
        val ws = Puzzles.wordSearch(Puzzles.seed("2026-12-06", 0))
        for (w in ws.words) {
            val cells = Puzzles.locate(ws, w)!!
            val (a, b) = cells.first() to cells.last()
            val path = Puzzles.snap(a.first, a.second, (b.second - a.second) + 0.3f, (b.first - a.first) - 0.2f)
            assertEquals(w, Puzzles.wordAt(ws, path, emptySet()))
        }
    }

    @Test fun crosswordEveryDay() {
        for (level in Puzzles.LEHKA..Puzzles.TEZKA) {
            val clues = Puzzles.cluePool(level).toMap()
            for (d in days) for (extra in 0..2) {
                val cw = Puzzles.crossword(Puzzles.seed(d, extra), level)
                assertEquals(cw.tajenka.length, cw.rows.size)
                assertEquals(cw.rows.size, cw.rows.map { it.word }.toSet().size)
                cw.rows.forEachIndexed { i, r ->
                    assertEquals("$d ${r.word}", cw.tajenka[i], r.word[r.pos])
                    assertEquals(clues[r.word], r.clue)
                    assertTrue(r.start >= 0 && r.start + r.word.length <= Puzzles.CW_WIDTH)
                    val keys = Puzzles.keys(r.word, Random(i), Puzzles.keyCount(level))
                    assertEquals(Puzzles.keyCount(level), keys.size)
                    assertTrue(keys.toSet().containsAll(r.word.toSet()))
                }
            }
        }
    }

    @Test fun hardIsHarder() {
        // Střední a Těžká mají jiné (těžší) nápovědy než Lehká a Těžká delší tajenky
        val s = Puzzles.seed("2026-12-08", 0)
        val easy = Puzzles.crossword(s, Puzzles.LEHKA)
        val hard = Puzzles.crossword(s, Puzzles.TEZKA)
        assertTrue(hard.tajenka.length >= 6)
        assertTrue(GameWords.CLUES.all { (w, _) -> GameWords.HARD_CLUES.containsKey(w) })
        assertTrue(GameWords.CLUES.count { (w, c) -> GameWords.HARD_CLUES[w] != c } > 200)
        assertTrue(easy.rows.all { r -> GameWords.HARD_CLUES[r.word] == r.clue })
        // Střední a Těžká: legenda pro luštitele u každého slova, slovo samo v legendě není
        val all = GameWords.CLUES + GameWords.HARD_EXTRA
        assertTrue(all.all { (w, _) -> GameWords.CRYPTIC_CLUES.containsKey(w) })
        assertTrue(GameWords.CRYPTIC_CLUES.all { (w, c) -> !c.lowercase().contains(w.lowercase().take(4)) })
        val mid = Puzzles.crossword(s, Puzzles.STREDNI)
        assertTrue(mid.rows.all { r -> GameWords.CRYPTIC_CLUES[r.word] == r.clue })
    }

    @Test fun hardWordsAreClean() {
        val words = GameWords.HARD_EXTRA.map { it.first }
        assertEquals(words.size, words.toSet().size)
        assertTrue(words.none { w -> GameWords.CLUES.any { it.first == w } })
        assertTrue(words.all { w -> w.length in 3..7 && w.all { it.isUpperCase() } })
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
