package cz.druhynazor

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class MuteTest {
    private fun at(day: Int, h: Int, m: Int = 0) = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, day, h, m, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Test fun vecerZtlumitDoRana() = assertEquals(at(13, 7), Mute.nextMorning(at(12, 21, 30)))
    @Test fun vNociDoDnesnihoRana() = assertEquals(at(13, 7), Mute.nextMorning(at(13, 2)))
    @Test fun presneV7AzZitra() = assertEquals(at(14, 7), Mute.nextMorning(at(13, 7)))
    @Test fun odpoledneDoRana() = assertEquals(at(14, 7), Mute.nextMorning(at(13, 15)))
}
