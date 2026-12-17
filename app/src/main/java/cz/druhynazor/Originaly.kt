package cz.druhynazor

/**
 * Seznam originálů: skutečné adresy webů bank, pošty, úřadů, operátorů a energetiků.
 *
 * V Česku není žádný úřední seznam jmen odesílatelů SMS (stav 12/2026), takže si ho aplikace
 * drží sama. Když se zpráva tváří jako ČSOB, ale odkaz nevede na csob.cz, je to podvod. Stejně tak
 * adresa, která v sobě jméno firmy jen schovává (csob-overeni.com, ceskaposta-cz.top).
 *
 * Nic se nikam neposílá, funguje i bez internetu.
 */
object Originaly {

    /**
     * name = jak firmu známe, mention = jak ji zmíní text zprávy (null = podle textu nehlídat, jen falešné adresy),
     * tokens = co se v podvodné adrese objevuje (krátké jen jako samostatné slovo adresy), official = pravé weby.
     */
    class Original(val name: String, val mention: Regex?, val tokens: List<String>, val official: Set<String>)

    private fun r(p: String) = Regex(p, setOf(RegexOption.IGNORE_CASE))

    /** Weby státu: všechno pod gov.cz a tyhle. */
    private val GOV = setOf("gov.cz", "mojedatovaschranka.cz", "financnisprava.cz", "cssz.cz", "uradprace.cz",
        "policie.cz", "justice.cz", "identitaobcana.cz", "czechpoint.cz")

    val all: List<Original> = listOf(
        // ---- Banky ----
        Original("ČSOB", r("(čsob|csob|poštovní spořitelna|postovni sporitelna)"), listOf("csob", "postovnisporitelna"),
            setOf("csob.cz", "csob.com", "postovnisporitelna.cz", "csobpoj.cz")),
        Original("Komerční banka", r("(komerční banka|komercni banka|komerčka|\\bkb\\b)"), listOf("kb", "komercnibanka", "mojekb"),
            setOf("kb.cz", "komercnibanka.cz", "mojekb.cz")),
        Original("Česká spořitelna", r("(česká spořitelna|ceska sporitelna|spořitelna|sporitelna|servis ?24)"),
            listOf("csas", "ceskasporitelna", "servis24", "mojegeorge"),
            setOf("csas.cz", "ceskasporitelna.cz", "servis24.cz", "erstegroup.com")),
        Original("Raiffeisenbank", r("raiff?eisen"), listOf("raiffeisen", "raiffaisen", "rb"), setOf("rb.cz", "raiffeisen.cz")),
        Original("Moneta", r("\\bmoneta\\b"), listOf("moneta", "monetabank"), setOf("moneta.cz")),
        Original("Air Bank", r("(air ?bank|airbank)"), listOf("airbank", "air-bank"), setOf("airbank.cz")),
        Original("Fio banka", r("\\bfio\\b"), listOf("fio", "fiobanka"), setOf("fio.cz")),
        Original("UniCredit", r("unicredit"), listOf("unicredit"), setOf("unicreditbank.cz", "unicredit.cz", "unicreditgroup.eu")),
        Original("mBank", r("\\bmbank"), listOf("mbank"), setOf("mbank.cz")),
        Original("Creditas", r("creditas"), listOf("creditas"), setOf("creditas.cz")),
        Original("Trinity Bank", r("trinity ?bank"), listOf("trinitybank"), setOf("trinitybank.cz")),
        Original("Bankovní identita", r("(bankovní identit|bankovni identit|bank ?id\\b)"),
            listOf("bankid", "bankovniidentita", "bank-id"), setOf("bankid.cz", "bankovniidentita.cz")),
        // ---- Stát ----
        Original("úřad", r("(finanční úřad|financni urad|finanční správ|financni sprav|daňov\\p{L}* přiznán|danov\\p{L}* priznan|" +
                "\\bčssz\\b|\\bcssz\\b|sociální zabezpeč|socialni zabezpec|portál občana|portal obcana|úřad práce|urad prace|" +
                "datov\\p{L}* schránk|datov\\p{L}* schrank|identita občana|identita obcana|policie čr|policie cr)"),
            listOf("financnisprava", "mojedatovaschranka", "datovaschranka", "portalobcana", "identitaobcana", "cssz", "gov"), GOV),
        Original("eDálnice", r("(dálniční známk|dalnicni znamk|e-?dálnic|e-?dalnic|mýtn|mytn)"),
            listOf("edalnice", "dalnice", "dalnicniznamka", "znamka"), setOf("edalnice.cz", "mytocz.eu", "mytocz.cz")),
        Original("VZP", r("\\bvzp\\b"), listOf("vzp"), setOf("vzp.cz")),
        // ---- Pošta a balíky ----
        Original("Česká pošta", r("(česká pošta|ceska posta|českou poštu|ceskou postu|balíkovn|balikovn)"),
            listOf("ceskaposta", "cpost", "balikovna", "posta", "postaonline"),
            setOf("ceskaposta.cz", "postaonline.cz", "cpost.cz", "balikovna.cz")),
        Original("Zásilkovna", null, listOf("zasilkovna", "packeta", "zbox"), setOf("zasilkovna.cz", "packeta.com", "packeta.cz")),
        // Přepravci: jen falešné adresy a jméno odesílatele (o PPL nebo DPD píše v SMS i e-shop, který balík posílá)
        Original("PPL", null, listOf("ppl", "pplcz"), setOf("ppl.cz")),
        Original("DPD", null, listOf("dpd", "dpdcz"), setOf("dpd.cz", "dpd.com")),
        Original("GLS", null, listOf("gls", "glscz"), setOf("gls-group.eu", "gls-group.com", "gls-czech.com")),
        Original("DHL", null, listOf("dhl", "dhlcz"), setOf("dhl.cz", "dhl.com", "dhl.de")),
        Original("WeDo", null, listOf("wedo"), setOf("wedo.cz")),
        Original("Geis", null, listOf("geis"), setOf("geis.cz")),
        // ---- Operátoři: jen falešné adresy (o O2 nebo Vodafone se v SMS píše i běžně, třeba O2 arena) ----
        Original("O2", null, listOf("o2"), setOf("o2.cz", "o2tv.cz", "o2family.cz")),
        Original("T-Mobile", null, listOf("tmobile", "t-mobile"), setOf("t-mobile.cz")),
        Original("Vodafone", null, listOf("vodafone"), setOf("vodafone.cz")),
        Original("Tesco Mobile", null, listOf("tescomobile"), setOf("tescomobile.cz", "tescomobile.com")),
        // ---- Energie ----
        Original("ČEZ", r("(\\bčez\\b|\\bcez\\b)"), listOf("cez"), setOf("cez.cz", "cezdistribuce.cz", "skupinacez.cz")),
        Original("E.ON", r("(\\be\\.on\\b|\\beon\\b|innogy)"), listOf("eon", "innogy"), setOf("eon.cz", "innogy.cz")),
        Original("Pražská energetika", r("pražská energetika|prazska energetika"), listOf("prazskaenergetika"), setOf("pre.cz")),
    )

    /** Velké zpravodajské a běžné weby: když na ně vede odkaz, zmínka o bance v textu nevadí (třeba sdílený článek). */
    private val neutral = setOf(
        "idnes.cz", "novinky.cz", "seznamzpravy.cz", "seznam.cz", "ceskatelevize.cz", "ct24.cz", "irozhlas.cz", "rozhlas.cz",
        "denik.cz", "aktualne.cz", "lidovky.cz", "blesk.cz", "e15.cz", "ihned.cz", "lupa.cz", "echo24.cz", "forum24.cz",
        "youtube.com", "youtu.be", "google.com", "google.cz", "facebook.com", "fb.com", "instagram.com", "wikipedia.org",
        "mapy.cz", "dtest.cz", "apple.com", "icloud.com", "microsoft.com", "live.com", "outlook.com", "email.cz", "whatsapp.com",
        "alza.cz", "cnb.cz", "cbaonline.cz", "penize.cz", "mesec.cz", "kurzy.cz", "bankovnipoplatky.com"
    )

    /** Krátké odkazy: kam vedou, není vidět. Banka ani úřad je v SMS neposílá. */
    val shorteners = setOf(
        "bit.ly", "tinyurl.com", "t.ly", "is.gd", "cutt.ly", "shorturl.at", "rb.gy", "goo.gl", "ow.ly", "buff.ly",
        "tiny.cc", "s.id", "t.co", "qrco.de", "surl.li", "u.to", "clck.ru", "shorturl.gg", "lnk.to", "bitly.com", "short.gy", "tny.sh"
    )

    /** Web patří k originálu? (i podstránky: www.akce.csob.cz, portal.gov.cz) */
    fun isOfficial(o: Original, host: String): Boolean {
        val h = host.lowercase().trimEnd('.').removePrefix("www.")
        return o.official.any { h == it || h.endsWith(".$it") }
    }

    fun isAnyOfficial(host: String) = all.any { isOfficial(it, host) }

    /**
     * Odkazy do obchodu s aplikacemi a „chytré odkazy“ na aplikaci firmy (tescomobile.onelink.me, vodafone.app.link).
     * Operátoři a obchody je posílají běžně („stáhněte si aplikaci“). Nejsou falešnou adresou ani odkazem jinam,
     * jméno firmy v nich je jen označení účtu u služby, která odkaz vytvořila.
     */
    private val appLinks = setOf("onelink.me", "app.link", "page.link", "apps.apple.com", "itunes.apple.com",
        "play.google.com", "app.adjust.com", "adj.st", "go.link", "appgallery.huawei.com")

    /** Oficiální profily firem na velkých sítích (vánoční video na YouTube, soutěž na Facebooku). */
    private val brandChannels = setOf("youtube.com", "youtu.be", "facebook.com", "instagram.com", "tiktok.com")

    fun isBrandChannel(host: String): Boolean {
        val h = host.lowercase().trimEnd('.').removePrefix("www.")
        return brandChannels.any { h == it || h.endsWith(".$it") }
    }

    fun isAppLink(host: String): Boolean {
        val h = host.lowercase().trimEnd('.').removePrefix("www.")
        return appLinks.any { h == it || h.endsWith(".$it") }
    }

    fun isNeutral(host: String): Boolean {
        val h = host.lowercase().removePrefix("www.")
        return neutral.any { h == it || h.endsWith(".$it") }
    }

    /**
     * Falešná adresa: obsahuje jméno firmy, ale není to její web. „csob-overeni.com“, „ceskaposta-cz.top“,
     * „edalnice.cz-platba.shop“. Krátká jména (kb, o2, rb, cez, eon, fio, vzp, gov) jen jako samostatné slovo
     * adresy, aby „portfolio.cz“ nebylo falešné Fio.
     */
    fun lookalike(host: String): Original? {
        val h = host.lowercase().trimEnd('.').removePrefix("www.")
        if (isAnyOfficial(h) || isNeutral(h) || isAppLink(h) || h in shorteners) return null
        val words = h.split('.', '-').filter { it.isNotEmpty() }
        val compact = h.replace("-", "")
        for (o in all) {
            for (t in o.tokens) {
                val tk = t.replace("-", "")
                // Krátké jméno (kb, o2, cez…) jako samostatné slovo a vedle něj slovo, jaké mají podvodné adresy
                val hit = if (tk.length >= 5) compact.contains(tk) else words.any { it == tk } && words.dropLast(1).any { it in phishWords }
                if (hit) {
                    // „znamka“ nebo „posta“ samy o sobě jsou běžná slova, bereme je jen v adrese s českou koncovkou nebo s „cz“ uvnitř
                    if (tk in weakTokens && !(words.contains("cz") && !h.endsWith(".cz"))) continue
                    // „gov“ jen tehdy, když se adresa tváří jako česká vláda (gov-cz.info, gov.cz-platba.top)
                    if (tk == "gov" && !(words.contains("cz") && !h.endsWith(".gov.cz"))) continue
                    return o
                }
            }
        }
        return null
    }

    /** Slova, která podvodníci přidávají ke jménu firmy: kb-bezpecnost.net, cez-vratka.com, o2-faktura.info. */
    private val phishWords = setOf("cz", "overeni", "overit", "bezpecnost", "secure", "security", "login", "prihlaseni", "ucet",
        "ucty", "platba", "platby", "klient", "klienti", "online", "banka", "bank", "banking", "support", "podpora", "aktualizace",
        "update", "verify", "verification", "identita", "id", "portal", "sms", "faktura", "vraceni", "vratka", "preplatek",
        "doplatek", "help", "doruceni", "dorucovani", "zasilka", "zasilky", "balik", "baliky", "tracking", "track", "parcel",
        "delivery", "sledovani", "redelivery", "service", "servis", "info", "app", "web", "my", "moje", "auth", "kontrola", "blokace", "odblokovani")

    /** Běžná slova, která samotná falešnou adresu nedělají (posta.sk, znamka.eu, dalnice-d1.cz…). */
    private val weakTokens = setOf("posta", "znamka", "dalnice")

    /**
     * Originál podle jména odesílatele SMS: „CeskaPosta“, „Balikovna“, „PPL CZ“, „DHL“… (null = neznámé jméno).
     * key = jméno odesílatele malými písmeny bez mezer a diakritiky (ScamCheck.norm).
     */
    fun bySender(key: String): Original? {
        if (key.length < 2) return null
        return all.firstOrNull { o ->
            o.tokens.any { t -> val tk = t.replace("-", ""); tk == key || (tk.length >= 5 && key.startsWith(tk)) }
        }
    }

    /** Web patří k některému originálu (bance, poště, přepravci, úřadu…)? */
    fun officialOf(host: String): Original? = all.firstOrNull { isOfficial(it, host) }

    /** Originály, které text zprávy zmiňuje. */
    fun mentioned(text: String): List<Original> = all.filter { it.mention?.containsMatchIn(text) == true }
}
