package cz.druhynazor

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Čte oznámení z WhatsAppu, Messengeru a dalších chatů a kontroluje jejich text.
 * Hlídá i hovory přes WhatsApp z neznámých čísel (otázka ANO / NE po hovoru).
 */
class ChatWatcher : NotificationListenerService() {

    private val handler = Handler(Looper.getMainLooper())

    override fun onListenerConnected() {
        super.onListenerConnected()
        // Právě povoleno v průvodci: vyvést seniora z nastavení zpátky
        BackGuide.afterGrant(this)
    }
    private val seen = LinkedHashSet<Int>()

    private var callKey: String? = null
    private var caller = ""
    private var callStart = 0L
    private var callApp = ""

    private val longCall = Runnable {
        val prefs = Prefs(this)
        val minutes = ((System.currentTimeMillis() - callStart) / 60_000).coerceAtLeast(1)
        Family.notify(this, "${prefs.seniorName} mluví $minutes min s neznámým číslem ($callApp)",
            "Číslo: $caller. Až zavěsí, zkuste jí zavolat.", urgent = false)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val app = APPS[sbn.packageName] ?: return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""

        if (sbn.packageName in MESSAGES_ONLY) {
            // Aplikace Facebook hlásí i komentáře, příspěvky a narozeniny. Hlídáme jen soukromé zprávy.
            if (!isPrivateMessage(n, extras)) return
        } else if (n.category == Notification.CATEGORY_CALL) {
            onCall(sbn, app, title)
            return
        }

        val text = latestText(extras)
        if (text.isBlank()) return

        // Fotka nebo video od rodiny přes WhatsApp: na úvodní obrazovce zamává pruh, ať se babička podívá
        if (app == "WhatsApp") try { familyMedia(sbn, extras, title, text) } catch (e: Exception) { Log.w("DruhyNazor", "WhatsApp novinka", e) }

        // Stejné oznámení chodí opakovaně (aktualizace) a stejná zpráva může přijít v Messengeru i ve Facebooku: kontrolujeme jen jednou
        val fingerprint = (title + text).hashCode()
        if (!seen.add(fingerprint)) return
        if (seen.size > 200) seen.remove(seen.first())

        // Neznámý odkaz: nejdřív rychle ověřit na serveru (stáří webu, kam vede bit.ly), mimo hlavní vlákno
        if (WebCheck.needed(this, text)) {
            Thread { WebCheck.verify(this, text); checkChat(sbn, app, title, text, fingerprint) }.start()
        } else {
            checkChat(sbn, app, title, text, fingerprint)
        }
    }

    private fun checkChat(sbn: StatusBarNotification, app: String, title: String, text: String, fingerprint: Int) {
        val result = SharedList.check(this, text, null)
        if (result.level == ScamCheck.Level.OK) return

        val prefs = Prefs(this)
        val tap = Intent(this, MessageActivity::class.java).apply {
            putExtra(MessageActivity.EXTRA_ADDRESS, "$title ($app)")
            putExtra(MessageActivity.EXTRA_BODY, text)
            putExtra(MessageActivity.EXTRA_CHAT, true)
            putExtra(MessageActivity.EXTRA_KEY, Verdicts.keyForText("$title ($app)", text))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val id = 5000 + (fingerprint and 0xFFFF)
        val key = Verdicts.keyForText("$title ($app)", text)
        // U chatů se hlásí jen odkazy (jméno v chatu není číslo)
        SharedList.rememberSubject(this, key, null, text)

        if (result.level == ScamCheck.Level.SCAM && result.hard) {
            // Tvrdý důkaz: upozornění chatu schovat (zprávu v cizí aplikaci smazat nejde), senior dostane klidné oznámení
            try { cancelNotification(sbn.key) } catch (e: Exception) { Log.w("DruhyNazor", "Oznámení nejde schovat", e) }
            Blocked.add(this, key, -1L, "$title ($app)", text, app)
            Blocked.notifySenior(this, id, "$title ($app)", key, null, text, chat = true)
            Family.notify(this, "${prefs.seniorName}: zablokovana podvodna zprava na $app",
                SmsText.alert(title, result.signs, ScamCheck.links(text).map { it.host }, text, prefs.seniorMale || prefs.seniorName == Prefs.OTHER),
                reviewKey = key)
        } else if (result.level == ScamCheck.Level.SCAM) {
            Notify.show(this, id, Notify.CH_WARN, "⚠️ Pozor, podvod na $app",
                "Od: $title. Na nic neklikejte a nic neposílejte. ${prefs.familyName} už o tom ví.", tap, Color.RED)
            Family.notify(this, "${prefs.seniorName}: podvodná zpráva na $app",
                SmsText.alert(title, result.signs, ScamCheck.links(text).map { it.host }, text, prefs.seniorMale || prefs.seniorName == Prefs.OTHER),
                reviewKey = key)
        } else {
            Notify.show(this, id, Notify.CH_WARN, "⚠️ Podezřelá zpráva na $app",
                "Od: $title. Zatím nic nedělejte, ptáme se: ${prefs.familyName}.", tap, Color.rgb(0xA8, 0x5D, 0x00))
            Family.notify(this, "${prefs.seniorName}: podezřelá zpráva na $app",
                SmsText.alert(title, result.signs, ScamCheck.links(text).map { it.host }, text, prefs.seniorMale || prefs.seniorName == Prefs.OTHER), urgent = false,
                reviewKey = key)
        }
    }

    private fun familyMedia(sbn: StatusBarNotification, extras: Bundle, title: String, text: String) {
        val video = WhatsAppNews.mediaKind(text) ?: return
        // Ve skupině je odesílatel u poslední zprávy, jinak je to název chatu
        @Suppress("DEPRECATION")
        val sender = (extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull() as? Bundle)
            ?.getCharSequence("sender")?.toString()?.takeIf { it.isNotBlank() }
        val who = WhatsAppNews.familyBy(this, sender ?: title) ?: WhatsAppNews.familyBy(this, title) ?: return
        WhatsAppNews.remember(this, who, video, sbn.key, sbn.notification.contentIntent)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (APPS[sbn.packageName] == "WhatsApp") WhatsAppNews.removed(this, sbn.key)
        if (sbn.key != callKey) return
        handler.removeCallbacks(longCall)
        ScamCallActivity.close()
        val lasted = System.currentTimeMillis() - callStart
        val number = caller
        val app = callApp
        callKey = null
        // Krátké oznámení = nezvednutý hovor, otázku nedáváme
        if (lasted > 20_000) {
            QuestionActivity.launch(this, "$number ($app)")
        }
    }

    private fun onCall(sbn: StatusBarNotification, app: String, title: String) {
        if (callKey != null) {
            // Během hovoru se oznámení mění (zvoní → probíhá), sledujeme nové
            if (title.isNotBlank() && looksLikeNumber(title)) callKey = sbn.key
            return
        }
        // Volá-li někdo z kontaktů, WhatsApp ukáže jméno. Číslo = neznámý volající
        if (!looksLikeNumber(title)) return
        val prefs = Prefs(this)
        callKey = sbn.key
        caller = title
        callApp = app
        callStart = System.currentTimeMillis()
        handler.postDelayed(longCall, prefs.longCallMinutes * 60_000L)
        Log.i("DruhyNazor", "Hovor přes $app z neznámého čísla $title")

        if (SharedList.isScamNumber(this, title)) {
            // Ťuknutí otevře velké červené varování (dřív jen úvodní obrazovku)
            val tap = Intent(this, ScamCallActivity::class.java)
                .putExtra(ScamCallActivity.EXTRA_NUMBER, title)
                .putExtra(ScamCallActivity.EXTRA_APP, app)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            Notify.show(this, Notify.ID_CALL_WARN, Notify.CH_WARN, "⚠️ POZOR, PODVODNÍK",
                "Přes $app volá číslo nahlášené jako podvod: $title.", tap, Color.RED)
            ScamCallActivity.show(this, title, app)
            Family.notify(this, "${prefs.seniorName}: přes $app volá podvodník", "Číslo: $title")
        }
    }

    private fun latestText(extras: Bundle): String {
        // Konverzace (WhatsApp, Messenger): vezmeme poslední zprávu
        @Suppress("DEPRECATION")
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (!messages.isNullOrEmpty()) {
            val last = messages.last() as? Bundle
            val t = last?.getCharSequence("text")?.toString()
            if (!t.isNullOrBlank()) return t
        }
        return (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: ""
    }

    private fun isPrivateMessage(n: Notification, extras: Bundle): Boolean {
        if (n.category == Notification.CATEGORY_CALL) return false
        @Suppress("DEPRECATION")
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        return n.category == Notification.CATEGORY_MESSAGE || !messages.isNullOrEmpty()
    }

    private fun looksLikeNumber(s: String): Boolean {
        val digits = s.count { it.isDigit() }
        return digits >= 6 && digits >= s.count { it.isLetter() } * 2
    }

    companion object {
        val APPS = mapOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp",
            "com.facebook.orca" to "Messenger",
            "com.facebook.mlite" to "Messenger",
            "com.facebook.katana" to "Facebook",
            "com.facebook.lite" to "Facebook",
            "org.telegram.messenger" to "Telegram",
            "com.viber.voip" to "Viber",
            "com.instagram.android" to "Instagram"
        )

        /** Aplikace, ve kterých hlídáme jen soukromé zprávy (ne příspěvky, komentáře ani hovory). */
        val MESSAGES_ONLY = setOf("com.facebook.katana", "com.facebook.lite")

        /** V telefonu je aspoň jeden chat, který umíme hlídat. Bez něj krok WhatsApp a Messenger odpadá. */
        fun anyChatInstalled(context: Context): Boolean = APPS.keys.any {
            try { context.packageManager.getPackageInfo(it, 0); true } catch (e: Exception) { false }
        }

        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(context, ChatWatcher::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
