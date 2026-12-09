package cz.druhynazor

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

/**
 * Zablokované podvodné zprávy (Staňa 9. 12.: podvod okamžitě zablokovat).
 *
 * Blokuje se jen zpráva s tvrdým důkazem (ScamCheck.Result.hard): falešná adresa, odkaz jinam než na originál,
 * čerstvě založený web s dalším znakem podvodu, světový seznam podvodných webů nebo rodina odpověděla NE.
 * Nikdy jen podle slov.
 *
 * Zablokovaná SMS zmizí ze Zpráv do složky Zablokované (nesmaže se), senior dostane jen klidné oznámení.
 * Číslo odesílatele si aplikace zapamatuje (další SMS od něj jde rovnou sem, při hovoru z něj varování)
 * hned jen u nejsilnějšího důkazu (ScamCheck.Result.strong), jinak až po 2. zprávě s tvrdým důkazem.
 * Číslo odesílatele SMS jde podvrhnout, jedna zpráva by tak mohla zablokovat nevinné číslo (Staňa 9. 12.).
 * Rodina odpovědí ANO zprávu vrátí a číslo odblokuje.
 */
object Blocked {
    data class Item(val key: String, val smsId: Long, val from: String, val body: String, val time: Long, val app: String?)

    private const val MAX = 50

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("zablokovane", Context.MODE_PRIVATE)

    fun items(ctx: Context): List<Item> = try {
        val arr = JSONArray(prefs(ctx).getString("zpravy", null) ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Item(o.optString("k"), o.optLong("id", -1L), o.optString("od"), o.optString("text"), o.optLong("cas"),
                o.optString("app").ifEmpty { null })
        }
    } catch (e: Exception) { emptyList() }

    private fun save(ctx: Context, list: List<Item>) {
        val arr = JSONArray()
        list.take(MAX).forEach {
            arr.put(JSONObject().put("k", it.key).put("id", it.smsId).put("od", it.from).put("text", it.body)
                .put("cas", it.time).put("app", it.app ?: ""))
        }
        prefs(ctx).edit().putString("zpravy", arr.toString()).apply()
    }

    fun isBlocked(ctx: Context, key: String) = items(ctx).any { it.key == key }
    fun isBlockedSms(ctx: Context, id: Long) = items(ctx).any { it.smsId == id }
    fun count(ctx: Context) = items(ctx).size

    /** Zapamatovaná čísla podvodníků (běžné telefony, 9 číslic). */
    private fun numbers(ctx: Context): Set<String> = prefs(ctx).getStringSet("cisla", null) ?: emptySet()

    fun isNumber(ctx: Context, number: String?): Boolean {
        val n = SharedList.reportableNumber(number) ?: return false
        return n in numbers(ctx)
    }

    /** Kolik zpráv s tvrdým důkazem už od čísla přišlo (klíče zpráv, ať se jedna nepočítá dvakrát). */
    private fun hits(ctx: Context, n: String): Set<String> = prefs(ctx).getStringSet("stopy_$n", null) ?: emptySet()

    /**
     * Zablokovat zprávu. smsId = id uložené SMS (u chatů -1), app = název aplikace u chatů.
     * strong = nejsilnější důkaz: číslo se zapamatuje hned, jinak až po 2. zprávě s tvrdým důkazem.
     * Vrací true, když je zpráva nově zablokovaná.
     */
    fun add(ctx: Context, key: String, smsId: Long, from: String, body: String, app: String? = null,
            strong: Boolean = false): Boolean {
        val list = items(ctx)
        val already = list.any { it.key == key }
        // Už zablokovaná zpráva: jen když teď přišel nejsilnější důkaz (rodina NE), zapamatovat i číslo
        if (already && !strong) return false
        if (!already) {
            save(ctx, listOf(Item(key, smsId, from, body, System.currentTimeMillis(), app)) + list)
            if (smsId >= 0) SmsStore.markRead(ctx, smsId)
        }
        if (app == null && Prefs(ctx).familyByNumber(from) == null) {
            SharedList.reportableNumber(from)?.let { n ->
                val seen = hits(ctx, n) + key
                if (strong || seen.size >= 2) {
                    prefs(ctx).edit().putStringSet("cisla", numbers(ctx) + n).remove("stopy_$n").apply()
                } else {
                    prefs(ctx).edit().putStringSet("stopy_$n", seen).apply()
                }
            }
        }
        Badges.refresh(ctx)
        return !already
    }

    /** Rodina řekla ANO (nebo senior ťukl na Vrátit): zprávu vrátit mezi Zprávy a číslo odblokovat. */
    fun release(ctx: Context, key: String) {
        val list = items(ctx)
        val item = list.firstOrNull { it.key == key } ?: return
        save(ctx, list.filter { it.key != key })
        SharedList.reportableNumber(item.from)?.let { n ->
            prefs(ctx).edit().putStringSet("cisla", numbers(ctx) - n).remove("stopy_$n").apply()
        }
        Badges.refresh(ctx)
    }

    /** Klidné oznámení seniorovi: nic nedělat, rodina ví. */
    fun notifySenior(ctx: Context, notifId: Int, from: String, key: String, smsId: Long?, body: String, chat: Boolean) {
        val prefs = Prefs(ctx)
        val open = Intent(ctx, MessageActivity::class.java).apply {
            putExtra(MessageActivity.EXTRA_ID, smsId ?: -1L)
            putExtra(MessageActivity.EXTRA_ADDRESS, from)
            putExtra(MessageActivity.EXTRA_BODY, body)
            putExtra(MessageActivity.EXTRA_KEY, key)
            if (chat) putExtra(MessageActivity.EXTRA_CHAT, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        Notify.show(ctx, notifId, Notify.CH_MSG, "🛡️ Zastavil jsem podvodnou zprávu",
            "Od: $from. Nemusíte nic dělat. ${prefs.familyName} už o tom ví.", open)
    }
}
