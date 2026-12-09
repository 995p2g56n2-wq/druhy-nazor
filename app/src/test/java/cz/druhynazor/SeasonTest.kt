package cz.druhynazor

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class SeasonTest {
    private fun k(s: String) = Season.of(LocalDate.parse(s))

    @Test fun easterDates() {
        assertEquals(LocalDate.parse("2026-04-05"), Season.easterSunday(2026))
        assertEquals(LocalDate.parse("2027-03-28"), Season.easterSunday(2027))
        assertEquals(LocalDate.parse("2028-04-16"), Season.easterSunday(2028))
    }

    @Test fun adventDates() {
        assertEquals(LocalDate.parse("2026-11-29"), Season.firstAdvent(2026))
        assertEquals(LocalDate.parse("2027-11-28"), Season.firstAdvent(2027))
        assertEquals(LocalDate.parse("2028-12-03"), Season.firstAdvent(2028))
    }

    @Test fun christmas() {
        assertEquals(Season.Kind.VANOCE, k("2026-12-09"))
        assertEquals(Season.Kind.VANOCE, k("2026-11-29"))
        assertEquals(Season.Kind.PODZIM, k("2026-11-28"))
        assertEquals(Season.Kind.VANOCE, k("2027-01-06"))
        assertEquals(Season.Kind.ZIMA, k("2027-01-07"))
        assertEquals(Season.Kind.ZIMA, k("2028-12-02"))
    }

    @Test fun easter() {
        assertEquals(Season.Kind.JARO, k("2026-03-28"))
        assertEquals(Season.Kind.VELIKONOCE, k("2026-03-29"))
        assertEquals(Season.Kind.VELIKONOCE, k("2026-04-06"))
        assertEquals(Season.Kind.JARO, k("2026-04-07"))
        // 2027: Květná neděle 21. 3. ještě v zimě podle měsíce, ale už Velikonoce
        assertEquals(Season.Kind.VELIKONOCE, k("2027-03-21"))
    }

    @Test fun seasons() {
        assertEquals(Season.Kind.ZIMA, k("2027-02-28"))
        assertEquals(Season.Kind.JARO, k("2027-03-01"))
        assertEquals(Season.Kind.LETO, k("2027-06-01"))
        assertEquals(Season.Kind.LETO, k("2027-08-31"))
        assertEquals(Season.Kind.PODZIM, k("2027-09-01"))
    }
}
