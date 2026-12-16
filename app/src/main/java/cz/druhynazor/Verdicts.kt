package cz.druhynazor

import android.content.Context
import android.content.Intent
import android.graphics.Color

/**
 * Rodina potvrzuje podezřelé zprávy odpovědí na SMS: „ANO“ = v pořádku, „NE“ = podvod.
 * Číslo („ANO 2“) se v SMS objeví jen tehdy, když na odpověď čekají dvě zprávy najednou
 * (Staňa 16. 12.: „Proč je tam ANO 1, ANO 2, ANO 3?“).
 * Počítá se jen odpověď z čísla, které je v seznamu rodiny.
 */
object Verdicts {
    enum class Verdict { OK, SCAM }

    /** Klíč zkušební otázky „Vyzkoušet s rodinou“. Nehlásí nic do společného seznamu. */
    const val TEST_KEY = "zkouska"

    /** Zkouška s rodinou: SMS s otázkou ANO / NE. Rodina odpoví a senior uvidí, že to funguje. */
    fun sendTest(ctx: Context, done: ((Boolean) -> Unit)? = null) {
        val p = prefs(ctx)
        p.edit().remove("v_$TEST_KEY").remove("by_$TEST_KEY").putLong("zkouska_cas", System.currentTimeMillis()).apply()
        Family.sms(ctx, testText(ctx), maxParts = 2, quick = true, done = done)
    }

    /**
     * Zkušební SMS je zároveň vysvětlení pro rodinu (Staňa 5. 12.: ať ten, komu to přijde, ví, co se děje
     * a že to má smysl, jen když to mají obě strany). Vejde se do 2 SMS, a nahrazuje uvítací SMS.
     */
    fun testText(ctx: Context): String {
        val pm = Prefs(ctx)
        val who = pm.seniorName.replaceFirstChar { it.lowercase() }
        val q = numberSuffix(ctx, registerQuestion(ctx, TEST_KEY))
        return "Nebojím se: Dobrý den, $who si do telefonu ${Care.g(pm, "dala", "dal")} ochranu před podvody. Nejvíc pomůže, když jste v tom oba. " +
            "Když ${Care.g(pm, "jí", "mu")} přijde něco podezřelého, napíšu vám a vy odpovíte ANO (v pořádku), nebo NE (podvod). " +
            "Teď je to zkouška: odpovězte prosím ANO$q."
    }

    /** Kdy naposledy odešla zkouška (0 = nikdy) a jestli na ni někdo z rodiny odpověděl. */
    fun testAskedAt(ctx: Context) = prefs(ctx).getLong("zkouska_cas", 0L)
    fun testPassedAt(ctx: Context) = prefs(ctx).getLong("zkouska_ok", 0L)
    fun testPassedBy(ctx: Context): String? = prefs(ctx).getString("zkouska_kdo", null)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("verdikty", Context.MODE_PRIVATE)

    fun keyForSms(id: Long) = "s$id"
    /** Hovor z neznámého čísla, po kterém senior řekl, že chtěl peníze nebo kód. */
    fun keyForCall(number: String) = "h$number"
    fun isCall(key: String) = key.startsWith("h")

    fun keyForText(from: String, text: String) = "c" + (from + text).hashCode().toUInt().toString(16)

    fun get(ctx: Context, key: String): Verdict? = when (prefs(ctx).getString("v_$key", null)) {
        "ok" -> Verdict.OK
        "scam" -> Verdict.SCAM
        else -> null
    }

    /** Kdo zprávu posoudil (jméno z rodiny), nebo null. */
    fun decidedBy(ctx: Context, key: String): String? = prefs(ctx).getString("by_$key", null)

    /**
     * Uloží rozhodnutí rodiny, dá vědět seniorovi a potvrdí to rodině.
     * byNumber = odpověď přišla SMS z tohoto čísla.
     */
    fun record(ctx: Context, key: String, verdict: Verdict, byName: String?, byNumber: String?): Boolean {
        val p = prefs(ctx)
        val v = if (verdict == Verdict.OK) "ok" else "scam"
        if (p.getString("v_$key", null) == v) return false
        p.edit().putString("v_$key", v).apply { if (byName != null) putString("by_$key", byName) else remove("by_$key") }.apply()

        markAnswered(ctx, key)
        val prefsMain = Prefs(ctx)
        val ok = verdict == Verdict.OK
        if (key == TEST_KEY) { testDone(ctx, ok, byName ?: prefsMain.familyName, byNumber); return true }
        // Rodina schválila SMS od odesílatele se jménem: příště už jeho reklamu nehlásit
        if (ok && key.startsWith("s")) key.drop(1).toLongOrNull()?.let { SmsStore.byId(ctx, it) }
            ?.let { TrustedSenders.learn(ctx, it.address, it.body) }
        // Zapamatovat si verdikt rodiny (hlášení do společného seznamu jsou zatím vypnutá, SharedList.REPORTING)
        SharedList.onVerdict(ctx, key, scam = !ok)
        // Zablokované zprávy: ANO = vrátit mezi Zprávy a odblokovat číslo, NE u SMS = zablokovat
        val blockedBefore = Blocked.isBlocked(ctx, key)
        if (ok) Blocked.release(ctx, key)
        else if (key.startsWith("s")) key.drop(1).toLongOrNull()?.let { SmsStore.byId(ctx, it) }
            ?.let { Blocked.add(ctx, key, it.id, it.address, it.body, strong = true) }
        val who = byName ?: prefsMain.familyName
        val call = isCall(key)
        val tap = Intent(ctx, DruhyNazorActivity::class.java)
            .apply { if (!call) putExtra(DruhyNazorActivity.EXTRA_ONLY_MESSAGES, true) }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val title = when {
            call && ok -> "✅ $who: číslo ${key.drop(1)} je v pořádku"
            call -> "⛔ $who: volal podvodník"
            ok -> "✅ $who: zpráva je v pořádku"
            else -> "⛔ $who: je to podvod"
        }
        val text = when {
            call && ok -> "Telefon ho nebude hlásit jako podvodníka."
            call -> if (prefsMain.blockScamCalls) "Číslo ${key.drop(1)} je zablokované. Když zavolá znovu, telefon nezazvoní."
                    else "Když číslo ${key.drop(1)} zavolá znovu, objeví se velké červené varování. Neberte to."
            ok && blockedBefore -> "Zpráva je zpátky mezi Zprávami, můžete ji otevřít."
            ok -> "Zpráva je v pořádku, můžete ji otevřít."
            else -> "Na nic neklikejte, nic neplaťte a na zprávu neodpovídejte."
        }
        Notify.show(ctx, 7000 + (key.hashCode() and 0xFFF), if (ok) Notify.CH_MSG else Notify.CH_WARN,
            title, text, tap, if (ok) Ui.OK else Color.RED)

        // Tomu, kdo odpověděl, už nic neposíláme (každá SMS stojí kredit). Ostatním z rodiny jen krátce, ať to neřeší dvakrát.
        if (byNumber != null && prefsMain.familyContacts.size > 1) {
            Family.sms(ctx, "Nebojím se: Vyřízeno, $who napsal(a): ${if (ok) "v pořádku" else "podvod"}. Nemusíte nic dělat.", except = byNumber)
        }
        return true
    }

    /** Odpověď na zkoušku: senior uvidí, kdo odpověděl, rodina dostane potvrzení. Nic se nikam nehlásí. */
    private fun testDone(ctx: Context, ok: Boolean, who: String, byNumber: String?) {
        val prefsMain = Prefs(ctx)
        prefs(ctx).edit().putLong("zkouska_ok", System.currentTimeMillis()).putString("zkouska_kdo", who).apply()
        val answer = if (ok) "ANO" else "NE"
        val tap = Intent(ctx, DruhyNazorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val link = FamilyMail.enabled(ctx)
        Notify.show(ctx, 7999, Notify.CH_MSG, "✅ Zkouška vyšla",
            "$who odpověděl(a) $answer. Odpovědi rodiny fungují." + (if (link) " Teď dostane odkaz na stránku Jsme tu." else ""), tap, Ui.OK)
        val text = "Zkouška vyšla, vaše odpověď $answer dorazila. Stejně odpovíte, až přijde opravdu podezřelá zpráva."
        // Jedna SMS: místo pouhého poděkování rovnou odkaz na Jsme tu (když jde server), ať ví, co dál
        if (byNumber != null) FamilyMail.sendAfterTest(ctx, byNumber, "Nebojím se: $text")
    }

    // ---------- Odpovědi rodiny přes SMS ----------

    /** Věta na konec SMS pro rodinu. Číslo jen když čeká víc zpráv najednou. */
    fun smsQuestion(ctx: Context, key: String): String {
        val n = numberSuffix(ctx, registerQuestion(ctx, key))
        return "Odpovězte ANO$n = v pořádku, NE$n = podvod."
    }

    private const val WEEK = 7L * 24 * 3600 * 1000

    /** Čekající otázka: krátké číslo 1–9, kdy odešla, jestli už je vyřízená a jestli v SMS bylo číslo. */
    data class Slot(val n: Int, val time: Long, val answered: Boolean, val numbered: Boolean)

    private fun slots(ctx: Context): List<Slot> {
        val p = prefs(ctx)
        return (1..9).mapNotNull { n ->
            val t = p.getLong("pt_$n", 0L)
            if (t == 0L || p.getString("p_$n", null) == null) null
            else Slot(n, t, p.getBoolean("pa_$n", false), p.getBoolean("pn_$n", true))
        }
    }

    /** Zapíše čekající otázku a vrátí její krátké číslo 1–9. */
    private fun registerQuestion(ctx: Context, key: String): Int {
        val p = prefs(ctx)
        val n = (p.getInt("next_n", 0) % 9) + 1
        val numbered = needsNumber(slots(ctx).filter { it.n != n }, System.currentTimeMillis())
        p.edit().putInt("next_n", n).putString("p_$n", key).putLong("pt_$n", System.currentTimeMillis())
            .putBoolean("pa_$n", false).putBoolean("pn_$n", numbered).apply()
        return n
    }

    /** „ “ + číslo, když ho SMS má obsahovat, jinak prázdný text. */
    private fun numberSuffix(ctx: Context, n: Int) = if (prefs(ctx).getBoolean("pn_$n", true)) " $n" else ""

    /** Otázku s tímto klíčem označit jako vyřízenou (odpověď z SMS i ťuknutí v telefonu). */
    private fun markAnswered(ctx: Context, key: String) {
        val p = prefs(ctx)
        val e = p.edit()
        (1..9).filter { p.getString("p_$it", null) == key }.forEach { e.putBoolean("pa_$it", true) }
        e.apply()
    }

    /** Číslo do SMS jen tehdy, když už na odpověď čeká jiná zpráva (z posledního týdne). */
    fun needsNumber(others: List<Slot>, now: Long) = others.any { !it.answered && now - it.time < WEEK }

    /**
     * Ke které otázce patří odpověď. S číslem: ta s tím číslem. Bez čísla: nejnovější nevyřízená otázka,
     * která v SMS číslo neměla (u ní rodina číslo psát neměla). Když žádná nečeká, poslední otázka,
     * aby rodina dostala „už je vyřízená“.
     */
    fun pickSlot(all: List<Slot>, number: Int?, now: Long): Int? {
        val recent = all.filter { now - it.time < WEEK }
        if (number != null) return recent.firstOrNull { it.n == number }?.n
        val open = recent.filter { !it.answered }
        return (open.filter { !it.numbered }.maxByOrNull { it.time }
            ?: open.maxByOrNull { it.time }
            ?: recent.maxByOrNull { it.time })?.n
    }

    private val replyRegex = Regex("^\\s*(ano|ne)\\s*([1-9])?\\s*[.!]*\\s*$", RegexOption.IGNORE_CASE)

    /**
     * SMS od člena rodiny ve tvaru „ANO“ / „NE 2“. Vrací true, když byla zpracovaná jako odpověď
     * (pak se neukazuje jako běžná zpráva).
     */
    fun handleSmsReply(ctx: Context, from: String, body: String): Boolean {
        val member = Prefs(ctx).familyByNumber(from) ?: return false
        val m = replyRegex.find(body) ?: return false
        val verdict = if (m.groupValues[1].equals("ano", ignoreCase = true)) Verdict.OK else Verdict.SCAM
        val p = prefs(ctx)
        val n = pickSlot(slots(ctx), m.groupValues[2].toIntOrNull(), System.currentTimeMillis()) ?: return false
        val key = p.getString("p_$n", null) ?: return false
        if (!record(ctx, key, verdict, member.name, from)) {
            Family.sendSms(ctx, from, "Nebojím se: Tahle zpráva už je vyřízená. Nemusíte nic dělat.")
        }
        return true
    }
}
