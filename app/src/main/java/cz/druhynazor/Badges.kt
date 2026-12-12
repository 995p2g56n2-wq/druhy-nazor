package cz.druhynazor

import android.app.NotificationManager
import android.content.Context
import android.provider.Telephony

/**
 * Červená čísla „kolik je nového“: na dlaždici Zprávy, na dlaždici Od rodiny a na ikonce
 * Nebojím se na ploše (AppIconWidget). Po každé změně zavolat [refresh].
 */
object Badges {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("odznaky", Context.MODE_PRIVATE)

    /**
     * Nepřečtené SMS, které přišly od posledního otevření Zpráv. Staré nepřečtené zprávy z doby
     * před touto verzí se nepočítají (babička by jinak viděla třeba 40 a nevěděla proč).
     */
    fun sms(ctx: Context): Int {
        val p = prefs(ctx)
        var since = p.getLong("sms_od", 0L)
        if (since == 0L) { since = System.currentTimeMillis(); p.edit().putLong("sms_od", since).apply() }
        return try {
            ctx.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI, arrayOf(Telephony.Sms._ID),
                "${Telephony.Sms.READ} = 0 AND ${Telephony.Sms.DATE} > ?", arrayOf(since.toString()), null
            )?.use { it.count } ?: 0
        } catch (e: Exception) { 0 }
    }

    /** Babička otevřela Zprávy: číslo zmizí a běžná oznámení o SMS taky (varování před podvodem zůstanou). */
    fun smsOpened(ctx: Context) {
        prefs(ctx).edit().putLong("sms_od", System.currentTimeMillis()).apply()
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.activeNotifications.filter { it.notification.channelId == Notify.CH_MSG && it.id in 1000..101_000 }
                .forEach { nm.cancel(it.id) }
        } catch (_: Exception) { }
        refresh(ctx)
    }

    fun family(ctx: Context): Int = FamilyMail.unseen(ctx)

    fun total(ctx: Context): Int = sms(ctx) + family(ctx)

    /** Překreslit ikonku na ploše. */
    fun refresh(ctx: Context) {
        AppIconWidget.update(ctx)
        ZpravyShortcut.update(ctx)
    }

    /** Text do bublinky: nad 99 jen „99+“. */
    fun label(n: Int) = if (n > 99) "99+" else n.toString()
}
