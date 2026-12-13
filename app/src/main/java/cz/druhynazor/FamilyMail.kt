package cz.druhynazor

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.Calendar

/** Jedna věc od rodiny: fotka, hlasový nebo psaný vzkaz. */
data class MailItem(
    val id: String, val from: String, val kind: String, val caption: String, val mime: String,
    val time: Long, val seen: Boolean, val heart: Boolean,
) {
    val isPhoto get() = kind == "foto"
    val isVoice get() = kind == "hlas"
    val isVideo get() = kind == "video"
}

/** Vzkaz ve společném vlákně rodiny (Mezi námi na stránce Jsme tu). */
data class ThreadMsg(val seq: Long, val id: String, val from: String, val text: String, val time: Long, val mine: Boolean)

/**
 * Od rodiny: fotky a vzkazy od rodiny.
 *
 * Každý z rodiny dostane v SMS vlastní odkaz na jednoduchou stránku (server/dopisy/src/rodina.ts),
 * kde vyfotí nebo vybere fotku, nahraje hlas nebo napíše vzkaz. Telefon seniora se každých 15 minut
 * zeptá serveru, jestli je něco nového, stáhne to a ukáže přes celou obrazovku.
 * Senior odpoví srdíčkem (rodina ho uvidí na stránce) nebo zavolá. Nic se neplatí za SMS kromě
 * jedné SMS s odkazem pro každého z rodiny.
 */
object FamilyMail {
    const val ID = "rd"
    private const val APP_KEY = "postarano-dopisy-v1"
    private const val DEFAULT_SERVER = "https://postarano-dopisy.fg95f6rkp6.workers.dev"
    private const val KEEP = 30L * 24 * 3600 * 1000
    private const val NOTIF = 60

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("rodina_posta", Context.MODE_PRIVATE)

    fun enabled(ctx: Context) = Care.enabled(ctx, ID)

    fun server(ctx: Context) = AiLetters.server(ctx).ifEmpty { DEFAULT_SERVER }

    private fun random(bytes: Int): String {
        val b = ByteArray(bytes).also { SecureRandom().nextBytes(it) }
        return Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    /** Schránka a klíč ke čtení vzniknou jednou, v telefonu seniora. */
    private fun box(ctx: Context): Pair<String, String> {
        val p = prefs(ctx)
        var box = p.getString("schranka", null)
        var read = p.getString("cteni", null)
        if (box == null || read == null) {
            box = random(12); read = random(18)
            p.edit().putString("schranka", box).putString("cteni", read).apply()
        }
        return box to read
    }

    /** Klíč každého člověka z rodiny (podle čísla). */
    private fun memberKey(ctx: Context, phone: String): String {
        val p = prefs(ctx)
        val keys = JSONObject(p.getString("clenove", "{}") ?: "{}")
        val n = Prefs.normalize(phone)
        if (!keys.has(n)) { keys.put(n, random(12)); p.edit().putString("clenove", keys.toString()).apply() }
        return keys.getString(n)
    }

    fun link(ctx: Context, c: FamilyContact): String = "${server(ctx)}/r/${box(ctx).first}/${memberKey(ctx, c.phone)}"

    fun linkSent(ctx: Context, c: FamilyContact) = prefs(ctx).getBoolean("poslano_" + Prefs.normalize(c.phone), false)

    /** Kdy se naposledy podařilo spojit se serverem (0 = nikdy). */
    fun lastOk(ctx: Context) = prefs(ctx).getLong("spojeno", 0L)

    // ---------- Seznam toho, co přišlo ----------

    fun items(ctx: Context): List<MailItem> = try {
        val arr = JSONArray(prefs(ctx).getString("polozky", "[]"))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            MailItem(o.getString("id"), o.getString("od"), o.getString("druh"), o.optString("popis"), o.optString("mime"),
                o.getLong("cas"), o.optBoolean("v"), o.optBoolean("s"))
        }
    } catch (e: Exception) { emptyList() }

    private fun save(ctx: Context, list: List<MailItem>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("od", it.from).put("druh", it.kind).put("popis", it.caption)
                .put("mime", it.mime).put("cas", it.time).put("v", it.seen).put("s", it.heart))
        }
        prefs(ctx).edit().putString("polozky", arr.toString()).apply()
        Badges.refresh(ctx)
    }

    fun unseen(ctx: Context) = if (enabled(ctx)) items(ctx).count { !it.seen } + threadUnseen(ctx).size else 0

    /** Dlaždice mává, dokud senior Od rodiny neotevře. Pak už ne, i kdyby si všechno hned neprohlédl. */
    fun waving(ctx: Context): Boolean {
        if (!enabled(ctx)) return false
        val opened = prefs(ctx).getLong("otevreno", 0L)
        return items(ctx).any { !it.seen && it.time > opened } || threadUnseen(ctx).any { it.time > opened }
    }

    fun markOpened(ctx: Context) {
        val newest = (items(ctx).map { it.time } + thread(ctx).map { it.time }).maxOrNull() ?: return
        prefs(ctx).edit().putLong("otevreno", newest).apply()
    }

    // ---------- Společné vlákno rodiny (Mezi námi) ----------
    // Staňa 12. 12.: „kouzlo celého je, abychom tam byli všichni, i s dědou“. Senior ho vidí v Od rodiny.

    fun thread(ctx: Context): List<ThreadMsg> = try {
        val arr = JSONArray(prefs(ctx).getString("zed", "[]"))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            ThreadMsg(o.getLong("seq"), o.getString("id"), o.getString("od"), o.getString("t"), o.getLong("cas"), o.optBoolean("m"))
        }
    } catch (e: Exception) { emptyList() }

    private fun saveThread(ctx: Context, list: List<ThreadMsg>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("seq", it.seq).put("id", it.id).put("od", it.from).put("t", it.text).put("cas", it.time).put("m", it.mine)) }
        prefs(ctx).edit().putString("zed", arr.toString()).apply()
    }

    /** Nové vzkazy od rodiny ve vlákně, které senior ještě neviděl. */
    fun threadUnseen(ctx: Context): List<ThreadMsg> {
        val seen = prefs(ctx).getLong("zed_videno", 0L)
        return thread(ctx).filter { !it.mine && it.seq > seen }
    }

    fun markThreadSeen(ctx: Context) {
        val last = thread(ctx).maxOfOrNull { it.seq } ?: return
        prefs(ctx).edit().putLong("zed_videno", last).apply()
        Badges.refresh(ctx)
    }

    /** Stáhnout nové vzkazy z vlákna. Vrací počet nových od rodiny. Běží mimo hlavní vlákno. */
    private fun syncThread(ctx: Context): Int {
        val p = prefs(ctx)
        val res = json(call(ctx, "GET", "/rodina/zed?po=" + p.getLong("zed_po", 0L))) ?: return 0
        val key = res.optString("klic")
        if (key.isEmpty()) return 0
        val stored = p.getString("zed_klic", "") ?: ""
        val first = stored.isEmpty()
        if (key != stored) {
            // Poprvé, nebo rodina nástěnku založila znovu: staré vzkazy pryč, načíst všechno s novým klíčem
            val hadPo = p.getLong("zed_po", 0L) > 0
            p.edit().putString("zed_klic", key).putLong("zed_po", 0L).putString("zed", "[]").putLong("zed_videno", 0L).apply()
            if (hadPo) return syncThread(ctx)
        }
        val arr = res.optJSONArray("zpravy") ?: JSONArray()
        val list = thread(ctx).toMutableList()
        val box = box(ctx).first
        var last = p.getLong("zed_po", 0L)
        var added = 0
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val seq = o.getLong("seq")
            last = maxOf(last, seq)
            if (list.any { it.id == o.getString("id") }) continue
            val plain = ThreadCrypto.decrypt(key, box, o.getString("sifra")) ?: continue
            val m = try { JSONObject(plain) } catch (e: Exception) { continue }
            // Kopie toho, co rodina poslala přímo seniorovi: tu už má jako fotku nebo vzkaz, podruhé ne
            if (m.has("k")) continue
            val text = m.optString("t").trim()
            if (text.isEmpty()) continue
            val mine = o.optBoolean("moje")
            list += ThreadMsg(seq, o.getString("id"), o.optString("od"), text, o.getLong("cas"), mine)
            if (!mine) added++
        }
        val now = System.currentTimeMillis()
        saveThread(ctx, list.filter { now - it.time < KEEP }.sortedBy { it.seq }.takeLast(100))
        p.edit().putLong("zed_po", last).apply()
        // První načtení po instalaci: staré vzkazy nehlásit jako nové, jen ty z posledních 2 dnů
        if (first) {
            val old = list.filter { now - it.time > 2L * 24 * 3600 * 1000 }.maxOfOrNull { it.seq } ?: 0L
            p.edit().putLong("zed_videno", old).apply()
        }
        Badges.refresh(ctx)
        return added
    }

    /** Senior píše celé rodině (❤️, hotová věta nebo vlastní text). done(true) = odešlo. */
    fun sendToThread(ctx: Context, text: String, done: (Boolean) -> Unit) {
        val app = ctx.applicationContext
        Thread {
            val ok = try {
                if (prefs(app).getString("zed_klic", "").isNullOrEmpty()) syncThread(app)
                val key = prefs(app).getString("zed_klic", "") ?: ""
                if (key.isEmpty()) false else {
                    val sifra = ThreadCrypto.encrypt(key, box(app).first, JSONObject().put("t", text).toString())
                    val r = json(call(app, "POST", "/rodina/zedposlat", JSONObject().put("sifra", sifra).toString()))?.optBoolean("ok") == true
                    if (r) syncThread(app)
                    r
                }
            } catch (e: Exception) { Log.w("DruhyNazor", "Vlákno rodiny: neodešlo", e); false }
            Handler(Looper.getMainLooper()).post { done(ok) }
        }.start()
    }

    fun file(ctx: Context, id: String) = File(File(ctx.filesDir, "rodina"), id.filter { it.isLetterOrDigit() || it == '-' || it == '_' })

    // ---------- Server ----------

    private fun call(ctx: Context, method: String, path: String, body: String? = null): HttpURLConnection {
        val (box, read) = box(ctx)
        return (URL(server(ctx) + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("x-postarano", APP_KEY)
            setRequestProperty("x-schranka", box)
            setRequestProperty("x-cteni", read)
            if (body != null) {
                doOutput = true
                setRequestProperty("content-type", "application/json; charset=utf-8")
                outputStream.use { it.write(body.toByteArray()) }
            }
        }
    }

    private fun json(c: HttpURLConnection): JSONObject? = try {
        if (c.responseCode !in 200..299) { Log.w("DruhyNazor", "Od rodiny: server ${c.responseCode}"); null }
        else JSONObject(c.inputStream.bufferedReader().use { it.readText() })
    } catch (e: Exception) { Log.w("DruhyNazor", "Od rodiny: odpověď nejde přečíst", e); null } finally { c.disconnect() }

    /** Zapsat rodinu na server, když se změnila (nebo ještě nikdy). */
    private fun register(ctx: Context): Boolean {
        val prefs = Prefs(ctx)
        val members = JSONArray()
        prefs.familyContacts.forEach { members.put(JSONObject().put("klic", memberKey(ctx, it.phone)).put("jmeno", it.name)) }
        val body = JSONObject().put("senior", prefs.seniorName).put("clenove", members).toString()
        val p = prefs(ctx)
        if (p.getString("zapsano", "") == body) return true
        val ok = json(call(ctx, "POST", "/rodina/nastavit", body))?.optBoolean("ok") == true
        if (ok) p.edit().putString("zapsano", body).apply()
        return ok
    }

    /**
     * Zeptat se serveru na novinky a stáhnout je. Běží mimo hlavní vlákno.
     * Vrací počet nových věcí, nebo -1, když se nepodařilo spojit.
     */
    @Synchronized
    fun sync(ctx: Context): Int {
        if (!enabled(ctx) || Prefs(ctx).familyContacts.isEmpty()) return 0
        return try {
            if (!register(ctx)) return -1
            sendLinks(ctx)
            // Srdíčka, která se dřív neodeslala (třeba bez internetu)
            pendingHearts(ctx).forEach { sendSeen(ctx, it, true) }
            pendingDeletes(ctx).forEach { sendDelete(ctx, it) }
            val p = prefs(ctx)
            val after = p.getLong("posledni", 0L)
            val res = json(call(ctx, "GET", "/rodina/nove?po=$after")) ?: return -1
            val arr = res.optJSONArray("polozky") ?: JSONArray()
            val list = items(ctx).toMutableList()
            var last = after
            var added = 0
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                val kind = o.getString("druh")
                if (list.any { it.id == id }) { last = maxOf(last, o.getLong("seq")); continue }
                if (kind == "foto" || kind == "hlas" || kind == "video") {
                    val c = call(ctx, "GET", "/rodina/soubor?id=$id")
                    try {
                        if (c.responseCode != 200) { Log.w("DruhyNazor", "Od rodiny: soubor $id ${c.responseCode}"); break }
                        val f = file(ctx, id)
                        f.parentFile?.mkdirs()
                        // Nejdřív do dočasného souboru, ať po přerušeném stahování nezůstane půlka videa
                        val tmp = java.io.File(f.path + ".part")
                        c.inputStream.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
                        if (!tmp.renameTo(f)) { tmp.delete(); break }
                    } finally { c.disconnect() }
                }
                list += MailItem(id, o.getString("od"), kind, o.optString("popis"), o.optString("mime"), o.getLong("cas"), false, false)
                last = maxOf(last, o.getLong("seq"))
                added++
            }
            // Staré věci smazat i v telefonu (na serveru zmizí samy)
            val now = System.currentTimeMillis()
            val (keep, old) = list.partition { now - it.time < KEEP }
            old.forEach { file(ctx, it.id).delete() }
            save(ctx, keep)
            p.edit().putLong("posledni", last).putLong("spojeno", now).apply()
            // Vlákno rodiny: chyba v něm nesmí zastavit fotky a vzkazy
            added += try { syncThread(ctx) } catch (e: Exception) { Log.w("DruhyNazor", "Vlákno rodiny: nenačetlo se", e); 0 }
            added
        } catch (e: Exception) {
            Log.w("DruhyNazor", "Od rodiny: spojení se nepodařilo", e)
            -1
        }
    }

    /** Každý z rodiny dostane svůj odkaz jednou v SMS. Až potom, co je zapsaný na serveru. */
    private fun sendLinks(ctx: Context) {
        if (ctx.checkSelfPermission(android.Manifest.permission.SEND_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        // Běží zkouška s rodinou: odkaz přijde hned po odpovědi ANO (sendAfterTest), ať nejdou dvě SMS.
        // Kdyby nikdo neodpověděl, pošle se normálně za den.
        val asked = Verdicts.testAskedAt(ctx)
        if (asked > System.currentTimeMillis() - 24L * 3600 * 1000 && Verdicts.testPassedAt(ctx) < asked) return
        val prefs = Prefs(ctx)
        for (c in prefs.familyContacts) {
            if (linkSent(ctx, c)) continue
            prefs(ctx).edit().putBoolean("poslano_" + Prefs.normalize(c.phone), true).apply()
            Family.sendSms(ctx, c.phone, smsText(ctx, c))
        }
    }

    fun smsText(ctx: Context, c: FamilyContact): String {
        // Bez háčků se to vejde do jedné SMS i s odkazem (SmsText.clean je stejně odstraní)
        val l = link(ctx, c)
        // Stránka pro rodinu se jmenuje Jsme tu. Hned říct, ať si ji uloží na plochu (návod je nahoře na stránce).
        val t = SmsText.clean("Jsme tu: fotky na telefon ${Prefs(ctx).seniorGenitive} posilejte sem. Ulozte si to na plochu: $l")
        // Dlouhé jméno by odkaz na konci uřízlo, pak raději bez jména
        return if (t.length <= SmsText.limit(1)) t else SmsText.clean("Jsme tu: fotky posilejte sem. Ulozte si to na plochu: $l")
    }

    /**
     * Po zkoušce s rodinou (odpověď ANO) jedna SMS: zkouška vyšla + odkaz na stránku Jsme tu s výzvou,
     * ať si ji hned otevře a uloží (Staňa 5. 12.: syn odpověděl ANO 1 a nevěděl, co dál).
     * Bez sítě nebo s vypnutým Od rodiny přijde jen poděkování (fallback). Vrací přes done, jestli šel odkaz.
     */
    fun sendAfterTest(ctx: Context, phone: String, fallback: String, done: ((Boolean) -> Unit)? = null) {
        val app = ctx.applicationContext
        Thread {
            val c = Prefs(app).familyByNumber(phone)
            val ok = c != null && enabled(app) && try { register(app) } catch (e: Exception) { false }
            val text = if (ok && c != null) afterTestText(app, c) else fallback
            if (ok && c != null) prefs(app).edit().putBoolean("poslano_" + Prefs.normalize(c.phone), true).apply()
            Handler(Looper.getMainLooper()).post {
                Family.sendSms(app, phone, text)
                done?.invoke(ok)
            }
        }.start()
    }

    fun afterTestText(ctx: Context, c: FamilyContact): String {
        val l = link(ctx, c)
        val t = SmsText.clean("Jsme tu: Zkouska vysla. Ted si otevrete a ulozte na plochu tuto stranku: $l")
        return if (t.length <= SmsText.limit(1)) t else SmsText.clean("Jsme tu: Zkouska vysla. Ulozte si: $l")
    }

    /** Poslat odkaz tomuto člověku znovu (Nastavení). */
    fun resend(ctx: Context, c: FamilyContact, done: (Boolean) -> Unit) {
        Thread {
            val ok = try { register(ctx) } catch (e: Exception) { false }
            Handler(Looper.getMainLooper()).post {
                if (!ok) { done(false); return@post }
                prefs(ctx).edit().putBoolean("poslano_" + Prefs.normalize(c.phone), true).apply()
                Family.sendSms(ctx, c.phone, smsText(ctx, c), quick = true) { done(it) }
            }
        }.start()
    }

    /** Senior to viděl (a možná poslal srdíčko). Rodina to uvidí na své stránce. */
    fun markSeen(ctx: Context, id: String, heart: Boolean = false) {
        val list = items(ctx)
        val item = list.firstOrNull { it.id == id } ?: return
        if (item.seen && (!heart || item.heart)) return
        save(ctx, list.map { if (it.id == id) it.copy(seen = true, heart = it.heart || heart) else it })
        val app = ctx.applicationContext
        // Srdíčko si zapamatovat, dokud ho server nepotvrdí (bez internetu by se ztratilo)
        if (heart) pendingHearts(app, add = id)
        Thread { sendSeen(app, id, heart) }.start()
    }

    /** Senior vzkaz smaže (Staňa 13. 12.: třeba něco tajného). Z telefonu hned, ze serveru hned nebo při příštím spojení. */
    fun delete(ctx: Context, id: String) {
        save(ctx, items(ctx).filter { it.id != id })
        file(ctx, id).delete()
        val app = ctx.applicationContext
        pendingDeletes(app, add = id)
        Thread { sendDelete(app, id) }.start()
    }

    private fun sendDelete(app: Context, id: String): Boolean {
        val ok = try { json(call(app, "POST", "/rodina/smazat", JSONObject().put("id", id).toString()))?.optBoolean("ok") == true }
            catch (e: Exception) { Log.w("DruhyNazor", "Od rodiny: smazání se neodeslalo", e); false }
        if (ok) pendingDeletes(app, remove = id)
        return ok
    }

    @Synchronized
    private fun pendingDeletes(ctx: Context, add: String? = null, remove: String? = null): Set<String> {
        val p = prefs(ctx)
        val set = (p.getStringSet("smazat_cekaji", emptySet()) ?: emptySet()).toMutableSet()
        add?.let { set += it }; remove?.let { set -= it }
        if (add != null || remove != null) p.edit().putStringSet("smazat_cekaji", set).apply()
        return set
    }

    private fun sendSeen(app: Context, id: String, heart: Boolean): Boolean {
        val ok = try { json(call(app, "POST", "/rodina/videno", JSONObject().put("id", id).put("srdce", heart).toString()))?.optBoolean("ok") == true }
            catch (e: Exception) { Log.w("DruhyNazor", "Od rodiny: viděno se neodeslalo", e); false }
        if (ok && heart) pendingHearts(app, remove = id)
        return ok
    }

    @Synchronized
    private fun pendingHearts(ctx: Context, add: String? = null, remove: String? = null): Set<String> {
        val p = prefs(ctx)
        val set = (p.getStringSet("srdce_cekaji", emptySet()) ?: emptySet()).toMutableSet()
        add?.let { set += it }; remove?.let { set -= it }
        if (add != null || remove != null) p.edit().putStringSet("srdce_cekaji", set).apply()
        return set
    }

    // ---------- Pravidelná kontrola ----------

    private fun alarm(ctx: Context, flags: Int) = PendingIntent.getBroadcast(ctx, 6060,
        Intent(ctx, FamilyMailReceiver::class.java).setAction("cz.druhynazor.RODINA"), flags or PendingIntent.FLAG_IMMUTABLE)

    /** Naplánovat kontrolu každých 15 minut (nebo zrušit, když je Od rodiny vypnuté). */
    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        if (!enabled(ctx) || Prefs(ctx).familyContacts.isEmpty()) {
            alarm(ctx, PendingIntent.FLAG_NO_CREATE)?.let { am.cancel(it) }
            return
        }
        if (alarm(ctx, PendingIntent.FLAG_NO_CREATE) != null) return
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 60_000,
            AlarmManager.INTERVAL_FIFTEEN_MINUTES, alarm(ctx, PendingIntent.FLAG_UPDATE_CURRENT))
    }

    /** Zkontrolovat hned (otevření aplikace). Nové věci ukáže. */
    fun checkNow(ctx: Context, done: ((Int) -> Unit)? = null) {
        val app = ctx.applicationContext
        Thread {
            val n = sync(app)
            Handler(Looper.getMainLooper()).post { done?.invoke(n) }
        }.start()
    }

    /** Přišlo něco nového: oznámení, a přes den rovnou obrazovka přes celý displej. */
    fun announce(ctx: Context) {
        val list = items(ctx).filter { !it.seen }
        if (list.isEmpty()) {
            val t = threadUnseen(ctx)
            if (t.isEmpty()) return
            val what = if (t.size > 1) "Rodina vám napsala ${t.size} vzkazy" else "Píše ${t.last().from}: ${t.last().text.take(80)}"
            val i = Intent(ctx, FamilyMailActivity::class.java).putExtra(FamilyMailActivity.EXTRA_THREAD, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            Notify.show(ctx, NOTIF, Notify.CH_QUESTION, "💬 Celá rodina", "$what. Ťukněte sem.", i)
            val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            if (h in 8..20) try { ctx.startActivity(i) } catch (e: Exception) { Log.w("DruhyNazor", "Vlákno rodiny: obrazovka nejde otevřít", e) }
            return
        }
        val first = list.first()
        val what = when {
            list.size > 1 -> "Přišlo ${list.size} nových věcí od rodiny"
            first.isPhoto -> "Nová fotka: posílá ${first.from}"
            first.isVoice -> "Nový hlasový vzkaz: posílá ${first.from}"
            first.isVideo -> "Nové video: posílá ${first.from}"
            else -> "Nový vzkaz: posílá ${first.from}"
        }
        // Ťuknutí otevře rovnou tu novou věc (ne album ani úvodní obrazovku)
        val i = Intent(ctx, FamilyMailActivity::class.java).putExtra(FamilyMailActivity.EXTRA_ID, first.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        Notify.show(ctx, NOTIF, Notify.CH_QUESTION, "📷 Od rodiny", "$what. Ťukněte sem.", i)
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (h in 8..20) try { ctx.startActivity(i) } catch (e: Exception) { Log.w("DruhyNazor", "Od rodiny: obrazovka nejde otevřít", e) }
    }

    fun clearNotification(ctx: Context) {
        try { ctx.getSystemService(android.app.NotificationManager::class.java).cancel(NOTIF) } catch (_: Exception) { }
    }
}

class FamilyMailReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val result = goAsync()
        val app = ctx.applicationContext
        Thread {
            try {
                // Oznámit ještě před finish(): jinak může Android proces ukončit dřív, než se oznámení ukáže
                if (FamilyMail.sync(app) > 0) FamilyMail.announce(app)
            } catch (e: Exception) {
                Log.w("DruhyNazor", "Od rodiny: kontrola selhala", e)
            } finally { result.finish() }
        }.start()
    }
}
