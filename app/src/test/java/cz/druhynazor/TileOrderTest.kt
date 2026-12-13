package cz.druhynazor

import org.junit.Assert.assertEquals
import org.junit.Test

class TileOrderTest {
    private val ids = listOf("zpravy", "dopis", "leky", "zabava", "pocasi", "radio")

    @Test fun bezPouzivaniZustaneVychoziPoradi() {
        assertEquals(ids, TileOrder.sort(ids, emptyMap()))
    }

    @Test fun nejpouzivanejsiNahoru() {
        val r = TileOrder.sort(ids, mapOf("radio" to 20.0, "zabava" to 8.0, "zpravy" to 12.0))
        assertEquals(listOf("radio", "zpravy", "zabava", "dopis", "leky", "pocasi"), r)
    }

    @Test fun jednoTuknutiNicNeprehodi() {
        assertEquals(ids, TileOrder.sort(ids, mapOf("radio" to 1.0)))
    }

    @Test fun noveZapnutaDlazdiceNaKonec() {
        val r = TileOrder.arrange(listOf("zpravy", "radio", "pocasi", "linka"), listOf("radio", "zpravy", "dopis", "pocasi"))
        assertEquals(listOf("radio", "zpravy", "pocasi", "linka"), r)
    }

    @Test fun staraTuknutiSlabnou() {
        assertEquals(5.0, TileOrder.decayed(10.0, 0, 14), 1e-9)
        assertEquals(10.0, TileOrder.decayed(10.0, 5, 5), 1e-9)
    }

    @Test fun noveVeciHnedNahoru() {
        assertEquals(listOf("rodina", "zpravy", "dopis", "leky"),
            TileOrder.newFirst(listOf("zpravy", "dopis", "rodina", "leky")) { it == "rodina" })
    }
}
