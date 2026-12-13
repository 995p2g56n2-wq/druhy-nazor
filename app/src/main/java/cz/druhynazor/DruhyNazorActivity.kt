package cz.druhynazor

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import cz.druhynazor.Ui.dp
import java.util.Date

/**
 * Dvě obrazovky v jedné:
 * - Zprávy (pro seniora): jen seznam zpráv.
 * - Nastavení: dokončit nastavení, komu psát, jak seniorovi říkají a schované nastavení pro zkoušení.
 */
class DruhyNazorActivity : SeniorActivity() {

    private val onlyMessages get() = intent?.getBooleanExtra(EXTRA_ONLY_MESSAGES, false) == true
    private val blockedOnly get() = intent?.getBooleanExtra(EXTRA_BLOCKED, false) == true
    private var testShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notify.setup(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (DnSetupActivity.permsGranted(this)) GuardService.start(this)
        // Babička otevřela Zprávy: červené číslo na dlaždici a na ikonce zmizí
        if (onlyMessages) Badges.smsOpened(this)
        render()
        // Hlídání po spuštění chvilku nabíhá a do té doby se bere jako běžící. Kdyby se nespustilo,
        // ukázat potom „Ochrana není celá zapnutá“ (překreslit jen při změně a ne pod prstem).
        val shown = DnSetupActivity.allDone(this)
        window.decorView.postDelayed({
            if (!isFinishing && DnSetupActivity.allDone(this) != shown) Ui.whenIdle(this) { render() }
        }, GuardService.STARTUP_GRACE + 1000)
    }

    private fun render() {
        val prefs = Prefs(this)
        val root = Ui.column(this, 16, 16).apply { setBackgroundColor(Ui.BG) }
        val permOk = DnSetupActivity.permsGranted(this)

        if (onlyMessages && blockedOnly) {
            // Složka Zablokované: podvodné zprávy, které aplikace zastavila (nic se nemaže)
            root.addView(Ui.text(this, "Zablokované", 32f, bold = true))
            root.addView(Ui.text(this, "Podvodné zprávy, které jsem zastavil. Na nic v nich neklikejte. " +
                "Když je některá v pořádku, ${prefs.familyName} ji vrátí.", 18f, color = Ui.MUTED))
            val items = Blocked.items(this)
            if (items.isEmpty()) root.addView(Ui.text(this, "Zatím nic.", 19f, color = Ui.MUTED))
            for (item in items) root.addView(blockedRow(item))
            show(root); return
        }

        if (onlyMessages) {
            root.addView(Ui.text(this, "Zprávy", 32f, bold = true))
            if (!permOk) {
                root.addView(Ui.text(this, "Zprávy se ukážou, až rodina dokončí nastavení.", 19f, color = Ui.MUTED))
            } else {
                // Staňa 8. 12.: nová SMS šla napsat jen přes Kontakty, pro seniora moc složité
                root.addView(Ui.button(this, "✏️  Napsat novou zprávu", sp = 22f) { FamilyUi.pick(this, FamilyUi.REQ_PICK_SMS) })
                val blockedIds = Blocked.items(this).map { it.smsId }.toSet()
                val list = SmsStore.latest(this).filter { it.id !in blockedIds }
                if (list.isEmpty()) root.addView(Ui.text(this, "Zatím žádné zprávy.", 19f, color = Ui.MUTED))
                for (sms in list) root.addView(messageRow(sms))
                val blocked = Blocked.count(this)
                if (blocked > 0) root.addView(Ui.button(this, "🛡️  Zablokované podvody ($blocked)", Ui.CARD, Ui.MUTED, sp = 18f) {
                    startActivity(Intent(this, DruhyNazorActivity::class.java)
                        .putExtra(EXTRA_ONLY_MESSAGES, true).putExtra(EXTRA_BLOCKED, true))
                })
            }
            show(root); return
        }

        // ---- Nastavení ----
        root.addView(Ui.text(this, "Nastavení", 32f, bold = true))
        if (DnSetupActivity.allDone(this)) {
            root.addView(Ui.text(this, "✅ Ochrana je celá zapnutá.", 20f, bold = true, color = Ui.OK))
        } else {
            val setup = Ui.card(this).apply { background = Ui.rounded(Ui.WARN_SOFT, 20, this@DruhyNazorActivity) }
            setup.addView(Ui.text(this, "Ochrana není celá zapnutá", 22f, bold = true, color = Ui.WARN))
            setup.addView(Ui.text(this, "Chybí:", 17f, bold = true))
            setup.addView(Ui.text(this, DnSetupActivity.missing(this).joinToString("\n") { "•  $it" }, 18f))
            if (DnSetupActivity.chatsMissing(this)) {
                setup.addView(Ui.text(this,
                    "Když je u WhatsAppu přepínač šedý: otevřete Nastavení telefonu → Aplikace → „Nebojím se“ → " +
                    "tři tečky vpravo nahoře → Povolit omezená nastavení. Pak znovu Dokončit nastavení.", 16f, color = Ui.MUTED))
            }
            setup.addView(Ui.button(this, "Dokončit nastavení", Ui.WARN) {
                startActivity(Intent(this, DnSetupActivity::class.java))
            })
            root.addView(setup)
        }

        // ---- Komu z rodiny psát + zkouška: nahoře, je to nejdůležitější ----
        root.addView(FamilyUi.card(this) { render() })

        // ---- Ikony na plochu (jedním ťuknutím, kdyby je někdo omylem odebral) ----
        val icons = Ui.card(this)
        icons.addView(Ui.text(this, "Ikony na plochu", 22f, bold = true))
        icons.addView(Ui.text(this, "Když ikona z plochy zmizí, ťukněte sem a pak v okénku na Přidat.", 17f, color = Ui.MUTED))
        icons.addView(Ui.button(this, "✉️  Dát na plochu obálku Zprávy", Ui.CARD, Ui.ACCENT, sp = 18f) {
            DnSetupActivity.pinShortcut(this, "zpravy")
        })
        icons.addView(Ui.button(this, "🤝  Dát na plochu ikonku „Nebojím se“", Ui.CARD, Ui.ACCENT, sp = 18f) {
            DnSetupActivity.pinShortcut(this, "app")
        })
        // Stará ikonka (zkratka do 0.71) má v rohu druhou malou ikonku. Nová je okénko bez ní a s červeným číslem.
        if (oldShortcut("postarano")) icons.addView(Ui.text(this,
            "Na ploše je stará ikonka „Nebojím se“ s malou ručičkou v rohu. Podržte na ní prst a stiskněte Odebrat. " +
            "Pak tady ťukněte na „Dát na plochu ikonku“ a v okénku na Přidat.", 17f, color = Ui.WARN))
        // Stará obálka (zkratka do 0.86) číslo nových SMS ukazuje taky: obrázek jí překresluje ZpravyShortcut.
        root.addView(icons)

        // ---- Pořadí dlaždic: posouvá se prstem přímo na úvodní obrazovce ----
        val order = Ui.card(this)
        order.addView(Ui.text(this, "Pořadí dlaždic", 22f, bold = true))
        order.addView(Ui.text(this, "Na úvodní obrazovce podržte prst na dlaždici a posuňte ji, kam chcete.", 17f, color = Ui.MUTED))
        if (TileOrder.custom(this)) order.addView(Ui.button(this, "Vrátit původní pořadí", Ui.CARD, Ui.ACCENT, sp = 17f) {
            TileOrder.reset(this); render()
            Toast.makeText(this, "Pořadí je zase původní", Toast.LENGTH_SHORT).show()
        })
        root.addView(order)

        // ---- Sváteční výzdoba: Vánoce a Velikonoce ----
        val deco = Ui.card(this)
        deco.addView(Ui.title(this, "Sváteční výzdoba",
            "O Vánocích zvonky, stromeček s dárky, sníh a občas vykoukne Mikuláš, andělíček nebo čert. O Velikonocích kraslice, košík a občas vykoukne zajíček. Jindy vykukuje sněhulák, ježek, medvídek nebo veverka podle ročního období. Mění se to samo podle data. Postavičky občas v bublině poradí, co aplikace umí."))
        deco.addView(Ui.onOff(this, "Výzdoba", Season.enabled(this)) { on -> Season.setEnabled(this, on); render() })
        root.addView(deco)

        // ---- Schovat původní Zprávy (nepovinné, dělá rodina) ----
        if (!prefs.uklidDone) {
            val hide = Ui.card(this)
            hide.addView(Ui.text(this, "Schovat původní Zprávy", 22f, bold = true))
            hide.addView(Ui.text(this, "Nepovinné. Na ploše pak zůstane jen naše obálka ✉️ Zprávy, která hlídá podvody. Postup:", 17f, color = Ui.MUTED))
            hide.addView(Ui.text(this,
                "1.  Jděte na plochu telefonu: zmáčkněte prostřední tlačítko úplně dole na telefonu.\n" +
                "2.  Podržte prst na původní ikoně Zprávy. To je ta s bublinou, ne naše obálka ✉️.\n" +
                "3.  Stiskněte Odebrat. Pozor, ne Odinstalovat.\n" +
                "4.  Vraťte se sem: ťukněte na ikonku „Nebojím se“ s rukama a dole na Nastavení.", 18f))
            hide.addView(Ui.button(this, "Hotovo, je schovaná", Ui.CARD, Ui.ACCENT, sp = 18f) {
                prefs.uklidDone = true; render()
            })
            root.addView(hide)
        }


        // ---- Léky, Jsem v pořádku, Pomoc ----
        CareUi.cards(this, root) { render() }
        // ---- Od rodiny, Zábava, Počasí, Rádio ----
        FunUi.cards(this, root) { render() }

        // ---- Jak seniorovi říkají ----
        val call = Ui.card(this)
        call.addView(Ui.text(this, "Jméno v SMS pro rodinu", 22f, bold = true))
        call.addView(Ui.text(this, "Rodině přijde třeba „${prefs.seniorName}: podvodná SMS“. Vyberte, jak se v rodině říká majiteli tohoto telefonu.", 17f, color = Ui.MUTED))
        (Prefs.CALLS.map { it.second } + Prefs.OTHER).chunked(3).forEach { names ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            names.forEachIndexed { i, name ->
                val on = prefs.seniorName == name
                val b = Ui.button(this, name, if (on) Ui.ACCENT else Ui.CARD,
                    if (on) android.graphics.Color.WHITE else Ui.ACCENT, sp = 16f) {
                    prefs.seniorName = name; render()
                }.apply { setPadding(dp(4), dp(14), dp(4), dp(14)) }
                row.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i < 2) marginEnd = dp(8)
                })
            }
            // Zarovnat poslední řádek na stejnou šířku tlačítek
            repeat(3 - names.size) { row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
            call.addView(row)
        }
        root.addView(call)

        // ---- Čtení dopisů ----
        if (AiLetters.available(this)) {
            val letters = Ui.card(this)
            letters.addView(Ui.title(this, "Čtení dopisů",
                "Jen v telefonu je zdarma. Dopis přečte telefon sám a nic se neposílá. Sám poradí hlavně u plateb.",
                "Přesnější bude placené, teď je na zkoušku zdarma. Dopis přečte umělá inteligence Claude a poradí u každého dopisu. " +
                    "Pošle se jen text dopisu, ne fotka, a bez rodných čísel. Telefon každý údaj zkontroluje s dopisem.",
                "Po zapnutí se při dalším otevření Dopisu ukáže upozornění a souhlas. " +
                    "Měsíčně se takhle přečte nejvýš ${AiLetters.FREE_PER_MONTH} dopisů, potom zase jen v telefonu."))
            val mode = if (prefs.letterMode == AiLetters.MODE_BETTER) AiLetters.MODE_BETTER else AiLetters.MODE_PHONE
            listOf(
                AiLetters.MODE_PHONE to "Jen v telefonu (zdarma)",
                AiLetters.MODE_BETTER to "Přesnější (placené)",
            ).forEach { (m, label) ->
                val on = mode == m
                letters.addView(Ui.button(this, (if (on) "✓  " else "") + label, if (on) Ui.ACCENT else Ui.CARD,
                    if (on) android.graphics.Color.WHITE else Ui.ACCENT, sp = 17f) {
                    prefs.letterMode = m
                    if (m == AiLetters.MODE_PHONE) prefs.aiConsent = false
                    render()
                })
            }
            if (mode == AiLetters.MODE_BETTER) letters.addView(Ui.text(this,
                if (prefs.aiConsent) "Tento měsíc přečteno: ${AiLetters.usedThisMonth(this)} z ${AiLetters.FREE_PER_MONTH} dopisů."
                else "Čeká na souhlas při dalším otevření Dopisu.",
                16f, color = Ui.MUTED))
            root.addView(letters)
        }

        // ---- Podvodníci, které označila rodina (společný seznam je zatím vypnutý, SharedList.REPORTING) ----
        val share = Ui.card(this)
        share.addView(Ui.title(this, "Podvodníci, které označila rodina",
            "Číslo nebo stránku, kterou rodina označí jako podvod, si telefon zapamatuje a příště hned varuje. " +
                "Nikam se to neposílá. Telefon navíc zná seznamy podvodných stránek a rizikových e-shopů (ČOI)."))
        if (SharedList.REPORTING) share.addView(android.widget.CheckBox(this).apply {
            text = "Hlásit podvodníky do společného seznamu"
            textSize = 18f
            setTextColor(Ui.INK)
            isChecked = prefs.shareReports
            setOnCheckedChangeListener { _, on -> prefs.shareReports = on }
        })
        share.addView(Ui.button(this, "📄 Podrobné vysvětlení a Zásady", Ui.CARD, Ui.ACCENT, sp = 17f) {
            startActivity(Intent(this, PolicyActivity::class.java))
        })
        root.addView(share)

        // ---- Zkušební nastavení (jen pro zkoušení, schované) ----
        if (!testShown) {
            root.addView(Ui.button(this, "Nastavení pro zkoušení", Ui.BG, Ui.MUTED, sp = 16f) { testShown = true; render() })
            show(root); return
        }
        val cfg = Ui.card(this)
        cfg.addView(Ui.text(this, "Nastavení pro zkoušení", 22f, bold = true))

        cfg.addView(Ui.text(this, SharedList.status(this), 16f, color = Ui.MUTED))
        cfg.addView(Ui.button(this, "Stáhnout seznamy podvodů teď", Ui.CARD, Ui.ACCENT, sp = 17f) {
            Toast.makeText(this, "Stahuji…", Toast.LENGTH_SHORT).show()
            SharedList.refresh(this, force = true) { ok ->
                Toast.makeText(this, if (ok) "Staženo" else "Nepodařilo se, zkontrolujte internet", Toast.LENGTH_SHORT).show()
                Ui.whenIdle(this) { render() }
            }
            SharedList.sendQueue(this)
        })

        cfg.addView(Ui.text(this, "Čísla, která se v testu chovají jako podvodníci (oddělte čárkou)", 16f, color = Ui.MUTED))
        val scam = Ui.input(this, prefs.testScamNumbers, "např. 777 111 222", multi = true); cfg.addView(scam)
        cfg.addView(Ui.text(this, "Po kolika minutách hovoru s neznámým číslem upozornit rodinu", 16f, color = Ui.MUTED))
        val minutes = Ui.input(this, prefs.longCallMinutes.toString(), "3", phone = true); cfg.addView(minutes)
        val block = android.widget.CheckBox(this).apply {
            text = "Podvodná čísla rovnou blokovat (telefon vůbec nezazvoní)"
            textSize = 17f
            setTextColor(Ui.INK)
            isChecked = prefs.blockScamCalls
        }
        cfg.addView(block)
        cfg.addView(Ui.button(this, "Uložit nastavení", Ui.ACCENT, sp = 19f) {
            prefs.testScamNumbers = scam.text.toString().trim()
            prefs.longCallMinutes = minutes.text.toString().trim().toIntOrNull() ?: 3
            prefs.blockScamCalls = block.isChecked
            Toast.makeText(this, "Uloženo", Toast.LENGTH_SHORT).show()
        })

        cfg.addView(Ui.button(this, "Ukázat varování před podvodníkem", Ui.CARD, Ui.ACCENT, sp = 17f) {
            startActivity(Intent(this, ScamCallActivity::class.java).putExtra(ScamCallActivity.EXTRA_NUMBER, "777 000 000 (zkouška)"))
        })
        cfg.addView(Ui.button(this, "Ukázat otázku po hovoru", Ui.CARD, Ui.ACCENT, sp = 17f) {
            startActivity(Intent(this, QuestionActivity::class.java).putExtra(QuestionActivity.EXTRA_NUMBER, "777 000 000 (zkouška)"))
        })
        cfg.addView(Ui.text(this,
            "Až budete test končit: Nastavení telefonu → Aplikace → Výchozí aplikace → SMS a vraťte původní aplikaci Zprávy.",
            15f, color = Ui.MUTED))
        val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        cfg.addView(Ui.text(this, "Verze aplikace: $version", 15f, color = Ui.MUTED))
        root.addView(cfg)
        show(root)
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (FamilyUi.onResult(this, requestCode, resultCode, data) { render() }) render()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CareUi.REQ_HELP_PERMS) render()
    }

    /** Zpět na úvodní obrazovku, i když se Druhý názor otevřel z upozornění. */
    private fun backHome() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    @Deprecated("Activity API")
    override fun onBackPressed() { if (blockedOnly) finish() else backHome() }

    private fun show(root: View) {
        // Po zapnutí či vypnutí pomocníka zůstat na stejném místě, ne skočit nahoru
        Ui.show(this, root)
    }

    private fun oldShortcut(id: String): Boolean = try {
        getSystemService(android.content.pm.ShortcutManager::class.java)?.pinnedShortcuts?.any { it.id == id } == true
    } catch (e: Exception) { false }

    private fun messageRow(sms: Sms): View {
        val fromFamily = Prefs(this).familyByNumber(sms.address) != null
        val checked = if (!sms.incoming) null
            else if (fromFamily) ScamCheck.Result(ScamCheck.Level.OK, "", emptyList()) else SharedList.check(this, sms.body, sms.address)
        // Rozhodnutí rodiny má přednost před automatickou kontrolou
        val result = when (if (sms.incoming) Verdicts.get(this, Verdicts.keyForSms(sms.id)) else null) {
            Verdicts.Verdict.OK -> ScamCheck.Result(ScamCheck.Level.OK, "", emptyList())
            Verdicts.Verdict.SCAM -> ScamCheck.Result(ScamCheck.Level.SCAM, "", emptyList())
            null -> checked
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Ui.rounded(Ui.CARD, 16, this@DruhyNazorActivity)
            setPadding(0, dp(12), dp(14), dp(12))
            setOnClickListener {
                startActivity(Intent(this@DruhyNazorActivity, MessageActivity::class.java).putExtra(MessageActivity.EXTRA_ID, sms.id))
            }
        }
        val stripe = View(this).apply {
            background = Ui.rounded(if (result == null) Ui.MUTED else Ui.color(result.level), 4, this@DruhyNazorActivity)
        }
        row.addView(stripe, LinearLayout.LayoutParams(dp(8), LinearLayout.LayoutParams.MATCH_PARENT).apply { marginEnd = dp(12) })
        val col = Ui.column(this, 0, 4)
        val label = when (result?.level) {
            ScamCheck.Level.SCAM -> "⚠️ PODVOD · "
            ScamCheck.Level.WARN -> "⚠️ POZOR · "
            ScamCheck.Level.OK -> if (!result.promo) "" else if ("Kód" in result.signs) "Kód · " else if ("Reklama" in result.signs) "Reklama · " else ""
            null -> "Odesláno · "
        }
        col.addView(Ui.text(this, label + sms.address, 17f, bold = true,
            color = if (result == null) Ui.MUTED else if (result.level == ScamCheck.Level.OK) Ui.INK else Ui.color(result.level)))
        col.addView(Ui.text(this, sms.body.take(120) + if (sms.body.length > 120) "…" else "", 16f).apply { maxLines = 3 })
        col.addView(Ui.text(this, DateFormat.format("d. M. HH:mm", Date(sms.date)), 13f, color = Ui.MUTED))
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun blockedRow(item: Blocked.Item): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Ui.rounded(Ui.CARD, 16, this@DruhyNazorActivity)
            setPadding(0, dp(12), dp(14), dp(12))
            setOnClickListener {
                startActivity(Intent(this@DruhyNazorActivity, MessageActivity::class.java).apply {
                    putExtra(MessageActivity.EXTRA_ID, item.smsId)
                    putExtra(MessageActivity.EXTRA_ADDRESS, item.from)
                    putExtra(MessageActivity.EXTRA_BODY, item.body)
                    putExtra(MessageActivity.EXTRA_KEY, item.key)
                    if (item.app != null) putExtra(MessageActivity.EXTRA_CHAT, true)
                })
            }
        }
        row.addView(View(this).apply { background = Ui.rounded(Ui.BAD, 4, this@DruhyNazorActivity) },
            LinearLayout.LayoutParams(dp(8), LinearLayout.LayoutParams.MATCH_PARENT).apply { marginEnd = dp(12) })
        val col = Ui.column(this, 0, 4)
        col.addView(Ui.text(this, "🛡️ ZABLOKOVÁNO · " + item.from, 17f, bold = true, color = Ui.BAD))
        col.addView(Ui.text(this, item.body.take(120) + if (item.body.length > 120) "…" else "", 16f).apply { maxLines = 3 })
        col.addView(Ui.text(this, DateFormat.format("d. M. HH:mm", Date(item.time)), 13f, color = Ui.MUTED))
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    companion object {
        const val EXTRA_ONLY_MESSAGES = "only_messages"
        const val EXTRA_BLOCKED = "blocked"
    }
}
