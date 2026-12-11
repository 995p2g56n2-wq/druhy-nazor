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

    /** Kolik znaků cizí zprávy nejvýš dostane rodina (GDPR: co nejméně z textu, který psal někdo jiný). */
    const val EXCERPT = 60

    /**
     * Znaky podvodu (ScamCheck) obyčejnými slovy, aby rodina hned věděla, co zpráva chce.
     * Pořadí = důležitost: nejdřív peníze a kódy, odkaz a spěch až nakonec.
     */
    private val plain = linkedMapOf(
        "Chce peníze" to "chce poslat peníze",
        "Chce půjčit" to "chce půjčit peníze",
        "Kód z SMS" to "chce kód z SMS",
        "Chce kód" to "chce PIN, heslo nebo kód",
        "Chce doklad" to "chce fotku dokladu nebo karty",
        "Za prodej" to "chce údaje z karty",
        "Chce zaplatit" to "chce zaplatit přes odkaz",
        "Nové číslo" to "dělá, že je někdo z rodiny",
        "Banka / policie" to "dělá, že je banka nebo policie",
        "Falešná adresa" to "má falešný odkaz",
        "Odkaz jinam" to "má falešný odkaz",
        "Schovaný odkaz" to "má schovaný odkaz",
        "Nový web" to "má odkaz na úplně nový web",
        "Zablokování" to "straší zablokováním účtu",
        "Výhra / investice" to "slibuje výhru nebo zisk",
        "Hlasování" to "chce hlas v soutěži",
        "Jsi to ty?" to "láká na falešné video",
        "Jinam psát" to "chce psát jinam (WhatsApp)",
        "Jako doručení" to "dělá, že je pošta",
        "Odkaz" to "má podezřelý odkaz",
        "Spěchá" to "tlačí na spěch",
    )

    /** Nejvýš max důvodů obyčejnými slovy: „Chce poslat peníze a tlačí na spěch.“ */
    fun reasons(signs: List<String>, max: Int = 2): String {
        var known = plain.keys.filter { it in signs }.map { plain.getValue(it) }
        // „Chce zaplatit přes odkaz“ nebo „má falešný odkaz“ už odkaz zmiňuje, obecné „má podezřelý odkaz“ by bylo navíc
        if (known.count { "odkaz" in it } > 1) known = known - plain.getValue("Odkaz")
        val other = signs.filter { it.isNotBlank() && it !in plain && it != "Reklama" && it != "Schváleno" }
            .map { it.lowercase() }
        val why = (known + other).distinct().take(max)
        if (why.isEmpty()) return ""
        return why.joinToString(" a ").replaceFirstChar { it.uppercase() } + "."
    }

    /**
     * Text upozornění pro rodinu: co zpráva chce (obyčejnými slovy), od koho a jen krátký začátek zprávy.
     * Celou zprávu rodina uvidí v telefonu seniora. Když se SMS nevejde, zkrátí se začátek zprávy (je poslední).
     */
    fun alert(from: String, signs: List<String>, hosts: List<String>, text: String): String {
        val parts = mutableListOf<String>()
        // Jen hlavní důvod: do jedné SMS se pak vejde i začátek zprávy, ze kterého rodina pozná nejvíc
        reasons(signs, max = 1).takeIf { it.isNotEmpty() }?.let { parts += it }
        parts += "Od $from."
        val start = fit(text.replace(Regex("\\s+"), " ").trim(), EXCERPT)
        if (start.isNotEmpty()) parts += "Píše: \"$start\""
        return parts.joinToString(" ")
    }
}
