package cz.druhynazor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsTextTest {
    private fun gsm(s: String) = s.all { it == '\n' || it.code in 32..126 }

    @Test fun removesDiacriticsAndEmoji() {
        assertEquals("Postarano: Zkouska vysla \"ANO\" - ok...", SmsText.clean("Postaráno: ✅ Zkouška vyšla „ANO“ – ok…"))
    }

    @Test fun oneSmsAlert() {
        val head = SmsText.clean("Postaráno: Babi: podezřelá SMS")
        val tail = SmsText.clean("Odpovězte NE 3 = podvod, ANO 3 = v pořádku.")
        val body = SmsText.fit(SmsText.clean("Od 777123456: " + "Vaše zásilka čeká na doplatek 35 Kč, zaplaťte zde https://x.y/abc ".repeat(5)),
            SmsText.ONE_SMS - head.length - tail.length - 2)
        val text = listOf(head, body, tail).joinToString("\n")
        assertTrue(text.length <= SmsText.ONE_SMS)
        assertTrue(gsm(text))
        assertTrue(text.endsWith("ANO 3 = v poradku."))
    }

    @Test fun fitCutsAtWord() {
        assertEquals("jedna dva...", SmsText.fit("jedna dva tri ctyri", 13))
        assertEquals("kratke", SmsText.fit("kratke", 160))
    }

    @Test fun limits() {
        assertEquals(160, SmsText.limit(1))
        assertEquals(306, SmsText.limit(2))
    }

    @Test fun duvodyObycejnymiSlovy() {
        assertEquals("Chce poslat peníze a má podezřelý odkaz.", SmsText.reasons(listOf("Odkaz", "Chce peníze", "Spěchá")))
        assertEquals("Chce zaplatit přes odkaz.", SmsText.reasons(listOf("Odkaz", "Chce zaplatit")))
        assertEquals("", SmsText.reasons(emptyList()))
    }

    @Test fun celeUpozorneniJednaSms() {
        val head = SmsText.clean("Nebojím se: Dědovi jsme zablokovali podvodnou SMS.")
        val tail = SmsText.clean("Odpovězte NE 9 = podvod, ANO 9 = v pořádku.")
        val a = SmsText.alert("+420777123456", listOf("Odkaz", "Nové číslo", "Chce peníze", "Spěchá"), emptyList(),
            "Ahoj mami, rozbil se mi telefon, tohle je moje nove cislo. Potrebuju rychle poslat penize, napis na WhatsApp.")
        val room = SmsText.ONE_SMS - head.length - tail.length - 2
        val text = listOf(head, SmsText.fit(SmsText.clean(a), room), tail).joinToString("\n")
        assertTrue(text, text.length <= SmsText.ONE_SMS)
        assertTrue(text, text.contains("Chce poslat penize. Od +420777123456. Pise: \"Ahoj mami"))
        assertTrue(gsm(text))
    }
}
