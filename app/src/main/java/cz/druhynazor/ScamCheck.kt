package cz.druhynazor

/**
 * Jednoduchá kontrola zpráv přímo v telefonu (nic se nikam neposílá).
 * Společný seznam podvodných čísel a stránek ze serveru přidává SharedList.
 *
 * Reklama od známého odesílatele (Tesco Mobile, CCC, Kaufland…) rodinu neruší. Jméno odesílatele
 * ale podvodník umí napodobit, proto se nevěří samotnému jménu: odkaz ve zprávě musí vést
 * na oficiální stránku toho odesílatele a zpráva nesmí chtít kód, PIN, převod peněz ani psát jinam.
 */
object ScamCheck {

    enum class Level { OK, WARN, SCAM }

    /**
     * promo = reklama nebo informace od ověřeného odesílatele (důvod se ukáže v zelené kartě).
     * hard = podvod s tvrdým důkazem (falešná adresa, odkaz jinam než na originál, seznam podvodných webů,
     * čerstvě založený web s dalším znakem podvodu, rozhodnutí rodiny). Jen takovou zprávu aplikace zablokuje,
     * nikdy jen podle slov.
     * strong = nejsilnější důkaz (falešná adresa napodobující originál, světový seznam podvodných webů, rodina NE):
     * číslo odesílatele si aplikace zapamatuje hned. U ostatních tvrdých důkazů až po druhé takové zprávě
     * (číslo odesílatele SMS jde podvrhnout, Blocked.add).
     */
    data class Result(val level: Level, val reason: String, val signs: List<String>, val promo: Boolean = false,
                      val hard: Boolean = false, val strong: Boolean = false)

    /** danger = znak, kvůli kterému zprávu nikdy nebereme jako reklamu, ať je od kohokoli. */
    /**
     * soft = u známého nebo rodinou schváleného odesílatele (Tesco Mobile, O2…) to samo o sobě nevadí:
     * vyúčtování zmíní bankovní účet, upozornění zmíní PIN. Vadí jen, když zpráva chce kód nebo PIN poslat či říct.
     */
    private class Rule(val regex: Regex, val weight: Int, val sign: String, val reason: String,
                       val danger: Boolean = false, val soft: Boolean = false)

    private fun r(pattern: String) = Regex(pattern, setOf(RegexOption.IGNORE_CASE))

    // Koncovky adres, které poznáme i bez „http“ a „www“ (např. „temu.to/abc“ nebo „alza.cz“)
    private const val TLDS = "cz|sk|com|eu|net|org|info|top|xyz|to|me|io|app|shop|online|site|link|ly|co|de|at|pl|hu|uk|" +
        "biz|club|live|icu|vip|cc|ru|cn|store|click|buzz|life|space|website|fun|pw|tk|ml|ga|cf|gq|ws|su|tv|in|us|cloud"

    /** Adresy stránek ve zprávě (s „http“, s „www“ i holé „neco.cz/…“). */
    private val linkRegex = Regex(
        "(?<![\\w@.-])(?:https?://)?((?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\\.)+(?:$TLDS))(?![a-z0-9-])(?::\\d+)?(?:/\\S*)?",
        RegexOption.IGNORE_CASE
    )

    private val rules = listOf(
        Rule(r("(https?://|www\\.|bit\\.ly|klikn)"), 3,
            "Odkaz", "Ve zprávě je odkaz na neznámou stránku."),
        Rule(r("(doplat|uhra[dď]|zaplať|zaplat|poplat|nedoplat)"), 2,
            "Chce zaplatit", "Chce po vás zaplatit přes odkaz. Pošta ani úřady to takhle nedělají."),
        Rule(r("(nové číslo|nove cislo|rozbil.{0,3} se mi|ztratil.{0,12}(telefon|mobil))"), 4,
            "Nové číslo", "Někdo se vydává za vaše dítě nebo vnouče z neznámého čísla.", danger = true),
        Rule(r("(pošl\\w* (mi )?peníze|posl\\w* (mi )?penize|potřebuju.{0,20}peníze|potrebuju.{0,20}penize|" +
                "převe\\w* (\\w+ )?(peníze|penize|úspor|uspor|na (\\w+ )?účet|na (\\w+ )?ucet)|bezpečný účet|bezpecny ucet)"), 4,
            "Chce peníze", "Chce, abyste rychle poslali nebo převedli peníze.", danger = true),
        Rule(r("(kód z sms|kod z sms|\\bpin\\b|heslo|číslo karty|cislo karty|údaje (z |o )?kart|udaje (z |o )?kart|" +
                "přihlašovací|prihlasovaci|ověřovací kód|overovaci kod)"), 4,
            "Chce kód", "Chce kód, PIN nebo heslo. Banka se na ně nikdy neptá.", danger = true, soft = true),
        Rule(r("(z banky|vaše banka|vase banka|bankovní účet|bankovni ucet|policie|policist)"), 2,
            "Banka / policie", "Vydává se za banku nebo policii.", danger = true, soft = true),
        Rule(r("(do 24 hodin|ihned|\\bhned\\b|rychle|spěch|spech|okamžitě|okamzite|naléhav|naleha|posledni vyzva|poslední výzva)"), 1,
            "Spěchá", "Tlačí vás ke spěchu, abyste nestihli přemýšlet."),
        Rule(r("(whatsapp|telegram)"), 1,
            "Jinam psát", "Chce, abyste psali jinam.", danger = true),
        // Typické podvody přes Messenger a Facebook: ukradený účet kamaráda nebo vnoučete, bazar, „Jsi to ty?“
        Rule(r("((půjč|pujc)\\p{L}*.{0,40}(\\d{3}|peníz|penez|penize|korun|kč\\b|kc\\b|tisíc|tisic|litr|stovk)|" +
                "(\\d{3}|peníz|penez|penize|korun|tisíc|tisic|litr|stovk).{0,40}(půjč|pujc))"), 4,
            "Chce půjčit", "Chce půjčit peníze. Účet kamaráda nebo vnoučete mohl někdo ukrást. Zavolejte mu na číslo, které znáte.",
            danger = true),
        Rule(r("((?<!ne)(pošl|posl|přepiš|prepis|napiš|napis)\\p{L}*\\s+(\\p{L}+\\s+){0,3}(kód|kod|číslo z sms|cislo z sms)|" +
                "(přišel|prisel|přijde|prijde|dorazil) ti (\\p{L}+ )?(kód|kod)|(omylem|omylu).{0,40}(kód|kod|sms)|" +
                "\\dmístný kód|\\dmistny kod|ciferný kód|ciferny kod)"), 4,
            "Kód z SMS", "Chce kód, který vám přišel v SMS. S ním vám ukradne účet nebo peníze. Nikomu ho neposílejte.",
            danger = true, soft = true),
        Rule(r("(hlasuj|hlasoval|hlasování|hlasovani|dej\\p{L}* (mi |ji |jí |mu )?hlas|soutěž\\p{L}* (o |pro )|soutez\\p{L}* (o |pro ))"), 2,
            "Hlasování", "Prosí o hlas v soutěži. Přes takový odkaz podvodníci kradou účty na Facebooku."),
        Rule(r("((jsi|si|seš|ses) (to )?ty (na|v|ve) (tom |té |te |tý |ty |tomhle |tomto |této |teto )?(vide|fot|klip)|" +
                "podívej (se )?(co|jak) o tobě|podivej (se )?(co|jak) o tobe)"), 3,
            "Jsi to ty?", "Láká na video nebo fotku „s vámi“. Za odkazem bývá falešné přihlášení k Facebooku."),
        Rule(r("(přijetí platby|prijeti platby|přijmout (platbu|peníze)|prijmout (platbu|penize)|obdržet (platbu|peníze)|" +
                "obdrzet (platbu|penize)|vyzvedn\\p{L}* (si )?(platbu|peníze|penize))"), 4,
            "Za prodej", "Slibuje vám peníze za prodej přes odkaz. Kdo chce opravdu zaplatit, nepotřebuje údaje z vaší karty.",
            danger = true),
        Rule(r("((účet|ucet|stránk\\p{L}*|strank\\p{L}*) (bude |byl |byla )(\\p{L}+ )?(zablokov|smaz|deaktiv|zrušen|zrusen|pozastav)|" +
                "porušen\\p{L}* (zásad|pravidel|autorsk)|poruseni (zasad|pravidel|autorsk)|meta support|facebook support|" +
                "tým facebook|tym facebook)"), 2,
            "Zablokování", "Straší zablokováním účtu. Facebook takové zprávy přes chat neposílá.", danger = true, soft = true),
        Rule(r("(fotk\\p{L}*|foto|vyfo\\p{L}*) (\\p{L}+ )?(občank|obcank|občansk|obcansk|pasu|karty|kartu|platební|platebni)"), 4,
            "Chce doklad", "Chce fotku dokladu nebo platební karty. To nikomu neposílejte.", danger = true),
        Rule(r("(vyhr[aá]l|výhr|bitcoin|kryptom|investic|zhodnocení)"), 3,
            "Výhra / investice", "Slibuje výhru nebo snadný zisk."),
        Rule(r("(česká pošta|ceska posta|zásilk|zasilk|balík|balik|\\bppl\\b|\\bdpd\\b|zásilkovn)"), 1,
            "Jako doručení", "Tváří se jako zpráva od pošty nebo přepravce.")
    )

    private const val LINK_SIGN = "Odkaz"

    /** Chce kód, PIN nebo heslo poslat, přepsat nebo říct („nesdělujte“ a „neříkejte“ se nepočítá). */
    private val askSend = r("(?<!ne)(pošl|posl|přepiš|prepis|napiš|napis|sděl|sdel|nadiktuj|řekn|rekn|odešl|odesl|přečt|prect)" +
        "\\p{L}*\\s+(\\p{L}+\\s+){0,3}(kód|kod|pin|heslo|číslo z sms|cislo z sms)|omylem|omylu")

    /** Zpráva, která vám jen doručuje váš vlastní kód (přihlášení, platba kartou): „Váš ověřovací kód je 123456.“ */
    private val codeDelivery = r("(kód|kod|heslo|pin)\\p{L}*\\s*(je|:|-)?\\s*\\d{4,8}\\b|" +
        // „Kód pro vyzvednutí: 482915“, „PIN pro otevření boxu 1234“ (Balíkovna, Z-BOX, AlzaBox, ParcelShop)
        "(kód|kod|pin)\\s+(pro|k|na)\\s+[\\p{L}\\s]{1,40}?(je\\s+|:\\s*|-\\s*)?\\d{4,8}\\b|(kód|kod|heslo)[^.!?\\n]{0,50}\\s(je|:)\\s*\\d{4,8}\\b|" +
        "\\b\\d{4,8}\\s+(je )?(váš|vas|tvůj|tvuj)\\s+(\\p{L}+\\s+)?(kód|kod)")

    /**
     * Známí odesílatelé, u kterých se jméno neshoduje s adresou stránky (nebo jich mají víc).
     * Klíč = jméno odesílatele malými písmeny bez mezer a pomlček. Ostatní (Alza, Notino, Kaufland…)
     * poznáme samy: jméno odesílatele = název stránky (alza.cz).
     * Banky tu záměrně nejsou: banka odkaz v SMS neposílá.
     */
    private val knownSenders: Map<String, Pair<String, Set<String>>> = listOf(
        listOf("Tesco Mobile", "tescomobile", "tescomobilecz") to setOf("tescomobile.cz", "tescomobile.com"),
        listOf("Tesco", "tesco", "itesco", "tescocz", "clubcard") to setOf("tesco.cz", "itesco.cz", "clubcard.cz", "tesco.com"),
        listOf("CCC", "ccc", "cccshoes") to setOf("ccc.eu"),
        listOf("T-Mobile", "tmobile", "tmobilecz") to setOf("t-mobile.cz"),
        listOf("O2", "o2", "o2cz") to setOf("o2.cz", "o2tv.cz", "o2family.cz"),
        listOf("Vodafone", "vodafone", "vodafonecz") to setOf("vodafone.cz"),
        listOf("Kaufland", "kaufland") to setOf("kaufland.cz", "kaufland.com"),
        listOf("Lidl", "lidl", "lidlplus", "lidlcz") to setOf("lidl.cz", "lidl.com", "lidlplus.com"),
        listOf("Albert", "albert", "albertcz") to setOf("albert.cz"),
        listOf("Billa", "billa") to setOf("billa.cz"),
        listOf("Penny", "penny", "pennymarket") to setOf("penny.cz"),
        listOf("Globus", "globus") to setOf("globus.cz"),
        listOf("dm", "dm", "dmdrogerie") to setOf("dm.cz", "mojedm.cz"),
        listOf("Dr.Max", "drmax") to setOf("drmax.cz"),
        listOf("Rohlík", "rohlik", "rohlikcz") to setOf("rohlik.cz"),
        listOf("Košík", "kosik", "kosikcz") to setOf("kosik.cz"),
        listOf("Alza", "alza", "alzacz", "alzabox") to setOf("alza.cz", "alza.sk"),
        listOf("Mall", "mall", "mallcz") to setOf("mall.cz"),
        listOf("Notino", "notino") to setOf("notino.cz"),
        listOf("Datart", "datart") to setOf("datart.cz"),
        listOf("Pepco", "pepco") to setOf("pepco.cz", "pepco.eu"),
        listOf("Sinsay", "sinsay") to setOf("sinsay.com"),
        listOf("Deichmann", "deichmann") to setOf("deichmann.com", "deichmann.cz"),
        listOf("Baťa", "bata") to setOf("bata.com", "bata.cz"),
        listOf("Tchibo", "tchibo") to setOf("tchibo.cz"),
        listOf("IKEA", "ikea") to setOf("ikea.com", "ikea.cz"),
        listOf("Zásilkovna", "zasilkovna", "packeta", "zbox") to setOf("zasilkovna.cz", "packeta.com", "packeta.cz"),
        listOf("PPL", "ppl", "pplcz") to setOf("ppl.cz"),
        listOf("DPD", "dpd", "dpdcz") to setOf("dpd.cz", "dpd.com"),
        listOf("GLS", "gls", "glscz") to setOf("gls-group.eu", "gls-group.com", "gls-czech.com"),
        listOf("DHL", "dhl", "dhlcz") to setOf("dhl.cz", "dhl.com", "dhl.de"),
        listOf("WeDo", "wedo") to setOf("wedo.cz"),
        listOf("Geis", "geis") to setOf("geis.cz"),
        // Pošta posílá SMS jako „CeskaPosta“ i „Balikovna“ a odkazy na všechny své weby (Staňa 15. 12.: pravá SMS
        // z Balíkovny vyplašila rodinu)
        listOf("Česká pošta", "ceskaposta", "postaonline", "balikovna", "cpost", "posta") to
            setOf("ceskaposta.cz", "postaonline.cz", "cpost.cz", "balikovna.cz"),
        listOf("České dráhy", "cd", "ceskedrahy") to setOf("cd.cz"),
        listOf("RegioJet", "regiojet") to setOf("regiojet.cz", "regiojet.com"),
        // ---- Velký seznam firem, které v Česku posílají SMS (Staňa 15. 12.: „ať to netestujeme do nekonečna“) ----
        // Jen weby, které jsme ověřili (oficiální stránka nebo seznam úřadu), nebo web = přesně jméno firmy.
        // Sociální sítě a služby s cizím obsahem (Google, Facebook, Microsoft…) tu záměrně nejsou:
        // podvodník si na nich umí udělat vlastní stránku.
        // Banky a půjčky (falešné adresy hlídá Originaly.kt)
        listOf("Česká spořitelna", "csas", "ceskasporitelna", "sporitelna", "george") to setOf("csas.cz", "ceskasporitelna.cz", "servis24.cz"),
        listOf("ČSOB", "csob", "postovnisporitelna") to setOf("csob.cz", "postovnisporitelna.cz"),
        listOf("Komerční banka", "kb", "komercnibanka", "mojekb") to setOf("kb.cz", "mojekb.cz"),
        listOf("Raiffeisenbank", "raiffeisen", "raiffeisenbank", "rb", "rbcz") to setOf("rb.cz"),
        listOf("Moneta", "moneta", "monetabank") to setOf("moneta.cz"),
        listOf("Air Bank", "airbank") to setOf("airbank.cz"),
        listOf("Fio banka", "fio", "fiobanka") to setOf("fio.cz"),
        listOf("UniCredit", "unicredit", "unicreditbank") to setOf("unicreditbank.cz"),
        listOf("mBank", "mbank") to setOf("mbank.cz"),
        listOf("Creditas", "creditas") to setOf("creditas.cz"),
        listOf("Partners Banka", "partners", "partnersbanka") to setOf("partnersbanka.cz"),
        listOf("J&T Banka", "jtbanka") to setOf("jtbanka.cz"),
        listOf("Hello bank", "hellobank") to setOf("hellobank.cz"),
        listOf("Oberbank", "oberbank") to setOf("oberbank.cz"),
        listOf("Revolut", "revolut") to setOf("revolut.com"),
        listOf("Twisto", "twisto") to setOf("twisto.cz"),
        listOf("Home Credit", "homecredit") to setOf("homecredit.cz"),
        listOf("Cofidis", "cofidis") to setOf("cofidis.cz"),
        listOf("Essox", "essox") to setOf("essox.cz"),
        listOf("Bankovní identita", "bankid", "bankovniidentita") to setOf("bankid.cz", "bankovniidentita.cz"),
        listOf("Modrá pyramida", "modrapyramida") to setOf("modrapyramida.cz"),
        listOf("Buřinka", "burinka") to setOf("burinka.cz"),
        listOf("GoPay", "gopay") to setOf("gopay.com", "gopay.cz"),
        listOf("ComGate", "comgate") to setOf("comgate.cz"),
        // Pojišťovny
        listOf("Kooperativa", "koop", "kooperativa") to setOf("koop.cz"),
        listOf("ČPP", "cpp", "cppcz") to setOf("cpp.cz"),
        listOf("Allianz", "allianz") to setOf("allianz.cz"),
        listOf("Generali Česká", "generali", "generaliceska", "ceskapojistovna") to setOf("generaliceska.cz"),
        listOf("ČSOB Pojišťovna", "csobpoj", "csobpojistovna") to setOf("csobpoj.cz"),
        listOf("UNIQA", "uniqa") to setOf("uniqa.cz"),
        listOf("Direct", "direct") to setOf("direct.cz"),
        listOf("NN", "nn") to setOf("nn.cz"),
        listOf("Pillow", "pillow") to setOf("pillow.cz"),
        // Zdravotní pojišťovny (ověřeno na mzd.gov.cz, rozcestník služeb zdravotních pojišťoven)
        listOf("VZP", "vzp") to setOf("vzp.cz"),
        listOf("VoZP", "vozp") to setOf("vozp.cz"),
        listOf("ČPZP", "cpzp") to setOf("cpzp.cz"),
        listOf("OZP", "ozp") to setOf("ozp.cz"),
        listOf("ZP Škoda", "zps", "zpskoda") to setOf("zpskoda.cz"),
        listOf("ZP MV ČR", "zpmv", "zpmvcr") to setOf("zpmvcr.cz"),
        listOf("RBP", "rbp", "rbp213", "my213") to setOf("rbp-zp.cz", "rbp213.cz", "my213.cz"),
        listOf("eRecept", "erecept", "sukl") to setOf("sukl.cz"),
        // Úřady
        listOf("Finanční správa", "financnisprava", "fs") to setOf("financnisprava.cz", "mfcr.cz"),
        listOf("ČSSZ", "cssz") to setOf("cssz.cz"),
        listOf("Úřad práce", "uradprace", "upcr") to setOf("uradprace.cz"),
        listOf("Datová schránka", "datovaschranka", "isds") to setOf("mojedatovaschranka.cz"),
        listOf("Identita občana", "identitaobcana", "nia") to setOf("identitaobcana.cz"),
        listOf("Portál občana", "portalobcana", "gov", "govcz") to setOf("gov.cz"),
        listOf("Policie ČR", "policie", "policiecr") to setOf("policie.cz"),
        listOf("eDálnice", "edalnice") to setOf("edalnice.cz"),
        listOf("ČHMÚ", "chmu") to setOf("chmu.cz"),
        listOf("Hasiči", "hzscr", "hasici") to setOf("hzscr.cz"),
        // Operátoři
        listOf("Kaktus", "kaktus", "mujkaktus") to setOf("mujkaktus.cz"),
        listOf("Mobil.cz", "mobilcz") to setOf("mobil.cz"),
        listOf("Nordic Telecom", "nordictelecom", "nordic") to setOf("nordictelecom.cz"),
        listOf("SAZKAmobil", "sazkamobil") to setOf("sazkamobil.cz"),
        // Energie a voda
        listOf("ČEZ", "cez", "cezprodej", "cezdistribuce") to setOf("cez.cz", "cezdistribuce.cz", "skupinacez.cz"),
        listOf("E.ON", "eon") to setOf("eon.cz"),
        listOf("PRE", "pre", "prazskaenergetika") to setOf("pre.cz"),
        listOf("Pražská plynárenská", "ppas", "prazskaplynarenska") to setOf("ppas.cz"),
        listOf("Bohemia Energy", "bohemiaenergy") to setOf("bohemiaenergy.cz"),
        listOf("Centropol", "centropol") to setOf("centropol.cz"),
        listOf("MND", "mnd") to setOf("mnd.cz"),
        listOf("GasNet", "gasnet") to setOf("gasnet.cz"),
        listOf("Veolia", "veolia") to setOf("veolia.cz"),
        // Obchody, lékárny, služby
        listOf("CZC", "czc") to setOf("czc.cz"),
        listOf("Electro World", "electroworld") to setOf("electroworld.cz"),
        listOf("Okay", "okay") to setOf("okay.cz"),
        listOf("Euronics", "euronics") to setOf("euronics.cz"),
        listOf("Kasa", "kasa") to setOf("kasa.cz"),
        listOf("Rossmann", "rossmann") to setOf("rossmann.cz"),
        listOf("Benu", "benu") to setOf("benu.cz"),
        listOf("Pilulka", "pilulka") to setOf("pilulka.cz"),
        listOf("Hornbach", "hornbach") to setOf("hornbach.cz"),
        listOf("OBI", "obi") to setOf("obi.cz"),
        listOf("Bauhaus", "bauhaus") to setOf("bauhaus.cz"),
        listOf("Mountfield", "mountfield") to setOf("mountfield.cz"),
        listOf("Decathlon", "decathlon") to setOf("decathlon.cz"),
        listOf("Sportisimo", "sportisimo") to setOf("sportisimo.cz"),
        listOf("Intersport", "intersport") to setOf("intersport.cz"),
        listOf("Answear", "answear") to setOf("answear.cz"),
        listOf("Zalando", "zalando") to setOf("zalando.cz"),
        listOf("Makro", "makro") to setOf("makro.cz"),
        listOf("JYSK", "jysk") to setOf("jysk.cz"),
        listOf("XXXLutz", "xxxlutz") to setOf("xxxlutz.cz"),
        listOf("Sconto", "sconto") to setOf("sconto.cz"),
        listOf("Bonami", "bonami") to setOf("bonami.cz"),
        listOf("Heureka", "heureka") to setOf("heureka.cz"),
        listOf("Slevomat", "slevomat") to setOf("slevomat.cz"),
        listOf("Knihy Dobrovský", "dobrovsky", "knihydobrovsky") to setOf("knihydobrovsky.cz"),
        listOf("Luxor", "luxor") to setOf("luxor.cz"),
        listOf("Allegro", "allegro") to setOf("allegro.cz"),
        listOf("Sazka", "sazka") to setOf("sazka.cz"),
        listOf("Tipsport", "tipsport") to setOf("tipsport.cz"),
        listOf("Fortuna", "fortuna", "ifortuna") to setOf("ifortuna.cz"),
        listOf("Benzina", "benzina", "orlen") to setOf("benzina.cz"),
        listOf("Wolt", "wolt") to setOf("wolt.com"),
        listOf("Foodora", "foodora") to setOf("foodora.cz"),
        listOf("Bolt", "bolt") to setOf("bolt.eu"),
        listOf("Uber", "uber") to setOf("uber.com"),
        listOf("Liftago", "liftago") to setOf("liftago.com"),
        // Doprava
        listOf("Leo Express", "leoexpress") to setOf("leoexpress.com"),
        listOf("FlixBus", "flixbus") to setOf("flixbus.cz"),
        listOf("Arriva", "arriva") to setOf("arriva.cz"),
        listOf("DPP", "dpp") to setOf("dpp.cz"),
        listOf("Lítačka", "litacka", "pid") to setOf("litacka.cz", "pid.cz"),
        listOf("Smartwings", "smartwings") to setOf("smartwings.com"),
        // Přepravci navíc
        listOf("TOPTRANS", "toptrans") to setOf("toptrans.cz"),
        listOf("UPS", "ups") to setOf("ups.com"),
        listOf("FedEx", "fedex") to setOf("fedex.com"),
        // Laboratoře a objednání k lékaři
        listOf("Synlab", "synlab") to setOf("synlab.cz"),
        listOf("Unilabs", "unilabs") to setOf("unilabs.cz"),
        listOf("Reservio", "reservio") to setOf("reservio.com")
    ).flatMap { (names, domains) -> names.drop(1).map { it to (names[0] to domains) } }.toMap()

    // U jména odesílatele, které sedí na název stránky, věříme jen běžným koncovkám
    private val nameMatchTlds = setOf("cz", "sk", "eu", "com")

    fun norm(sender: String) = sender.lowercase()
        .replace('á', 'a').replace('č', 'c').replace('ď', 'd').replace('é', 'e').replace('ě', 'e')
        .replace('í', 'i').replace('ň', 'n').replace('ó', 'o').replace('ř', 'r').replace('š', 's')
        .replace('ť', 't').replace('ú', 'u').replace('ů', 'u').replace('ý', 'y').replace('ž', 'z')
        .filter { it.isLetterOrDigit() }

    /** Odesílatel se jménem (např. „TescoMobile“) nebo krátkým číslem (např. 4603), ne běžný mobil. */
    fun isServiceSender(sender: String?): Boolean {
        if (sender.isNullOrBlank()) return false
        val s = sender.trim()
        if (s.any { it.isLetter() }) return true
        val digits = s.filter { it.isDigit() }
        return !s.startsWith("+") && digits.length in 3..6
    }

    /** Hlavní část adresy: „www.akce.tescomobile.cz“ → „tescomobile.cz“. */
    fun siteOf(host: String): String {
        val parts = host.lowercase().trimEnd('.').split('.')
        return if (parts.size <= 2) parts.joinToString(".") else parts.takeLast(2).joinToString(".")
    }

    /** Hlavní části adres všech odkazů ve zprávě. */
    fun sites(text: String): Set<String> =
        linkRegex.findAll(text)
            .filter { m ->
                // „ceny.To je…“ není odkaz: krátké koncovky, které jsou i běžná slova, bereme jen s „/“, „http“ nebo „www“
                val tld = m.groupValues[1].substringAfterLast('.').lowercase()
                tld !in wordTlds || '/' in m.value || m.value.startsWith("http", true) || m.value.startsWith("www.", true) ||
                    '-' in m.groupValues[1] // „edalnice-cz.info“: pomlčka v běžném slově za tečkou nebývá
            }
            .map { siteOf(it.groupValues[1]) }
            .filter { s -> s.substringBefore('.').any { it.isLetter() } }
            .toSet()

    /** Odkaz ve zprávě: celá adresa stránky (bez „www.“) a cesta za ní. */
    data class Link(val host: String, val path: String)

    /** Všechny odkazy ve zprávě i s celou adresou (pro kontrolu ve společném seznamu podvodů). */
    fun links(text: String): List<Link> =
        linkRegex.findAll(text)
            .filter { m ->
                val tld = m.groupValues[1].substringAfterLast('.').lowercase()
                tld !in wordTlds || '/' in m.value || m.value.startsWith("http", true) || m.value.startsWith("www.", true) ||
                    '-' in m.groupValues[1] // „edalnice-cz.info“: pomlčka v běžném slově za tečkou nebývá
            }
            .map { m ->
                val host = m.groupValues[1].lowercase().trimEnd('.').removePrefix("www.")
                val rest = m.value.substring(m.groups[1]!!.range.last + 1 - m.range.first)
                val path = rest.replace(Regex("^:\\d+"), "").trimEnd('.', ',', ';', ':', '!', '?', ')', '"', '\'')
                Link(host, path)
            }
            .filter { l -> l.host.split('.').dropLast(1).lastOrNull()?.any { it.isLetter() } == true }
            .toList()

    private val wordTlds = setOf("to", "me", "in", "co", "at", "de", "us", "tv", "ly", "cc", "su", "ws", "io", "app", "fun", "life", "live", "info")

    /** Odkaz vede na oficiální stránku odesílatele? */
    private fun siteBelongs(senderKey: String, site: String, official: Set<String>): Boolean {
        if (site in official) return true
        val label = site.substringBefore('.')
        val tld = site.substringAfterLast('.')
        return senderKey.length >= 3 && norm(label) == senderKey && tld in nameMatchTlds
    }

    /**
     * Kontrola zprávy. sender = odesílatel SMS (jméno nebo číslo), null u zpráv z chatů.
     * learned = stránky, které rodina u tohoto odesílatele už jednou schválila (null = žádné).
     */
    fun check(text: String, sender: String? = null, learned: Set<String>? = null): Result {
        var score = 0
        val hits = mutableListOf<Rule>()
        for (rule in rules) {
            if (rule.regex.containsMatchIn(text)) {
                score += rule.weight
                hits += rule
            }
        }
        val links = sites(text)
        // Odkaz bez „http“ a „www“ (např. „temu.to/x“) je pořád odkaz
        if (links.isNotEmpty() && hits.none { it.sign == LINK_SIGN }) {
            val linkRule = rules.first { it.sign == LINK_SIGN }
            score += linkRule.weight
            hits += linkRule
        }
        // „Mami, mám nové číslo, napiš mi na WhatsApp“ nebo „…pošli peníze“: klasický podvod, vždycky PODVOD
        if (hits.any { it.sign == "Nové číslo" } && hits.any { it.sign in setOf("Jinam psát", "Chce peníze", "Chce půjčit") }) {
            score = maxOf(score, 6)
        }

        // Seznam originálů: falešná adresa banky, pošty, úřadu… je podvod s tvrdým důkazem
        originals(text, sender, learned, hits.map { it.sign })?.let { return it }

        val asks = askSend.containsMatchIn(text)
        // Všechny odkazy vedou na pravý web pošty, přepravce, banky nebo úřadu (balikovna.cz, ppl.cz…): podvodník
        // z takového odkazu nic nemá. Pravé avízo o balíku proto rodinu neruší, ať přišlo od kohokoli
        // (pošta neříká, z jakého čísla SMS posílá). Vadí jen to, co je nebezpečné i bez odkazu.
        // Odkaz na aplikaci (tescomobile.onelink.me, App Store) nerozhoduje, rozhodují ostatní odkazy
        val hostsAll = links(text).map { it.host }.filterNot { Originaly.isAppLink(it) }
        if (hostsAll.isNotEmpty() && hostsAll.all { isOfficialSite(it) } &&
            hits.none { it.danger && !(it.soft && !asks) }) {
            val o = (if (isServiceSender(sender)) knownSenders[norm(sender!!)]?.first else null)
                ?: hostsAll.firstNotNullOfOrNull { Originaly.officialOf(it)?.name }
                ?: knownSenders.values.firstOrNull { (_, d) -> siteOf(hostsAll.first()) in d }?.first
            val delivery = hits.any { it.sign == "Jako doručení" }
            val what = if (delivery) "Zpráva o zásilce${o?.let { " ($it)" } ?: ""}." else "Zpráva${o?.let { " od $it" } ?: ""}."
            return Result(Level.OK, "$what Odkaz vede na pravou stránku ${siteOf(hostsAll.first())}.",
                listOf(if (isServiceSender(sender)) "Reklama" else "Schváleno"), promo = true)
        }
        // Kód k vyzvednutí balíku nebo kód pro přihlášení bez odkazu, i z běžného čísla: sám o sobě není podvod
        if (sender != null && links.isEmpty() && !asks && codeDelivery.containsMatchIn(text) &&
            hits.none { it.danger && !it.soft }) {
            val name = Originaly.bySender(norm(sender))?.name ?: sender.trim()
            return Result(Level.OK, "Je v ní kód od $name. Nikomu ho neříkejte ani neposílejte, ani když volá banka nebo policie.",
                listOf("Kód"), promo = true)
        }

        // Odesílatel se jménem, nebo kdokoli, jehož zprávu rodina už jednou schválila
        if (isServiceSender(sender) || (!sender.isNullOrBlank() && !learned.isNullOrEmpty())) {
            val key = norm(sender!!)
            val known = knownSenders[key] ?: knownSenders.entries.filter { (k, _) ->
                // „TescoMobil“, „TescoMobileCZ“, „TESCO MOB“: stačí shodný začátek jména
                k.length >= 5 && key.length >= 6 && (key.startsWith(k) || k.startsWith(key))
            }.maxByOrNull { it.key.length }?.value
                // Banky, pošta, přepravci a úřady ze seznamu originálů (Originaly.kt): „Balikovna“, „CSOB“, „DHL“…
                ?: (if (isServiceSender(sender)) Originaly.bySender(key) else null)?.let { it.name to it.official }
            // Jméno odesílatele patří originálu: platí i všechny jeho pravé weby (CeskaPosta → balikovna.cz, cpost.cz)
            val original = if (isServiceSender(sender)) Originaly.bySender(key)?.official ?: emptySet() else emptySet()
            val official = (known?.second ?: emptySet()) + original + (learned ?: emptySet())
            val name = known?.first ?: sender.trim()
            // Odkaz jinam není: odkaz na aplikaci firmy ani na jiný ověřený web (Tesco Mobile → clubcard.cz, banka → bankid.cz)
            val appSites = links(text).filter { Originaly.isAppLink(it.host) }.map { siteOf(it.host) }.toSet()
            val otherSites = links(text).filterNot { Originaly.isAppLink(it.host) }.map { siteOf(it.host) }.toSet()
            val foreign = links.filterNot { siteBelongs(key, it, official) || isOfficialSite(it) || Originaly.isBrandChannel(it) ||
                (it in appSites && it !in otherSites) }
            val trusted = known != null || !learned.isNullOrEmpty() ||
                (links.isNotEmpty() && foreign.isEmpty()) // jméno odesílatele sedí na stránku v odkazu
            // U známého odesílatele vadí jen to, co je opravdu nebezpečné (viz Rule.soft)
            val danger = hits.any { it.danger && !(trusted && it.soft && !asks) }
            val delivery = links.isEmpty() && !asks && codeDelivery.containsMatchIn(text)
            val codeReason = "Je v ní kód od $name. Nikomu ho neříkejte ani neposílejte, ani když volá banka nebo policie."
            if (trusted && !danger && foreign.isEmpty() && delivery) {
                return Result(Level.OK, codeReason, listOf("Kód"), promo = true)
            }
            // Reklama od běžné firmy (ePojisteni, e-shop): jeden odkaz vede na její vlastní web (l.epojisteni.cz),
            // další odkaz je třeba odhlášení nebo partner. Nic nechce, nestraší, není to banka, pošta, operátor ani úřad
            // (ty si podvodníci půjčují nejčastěji, tam platí přísná kontrola). Staňa 21. 12.: reklama nemá plašit rodinu.
            val own = links.filter { siteBelongs(key, it, official) || isOfficialSite(it) }
            if (isServiceSender(sender) && own.isNotEmpty() && foreign.isNotEmpty() && Originaly.bySender(key) == null &&
                // Skill „nebojimse-reklama-neni-podvod“ (Staňa 21. 12.): poplach jen když něco chce (peníze, kód, PIN,
                // přihlášení, kartu) nebo je tu falešná adresa. Odhlášení, partner ani zkracovač poplach nespouští.
                hits.none { it.danger || it.sign in setOf("Chce zaplatit", "Jsi to ty?") } &&
                // Falešná adresa: cizí web se jménem odesílatele (epojisteni-cz.top) nebo jménem banky či pošty
                foreign.none { Originaly.lookalike(it) != null || (key.length >= 4 && norm(it).contains(key)) }) {
                return Result(Level.OK, "Reklama od $name. Odkaz vede na její web ${own.first()}, nic po vás nechce.",
                    listOf("Reklama"), promo = true)
            }
            if (trusted && !danger && foreign.isEmpty()) {
                val why = if (known == null && !learned.isNullOrEmpty()) "Rodina už zprávy od $name schválila."
                          else if (links.isEmpty()) "Zpráva od $name, nechce žádné kódy ani peníze."
                          else otherSites.firstOrNull()?.let { "Odkaz vede na oficiální stránku $it." }
                              ?: "Odkaz vede do aplikace $name."
                val what = if (isServiceSender(sender)) "Reklama nebo informace od $name." else "Zpráva od $name."
                return Result(Level.OK, "$what $why", listOf(if (isServiceSender(sender)) "Reklama" else "Schváleno"), promo = true)
            }
            // Kód pro přihlášení nebo platbu (banka, Google…) bez odkazu: sám o sobě není podvod, jen se nesmí nikomu říct
            if (delivery && hits.none { it.danger && !it.soft }) {
                return Result(Level.OK, codeReason, listOf("Kód"), promo = true)
            }
            if (trusted && foreign.isNotEmpty()) {
                // Tváří se jako známý odesílatel, ale odkaz vede jinam: typický podvod s napodobeným jménem
                score += 2
                // Vyšší váha jen kvůli pořadí důvodů: tenhle důvod se ukáže jako první
                val spoof = Rule(r("x"), 9, "Odkaz jinam",
                    "Tváří se jako zpráva od $name, ale odkaz vede na cizí stránku ${foreign.first()}.")
                hits += spoof
            }
        }

        hits.sortByDescending { it.weight }
        val hard = hits.any { it.sign == "Odkaz jinam" }
        val level = when {
            score >= 6 -> Level.SCAM
            score >= 3 -> Level.WARN
            else -> Level.OK
        }
        val reason = hits.firstOrNull()?.reason ?: "Nikdo nechce peníze, kódy ani kliknutí na odkaz."
        return Result(level, reason, hits.map { it.sign }, hard = hard && level == Level.SCAM)
    }

    /**
     * Kontrola proti seznamu originálů (Originaly.kt):
     * 1. adresa v sobě schovává jméno firmy, ale není to její web (csob-overeni.com) → PODVOD,
     * 2. zpráva mluví jménem banky, pošty nebo úřadu (v textu nebo jménem odesílatele) a odkaz vede jinam → PODVOD.
     * Krátké odkazy (bit.ly) tady nerozhodují: kam vedou, zjistí server (WebCheck) a zpráva se zkontroluje znovu.
     */
    private fun originals(text: String, sender: String?, learned: Set<String>?, signs: List<String>): Result? {
        val hosts = links(text).map { it.host }.distinct()
        if (hosts.isEmpty()) return null
        val approved = learned ?: emptySet()
        val other = signs.filter { it != LINK_SIGN }
        for (h in hosts) {
            if (siteOf(h) in approved) continue
            val o = Originaly.lookalike(h) ?: continue
            return Result(Level.SCAM,
                "Falešná adresa: $h se jen tváří jako ${o.name}. Pravý web je ${o.official.first()}.",
                listOf("Falešná adresa") + other, hard = true, strong = true)
        }
        val key = sender?.let { norm(it) } ?: ""
        val senderOriginal = if (isServiceSender(sender)) Originaly.bySender(key) else null
        val named = (Originaly.mentioned(text) + listOfNotNull(senderOriginal)).distinct()
        if (named.isEmpty()) return null
        val senderSites = knownSenders[key]?.second ?: emptySet()
        val foreign = hosts.filter { h ->
            val site = siteOf(h)
            !Originaly.isAnyOfficial(h) && !Originaly.isNeutral(h) && !Originaly.isAppLink(h) && !isOfficialSite(h) &&
                h !in Originaly.shorteners &&
                site !in approved && !(isServiceSender(sender) && siteBelongs(key, site, senderSites))
        }
        val o = named.first()
        val h = foreign.firstOrNull() ?: run {
            // Banka, pošta ani úřad neschovávají odkaz za zkracovač. Kam vede, zjistí server, pak to může být tvrdý důkaz.
            val short = hosts.firstOrNull { it in Originaly.shorteners } ?: return null
            return Result(Level.SCAM, "Tváří se jako ${o.name}, ale odkaz je schovaný ($short). Pravý web je ${o.official.first()}.",
                listOf("Schovaný odkaz") + other)
        }
        return Result(Level.SCAM,
            "Tváří se jako ${o.name}, ale odkaz vede na cizí stránku $h. Pravý web je ${o.official.first()}.",
            listOf("Odkaz jinam") + other, hard = true)
    }

    /** Pravý web banky, pošty, přepravce, úřadu nebo známého obchodu (i podstránky: b2c.cpost.cz, tracking.packeta.com). */
    fun isOfficialSite(host: String): Boolean {
        if (Originaly.isAnyOfficial(host)) return true
        val site = siteOf(host)
        return knownSenders.values.any { (_, d) -> site in d }
    }

    /**
     * Weby ze zprávy, které neznáme: nejsou na seznamu firem, nejsou to odkazy do aplikace, velké známé weby
     * ani zkracovače (surijump.cz u vánoční soutěže Tesco Mobile).
     */
    fun unknownSites(text: String): Set<String> = links(text).map { it.host }
        .filterNot { isOfficialSite(it) || Originaly.isAppLink(it) || Originaly.isNeutral(it) || it in Originaly.shorteners }
        .map { siteOf(it) }.toSet()

    /** Jediná pochybnost je, že odkaz vede jinam než na známý web firmy (nic nechce, nestraší, nespěchá s penězi). */
    fun onlyLinkDoubt(signs: List<String>) = signs.all { it in notScamSigns || it == "Odkaz jinam" }

    /** Znaky, které samy o sobě nejsou znakem podvodu (k „novému webu“ musí být ještě jiný, aby se blokovalo). */
    private val notScamSigns = setOf(LINK_SIGN, "Reklama", "Schváleno", "Kód", "Spěchá", "Jako doručení", "Nový web")

    /** Je ve zprávě ještě jiný znak podvodu než odkaz (chce peníze, kódy, přihlášení, tváří se jako banka…)? */
    fun otherScamSign(signs: List<String>) = signs.any { it !in notScamSigns }

    fun headline(level: Level) = when (level) {
        Level.SCAM -> "PODVOD"
        Level.WARN -> "POZOR"
        Level.OK -> "V POŘÁDKU"
    }

    fun advice(level: Level) = when (level) {
        Level.SCAM -> "Na nic neklikejte a nic neplaťte."
        Level.WARN -> "Zatím nic nedělejte, rodina se podívá."
        Level.OK -> "Vypadá to jako běžná zpráva."
    }
}
