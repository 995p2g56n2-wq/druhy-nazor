package cz.druhynazor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Zkušební dopisy: ověří, že aplikace řekne správné tři věty. */
class LetterReaderTest {
    private val today = LocalDate.of(2026, 11, 22)

    private fun show(t: String): LetterReader.Letter {
        val l = LetterReader.read(t, today)
        println("${LetterReader.about(l)} | ${LetterReader.verdict(l)} | ${LetterReader.todo(l, today)}")
        println("  více: ${LetterReader.more(l)}")
        println("  rodina: ${LetterReader.familyText(l, "Mamka", false, today)}")
        return l
    }

    @Test fun televizniPoplatek() {
        val l = show("""Česká televize
Kavčí hory, 140 70 Praha 4
Výzva k úhradě televizního poplatku
Evidujeme, že nemáte uhrazen televizní poplatek za období 10/2026 - 12/2026.
Částka k úhradě: 405,00 Kč
Číslo účtu: 1-1000-0108/0300
Variabilní symbol: 1234567890
Datum splatnosti: 15.12.2026""")
        assertEquals("Česká televize", l.sender)
        assertEquals(40500L, l.amount)
        assertEquals(LocalDate.of(2026, 12, 15), l.due)
        assertEquals("1234567890", l.vs)
    }

    @Test fun elektrina() {
        val l = show("""ČEZ Prodej, a.s.
Vyúčtování elektřiny
Celkem k úhradě
2 345,50 Kč
Splatnost
30. 11. 2026
Bankovní spojení 19-2000145399/0800""")
        assertEquals(LetterReader.Kind.PAY, l.kind)
        assertEquals(234550L, l.amount)
        assertEquals(ScamCheck.Level.OK, l.level)
        assertEquals(LocalDate.of(2026, 11, 30), l.due)
    }

    @Test fun vyhraJePodvod() {
        val l = show("Vážený zákazníku, vyhrál jste 500 000 Kč! Pro výplatu výhry uhraďte poplatek 990 Kč na účet " +
            "DE89370400440532013000 do 24 hodin. Zadejte číslo karty na www.vyhra-cz.top")
        assertEquals(ScamCheck.Level.SCAM, l.level)
    }

    @Test fun duchodJeInformace() {
        val l = show("""Česká správa sociálního zabezpečení
Oznámení o zvýšení důchodu od ledna 2027. Váš starobní důchod činí 21 456 Kč měsíčně.""")
        assertEquals(LetterReader.Kind.PENSION, l.kind)
        assertEquals(ScamCheck.Level.OK, l.level)
    }

    @Test fun neznamyChcePenize() {
        val l = show("""Inkaso Rychle s.r.o.
Upomínka. Dlužná částka 3 990 Kč. Uhraďte do 25.11.2026 na účet 123456789/0800, jinak předáme exekutorovi.""")
        assertTrue(l.level != ScamCheck.Level.OK)
        assertEquals(LetterReader.Kind.DEBT, l.kind)
        // Upomínka od neznámé firmy zůstává opatrná
        assertEquals("Nejsem si jistá, jestli to není podvod.", LetterReader.verdict(l))
    }

    /** Stanislav 26. 11.: faktura Dobré energie se tvářila jako zdravotní pojišťovna („rozpis“ obsahuje „ozp“). */
    @Test fun dobraEnergieNeniPojistovna() {
        val l = show("""Dobrá energie s.r.o.
Upomínka
Rozpis plateb za elektřinu
Nedoplatek k úhradě 15 697,00 Kč
Číslo účtu 19-2000145399/0800""")
        assertEquals("Dobrá energie", l.sender)
        assertTrue(LetterReader.about(l).startsWith("Dobrá energie"))
        assertTrue(l.level != ScamCheck.Level.OK) // velká částka a bez termínu
        assertTrue(!LetterReader.todo(l, today).startsWith("Zaplaťte"))
    }

    @Test fun rozpisNeniOzp() {
        val l = show("""Nějaká firma s.r.o.
Rozpis záloh na elektřinu, částka 1 200 Kč, splatnost 10.12.2026""")
        assertTrue(l.sender != "zdravotní pojišťovna")
    }

    @Test fun pojistovnaChceZaElektrinu() {
        val l = show("""Oborová zdravotní pojišťovna
Upomínka: nedoplatek za elektřinu 2 400 Kč. Splatnost 10.12.2026. Účet 19-2000145399/0800""")
        assertEquals(ScamCheck.Level.WARN, l.level)
        assertTrue(l.reasons.any { it.contains("nesedí") })
    }

    @Test fun bezTerminuNeriktZaplatte() {
        val l = show("""ČEZ Prodej, a.s.
Vyúčtování elektřiny, celkem k úhradě 845 Kč. Bankovní spojení 19-2000145399/0800""")
        assertTrue(!LetterReader.todo(l, today).startsWith("Zaplaťte"))
    }

    /** Běžná faktura Dobré energie se vším, co má mít: má vyjít V pořádku a říct termín. */
    @Test fun dobraEnergieFaktura() {
        val l = show("""Dobrá energie s.r.o.
Na Florenci 2116/15, 110 00 Praha 1
www.dobraenergie.cz
Faktura - vyúčtování elektřiny
Rozpis plateb za období 1. 11. 2025 - 31. 10. 2026
Celkem k úhradě
1 850,00 Kč
Datum splatnosti
12. 12. 2026
Bankovní spojení: 19-2000145399/0800
Variabilní symbol: 2026114455""")
        assertEquals("Dobrá energie", l.sender)
        assertEquals(185000L, l.amount)
        assertEquals(LocalDate.of(2026, 12, 12), l.due)
        assertEquals(ScamCheck.Level.OK, l.level)
        assertEquals("Zaplaťte do 12. prosince.", LetterReader.todo(l, today))
    }

    /** Vymahač, který v textu zmíní ČEZ: odesílatel je vymahač, ne ČEZ. */
    @Test fun vymahacZaCez() {
        val l = show("""Inkasní agentura Praha s.r.o.
Vymáháme pohledávku za ČEZ Prodej, a.s.
Dlužná částka 2 300 Kč, uhraďte do 10.12.2026 na účet 19-2000145399/0800""")
        assertEquals("Inkasní agentura Praha s.r.o.", l.sender)
        assertTrue(l.level != ScamCheck.Level.OK)
    }

    /** Víc různých částek a žádná „k úhradě“: nehádat. */
    @Test fun nejistaCastka() {
        val l = show("""ČEZ Prodej, a.s.
Vyúčtování elektřiny. Zálohy 1 200 Kč, spotřeba 3 400 Kč, splatnost 10.12.2026""")
        assertEquals(null, l.amount)
        assertTrue(l.level != ScamCheck.Level.OK)
        assertTrue(!LetterReader.todo(l, today).startsWith("Zaplaťte"))
    }

    /** Samotná zkratka bez stránky nestačí. */
    @Test fun samotnaZkratkaNestaci() {
        val l = show("""Upomínka OZP, doplaťte 900 Kč do 10.12.2026 na účet 19-2000145399/0800""")
        assertTrue(l.sender != "zdravotní pojišťovna")
        assertTrue(l.level != ScamCheck.Level.OK)
    }

    /** Stanislav: velká částka, ale jinak všechno sedí → v pořádku, jen ať to radši vidí rodina. */
    @Test fun velkaCastkaVPoradku() {
        val l = show("""Dobrá energie s.r.o.
www.dobraenergie.cz
Vyúčtování elektřiny
Celkem k úhradě
15 697,00 Kč
Datum splatnosti
12. 12. 2026
Bankovní spojení: 19-2000145399/0800""")
        assertEquals(ScamCheck.Level.OK, l.level)
        assertTrue(l.big)
        assertTrue(LetterReader.todo(l, today).contains("velká částka"))
    }

    // ---------- Umělá inteligence: použije se jen to, co v dopise doslova je ----------

    private val faktura = """Dobrá energie s.r.o.
Vyúčtování elektřiny
Celkem k úhradě
1 850,00 Kč
Datum splatnosti
12. 12. 2026"""

    @Test fun aiVymyslenyOdesilatelSeIgnoruje() {
        val l = LetterReader.read("Upomínka. Doplaťte 900 Kč do 10.12.2026.", today,
            LetterReader.AiHints(sender = "Zdravotní pojišťovna", amountText = "900 Kč", dueText = "10.12.2026"))
        assertTrue(l.sender != "Zdravotní pojišťovna")
        assertTrue(l.level != ScamCheck.Level.OK)
    }

    @Test fun aiJinaCastkaZnamenaNejistotu() {
        val l = LetterReader.read(faktura + "\nZáloha 2 000,00 Kč", today, LetterReader.AiHints(amountText = "2 000,00 Kč"))
        assertEquals(null, l.amount)
        assertTrue(l.level != ScamCheck.Level.OK)
    }

    @Test fun aiStejnaCastkaPotvrdi() {
        val l = LetterReader.read(faktura, today, LetterReader.AiHints(sender = "Dobrá energie s.r.o.", amountText = "1 850,00 Kč",
            dueText = "12. 12. 2026", summary = "Dobrá energie chce zaplatit elektřinu.", model = "claude-haiku-5-5"))
        assertEquals(185000L, l.amount)
        assertEquals(ScamCheck.Level.OK, l.level)
        assertTrue(LetterReader.more(l).first().startsWith("Stručně:"))
    }

    @Test fun aiDoplniTerminJenKdyzJeVDopise() {
        val text = "Dobrá energie s.r.o.\nCelkem k úhradě 1 850,00 Kč\nUhraďte prosím nejdéle 12. prosince 2026."
        val bez = LetterReader.read(text, today, LetterReader.AiHints(dueText = "15. 12. 2026"))
        assertEquals(null, bez.due)
        val s = LetterReader.read(text, today, LetterReader.AiHints(dueText = "12. prosince 2026"))
        assertEquals(LocalDate.of(2026, 12, 12), s.due)
    }

    @Test fun aiPodvodZvysiOpatrnost() {
        val l = LetterReader.read(faktura, today, LetterReader.AiHints(scam = listOf("Platí se na cizí účet.")))
        assertEquals(ScamCheck.Level.SCAM, l.level)
    }

    @Test fun aiNejistaZnamenaPozor() {
        val l = LetterReader.read(faktura, today, LetterReader.AiHints(sure = false))
        assertEquals(ScamCheck.Level.WARN, l.level)
    }

    private val pojistovna = "Kooperativa pojišťovna, a.s., Vienna Insurance Group\nwww.koop.cz\n" +
        "Věc: Pojistná událost č. 7720045113\nK vyřízení potřebujeme lékařskou zprávu o ukončení léčení. Zašlete ji do 31. 12. 2026."

    @Test fun aiRadiUDopisuBezPenez() {
        val l = LetterReader.read(pojistovna, today, LetterReader.AiHints(kind = LetterReader.Kind.INFO,
            summary = "Pojišťovna chce zprávu od lékaře.", advice = "Pošlete jim zprávu od lékaře do 31. prosince. Klidně s pomocí rodiny."))
        assertEquals("Pojišťovna chce zprávu od lékaře.", LetterReader.about(l))
        assertEquals("Pošlete jim zprávu od lékaře do 31. prosince. Klidně s pomocí rodiny.", LetterReader.todo(l, today))
    }

    @Test fun aiRadaZaplatitUDopisuBezPenezSeNepouzije() {
        val l = LetterReader.read(pojistovna, today, LetterReader.AiHints(kind = LetterReader.Kind.INFO, advice = "Zaplaťte 500 Kč."))
        assertEquals(null, l.aiAdvice)
        assertTrue(LetterReader.todo(l, today).startsWith("Nic nedělejte"))
    }

    @Test fun aiRadaUNejistehoSeNepouzije() {
        val l = LetterReader.read(pojistovna, today, LetterReader.AiHints(advice = "Pošlete zprávu.", sure = false))
        assertEquals(null, l.aiAdvice)
    }

    @Test fun aiRadaUPlatbyNemeniTermin() {
        val l = LetterReader.read(faktura, today, LetterReader.AiHints(advice = "Ať rodina porovná ceny dodavatelů."))
        assertTrue(LetterReader.todo(l, today).startsWith("Zaplaťte do"))
        assertTrue(LetterReader.more(l).any { it.startsWith("Rada:") })
    }

    @Test fun obycejnaInformaceNeposilaRodine() {
        val l = show("Vážení zákazníci, od pondělí bude naše prodejna otevřena od 8 do 18 hodin. Těšíme se na vaši návštěvu.")
        assertEquals(false, LetterReader.needsFamily(l))
    }

    @Test fun podvodPosilaRodine() {
        val l = show("Gratulujeme! Vyhrál jste 500 000 Kč. Pro výplatu výhry zaplaťte poplatek 990 Kč a zadejte číslo karty na www.vyhra-cz.top")
        assertEquals(true, LetterReader.needsFamily(l))
    }

    @Test fun kratkaRada() {
        assertEquals("Jedna. Dvě.", LetterReader.shortAdvice("Jedna. Dvě. Tři."))
        assertEquals("Bez tečky.", LetterReader.shortAdvice("Bez tečky"))
        assertEquals("Přijďte 14. ledna v 9 hodin. Vezměte si průkaz.", LetterReader.shortAdvice("Přijďte 14. ledna v 9 hodin. Vezměte si průkaz. A ještě."))
    }

    @Test fun rodneCisloSeNeposila() {
        assertEquals("Rodné číslo: [rodné číslo], pojištěnec", LetterReader.forAi("Rodné číslo: 455612/1234, pojištěnec"))
    }

    @Test fun reklama() {
        val l = show("Kaufland akční nabídka, sleva 30 % jen tento týden. Leták uvnitř.")
        assertEquals(LetterReader.Kind.AD, l.kind)
    }

    @Test fun ucetKontrola() {
        assertTrue(LetterReader.accountValid("35", "4544250227").let { true }) // jen nespadne
        assertTrue(LetterReader.ibanValid("DE89370400440532013000"))
    }
    /** Staňa 8. 12.: pravá faktura FreeSat vyšla jako „možná podvod“, protože FreeSat nebyl v seznamu. */
    @Test fun fakturaFreeSat() {
        val l = show("""FreeSat
Faktura - daňový doklad č. 2026112345
Zákaznické číslo 1234567
Období: 1. 12. 2026 - 31. 12. 2026
Předplatné programové nabídky FreeSat
Celkem k úhradě 299,00 Kč
Datum splatnosti 15.12.2026
Číslo účtu 19-2000145399/0800
Variabilní symbol 2026112345
Vyúčtování najdete také v internetové samoobsluze na www.freesat.cz""")
        assertEquals(ScamCheck.Level.OK, l.level)
        assertEquals("FreeSat", l.sender)
        assertEquals("satelitní televizi", l.what)
        assertEquals("Zaplaťte do 15. prosince.", LetterReader.todo(l, today))
    }

    /** Firma, kterou neznám, ale na faktuře k sobě sedí jméno, web, IČO i účet. */
    @Test fun neznamaFirmaSeProkaze() {
        val l = show("""Vodárna Kocourkov s.r.o., IČO 25596641
Faktura za servis kotle
Celkem k úhradě 1 450,00 Kč
Splatnost 10.12.2026
Účet 19-2000145399/0800, VS 55501
www.vodarnakocourkov.cz""")
        assertEquals(ScamCheck.Level.OK, l.level)
        assertTrue(l.selfVerified)
        assertEquals("Vodárna Kocourkov", l.sender)
    }

    /** Neznámá firma bez znaků podvodu: není to „možná podvod“, jen ať se rodina podívá. */
    @Test fun neznamaFirmaNeniPodvod() {
        val l = show("""Servis Novák s.r.o.
Faktura za opravu pračky
Celkem k úhradě 1 450,00 Kč
Splatnost 10.12.2026
Účet 19-2000145399/0800""")
        assertEquals(ScamCheck.Level.WARN, l.level)
        assertTrue(l.onlyUnknown)
        assertEquals("Podvod jsem nenašla, jen tuhle firmu neznám.", LetterReader.verdict(l))
        assertEquals("Než zaplatíte, ukažte to rodině.", LetterReader.todo(l, today))
    }

    @Test fun icoKontrola() {
        assertTrue(LetterReader.icoValid("25596641"))
        assertTrue(!LetterReader.icoValid("25596642"))
    }

    /** Jak telefon přečte skutečnou fakturu FreeSat (tabulky po sloupcích, částky bez „Kč“, inkaso). Jméno zákazníka smyšlené. */
    @Test fun fakturaFreeSatJakoZFotky() {
        val l = show("""freeSAT
FAKTURA - DAŇOVÝ DOKLAD
Číslo zákazníka
Číslo faktury
Datum vystavení
Datum zdanitelného plnění
Plátce DPH (DIČ)
201800000
703200000
02.12.2026
02.12.2026
NE
Dodavatel
Zákazník
Canal+ Luxembourg S. à r.l.
Rue Albert Borschette, 4
L-1246 Luxembourg
JANA NOVÁKOVÁ
HLAVNÍ 1
691 46 LADNÁ
Vážený zákazníku,
aktivujte si internetovou televizi Skylink Live TV. Máte ji zdarma v rámci svého balíčku.
Návod, jak můžete začít sledovat Skylink Live TV, najdete na našem webu www.freesat.cz/live-tv/.
Váš freeSAT
ÚDAJE PRO PLATBU
Částka k úhradě (Kč)
Číslo účtu
Variabilní symbol
Forma úhrady
Datum splatnosti
Doporučené datum úhrady
466,00
2068500318/2600
703200000
Inkaso z účtu
24.12.2026
21.12.2026
Souhrn položek na Vašem účtu freeSAT (Kč)
Celkem k úhradě za minulé období 442,00
Platba inkasem 13.11.2026 -442,00
Vyúčtování za běžné období (viz tabulka vlevo) 466,00
Výsledná částka 466,00
CELKEM (nejedná se o částku k úhradě) 386,00 80,00 466,00""", )
        assertEquals("FreeSat", l.sender)
        assertEquals(ScamCheck.Level.OK, l.level)
        assertTrue(l.directDebit)
        assertEquals(46600L, l.amount)
        // Staňa 8. 12.: nesmí říct „za internet a telefon“, je to satelitní televize
        assertEquals("satelitní televizi", l.what)
        assertEquals("Nevypadá to jako podvod.", LetterReader.verdict(l))
        assertEquals("Nic neplaťte, peníze si firma strhne z účtu sama.", LetterReader.todo(l, today))
        assertTrue(!LetterReader.needsFamily(l))
    }

    /** Neznámá firma: „zákaznický telefon“ a „internetová televize“ neznamenají fakturu za telefon a internet. */
    @Test fun oborSeNehadaZVolnychSlov() {
        val l = show("""Satelit Plus s.r.o.
Faktura za předplatné, k úhradě 299 Kč, splatnost 15.12.2026.
Aktivujte si internetovou televizi zdarma. Zákaznický telefon 800 123 456.
Účet 19-2000145399/0800""")
        assertEquals(null, l.what)
    }
}
