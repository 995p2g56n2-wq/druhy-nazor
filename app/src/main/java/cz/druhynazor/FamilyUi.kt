package cz.druhynazor

import android.app.Activity
import android.content.Intent
import android.provider.ContactsContract
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import cz.druhynazor.Ui.dp

/**
 * Karta „Komu z rodiny psát“: výběr z kontaktů, ruční přidání, odebrání a zkušební SMS.
 * Každá změna se rodině ohlásí SMS a odebrání jde vrátit jedním ťuknutím.
 */
object FamilyUi {
    const val REQ_PICK = 31
    /** Výběr člověka, kterému senior chce napsat novou SMS (Zprávy → Napsat novou zprávu). */
    const val REQ_PICK_SMS = 32

    /** Naposledy odebraný člověk, aby šel vrátit. */
    private var lastRemoved: FamilyContact? = null

    /** První SMS novému člověku z rodiny: co od aplikace čekat. */
    fun welcomeText(prefs: Prefs) =
        "Nebojím se: Dobrý den, ${prefs.seniorName.replaceFirstChar { it.lowercase() }} si do telefonu ${Care.g(prefs, "dala", "dal")} ochranu před podvody. " +
        "Nejvíc pomůže, když jste v tom oba. Když ${Care.g(prefs, "jí", "mu")} přijde něco podezřelého, napíšu vám a vy odpovíte ANO (v pořádku), nebo NE (podvod). Nic nemusíte instalovat."

    private fun sentWord(n: Int) = when (n) { 1 -> "odešla"; 2, 3, 4 -> "odešly"; else -> "odešlo" }

    private fun canSms(a: Activity) = a.checkSelfPermission(android.Manifest.permission.SEND_SMS) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Výběr člověka z kontaktů. */
    fun pick(a: Activity, req: Int = REQ_PICK) {
        try {
            @Suppress("DEPRECATION")
            a.startActivityForResult(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI), req)
        } catch (e: Exception) {
            Toast.makeText(a, "Kontakty nejde otevřít, napište číslo ručně.", Toast.LENGTH_LONG).show()
        }
    }

    /** Ruční zadání jména a čísla, když kontakty nejdou otevřít. */
    fun manual(a: Activity, into: LinearLayout, onChanged: () -> Unit) {
        val name = Ui.input(a, "", "Jméno, třeba Tomáš"); into.addView(name)
        val phone = Ui.input(a, "", "Číslo, třeba 777 123 456", phone = true); into.addView(phone)
        into.addView(Ui.button(a, "Přidat", Ui.CARD, Ui.ACCENT, sp = 17f) {
            val n = name.text.toString().trim()
            val p = phone.text.toString().trim()
            if (p.filter { it.isDigit() }.length < 9) {
                Toast.makeText(a, "Napište celé telefonní číslo.", Toast.LENGTH_LONG).show(); return@button
            }
            add(a, n.ifEmpty { p }, p)
            onChanged()
        })
    }

    fun card(a: Activity, onChanged: () -> Unit): View {
        val prefs = Prefs(a)
        val card = Ui.card(a)
        card.addView(Ui.title(a, "Komu z rodiny psát",
            "Když přijde podezřelá zpráva, tito lidé dostanou SMS a odpoví ANO, nebo NE. Nic nemusí instalovat.",
            "Zkouška: ťukněte na Vyzkoušet s rodinou a ať někdo z rodiny odpoví na SMS slovem ANO. Do minuty tady bude ✅ Zkouška vyšla.",
            "Každá SMS rodině stojí kredit na telefonu. Kolik jich tento měsíc odešlo, je vidět hned pod nadpisem."))
        // Každá SMS rodině stojí kredit na SIM seniora. Ať je vidět, kolik jich odešlo.
        val sent = Family.sentThisMonth(a)
        card.addView(Ui.text(a, "Tento měsíc ${sentWord(sent)} rodině $sent SMS. Každá stojí kredit.",
            16f, color = if (sent > 50) Ui.WARN else Ui.MUTED, bold = sent > 50))

        val list = prefs.familyContacts
        if (list.isEmpty()) card.addView(Ui.text(a, "Zatím nikdo.", 18f, color = Ui.WARN, bold = true))
        else testBlock(a, card, onChanged)
        for (c in list) {
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(Ui.text(a, "👤  ${c.name}\n${c.phone}", 18f),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    gravity = android.view.Gravity.CENTER_VERTICAL
                })
            row.addView(Ui.button(a, "Odebrat", Ui.CARD, Ui.BAD, sp = 15f) { Ui.confirm(a, "Opravdu chcete odebrat ${c.name}? Už nebude dostávat zprávy.") {
                prefs.familyContacts = prefs.familyContacts.filter { it != c }
                lastRemoved = c
                if (canSms(a)) {
                    Family.sendSms(a, c.phone, "Nebojím se: Od teď vám už nebudu psát o telefonu ${prefs.seniorGenitive}.")
                    Family.sms(a, "Nebojím se: ${c.name} už nedostává zprávy o telefonu ${prefs.seniorGenitive}.")
                }
                onChanged()
            } }.apply { setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10)) })
            card.addView(row)
        }

        lastRemoved?.takeIf { prefs.familyByNumber(it.phone) == null }?.let { r ->
            card.addView(Ui.button(a, "↩  Vrátit ${r.name}", Ui.CARD, Ui.ACCENT, sp = 17f) {
                lastRemoved = null
                add(a, r.name, r.phone)
                onChanged()
            })
        }

        card.addView(Ui.button(a, "+  Vybrat z kontaktů", sp = 19f) { pick(a) })

        card.addView(Ui.text(a, "Nebo napsat ručně:", 16f, color = Ui.MUTED))
        manual(a, card, onChanged)

        return card
    }

    /**
     * Zkouška s rodinou nahoře v kartě (Staňa 5. 12.: je to důležité, nesmí být schované dole).
     * Ukazuje, jestli už zkouška vyšla.
     */
    private fun testBlock(a: Activity, card: LinearLayout, onChanged: () -> Unit) {
        val asked = Verdicts.testAskedAt(a)
        val passed = Verdicts.testPassedAt(a)
        val status = when {
            passed > 0 && passed >= asked -> "✅ Zkouška vyšla ${java.text.SimpleDateFormat("d. M.", java.util.Locale("cs")).format(java.util.Date(passed))}" +
                (Verdicts.testPassedBy(a)?.let { ", odpověděl(a) $it." } ?: ".")
            asked > 0 -> "⏳ Zkouška odešla, rodina ještě neodpověděla ANO."
            else -> "⚠️ Ještě nevyzkoušeno. Ochrana nejvíc pomůže, když je v tom s vámi i rodina."
        }
        card.addView(Ui.text(a, status, 18f, bold = true, color = if (passed > 0 && passed >= asked) Ui.OK else Ui.WARN))
        card.addView(Ui.button(a, "Vyzkoušet s rodinou", if (passed > 0) Ui.CARD else Ui.ACCENT, if (passed > 0) Ui.ACCENT else android.graphics.Color.WHITE, sp = 19f) {
            Toast.makeText(a, "Posílám zkušební SMS…", Toast.LENGTH_SHORT).show()
            Verdicts.sendTest(a) { ok ->
                val msg = if (ok) "✅ SMS odešla. Teď ať někdo z rodiny odpoví ANO."
                          else "❌ SMS neodešla: ${Family.lastProblem ?: "neznámý důvod"}"
                android.app.AlertDialog.Builder(a).setMessage(msg).setPositiveButton("OK", null).show()
                onChanged()
            }
        })
    }

    private fun add(a: Activity, name: String, phone: String) {
        val prefs = Prefs(a)
        if (prefs.familyByNumber(phone) != null) {
            Toast.makeText(a, "Tohle číslo už v seznamu je.", Toast.LENGTH_SHORT).show(); return
        }
        prefs.familyContacts = prefs.familyContacts + FamilyContact(name, phone)
        // Po dokončeném nastavení dostane nový člověk hned vysvětlení. Při prvním nastavení
        // odejde až na konci, až aplikace smí posílat SMS.
        if (prefs.testSent && canSms(a)) Family.sendSms(a, phone, welcomeText(prefs), maxParts = 2)
    }

    /**
     * Výsledek z výběru kontaktu. Vrací true, když šlo o něj.
     * Staňa 8. 12.: u dědy se při posouvání seznamu omylem ťuklo na jiného člověka a hned se uložil.
     * Proto se teď nejdřív velkým písmem zeptáme, jestli je to opravdu on. Teprve po Ano se uloží
     * a odejde SMS. [onAdded] se zavolá až po potvrzení.
     */
    fun onResult(a: Activity, requestCode: Int, resultCode: Int, data: Intent?, onAdded: () -> Unit): Boolean {
        if (requestCode != REQ_PICK && requestCode != REQ_PICK_SMS) return false
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) return true
        try {
            a.contentResolver.query(uri, arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val phone = c.getString(1) ?: ""
                    val name = c.getString(0)?.trim().orEmpty().ifEmpty { phone }
                    if (phone.isBlank()) return@use
                    if (requestCode == REQ_PICK_SMS) confirmPick(a, name, phone, "Opravdu chcete napsat tomuto člověku?", "Ano, psát: $name", REQ_PICK_SMS) {
                        a.startActivity(Intent(a, MessageActivity::class.java).putExtra(MessageActivity.EXTRA_ADDRESS, phone))
                    } else confirmPick(a, name, phone, "Opravdu má zprávy od vás dostávat tento člověk?", "Ano, je to $name", REQ_PICK) {
                        add(a, name, phone); onAdded()
                    }
                }
            }
        } catch (e: Exception) {
            Toast.makeText(a, "Kontakt se nepodařilo načíst, napište číslo ručně.", Toast.LENGTH_LONG).show()
        }
        return true
    }

    /** Velké potvrzení vybraného člověka: Ano / Vybrat jiného. Ťuknutí vedle okénka nic neudělá. */
    private fun confirmPick(a: Activity, name: String, phone: String, question: String, yes: String, req: Int, onYes: () -> Unit) {
        if (a.isFinishing) return
        val box = Ui.column(a, 20, 14)
        box.addView(Ui.text(a, question, 22f, bold = true, center = true))
        box.addView(Ui.text(a, "👤  $name", 30f, bold = true, center = true, color = Ui.ACCENT))
        box.addView(Ui.text(a, phone, 22f, center = true, color = Ui.MUTED))
        val d = android.app.AlertDialog.Builder(a).setView(box).create()
        box.addView(Ui.button(a, yes, Ui.OK, sp = 22f) {
            d.dismiss(); onYes()
        }.apply { minHeight = a.dp(80) })
        box.addView(Ui.button(a, "Ne, vybrat jiného", Ui.CARD, Ui.ACCENT, sp = 22f) {
            d.dismiss(); pick(a, req)
        }.apply { minHeight = a.dp(80) })
        d.setCanceledOnTouchOutside(false)
        d.show()
    }
}
