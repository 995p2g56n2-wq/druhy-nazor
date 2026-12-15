package cz.druhynazor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Seznam originálů (Staňa 9. 12.): falešné banky, pošta, úřady a eDálnice musí být PODVOD s tvrdým důkazem
 * (to se blokuje). Pravé zprávy a běžné povídání s odkazem se zablokovat nesmí.
 */
class OriginalyTest {

    private fun check(sender: String?, text: String): ScamCheck.Result {
        val r = ScamCheck.check(text, sender)
        println("${r.level}${if (r.hard) " TVRDY" else ""} ${r.signs} | $sender | $text | ${r.reason}")
        return r
    }

    private fun blocked(sender: String?, text: String) {
        val r = check(sender, text)
        assertEquals(text, ScamCheck.Level.SCAM, r.level)
        assertTrue(text, r.hard)
    }

    private fun notBlocked(sender: String?, text: String) = assertFalse(text, check(sender, text).hard)

    private fun ok(sender: String?, text: String) = assertEquals(text, ScamCheck.Level.OK, check(sender, text).level)

    @Test fun falesneAdresyBank() {
        blocked("CSOB", "Vas ucet byl docasne omezen. Overte svou identitu: csob-overeni.com")
        blocked("KB", "Do Vaseho internetoveho bankovnictvi bylo pridano nove zarizeni Samsung. Pokud jste to nebyl vy, kliknete: kb-bezpecnost.net")
        blocked("BankID", "Vase Bankovni identita bude zrusena. Obnovte ji na bankid-cz.com")
        blocked("+420733111222", "CSOB: neobvykla aktivita na Vasem uctu. Overte: https://secure-bank-login.com")
    }

    @Test fun falesnaPostaUradyEnergie() {
        blocked("CeskaPosta", "Vase zasilka nemohla byt dorucena. Aktualizujte adresu: ceskaposta-cz.top/x")
        blocked("Ceska posta", "Balik nelze dorucit, chybi cislo domu. Doplnte do 24h na cpost.cz-info.top")
        blocked("+420733111222", "Ceska posta: vas balik je pozastaven, zaplatte 39 Kc na https://dorucovani-balik.xyz/a")
        blocked("+420777123456", "Mate nevyzvednutou platbu za dalnicni znamku. Uhradte: edalnice-cz.info")
        blocked("eDalnice", "Vase dalnicni znamka vyprsi. Prodlouzte: edalnice.cz-platba.shop")
        blocked("CEZ", "Mate preplatek 1840 Kc. Pro vraceni vyplnte: cez-vratka.com")
        blocked("+420733111222", "Financni sprava: mate preplatek na dani 3 450 Kc. Vyplnte udaje: https://vratka-dane.online")
        blocked("Vodafone", "Vase body vyprsi dnes! Uplatnete na vodafone-odmeny.com")
    }

    @Test fun cisloHnedJenUNejsilnejsihoDukazu() {
        // Falešná adresa napodobující originál = číslo se zapamatuje hned
        assertTrue(check("CSOB", "Vas ucet byl docasne omezen. Overte svou identitu: csob-overeni.com").strong)
        // Odkaz jinam je tvrdý důkaz (zpráva se zablokuje), ale číslo až po druhé takové zprávě
        val r = check("+420733111222", "CSOB: neobvykla aktivita na Vasem uctu. Overte: https://secure-bank-login.com")
        assertTrue(r.hard)
        assertFalse(r.strong)
    }

    @Test fun novyWebSamNeblokuje() {
        // Jen odkaz (případně spěch nebo balík): nový web jen varuje
        assertFalse(ScamCheck.otherScamSign(check("+420733111222", "Ahoj, mrkni na https://novy-obchod.cz").signs))
        assertFalse(ScamCheck.otherScamSign(listOf("Odkaz", "Spěchá", "Jako doručení")))
        // Chce peníze, kódy nebo se tváří jako banka: s novým webem blokovat
        assertTrue(ScamCheck.otherScamSign(check("+420733111222", "Vas balik ceka, doplatte 39 Kc na https://novy-obchod.cz").signs))
        assertTrue(ScamCheck.otherScamSign(check("+420733111222", "Z banky: overte svuj ucet na https://novy-obchod.cz").signs))
    }

    @Test fun schovanyOdkazJePodvodAleBlokujeAzServer() {
        val r = check("+420733111222", "Spořitelna: Váš účet bude zablokován, potvrďte údaje na bit.ly/3abc")
        assertEquals(ScamCheck.Level.SCAM, r.level)
        assertFalse(r.hard)
    }

    @Test fun noveCisloAWhatsAppJePodvod() {
        assertEquals(ScamCheck.Level.SCAM, check("+420601222333", "Mami tohle je moje nove cislo, napis mi na whatsapp").level)
        // Samotné nové číslo jen POZOR (vnouče si číslo opravdu může změnit)
        assertEquals(ScamCheck.Level.WARN, check("+420605111222", "Babi, mam nove cislo, tohle stare uz neplati. Pepa").level)
    }

    @Test fun praveZpravyProjdou() {
        ok("O2", "Vase faktura je pripravena. Detail na www.o2.cz/faktura")
        ok("4603", "Vas overovaci kod je 482913. Nikomu ho nesdelujte.")
        ok("CSOB", "Platba kartou 459 Kc u ALBERT byla provedena. CSOB")
        ok("KB", "KB: Prihlaseni do Moje banka z noveho zarizeni. Pokud jste to nebyl vy, volejte 800 521 521.")
        ok("Kaufland", "Vikendova akce! Platba kartou CSOB -10 %. Vice na kaufland.cz/akce")
        ok("Zasilkovna", "Zasilka 123 je pripravena na vydejnim miste. Sledovani: https://tracking.packeta.com/cs/?id=Z123")
        ok("CeskaPosta", "Zasilka RR123CZ bude dnes dorucena. Sledovani: https://www.postaonline.cz/trackandtrace")
        ok("eDalnice", "Vase elektronicka dalnicni znamka plati do 12.1. Prodlouzit muzete na edalnice.cz")
        ok("Alza", "Vase objednavka je pripravena k vyzvednuti v AlzaBoxu. Platba pres Bankovni identitu probehla. alza.cz/muj-ucet")
    }

    @Test fun beznePovidaniSOdkazemSeNeblokuje() {
        notBlocked("+420605111222", "Ahoj, jdu na koncert do O2 areny, listky jsou na ticketportal.cz")
        notBlocked("+420605111222", "Cetl jsi to o CEZ? https://www.idnes.cz/ekonomika/cez-zdrazuje")
        notBlocked("+420605111222", "Mrkni na portfolio.cz/fotky, to je muj novy web")
        notBlocked("+420605111222", "Ahoj, posilam odkaz na fotky z oslavy https://photos.app.goo.gl/abc")
        notBlocked("+420605111222", "Muj novy eshop: rb-moda.cz, mrkni")
        notBlocked(null, "Koukni na posta.sk/sluzby a na znamka.eu")
    }

    /** Staňa 15. 12.: pravá SMS z Balíkovny vyplašila rodinu. Pravá avíza pošty a přepravců musí projít. */
    @Test fun praveBalikyNeplasi() {
        ok("Balikovna", "Zasilka DR1234567890U je pripravena k vyzvednuti v Balikovne Ladna. Kod pro vyzvednuti: 482915. Vice na www.balikovna.cz")
        ok("CeskaPosta", "Zasilka RR123456789CZ je ulozena na poste Ladna. Vyzvednete do 22.12. https://b2c.cpost.cz/zasilky")
        ok("Ceska posta", "Vase zasilka DR1234567890U je pripravena v Balikovne. Detail: https://www.balikovna.cz/x")
        ok("CeskaPosta", "Zasilka DR1234567890U bude dnes dorucena. Dobirka 450 Kc, zaplatit muzete kartou. https://www.postaonline.cz/x")
        ok("BALIKOVNA", "Balikovna: zasilka DR1234567890U ceka ve vydejnim boxu, PIN pro otevreni 1234. Vyzvednete do 18.12.")
        ok("7979", "Ceska posta: zasilka DR1234567890U ceka v Balikovne. Kod pro vyzvednuti 482915. www.balikovna.cz")
        ok("+420731111222", "Ceska posta: zasilka DR1234567890U je pripravena v Balikovne. PIN pro vyzvednuti 482915.")
        ok("PPL CZ", "Zasilka ceka na ParcelShopu. Kod pro vyzvednuti 1234. https://ppl.cz/x")
        ok("DHL", "Vase zasilka bude dorucena zitra. Sledovani: https://www.dhl.com/cz-cs/x")
        ok("AlzaBox", "Zasilka ceka v AlzaBoxu. Kod 123456. https://alza.cz/x")
        ok("+420733111222", "Vas balik od DPD dorazi dnes, dobirka 990 Kc. Zaplatit muzete predem: https://www.dpd.com/cz/x")
    }

    @Test fun falesneBalikyDal() {
        blocked("Balikovna", "Vas balik nelze dorucit. Doplatte 49 Kc: https://balikovna-cz.com/p")
        blocked("CeskaPosta", "Zasilka ceka na doplatek cla 199 Kc: https://cpost-cz.online/x")
        blocked("PPL", "Balik nelze dorucit, doplnte adresu https://ppl-cz.top/x")
        blocked("+420733111222", "DHL: zasilka pozastavena, doplnte adresu https://dhl-doruceni.top/x")
        blocked("DPD", "Vas balik ceka, zaplatte 35 Kc https://dpd-cz.shop/a")
        assertEquals(ScamCheck.Level.SCAM, check("+420733111222", "Balikovna: vas balik ceka, uhradte poplatek 35 Kc https://bit.ly/abc").level)
        // Pravý web, ale chce kód poslat nebo psát na WhatsApp: pořád hlásit
        assertTrue(check("+420733111222", "Ceska posta: posli mi kod z SMS, jinak balik nedorucime. www.balikovna.cz").level != ScamCheck.Level.OK)
    }
}
