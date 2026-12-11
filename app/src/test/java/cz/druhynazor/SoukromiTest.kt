package cz.druhynazor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoukromiTest {
    // Stejné hodnoty spočítal server/seznam.py (funkce otisk): aplikace a server se musí shodnout.
    @Test fun otiskSediSeServerem() {
        assertEquals("0377f8a58d81cd588de4", Otisk.cisla("777123456"))
        assertEquals("e400af8a74ae4a1dba2f", Otisk.cisla("602111222"))
    }

    @Test fun rodinaDostaneJenKratkyZacatek() {
        val text = "Dobry den, vase zasilka ceka na doplatek 35 Kc. Zaplatte zde https://posta-cz.top/abc jinak se vrati odesilateli a ztratite ji."
        val a = SmsText.clean(SmsText.alert("777123456", listOf("Odkaz", "Chce zaplatit"), listOf("posta-cz.top"), text))
        assertTrue(a, a.startsWith("Od 777123456. Proc: Nekdo po nem chce zaplatit pres odkaz, Odkaz. Odkaz: posta-cz.top.".let { SmsText.clean(it) }))
        assertFalse(a.contains("ztratite"))
        val quoted = a.substringAfter("Zacatek: \"").removeSuffix("\"")
        assertTrue(quoted.length <= SmsText.EXCERPT)
    }
}
