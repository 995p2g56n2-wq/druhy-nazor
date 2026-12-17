package cz.druhynazor

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Rychlé ověření odkazu ze zprávy na našem serveru (server/dopisy/src/web.ts, adresa /web):
 * jak je web starý a kam vede zkrácený odkaz (bit.ly…). Posílá se jen adresa webu, ne text zprávy
 * ani číslo odesílatele. Výsledek se uloží v telefonu a kontrola zprávy (SharedList.check) ho použije.
 *
 * Bez internetu nebo když server neodpoví do 4 vteřin, nic se neděje: zpráva se zkontroluje jen v telefonu.
 */
object WebCheck {
    private const val APP_KEY = "postarano-dopisy-v1"

    /** Web mladší než tolik dní u neznámého odkazu = podvod (podvodníci si zakládají weby pár dní předem). */
    const val YOUNG_DAYS = 30

    /** Jak dlouho platí uložený výsledek. */
    private const val KEEP_MS = 7L * 24 * 3600 * 1000

    data class Info(val days: Int?, val target: String?)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("overeni_webu", Context.MODE_PRIVATE)

    /** Co se posílá: u zkracovače celý odkaz (jinak nejde zjistit cíl), jinak jen adresa webu. */
    private fun query(link: ScamCheck.Link): String =
        if (link.host in Originaly.shorteners && link.path.length > 1) (link.host + link.path).take(200) else link.host

    /** Odkaz, který má smysl ověřovat: není to originál, velký známý web ani web schválený rodinou. */
    private fun worth(link: ScamCheck.Link): Boolean =
        !Originaly.isAnyOfficial(link.host) && !Originaly.isNeutral(link.host) && !SharedList.isProtected(link.host)

    /** Uložený výsledek pro odkaz, nebo null. */
    fun cached(ctx: Context, link: ScamCheck.Link): Info? {
        val raw = prefs(ctx).getString(query(link), null) ?: return null
        val parts = raw.split('|')
        if (parts.size < 3) return null
        val time = parts[2].toLongOrNull() ?: return null
        if (System.currentTimeMillis() - time > KEEP_MS) return null
        return Info(parts[0].toIntOrNull(), parts[1].ifEmpty { null })
    }

    /** Je co ověřovat? (rychlé, bez internetu) */
    fun needed(ctx: Context, text: String): Boolean =
        AiLetters.available(ctx) && ScamCheck.links(text).any { worth(it) && cached(ctx, it) == null }

    /**
     * Zeptá se serveru na odkazy ze zprávy a výsledek uloží. Volat mimo hlavní vlákno.
     * Trvá nejvýš asi 4 vteřiny.
     */
    fun verify(ctx: Context, text: String) {
        val base = AiLetters.server(ctx)
        if (!base.startsWith("https://")) return
        val links = ScamCheck.links(text).filter { worth(it) && cached(ctx, it) == null }.distinctBy { query(it) }.take(5)
        if (links.isEmpty()) return
        try {
            val c = (URL("$base/web").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 2_000
                readTimeout = 4_000
                doOutput = true
                setRequestProperty("content-type", "application/json; charset=utf-8")
                setRequestProperty("x-postarano", APP_KEY)
            }
            val body = JSONObject().put("adresy", JSONArray(links.map { query(it) }))
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val raw = (if (code in 200..299) c.inputStream else c.errorStream)?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            c.disconnect()
            val json = JSONObject(raw.ifEmpty { "{}" })
            if (!json.optBoolean("ok")) { Log.w("DruhyNazor", "Ověření webu: ${json.optString("chyba")} ($code)"); return }
            val arr = json.optJSONArray("vysledky") ?: return
            val now = System.currentTimeMillis()
            val edit = prefs(ctx).edit()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val days = if (o.isNull("dni")) "" else o.optInt("dni").toString()
                val target = if (o.isNull("cil")) "" else o.optString("cil").lowercase().removePrefix("www.")
                edit.putString(o.optString("adresa"), "$days|$target|$now")
            }
            edit.apply()
        } catch (e: Exception) {
            Log.w("DruhyNazor", "Ověření webu se nepodařilo", e)
        }
    }

    /**
     * Doplní kontrolu zprávy o výsledky ze serveru (jen uložené, bez internetu):
     * kam vedou zkrácené odkazy a jestli není web čerstvě založený.
     * targets = cílové weby zkrácených odkazů (zpráva se s nimi zkontroluje znovu).
     */
    data class Found(val targets: List<String>, val young: Pair<String, Int>?, val established: Set<String> = emptySet())

    fun found(ctx: Context, text: String, learned: Set<String>?): Found {
        val targets = mutableListOf<String>()
        var young: Pair<String, Int>? = null
        val established = mutableSetOf<String>()
        for (link in ScamCheck.links(text)) {
            if (!worth(link)) continue
            val info = cached(ctx, link) ?: continue
            info.target?.let { targets += it }
            val site = info.target ?: link.host
            val days = info.days
            if (days != null && days >= YOUNG_DAYS) established += ScamCheck.siteOf(site)
            if (young == null && days != null && days < YOUNG_DAYS && ScamCheck.siteOf(site) !in (learned ?: emptySet()) &&
                !Originaly.isAnyOfficial(site) && !Originaly.isNeutral(site) && !SharedList.isProtected(site)) {
                young = site to days
            }
        }
        return Found(targets, young, established)
    }
}
