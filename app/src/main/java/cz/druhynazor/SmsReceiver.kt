package cz.druhynazor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.provider.Telephony

/** Přijatá SMS: uložit, zkontrolovat, upozornit babičku i rodinu. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return

        // Dlouhá SMS přichází po částech, poskládáme ji podle odesílatele
        val grouped = parts.groupBy { it.displayOriginatingAddress ?: "" }
        val todo = mutableListOf<Triple<String, String, Long?>>()
        for ((address, msgs) in grouped) {
            val body = msgs.joinToString("") { it.displayMessageBody ?: "" }
            // Odpověď rodiny „ANO 2“ / „NE 2“: zpracovat a neukazovat jako běžnou zprávu
            if (Verdicts.handleSmsReply(context, address, body)) continue
            val sentAt = msgs.first().timestampMillis
            val id = SmsStore.saveIncoming(context, address, body, sentAt)
            Badges.refresh(context)
            todo += Triple(address, body, id)
        }
        if (todo.isEmpty()) return
        // Neznámý odkaz: nejdřív ho rychle ověřit na serveru (stáří webu, kam vede bit.ly), nejvýš pár vteřin
        val prefs = Prefs(context)
        val ask = todo.any { (address, body, _) -> prefs.familyByNumber(address) == null && WebCheck.needed(context, body) }
        if (!ask) { todo.forEach { (a, b, id) -> handle(context, a, b, id) }; return }
        val pending = goAsync()
        Thread {
            try {
                todo.forEach { (a, b, _) -> if (prefs.familyByNumber(a) == null) WebCheck.verify(context, b) }
                todo.forEach { (a, b, id) -> handle(context, a, b, id) }
            } finally {
                pending.finish()
            }
        }.start()
    }

    private fun handle(context: Context, address: String, body: String, id: Long?) {
        val prefs = Prefs(context)
        // Zpráva od někoho z rodiny se nekontroluje (jinak by se rodina ptala sama sebe)
        val result = if (prefs.familyByNumber(address) != null) ScamCheck.Result(ScamCheck.Level.OK, "", emptyList())
                     else SharedList.check(context, body, address)
        val open = Intent(context, MessageActivity::class.java).apply {
            putExtra(MessageActivity.EXTRA_ID, id ?: -1L)
            putExtra(MessageActivity.EXTRA_ADDRESS, address)
            putExtra(MessageActivity.EXTRA_BODY, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val key = if (id != null) Verdicts.keyForSms(id) else Verdicts.keyForText(address, body)
        open.putExtra(MessageActivity.EXTRA_KEY, key)
        val notifId = 1000 + ((id ?: System.currentTimeMillis()) % 100_000).toInt()

        if (result.level != ScamCheck.Level.OK) SharedList.rememberSubject(context, key, address, body)
        // Podvod s tvrdým důkazem: zablokovat (do složky Zablokované), senior dostane jen klidné oznámení
        if (result.level == ScamCheck.Level.SCAM && result.hard) {
            val again = Blocked.isNumber(context, address)
            Blocked.add(context, key, id ?: -1L, address, body, strong = result.strong)
            Blocked.notifySenior(context, notifId, address, key, id, body, chat = false)
            // Další SMS od už zablokovaného čísla rodině znovu nehlásíme (každá SMS rodině stojí kredit)
            if (!again) Family.notify(context, "${prefs.seniorName}: zablokovana podvodna SMS",
                SmsText.alert(address, result.signs, ScamCheck.links(body).map { it.host }, body, prefs.seniorMale || prefs.seniorName == Prefs.OTHER),
                reviewKey = key)
            return
        }
        when (result.level) {
            ScamCheck.Level.SCAM -> {
                Notify.show(context, notifId, Notify.CH_WARN, "⚠️ Pozor, podvod",
                    "Od: $address. Na nic neklikejte a nic neplaťte. ${prefs.familyName} už o tom ví.", open, Color.RED)
                Family.notify(context, "${prefs.seniorName}: podvodná SMS",
                    SmsText.alert(address, result.signs, ScamCheck.links(body).map { it.host }, body, prefs.seniorMale || prefs.seniorName == Prefs.OTHER),
                    reviewKey = key)
            }
            ScamCheck.Level.WARN -> {
                Notify.show(context, notifId, Notify.CH_WARN, "⚠️ Podezřelá zpráva",
                    "Od: $address. Zatím nic nedělejte, ptáme se: ${prefs.familyName}.", open, Color.rgb(0xA8, 0x5D, 0x00))
                Family.notify(context, "${prefs.seniorName}: podezřelá SMS",
                    SmsText.alert(address, result.signs, ScamCheck.links(body).map { it.host }, body, prefs.seniorMale || prefs.seniorName == Prefs.OTHER), urgent = false,
                    reviewKey = key)
            }
            ScamCheck.Level.OK -> {
                Notify.show(context, notifId, Notify.CH_MSG, address, body, open)
            }
        }
    }
}
