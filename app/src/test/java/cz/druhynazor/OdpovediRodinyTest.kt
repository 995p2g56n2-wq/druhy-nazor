package cz.druhynazor

import cz.druhynazor.Verdicts.Slot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Staňa 16. 12.: v SMS jen „ANO“ / „NE“, číslo jen když čekají dvě zprávy najednou. */
class OdpovediRodinyTest {
    private val now = 10L * 24 * 3600 * 1000
    private val hour = 3600L * 1000

    @Test fun jednaZpravaBezCisla() {
        assertFalse(Verdicts.needsNumber(emptyList(), now))
        // Starší otázky jsou vyřízené nebo starší než týden
        assertFalse(Verdicts.needsNumber(listOf(Slot(1, now - hour, true, false), Slot(2, now - 8 * 24 * hour, false, false)), now))
    }

    @Test fun dveCekajiciSCislem() {
        assertTrue(Verdicts.needsNumber(listOf(Slot(1, now - hour, false, false)), now))
    }

    @Test fun odpovedBezCislaPatriKeZpraveBezCisla() {
        // 1 odešla bez čísla, 2 přišla hned potom s číslem. „ANO“ bez čísla = zpráva 1.
        val s = listOf(Slot(1, now - 2 * hour, false, false), Slot(2, now - hour, false, true))
        assertEquals(1, Verdicts.pickSlot(s, null, now))
        assertEquals(2, Verdicts.pickSlot(s, 2, now))
    }

    @Test fun odpovedBezCislaNejnovejsiNevyrizena() {
        val s = listOf(Slot(1, now - 3 * hour, true, false), Slot(2, now - hour, false, false))
        assertEquals(2, Verdicts.pickSlot(s, null, now))
    }

    @Test fun vseVyrizenoVratiPosledni() {
        val s = listOf(Slot(1, now - 3 * hour, true, false), Slot(2, now - hour, true, false))
        assertEquals(2, Verdicts.pickSlot(s, null, now))
    }

    @Test fun staraOtazkaNeplati() {
        val s = listOf(Slot(1, now - 8 * 24 * hour, false, false))
        assertEquals(null, Verdicts.pickSlot(s, null, now))
        assertEquals(null, Verdicts.pickSlot(s, 1, now))
    }
}
