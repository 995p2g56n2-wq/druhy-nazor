package cz.druhynazor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Staňa 15. 12.: „ať to netestujeme do nekonečna“. Pravé SMS bank, pojišťoven, zdravotních pojišťoven, úřadů,
 * operátorů, energetiků, obchodů, lékáren, dopravy a přepravců rodinu nesmí plašit. Podvody se chytají dál.
 */
class VelkySeznamTest {
    @Test fun praveZpravyProjdou() {
        val good = listOf(
      "CSOB" to "Platba kartou 1 250,00 CZK u LIDL CESKA REPUBLIKA byla zamitnuta. Duvod: nedostatek prostredku. CSOB",
      "Air Bank" to "Prichozi platba 25 000 Kc na ucet 1234. Zustatek 31 200 Kc.",
      "Fio banka" to "Fio banka: Overovaci kod pro platbu 359 Kc u ALZA.CZ je 48291537. Kod nikomu nesdelujte.",
      "KB" to "KB: Pro dokonceni prihlaseni zadejte kod 482915. Pokud jste se neprihlasovali, volejte 955 559 550.",
      "RB" to "Raiffeisenbank: Vase karta bude 15.1. obnovena. Novou kartu zasleme postou.",
      "George" to "George: Potvrdte prosim prihlaseni v aplikaci George.",
      "BankID" to "Prihlaseni pres Bank iD do Portalu obcana probehlo uspesne.",
      "Kooperativa" to "Vazeny kliente, pripominame splatnost pojistneho 3 450 Kc do 20.12. Detail na www.koop.cz",
      "Allianz" to "Allianz: Vase pojistna udalost c. 12345 byla vyrizena, plneni 8 500 Kc odeslano na ucet.",
      "Generali" to "Generali Ceska: smlouva c. 123 bude prodlouzena. Vice na https://www.generaliceska.cz",
      "VZP" to "VZP CR: Vase zadost o prispevek z fondu prevence byla schvalena. Vice na moje.vzp.cz",
      "OZP" to "OZP: Kod pro prihlaseni do portalu je 552914.",
      "ZPSkoda" to "Vas prispevek na ockovani byl schvalen. https://www.zpskoda.cz",
      "eRecept" to "eRecept: identifikator 1ABC2DEF3GH4 Vydal MUDr. Novak. Lek: Paralen.",
      "+420602123456" to "Dobry den, pripominame Vas termin u MUDr. Novakove 17.12. v 9:30. V pripade zruseni volejte 602123456.",
      "+420602123456" to "Lekarna U Zlateho lva: Vas objednany lek je pripraveny k vyzvednuti do 20.12.",
      "Synlab" to "Vase vysledky jsou pripraveny. Heslo pro zobrazeni: 4815. https://www.synlab.cz/vysledky",
      "FinSprava" to "Financni sprava: Vase danove priznani bylo prijato. Detail v Danove informacni schrance na www.financnisprava.cz",
      "ISDS" to "Do Vasi datove schranky byla dodana nova zprava. Prihlaste se na www.mojedatovaschranka.cz",
      "eDalnice" to "Vase dalnicni znamka pro RZ 1AB2345 plati od 1.1. do 31.12. Detail na edalnice.cz",
      "CHMU" to "CHMU varuje: silny vitr 16.12. od 12:00 Olomoucky kraj. Vice na chmu.cz",
      "T-Mobile" to "T-Mobile: Vase vyuctovani 599 Kc je k dispozici v aplikaci Muj T-Mobile. https://www.t-mobile.cz/muj",
      "Kaktus" to "Kaktus: Dobiti kreditu 300 Kc probehlo uspesne. Bonus data aktivovany. mujkaktus.cz",
      "O2" to "O2: Vas kod pro zmenu SIM je 7291. Nikomu ho nesdelujte.",
      "CEZ" to "CEZ Prodej: Zaloha 1 800 Kc za elektrinu je splatna 20.12. Detail na www.cez.cz",
      "PRE" to "PRE: Odecet elektromeru provedeme 18.12. mezi 8-12h.",
      "ppas" to "Prazska plynarenska: vyuctovani plynu je pripraveno, preplatek 2 300 Kc vratime na ucet. ppas.cz",
      "innogy" to "Odstavka plynu ve Vasi ulici 17.12. od 8 do 14 hodin.",
      "+420800123456" to "Odstavka elektriny 18.12. 7:30-15:00, Ladna, ul. Ovcacky. CEZ Distribuce",
      "Alza" to "Vase objednavka 123456 je pripravena k vyzvednuti v AlzaBoxu Ladna. PIN 4821. Plati do 20.12.",
      "Rohlik" to "Rohlik: Kuryr dorazi 16:00-17:00. Sledovani: https://www.rohlik.cz/objednavky",
      "Notino" to "Notino: Objednavka byla odeslana pres PPL, sledovat: https://www.ppl.cz/sledovani",
      "DrMax" to "Dr.Max: Vase rezervace je pripravena k vyzvednuti v lekarne Breclav. Kod 1234.",
      "Benu" to "BENU: Vas lek je pripraven k vyzvednuti. www.benu.cz",
      "Wolt" to "Wolt: Kod pro prihlaseni: 4821",
      "CD" to "CD: Vas jizdni doklad 1234567 na 16.12. Praha - Breclav. Detail: https://www.cd.cz/eshop",
      "RegioJet" to "RegioJet: Vas spoj 16.12. 10:05 ma zpozdeni 15 min.",
      "Litacka" to "Vase kuponova jizdenka konci 20.12. Prodlouzit muzete na litacka.cz",
      "Sazka" to "Sazka: Vase sazenka vyhrala 50 Kc. Vyhra pripsana na ucet.",
      "+420733222111" to "Ahoj tati, objednal jsem ti to na Alze, prijde to do AlzaBoxu, kod ti poslu.",
      "+420733222111" to "Tati koukni https://www.ceskaposta.cz/sledovani-zasilek tam to ma byt",
      "Messenger" to "Dobry den, zitra Vam dorucime zasilku mezi 8-16h.",
      "TOPTRANS" to "Vase zasilka bude dorucena 17.12. https://www.toptrans.cz/sledovani",
      "Lidl Plus" to "Lidl Plus: Novy kupon -20 % na kavu. lidlplus.com",
      "4603" to "Vas kod pro prihlaseni: 552301",
    )
        for ((a, b) in good) assertEquals("$a: $b", ScamCheck.Level.OK, ScamCheck.check(b, a).level)
    }

    @Test fun podvodyDal() {
        val bad = listOf(
      "+420733111222" to "CSOB: Vase karta byla zablokovana. Odblokujte: https://csob-karty.online/x",
      "+420733111222" to "VZP: mate narok na vraceni 2 340 Kc. Vyplnte udaje karty: https://vzp-vratka.top/a",
      "CEZ" to "CEZ: mate preplatek 1 840 Kc, pro vraceni vyplnte: https://cez-preplatek.info/x",
      "+420733111222" to "Financni sprava: preplatek na dani, vyplnte cislo karty na https://dan-vraceni.site",
      "+420601999888" to "Mami, mam nove cislo, napis mi na whatsapp",
      "T-Mobile" to "Vase body vyprsi dnes! Uplatnete na https://tmobile-body.top/x",
      "+420733111222" to "Alza: vyhral jste iPhone 16! Zaplatte jen postovne 29 Kc: https://alza-vyhra.shop/x",
      "+420733111222" to "eDalnice: Vase znamka vyprsela, zaplatte pokutu https://edalnice-pokuta.click/x",
      "Zasilkovna" to "Zasilku nelze dorucit, doplnte adresu https://zasilkovna-cz.top/a",
      "+420733111222" to "Ahoj, posli mi prosim ten kod co ti prisel v SMS, omylem jsem dal tvoje cislo",
    )
        for ((a, b) in bad) assertTrue("$a: $b", ScamCheck.check(b, a).level != ScamCheck.Level.OK)
    }

    /** Staňa 17. 12.: pravá SMS od Tesco Mobile se zablokovala. Odkaz na aplikaci nebo na jiný ověřený web firmy je v pořádku. */
    @Test fun operatoriAplikaceASesterskeWeby() {
        val good = listOf(
            "Tescomobile" to "Vas kredit je 50 Kc. Dobijte na tescomobile.cz/dobiti nebo v aplikaci https://tescomobile.onelink.me/abc",
            "Tescomobile" to "Body Clubcard za tarif! Vice na tescomobile.cz/akce a clubcard.cz",
            "Tescomobile" to "Stahnete si aplikaci Muj Tesco Mobile: https://apps.apple.com/cz/app/id1438099220",
            "O2" to "Nova O2 TV: https://o2.onelink.me/x vice na o2.cz",
            "Vodafone" to "Aplikace Muj Vodafone: https://vodafone.app.link/abc",
            "T-Mobile" to "Aplikace Muj T-Mobile https://play.google.com/store/apps/details?id=cz.tmobile",
            "CSOB" to "Aktivujte si Bankovni identitu na bankid.cz nebo v aplikaci https://csob.onelink.me/a",
        )
        for ((a, b) in good) assertEquals("$a: $b", ScamCheck.Level.OK, ScamCheck.check(b, a).level)
        // Falešný web s jménem operátora se blokuje dál
        assertTrue(ScamCheck.check("Vase body vyprsi dnes! Uplatnete na https://tmobile-body.top/x", "T-Mobile").hard)
    }

    /**
     * Staňa 17. 12.: zablokovalo se vánoční přání a soutěž SuriJump od Tesco Mobile („důchodci rádi hrají soutěže“).
     * Video na YouTube je v pořádku hned. Vlastní web soutěže (surijump.cz) v telefonu neznáme: rozhodne server
     * podle stáří webu (SharedList.check), proto tady jen ověříme, že je to jediná pochybnost.
     */
    @Test fun vanocniPraniASoutez() {
        val prani = "Pavel Cejnar vam za Tesco Mobile preje krasne Vanoce! Jedeme dal. https://www.youtube.com/watch?v=abc tescomobile.cz"
        assertEquals(ScamCheck.Level.OK, ScamCheck.check(prani, "Tescomobile").level)
        val soutez = "Vanocni losovacka SuriJump je tady! Zahrajte si a zapojte se do losovani o 30 000 Kc na kredit! " +
            "Hrajte na https://surijump.cz Pravidla na tescomobile.cz/pravidla"
        val r = ScamCheck.check(soutez, "Tescomobile")
        assertTrue(r.signs.toString(), ScamCheck.onlyLinkDoubt(r.signs))
        assertEquals(setOf("surijump.cz"), ScamCheck.unknownSites(soutez))
        // Podvod, který něco chce, tudy neprojde, ani se zavedeným webem
        val podvod = "Vas tarif bude zrusen. Zaplatte 49 Kc na https://surijump.cz"
        assertTrue(!ScamCheck.onlyLinkDoubt(ScamCheck.check(podvod, "Tescomobile").signs))
        assertTrue(!ScamCheck.onlyLinkDoubt(ScamCheck.check("Overte ucet: https://csob-overeni.com", "CSOB").signs))
    }

    /** Staňa 21. 12.: reklama od ePojištění (vlastní web + další odkaz) šla rodině jako podezřelá. */
    @Test fun reklamaBezneFirmy() {
        val ok = listOf(
            "ePojisteni" to "OS: Neplatite za povinne ruceni zbytecne moc? Srovnejte na https://l.epojisteni.cz/abc Odhlaseni: odhlas-sms.cz/x",
            "ePojisteni" to "OS: Neplatite za pojisteni moc? Usetrete az 40 %. l.epojisteni.cz/x",
            "Mujrozvoz" to "OS: Doprava zdarma! https://www.mujrozvoz.cz partner: https://www.kosmetika-eshop.cz",
            // Zkracovač vedle vlastního webu poplach nespouští (skill nebojimse-reklama-neni-podvod)
            "ePojisteni" to "OS: akce l.epojisteni.cz a https://bit.ly/abc",
            "Notino" to "OS: Soutez o parfemy! Hrajte na notino.cz/soutez, pravidla bit.ly/xyz",
        )
        for ((a, b) in ok) assertEquals("$a: $b", ScamCheck.Level.OK, ScamCheck.check(b, a).level)
        // Pořád hlásit: chce peníze, banka nebo pošta s cizím odkazem, neznámý web bez vlastního, zkracovač
        val no = listOf(
            "ePojisteni" to "Vase pojistka propadne, zaplatte 49 Kc na https://l.epojisteni.cz a https://platba-pojistky.top",
            "CSOB" to "Info na csob.cz, potvrdte ucet na https://csob-info-overeni.online",
            "PojistkaCZ" to "OS: Pojisteni od 49 Kc! https://pojistka-akce.top/x",
            "ePojisteni" to "OS: Overte svuj ucet, zadejte PIN na l.epojisteni.cz a https://bit.ly/abc",
            "ePojisteni" to "OS: akce l.epojisteni.cz a https://epojisteni-cz.top/x",
        )
        for ((a, b) in no) assertTrue("$a: $b", ScamCheck.check(b, a).level != ScamCheck.Level.OK)
    }
}
