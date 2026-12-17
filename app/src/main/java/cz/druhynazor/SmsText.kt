package cz.druhynazor

/** Text SMS pro rodinu: bez háčků a zkrácený, aby se vešel do co nejmenšího počtu placených SMS. */
object SmsText {

    /** Kolik znaků se vejde do jedné SMS bez háčků a čárek. S háčky by to bylo jen 70. */
    const val ONE_SMS = 160
    const val PART = 153

    /**
     * Text pro SMS bez háčků, čárek a zvláštních znaků. Jediný háček nebo emoji přepne celou SMS
     * do jiného kódování, kde se vejde jen 70 znaků místo 160, a operátor pak účtuje víc SMS.
     */
    fun clean(s: String): String {
        val t = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace('„', '"').replace('“', '"').replace('”', '"').replace('‚', '\'').replace('‘', '\'').replace('’', '\'')
            .replace('–', '-').replace('—', '-').replace("…", "...").replace("€", "EUR").replace('\u00A0', ' ')
            .replace('[', '(').replace(']', ')').replace('{', '(').replace('}', ')')
        val sb = StringBuilder()
        for (c in t) {
            when {
                c == '\n' -> sb.append(c)
                c.code in 32..126 && c !in "\\^~|`" -> sb.append(c)
                c.isWhitespace() -> sb.append(' ')
                // emoji a ostatní znaky vynecháme
            }
        }
        return sb.toString().replace(Regex("[ \t]{2,}"), " ").replace(Regex("\n{2,}"), "\n").trim()
    }

    /** Zkrátí text na max znaků, pokud možno na konci slova, a přidá „...“. */
    fun fit(s: String, max: Int): String {
        if (s.length <= max) return s
        if (max <= 3) return ""
        val cut = s.take(max - 3)
        val space = cut.lastIndexOf(' ')
        return (if (space > max / 2) cut.take(space) else cut).trimEnd() + "..."
    }

    /** Nejvýš kolik znaků smí mít SMS, aby nepřesáhla parts částí. */
    fun limit(parts: Int) = if (parts <= 1) ONE_SMS else PART * parts

    /**
     * Kolik znaků cizí zprávy nejvýš dostane rodina (GDPR: jen tolik, kolik potřebuje k rozhodnutí).
     * Ve skutečnosti bývá míň: celé upozornění se musí vejít do jedné SMS (Family.notify zkrátí konec).
     */
    const val EXCERPT = 110

    /** Znak podvodu krátce a obyčejně, aby rodina pochopila, proč se ptáme (Staňa 17. 12.). */
    fun plain(sign: String, male: Boolean = true, host: String? = null): String = when (sign) {
        "Chce peníze" -> "chce penize"
        "Chce půjčit" -> "chce pujcit penize"
        "Chce kód" -> "chce PIN nebo kod"
        "Kód z SMS" -> "chce kod z SMS"
        "Chce doklad" -> "chce foto dokladu"
        "Chce zaplatit" -> "chce zaplatit pres odkaz"
        "Za prodej" -> "chce udaje z karty"
        "Odkaz jinam" -> if (host != null) "odkaz vede na $host, ne na web firmy" else "odkaz nevede na web firmy"
        "Falešná adresa" -> "falesny web" + (host?.let { " $it" } ?: "")
        "Schovaný odkaz" -> "schovany odkaz" + (host?.let { " $it" } ?: "")
        "Nový web" -> "uplne novy web" + (host?.let { " $it" } ?: "")
        "Odkaz" -> "neznamy odkaz" + (host?.let { " $it" } ?: "")
        "Jako doručení" -> "jako od posty"
        "Banka / policie" -> "jako banka nebo policie"
        "Spěchá" -> "tlaci ke spechu"
        "Nové číslo" -> "nove cislo"
        "Jinam psát" -> "chce psat jinam"
        "Výhra / investice" -> "slibuje vyhru"
        "Zablokování" -> "strasi zablokovanim"
        "Nahlášené číslo" -> "nahlasene cislo"
        "Zablokované číslo" -> "uz zablokovane cislo"
        "Nahlášená stránka", "Podvodná stránka" -> "nahlaseny web"
        else -> sign.lowercase()
    }

    /** Co po seniorovi chtějí, je nejdůležitější: ukáže se první. */
    private val wants = setOf("Chce peníze", "Chce půjčit", "Chce kód", "Kód z SMS", "Chce doklad", "Chce zaplatit", "Za prodej")

    /**
     * Text upozornění pro rodinu: od koho, proč je zpráva podezřelá (nejvýš 2 důvody obyčejnými slovy)
     * a samotný text zprávy, aby rodina mohla rozhodnout ANO/NE. Příklad:
     * Od Tescomobile, odkaz nevede na web firmy: "Darek k Vanocum! Aktivujte na tmcz.cz/vanoce"
     */
    fun alert(from: String, signs: List<String>, hosts: List<String>, text: String, male: Boolean = true): String {
        val why = signs.filter { it.isNotBlank() && it != "Reklama" && it != "Schváleno" }.distinct()
            .sortedBy { if (it in wants) 0 else 1 }
            .let { l -> if (l.size > 1) l.filter { it != "Odkaz" && it != "Jako doručení" }.ifEmpty { l } else l }
            .take(2)
        // Podezřelý odkaz jmenovat zvlášť: z konce zkrácené zprávy by se ztratil
        val host = hosts.firstOrNull { !ScamCheck.isOfficialSite(it) && !Originaly.isAppLink(it) }
        val shown = why.map { plain(it, male, host) }
        val msg = fit(clean(text).replace(Regex("\\s+"), " ").trim(), EXCERPT)
        val head = "Od $from" + (if (shown.isNotEmpty()) ", ${shown.joinToString(", ")}" else "")
        return if (msg.isEmpty()) "$head." else "$head: \"$msg\""
    }

    /** Upozornění rodině v jedné SMS: nadpis a otázka zůstanou celé, zkrátí se jen text uprostřed. */
    fun oneSms(title: String, message: String, question: String = ""): String {
        val head = clean("Nebojím se: $title")
        val tail = clean(question)
        val room = ONE_SMS - head.length - 1 - (if (tail.isNotEmpty()) tail.length + 1 else 0)
        val body = fit(clean(message), room.coerceAtLeast(0))
        return listOf(head, body, tail).filter { it.isNotEmpty() }.joinToString("\n")
    }
}
