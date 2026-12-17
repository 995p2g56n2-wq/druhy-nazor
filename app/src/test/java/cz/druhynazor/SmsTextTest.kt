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
        val tail = SmsText.clean("Odpovězte ANO = v pořádku, NE = podvod.")
        val body = SmsText.fit(SmsText.clean("Od 777123456: " + "Vaše zásilka čeká na doplatek 35 Kč, zaplaťte zde https://x.y/abc ".repeat(5)),
            SmsText.ONE_SMS - head.length - tail.length - 2)
        val text = listOf(head, body, tail).joinToString("\n")
        assertTrue(text.length <= SmsText.ONE_SMS)
        assertTrue(gsm(text))
        assertTrue(text.endsWith("NE = podvod."))
    }

    @Test fun fitCutsAtWord() {
        assertEquals("jedna dva...", SmsText.fit("jedna dva tri ctyri", 13))
        assertEquals("kratke", SmsText.fit("kratke", 160))
    }

    @Test fun limits() {
        assertEquals(160, SmsText.limit(1))
        assertEquals(306, SmsText.limit(2))
    }

    @Test fun penizeChceNekdoPoSeniorovi() {
        assertEquals("chce penize", SmsText.plain("Chce peníze"))
        assertEquals("chce kod z SMS", SmsText.plain("Kód z SMS", male = false))
        val a = SmsText.alert("777", listOf("Spěchá", "Chce peníze"), emptyList(), "Posli mi penize")
        assertEquals("Od 777, chce penize, tlaci ke spechu: \"Posli mi penize\"", a)
    }

    /** Staňa 17. 12.: z „Zacatek:...“ nešlo poznat nic. Rodina musí vidět text zprávy a důvod, vše v jedné SMS. */
    @Test fun rodinaVidiTextZpravy() {
        val body = "Darek k Vanocum! Aktivujte si 10 GB zdarma na tmcz.cz/vanoce do nedele."
        val sms = SmsText.oneSms("Mamka: zablokovana SMS",
            SmsText.alert("Tescomobile", listOf("Odkaz jinam", "Odkaz"), listOf("tmcz.cz"), body), "ANO 3 = v pořádku, NE 3 = podvod")
        println(sms)
        assertTrue(sms, sms.length <= SmsText.ONE_SMS)
        assertTrue(sms, sms.contains("Od Tescomobile, odkaz vede na tmcz.cz, ne na web firmy: \"Darek k Vanocum!"))
        assertTrue(sms, sms.endsWith("ANO 3 = v poradku, NE 3 = podvod"))
    }
}
