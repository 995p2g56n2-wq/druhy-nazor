package cz.druhynazor

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log

/**
 * Fotka nebo video od rodiny přes WhatsApp. Obsah si Nebojím se vzít nesmí ani neumí (je jen ve WhatsAppu),
 * ale z oznámení pozná, že přišlo. Na úvodní obrazovce pak mává velký pruh „Jana vám poslala video“,
 * ťuknutí otevře přímo ten chat ve WhatsAppu. Zmizí po ťuknutí, po přečtení ve WhatsAppu nebo za den.
 */
object WhatsAppNews {

    data class News(val who: String, val video: Boolean, val phone: String, val time: Long)

    private const val DAY = 24 * 3600_000L
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("whatsapp_novinka", Context.MODE_PRIVATE)

    /** Oznámení, které ukáže přímo ten chat (jen dokud aplikace běží). */
    @Volatile private var openChat: PendingIntent? = null

    /** Je text zprávy fotka nebo video? WhatsApp píše „📷 Fotka“, „🎥 Video“, s popiskem „📷 Ahoj babi“. */
    fun mediaKind(text: String): Boolean? {
        val t = text.trim()
        val low = t.lowercase()
        return when {
            t.startsWith("🎥") || t.startsWith("📹") || low == "video" -> true
            t.startsWith("📷") || t.startsWith("📸") || low in setOf("fotka", "photo", "obrázek", "fotografie", "image") -> false
            else -> null
        }
    }

    /** Člověk z rodiny podle jména ve WhatsAppu (stejné jako v kontaktech), nebo podle čísla. */
    fun familyBy(ctx: Context, name: String): FamilyContact? {
        val clean = name.replace(Regex("\\s*\\(\\d+.*\\)$"), "").trim()
        if (clean.isEmpty()) return null
        val prefs = Prefs(ctx)
        prefs.familyContacts.firstOrNull { it.name.trim().equals(clean, ignoreCase = true) }?.let { return it }
        if (clean.count { it.isDigit() } >= 9) prefs.familyByNumber(clean)?.let { return it }
        // Ve WhatsAppu třeba jen „Jana“, v rodině „Jana Nováková“ (nebo naopak)
        return prefs.familyContacts.firstOrNull {
            val f = it.name.trim()
            f.length >= 3 && clean.length >= 3 && (f.startsWith(clean, true) || clean.startsWith(f, true))
        }
    }

    fun remember(ctx: Context, who: FamilyContact, video: Boolean, key: String, chat: PendingIntent?) {
        openChat = chat
        prefs(ctx).edit().putString("kdo", who.name).putString("cislo", who.phone).putBoolean("video", video)
            .putLong("cas", System.currentTimeMillis()).putString("klic", key).apply()
        Log.i("DruhyNazor", "WhatsApp: od rodiny přišlo ${if (video) "video" else "fotka"}")
    }

    fun current(ctx: Context): News? {
        val p = prefs(ctx)
        val time = p.getLong("cas", 0L)
        if (time == 0L || System.currentTimeMillis() - time > DAY) return null
        return News(p.getString("kdo", "") ?: "", p.getBoolean("video", false), p.getString("cislo", "") ?: "", time)
    }

    /** Oznámení zmizelo (přečteno ve WhatsAppu): pruh schovat. */
    fun removed(ctx: Context, key: String) {
        if (prefs(ctx).getString("klic", null) == key) clear(ctx)
    }

    fun clear(ctx: Context) { openChat = null; prefs(ctx).edit().clear().apply() }

    /** Otevřít chat ve WhatsAppu: nejlépe přes jeho vlastní oznámení, jinak přes číslo. */
    fun open(a: Activity) {
        val n = current(a)
        val chat = openChat
        clear(a)
        try { if (chat != null) { chat.send(); return } } catch (e: Exception) { }
        val pkg = WhatsAppPhoto.app(a)
        val digits = n?.phone?.let { WhatsAppPhoto.jid(it)?.substringBefore('@') }
        try {
            if (digits != null) {
                a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits")).apply { pkg?.let { setPackage(it) } })
                return
            }
        } catch (e: Exception) { }
        pkg?.let { a.packageManager.getLaunchIntentForPackage(it) }?.let { try { a.startActivity(it) } catch (e: Exception) { } }
    }
}
