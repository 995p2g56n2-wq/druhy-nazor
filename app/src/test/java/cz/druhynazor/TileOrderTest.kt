package cz.druhynazor

import org.junit.Assert.assertEquals
import org.junit.Test

class TileOrderTest {
    private val ids = listOf("zpravy", "dopis", "leky", "zabava", "pocasi", "radio")

    @Test fun bezNastaveniVychoziPoradi() {
        assertEquals(ids, TileOrder.arrange(ids, emptyList()))
    }

    @Test fun posunNahoru() {
        assertEquals(listOf("radio", "zpravy", "dopis", "leky", "zabava", "pocasi"), TileOrder.moveIn(ids, "radio", "zpravy"))
    }

    @Test fun posunDolu() {
        assertEquals(listOf("dopis", "leky", "zpravy", "zabava", "pocasi", "radio"), TileOrder.moveIn(ids, "zpravy", "leky"))
    }

    @Test fun naSebeNic() {
        assertEquals(ids, TileOrder.moveIn(ids, "leky", "leky"))
    }

    @Test fun noveZapnutaDlazdiceNaKonec() {
        val r = TileOrder.arrange(listOf("zpravy", "radio", "pocasi", "linka"), listOf("radio", "zpravy", "dopis", "pocasi"))
        assertEquals(listOf("radio", "zpravy", "pocasi", "linka"), r)
    }
}
