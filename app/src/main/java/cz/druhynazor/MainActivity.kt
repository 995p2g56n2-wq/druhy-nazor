package cz.druhynazor

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import android.widget.ScrollView
import cz.druhynazor.Ui.dp

/**
 * Postaráno – rodinný štít.
 *
 * Nastavení se na nic neptá, co může aplikace zjistit nebo rozhodnout sama:
 * 1. Zapnout ochranu  2. Komu dáme vědět  3. Jak vám říká  4. povolení  5. Hotovo.
 * Katalog pomocníků není, hotoví pomocníci jsou zapnutí sami.
 *
 * Úvodní obrazovka pro seniora: velký stav (zelená / oranžová), dlaždice Zprávy a malé tlačítko Nastavení.
 * Senior nic nenastavuje. Když něco nefunguje, rodina dostane SMS.
 */
class MainActivity : Activity() {

    private enum class Screen { START, CONSENT, FAMILY, CALL, DONE, HOME }

    private var screen = Screen.HOME
    private var manualShown = false
    private var letterPrepared = false
    private lateinit var speaker: Speaker

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notify.setup(this)
        speaker = Speaker(this)
        screen = if (Modules.onboarded(this)) Screen.HOME else Screen.START
        // Po odinstalování a nové instalaci Google obnoví nastavení ze zálohy (rodina, „už prošel úvodem“),
        // ale povolení telefon nikdy neobnoví. Pak začít úvodem: jedno tlačítko Zapnout ochranu dovede
        // rovnou na chybějící kroky. Jinak by senior skončil na domovské obrazovce bez vodítka (Staňa 5. 12.).
        if (screen == Screen.HOME && !DnSetupActivity.permsGranted(this)) screen = Screen.START
        // Kdo ochranu zapnul ve starší verzi, odsouhlasí to jednou teď
        if (screen == Screen.HOME && !consented()) screen = Screen.CONSENT
        // Mluvit už od výběru rodiny: zjistit hned, jestli telefon umí česky
        if (screen == Screen.START) Voice.check(this) { ok -> Prefs(this).voiceOk = ok }
        handleSendTo(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleSendTo(intent)
    }

    /** Jiná aplikace chce poslat SMS (např. tlačítko „Napsat zprávu“ v kontaktech). */
    private fun handleSendTo(i: Intent?) {
        if (i?.action == Intent.ACTION_SENDTO || i?.action == Intent.ACTION_SEND) {
            val number = i.data?.schemeSpecificPart ?: ""
            startActivity(Intent(this, MessageActivity::class.java).putExtra(MessageActivity.EXTRA_ADDRESS, number))
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        BackGuide.uiVisible = true
        if (Modules.DN in Modules.installed(this) && DnSetupActivity.permsGranted(this)) GuardService.start(this)
        render()
        // O Vánocích po návratu na úvodní obrazovku zase sněží
        findViewById<View>(android.R.id.content)?.findViewWithTag<Season.SnowView>("vyzdoba")?.restart()
        Badges.refresh(this)
        // Přijde SMS, zatímco babička kouká na úvodní obrazovku: hned ukázat číslo na dlaždici Zprávy
        try { contentResolver.registerContentObserver(android.provider.Telephony.Sms.CONTENT_URI, true, smsObserver) } catch (_: Exception) { }
        if (screen == Screen.HOME && !letterPrepared) { letterPrepared = true; LetterActivity.prepare(this) }
        // Léky a Jsem v pořádku: budíky naplánovat (nic se nezdvojí)
        Care.restore(this)
        // Od rodiny: pravidelná kontrola, a hned teď se podívat, jestli něco nepřišlo
        FamilyMail.schedule(this)
        Weather.schedule(this)
        if (screen == Screen.HOME) FamilyMail.checkNow(this) { n -> if (n > 0 && screen == Screen.HOME) Ui.whenIdle(this) { render() } }
        // Hlídání po spuštění chvíli nabíhá (třeba po aktualizaci), stav pak zkontrolovat znovu.
        // Teprve potom případně dát vědět rodině, že ochrana není celá zapnutá.
        window.decorView.postDelayed({
            if (screen == Screen.HOME && !isFinishing) {
                // Překreslit jen, když se stav opravdu změnil, a ne pod prstem
                if (homeKey() != shownKey) Ui.whenIdle(this) { if (screen == Screen.HOME) render() }
                alertFamilyIfNeeded(); announceLetters(); Care.announce(this)
            }
        }, GuardService.STARTUP_GRACE + 1000)
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        peek?.stop(); peek = null; peekKind = null
        BackGuide.uiVisible = false
        try { contentResolver.unregisterContentObserver(smsObserver) } catch (_: Exception) { }
        speaker.stop()
    }

    override fun onDestroy() {
        speaker.shutdown()
        super.onDestroy()
    }

    // Při odchodu z obrazovky hned umlknout, ať hlas nemluví o obrazovce, která už není vidět
    private fun go(s: Screen) { if (s != screen) speaker.stop(); screen = s; render() }

    @Deprecated("Activity API")
    override fun onBackPressed() {
        when (screen) {
            Screen.CONSENT -> if (Modules.onboarded(this)) { @Suppress("DEPRECATION") super.onBackPressed() } else go(Screen.START)
            Screen.FAMILY -> go(Screen.START)
            Screen.CALL -> go(Screen.FAMILY)
            Screen.DONE -> leaveDone()
            Screen.START, Screen.HOME -> {
                @Suppress("DEPRECATION")
                super.onBackPressed()
            }
        }
    }

    private fun render() {
        val root = Ui.column(this, 20, 18).apply { setBackgroundColor(Ui.BG) }
        when (screen) {
            Screen.START -> start(root)
            Screen.CONSENT -> consent(root)
            Screen.FAMILY -> familyScreen(root)
            Screen.CALL -> callScreen(root)
            Screen.DONE -> done(root)
            Screen.HOME -> home(root)
        }
        // Stejná obrazovka jen obnovená: zůstat na místě, kam senior posunul
        Ui.show(this, root, keep = screen == shownScreen)
        shownScreen = screen
        updateFall()
    }

    private var shownScreen: Screen? = null

    private fun spacer(root: LinearLayout, dpH: Int = 24) =
        root.addView(View(this), LinearLayout.LayoutParams(1, dp(dpH)))

    private fun canSms() = checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    // ---------- 1. Úvod: jedno tlačítko ----------

    private fun start(root: LinearLayout) {
        spacer(root, 40)
        root.addView(Ui.text(this, "🛡️", 80f, center = true))
        root.addView(Ui.text(this, "Nebojím se", 36f, bold = true, center = true))
        root.addView(Ui.text(this, "Ochrana před podvody.\nRodina je vždy v obraze.", 24f, bold = true, center = true))
        root.addView(Ui.text(this, "Teď ťukněte dole na Zapnout ochranu.", 20f, center = true))
        spacer(root, 40)
        root.addView(Ui.text(this, "👇", 44f, center = true))
        root.addView(Ui.button(this, "Zapnout ochranu", sp = 24f) {
            if (consented()) afterConsent() else go(Screen.CONSENT)
        })
    }

    private fun afterConsent() {
        when {
            // Ochrana už je celá zapnutá: rovnou domů
            Modules.onboarded(this) && DnSetupActivity.allDone(this) -> go(Screen.HOME)
            // Zapnutá jen napůl (třeba po přeinstalování se nastavení obnovilo ze zálohy, ale povolení chybí):
            // pokračovat v průvodci jako dřív, ne končit na domovské obrazovce
            Modules.onboarded(this) -> startSetup()
            // Rodina se obnovila ze zálohy (nový telefon): rovnou na povolení
            Prefs(this).familyContacts.isNotEmpty() -> startSetup()
            else -> go(Screen.FAMILY)
        }
    }

    // ---------- 1b. Souhlas ----------

    private fun consented() = Prefs(this).consentVersion >= CONSENT_VERSION

    private fun consent(root: LinearLayout) {
        spacer(root, 24)
        root.addView(Ui.text(this, "🤝", 64f, center = true))
        root.addView(Ui.text(this, "Než začneme", 30f, bold = true, center = true))
        // Souhlas musí dát sám ten, komu telefon patří (tajné čtení cizích zpráv je trestný čin, § 182 trestního zákoníku).
        val say = "Tohle musí odsouhlasit ten, komu telefon patří. " +
            "„Nebojím se“ bude číst vaše SMS a zprávy, hlídat hovory a dopisy. " +
            "Když přijde podvod, pošle SMS vybraným lidem z rodiny. " +
            "Když s tím souhlasíte, ťukněte dole na Ano, souhlasím."
        root.addView(Ui.text(this, say, 21f, center = true))
        speakDone(say)
        spacer(root, 8)
        root.addView(Ui.button(this, "📄 Podrobné vysvětlení a Zásady", Ui.CARD, Ui.ACCENT, sp = 18f) {
            startActivity(Intent(this, PolicyActivity::class.java))
        })
        spacer(root, 8)
        root.addView(Ui.text(this, "👇", 44f, center = true))
        root.addView(Ui.button(this, "Ano, souhlasím.\nTelefon je můj.", sp = 24f) {
            Prefs(this).consentVersion = CONSENT_VERSION
            afterConsent()
        })
        root.addView(Ui.button(this, "Ne, nesouhlasím", Ui.BG, Ui.MUTED, sp = 18f) { declined() })
        spacer(root, 16)
        root.addView(Ui.text(this,
            "„Nebojím se“ se nedá schovat: má ikonku na ploše a kdykoli ho můžete vypnout. " +
                "Varování je pomůcka a nepozná úplně každý podvod. Text zpráv nikam neposíláme. Rodina v SMS dostane jen, od koho zpráva je, proč je podezřelá, a její krátký začátek. " +
                "Dopis přečte umělá inteligence, jen když s tím u dopisu souhlasíte. " +
                "Léky, odpověď na Jak se máte a místo, kde jste, když zmáčknete Pomoc, dostane jen rodina v SMS. " +
                "Fotky a vzkazy od rodiny leží 30 dní na našem serveru, pro počasí se posílá jen přibližné místo. " +
                "Každého pomocníka jde vypnout v části Nastavení.",
            16f, center = true, color = Ui.MUTED))
    }

    private fun declined() {
        val say = "Dobře, „Nebojím se“ nezapneme. Bez vašeho souhlasu ho nikdo zapnout nesmí."
        speakDone(say)
        android.app.AlertDialog.Builder(this)
            .setMessage(say)
            .setPositiveButton("Rozumím") { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }

    // ---------- 2. Komu dáme vědět ----------

    private fun familyScreen(root: LinearLayout) {
        spacer(root, 16)
        root.addView(Ui.text(this, "👨‍👩‍👧", 72f, center = true))
        root.addView(Ui.text(this, "Komu dáme vědět, když se něco stane?", 28f, bold = true, center = true))
        val say = "Komu dáme vědět, když se něco stane? Vyberte někoho z rodiny, přijde mu jen SMS. Teď stiskněte dole Vybrat z kontaktů."
        root.addView(Ui.text(this, "Vyberte někoho z rodiny, přijde mu jen SMS. Teď stiskněte dole Vybrat z kontaktů.", 20f, center = true))
        speakDone(say)
        spacer(root, 16)
        root.addView(Ui.button(this, "Vybrat z kontaktů", sp = 22f) { FamilyUi.pick(this) })
        if (manualShown) {
            FamilyUi.manual(this, root) { if (Prefs(this).familyContacts.isNotEmpty()) go(Screen.CALL) else render() }
        } else {
            root.addView(Ui.button(this, "Napsat číslo ručně", Ui.BG, Ui.MUTED, sp = 16f) { manualShown = true; render() })
        }
    }

    // ---------- 3. Jak vám říká ----------

    private fun callScreen(root: LinearLayout) {
        val prefs = Prefs(this)
        spacer(root, 16)
        root.addView(Ui.text(this, "Jak vám ${prefs.familyFirstName} říká?", 28f, bold = true, center = true))
        root.addView(Ui.text(this, "Podle toho mu budu psát. Teď ťukněte dole na to, jak vám říká, třeba Mami nebo Babi.", 20f, center = true, color = Ui.MUTED))
        speakDone("Jak vám ${prefs.familyFirstName} říká? Podle toho mu budu psát. Teď ťukněte dole na to, jak vám říká, třeba Mami nebo Babi.")
        for ((label, name) in Prefs.CALLS) {
            root.addView(Ui.button(this, label, Ui.CARD, Ui.INK, sp = 24f) { chooseCall(name) })
        }
        root.addView(Ui.button(this, "Jinak", Ui.BG, Ui.MUTED, sp = 18f) { chooseCall(Prefs.OTHER) })
    }

    private fun chooseCall(name: String) {
        Prefs(this).seniorName = name
        startSetup()
    }

    // ---------- 4. Povolení ----------

    private fun startSetup() {
        Modules.setOnboarded(this)
        // Po návratu z průvodce (i přes Zpět) se ukáže kontrola na konec.
        screen = Screen.DONE
        if (!DnSetupActivity.allDone(this)) {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(this, DnSetupActivity::class.java), REQ_DN_SETUP)
        } else render()
    }

    // ---------- 5. Kontrola na konec ----------

    /**
     * Zelená = všechno zapnuté. Hned další krok je zkouška s rodinou (Staňa 5. 12.: má být vidět hned,
     * ne schovaná dole v Nastavení). Zkušební SMS zároveň rodině vysvětlí, o co jde.
     * Oranžová = něco chybí, jedním ťuknutím se dokončí.
     */
    private fun done(root: LinearLayout) {
        val ok = DnSetupActivity.allDone(this)
        val prefs = Prefs(this)
        val family = prefs.familyContacts
        // Nastavení je u konce: nově přidaný člověk z rodiny pak hned dostane vysvětlení (FamilyUi.add)
        if (family.isNotEmpty() && canSms()) prefs.testSent = true

        root.setBackgroundColor(if (ok) Ui.OK_SOFT else Ui.WARN_SOFT)
        spacer(root, 24)
        root.addView(Ui.text(this, if (ok) "✅" else "⚠️", 64f, center = true))
        if (!ok) {
            val lines = listOf("Skoro hotovo.", "Ochrana ještě není celá zapnutá.", "Teď stiskněte dole Dokončit.")
            root.addView(Ui.text(this, lines[0], 36f, bold = true, center = true, color = Ui.WARN))
            lines.drop(1).forEach { root.addView(Ui.text(this, it, 24f, center = true)) }
            speakDone(lines.joinToString(" "))
            spacer(root, 32)
            root.addView(Ui.button(this, "Dokončit", Ui.WARN) {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(this, DnSetupActivity::class.java), REQ_DN_SETUP)
            })
            root.addView(Ui.button(this, "Později", Ui.BG, Ui.MUTED, sp = 16f) { leaveDone() })
            return
        }
        root.addView(Ui.text(this, "Hotovo, jste chránění.", 34f, bold = true, center = true, color = Ui.OK))
        if (family.isEmpty() || !canSms()) {
            speakDone("Hotovo, jste chránění. Teď zmáčkněte dole Hotovo.")
            spacer(root, 32)
            root.addView(Ui.button(this, "Hotovo", Ui.OK) { leaveDone() })
            return
        }

        // ---- Zkouška s rodinou ----
        val who = if (family.size == 1) prefs.familyFirstName else "Rodina"
        val asked = Verdicts.testAskedAt(this)
        val passed = Verdicts.testPassedAt(this).takeIf { it >= asked && asked > 0 } != null
        val card = Ui.card(this)
        card.addView(Ui.text(this, "Teď ještě zkouška s rodinou", 26f, bold = true))
        val explain = mutableListOf(
            "Ochrana vám nejvíc pomůže, když je v tom s vámi i rodina.",
            "$who teď dostane SMS, co to je a jak odpovídat. Stačí, když odpoví ANO.")
        if (FamilyMail.enabled(this)) explain += "Hned po odpovědi dostane odkaz na stránku Jsme tu. Uloží si ji a bude vám posílat fotky a vzkazy. Nic neinstaluje."
        card.addView(Ui.text(this, explain.joinToString("\n\n"), 20f))
        val spoken: String
        when {
            passed -> {
                val by = Verdicts.testPassedBy(this) ?: who
                card.addView(Ui.text(this, "✅ Zkouška vyšla. $by odpověděl(a).", 24f, bold = true, color = Ui.OK))
                if (FamilyMail.enabled(this)) card.addView(Ui.text(this, "$by teď dostal(a) SMS s odkazem na stránku Jsme tu. Tam si ji uloží a uvidí, co dál.", 20f))
                spoken = "Zkouška vyšla. Teď zmáčkněte dole Hotovo."
                root.addView(card)
                spacer(root, 16)
                root.addView(Ui.button(this, "Hotovo", Ui.OK) { leaveDone() })
            }
            asked > 0 -> {
                card.addView(Ui.text(this, "⏳ SMS odešla. Čekám, až $who odpoví ANO…", 22f, bold = true, color = Ui.ACCENT))
                card.addView(Ui.button(this, "Poslat znovu", Ui.CARD, Ui.ACCENT, sp = 17f) { sendTest() })
                spoken = "SMS odešla. Čekám na odpověď."
                root.addView(card)
                spacer(root, 16)
                root.addView(Ui.button(this, "Dokončit zkoušku později", Ui.BG, Ui.MUTED, sp = 16f) { leaveDone() })
                // Odpověď přijde SMS: každé 3 vteřiny se potichu podívat, jestli už přišla, a překreslit
                // jen když ano (dřív se překreslovalo pořád a obrazovka problikávala, Staňa 8. 12.)
                if (!donePoll) { donePoll = true; root.postDelayed(::pollDone, 3000) }
            }
            else -> {
                card.addView(Ui.button(this, "Poslat zkoušku", Ui.OK) { sendTest() })
                spoken = "Hotovo, jste chránění. Teď ještě zkouška s rodinou. Ťukněte na Poslat zkoušku."
                root.addView(card)
                spacer(root, 16)
                root.addView(Ui.button(this, "Přeskočit", Ui.BG, Ui.MUTED, sp = 16f) { leaveDone() })
            }
        }
        speakDone(spoken)
    }

    private var donePoll = false

    private fun pollDone() {
        if (screen != Screen.DONE || isFinishing) { donePoll = false; return }
        val asked = Verdicts.testAskedAt(this)
        if (asked == 0L || Verdicts.testPassedAt(this) >= asked) { donePoll = false; render(); return }
        window.decorView.postDelayed(::pollDone, 3000)
    }

    private fun sendTest() {
        Toast.makeText(this, "Posílám zkušební SMS…", Toast.LENGTH_SHORT).show()
        Verdicts.sendTest(this) { ok ->
            if (!ok) android.app.AlertDialog.Builder(this)
                .setMessage("❌ SMS neodešla: ${Family.lastProblem ?: "neznámý důvod"}").setPositiveButton("OK", null).show()
            render()
        }
        render()
    }

    /** Odchod z kontroly na konec. Když zkouška neodešla, rodina aspoň dostane vysvětlení (jednou). */
    private fun leaveDone() {
        val prefs = Prefs(this)
        val p = getSharedPreferences("pruvodce", MODE_PRIVATE)
        if (prefs.familyContacts.isNotEmpty() && canSms() && Verdicts.testAskedAt(this) == 0L && !p.getBoolean("uvitani", false)) {
            p.edit().putBoolean("uvitani", true).apply()
            Family.sms(this, FamilyUi.welcomeText(prefs), maxParts = 2)
        }
        go(Screen.HOME)
    }

    private var spokenDone: String? = null
    private fun speakDone(text: String) {
        if (spokenDone == text || !Prefs(this).voiceOk) return
        spokenDone = text
        speaker.say(text)
    }

    // ---------- Úvodní obrazovka seniora ----------

    /** Co je vidět na úvodní obrazovce: když se nic nezměnilo, není co překreslovat. */
    private var shownKey = ""
    private val smsObserver = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if (screen == Screen.HOME && !isFinishing && homeKey() != shownKey) Ui.whenIdle(this@MainActivity) { if (screen == Screen.HOME) render() }
        }
    }
    private fun homeKey() = "${DnSetupActivity.allDone(this)}|${FamilyMail.unseen(this)}|${FamilyMail.waving(this)}|${WhatsAppNews.current(this)?.time}|${Quiz.doneToday(this)}|${Radio.playing}|${Badges.sms(this)}|${Mute.on(this)}"

    private fun home(root: LinearLayout) {
        shownKey = homeKey()
        val prefs = Prefs(this)
        val ok = DnSetupActivity.allDone(this)
        val family = prefs.familyContacts

        // Ztlumeno (tlačítko na ostatních obrazovkách): tady je to jen vidět a jde to vrátit.
        // Úvodní obrazovka sama nemluví, tak tu tlačítko Ztlumit není, když je zvuk zapnutý.
        if (Mute.on(this)) {
            root.addView(Ui.button(this, "🔇  Zvuk je vypnutý\nŤukněte pro zapnutí", Ui.WARN, sp = 21f) {
                Mute.set(this, false); render(); speaker.say("Zvuk je zapnutý.")
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
        }

        // Nahoře velké červené tlačítko Pomoc (přání Staňi 13. 12. 2026). Velký nápis „Jste chránění“ přes půl
        // obrazovky byl zbytečný; ukáže se jen varování, když ochrana NENÍ celá zapnutá.
        val season = Season.current(this)
        if (Care.enabled(this, Care.POMOC)) {
            val sos = Ui.button(this, "🆘  Pomoc\nZavolá rodině a pošle, kde jste", Ui.BAD, sp = 26f) {
                startActivity(Intent(this, HelpActivity::class.java))
            }.apply {
                val txt = android.text.SpannableString(text)
                val nl = txt.indexOf('\n')
                txt.setSpan(android.text.style.RelativeSizeSpan(0.7f), nl + 1, txt.length, 0)
                text = txt
                minHeight = dp(120)
            }
            if (season == Season.Kind.VANOCE) {
                // O Vánocích stromeček v pravém horním rohu (dřív na zelené kartě)
                val frame = android.widget.FrameLayout(this)
                frame.addView(sos)
                frame.addView(decoImage(R.drawable.vyzdoba_strom), android.widget.FrameLayout.LayoutParams(dp(40), dp(40),
                    android.view.Gravity.TOP or android.view.Gravity.END).apply { topMargin = dp(8); marginEnd = dp(8) })
                root.addView(frame)
            } else root.addView(sos)
        }
        if (!ok) {
            val status = Ui.card(this, 8).apply {
                background = Ui.rounded(Ui.WARN_SOFT, 22, this@MainActivity)
                setPadding(dp(20), dp(22), dp(20), dp(22))
            }
            status.addView(Ui.text(this, "⚠️", 54f, center = true))
            status.addView(Ui.text(this, "Ochrana není celá zapnutá", 28f, bold = true, center = true, color = Ui.WARN))
            status.addView(Ui.text(this, "Ťukněte na Dokončit zapnutí. Telefon vás provede.", 21f, center = true))
            // Každá obrazovka končí jasným dalším krokem: tady velké tlačítko, které zapnutí dokončí
            status.addView(View(this), LinearLayout.LayoutParams(1, dp(14)))
            status.addView(Ui.button(this, "Dokončit zapnutí", Ui.WARN, sp = 24f) { startSetup() })
            root.addView(status)
        }

        // Rodina poslala fotku nebo video přes WhatsApp: velký mávající pruh, ťuknutí otevře ten chat
        WhatsAppNews.current(this)?.let { news ->
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(16), dp(14), dp(16))
                background = Ui.rounded(Ui.ACCENT_SOFT, 22, this@MainActivity, Ui.ACCENT)
                isClickable = true
                isFocusable = true
                setOnClickListener { WhatsAppNews.open(this@MainActivity); render() }
            }
            val hand = Ui.text(this, "👋", 44f, center = true)
            bar.addView(hand, LinearLayout.LayoutParams(dp(70), LinearLayout.LayoutParams.WRAP_CONTENT))
            val texts = Ui.column(this, 0, 0)
            texts.addView(Ui.text(this, if (news.video) "Na WhatsAppu máte video" else "Na WhatsAppu máte fotku", 24f, bold = true, color = Ui.ACCENT))
            texts.addView(Ui.text(this, "Od: ${news.who}", 21f, bold = true))
            texts.addView(Ui.text(this, "Ťukněte sem a podívejte se.", 19f))
            bar.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            root.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
            wave(bar, hand)
        }

        // Dlaždice jen pro to, na co senior opravdu klepne. Všechny stejně velké, Pomoc je červená.
        // count = červené kolečko s číslem vpravo nahoře (kolik je nového), jako u ikonek v telefonu
        data class Tile(val id: String, val label: String, val red: Boolean = false, val wave: Boolean = false, val count: Int = 0, val open: () -> Unit)
        val tiles = mutableListOf<Tile>()
        val newSms = Badges.sms(this)
        tiles += Tile("zpravy", "✉️\nZprávy" + if (newSms > 0) "\n" + newSmsText(newSms) else "", count = newSms) {
            startActivity(Intent(this, DruhyNazorActivity::class.java).putExtra(DruhyNazorActivity.EXTRA_ONLY_MESSAGES, true))
        }
        if (Modules.DOPIS in Modules.installed(this)) tiles += Tile("dopis", "📄\nDopis") {
            startActivity(Intent(this, LetterActivity::class.java))
        }
        if (Care.enabled(this, Care.LEKY)) tiles += Tile("leky", "💊\nLéky") {
            startActivity(Intent(this, CareActivity::class.java).putExtra(CareActivity.EXTRA_MODE, CareActivity.MODE_OVERVIEW))
        }
        if (Care.enabled(this, Care.OK)) tiles += Tile("ok", "❤️\nJsem v pořádku") {
            startActivity(Intent(this, CareActivity::class.java).putExtra(CareActivity.EXTRA_MODE, CareActivity.MODE_CHECK)
                .putExtra(CareActivity.EXTRA_TILE, true))
        }
        if (FamilyMail.enabled(this) && family.isNotEmpty()) {
            val n = FamilyMail.unseen(this)
            val w = FamilyMail.waving(this)
            tiles += Tile("rodina", "📷\nOd rodiny" + when { w -> "\nNěco vám přišlo!"; n > 0 -> "\n$n nové"; else -> "" }, wave = w, count = n) {
                FamilyMail.markOpened(this)
                startActivity(Intent(this, FamilyMailActivity::class.java))
            }
        }
        if (Quiz.enabled(this)) tiles += Tile("zabava", "🎲\nZábava" + if (!Quiz.doneToday(this)) "\n● nové hry" else "") {
            startActivity(Intent(this, QuizActivity::class.java))
        }
        if (Weather.enabled(this)) tiles += Tile("pocasi", "☀️\nPočasí") {
            startActivity(Intent(this, WeatherActivity::class.java))
        }
        if (Radio.enabled(this)) tiles += Tile("radio", if (Radio.playing) "📻\nRádio hraje" else "📻\nRádio") { Radio.open(this) }
        // Popovídat si: Linka seniorů. Úplně dole, je to něco jiného než rodina (přání Staňi 3. 12. 2026).
        if (Care.enabled(this, Linka.ID)) tiles += Tile("linka", "☎️\nPopovídat si") {
            startActivity(Intent(this, LinkaActivity::class.java))
        }
        // Další hotoví pomocníci sem přibydou sami.
        // Pořadí si senior nastaví sám: podrží prst na dlaždici a posune ji (viz TileOrder). Samo se nic nepřehazuje.
        val ids = tiles.map { it.id }
        val sorted = TileOrder.order(this, ids).mapNotNull { id -> tiles.firstOrNull { it.id == id } }
        sorted.chunked(2).forEachIndexed { rowIndex, pair ->
            // Všechny dlaždice stejně velké, ikona vždy na stejném místě nahoře, pod ní název, pod ním
            // případně malý červený štítek. isBaselineAligned = false, jinak se pravý sloupec posune dolů.
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false }
            pair.forEachIndexed { i, t ->
                val bg = when { t.red -> Ui.BAD; t.wave -> Ui.ACCENT_SOFT; else -> Ui.CARD }
                val fg = if (t.red) android.graphics.Color.WHITE else Ui.INK
                val parts = t.label.split("\n")
                val tile = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
                    setPadding(dp(6), dp(18), dp(6), dp(10))
                    background = Ui.rounded(bg, 22, this@MainActivity, when { t.red -> null; t.wave -> Ui.ACCENT; else -> Ui.LINE })
                    isClickable = true
                    isFocusable = true
                    foreground = android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(0x22000000), null,
                        Ui.rounded(android.graphics.Color.BLACK, 22, this@MainActivity))
                    setOnClickListener { t.open() }
                    contentDescription = parts.drop(1).joinToString(", ")
                }
                if (t.wave) {
                    // Přišlo něco od rodiny: mávající ručička místo ikony a dlaždice jemně „dýchá“, dokud to neotevře
                    val hand = Ui.text(this, "👋", 40f, center = true)
                    tile.addView(hand)
                    wave(tile, hand)
                } else tile.addView(Ui.text(this, parts.getOrElse(0) { "" }, 34f, center = true, color = fg))
                tile.addView(Ui.text(this, parts.getOrElse(1) { "" }, 22f, bold = true, center = true, color = fg).apply {
                    maxLines = 2
                })
                val badge = parts.drop(2).joinToString(" ")
                if (badge.isNotEmpty()) tile.addView(Ui.text(this, badge, if (t.wave) 19f else 17f, bold = true, center = true,
                    color = when { t.red -> fg; t.wave -> Ui.ACCENT; else -> Ui.BAD }))
                // Stejná výška v řádku (MATCH_PARENT), aspoň 175 dp; při velkém písmu telefonu se zvětší, neusekne
                tile.minimumHeight = dp(175)
                // Dlaždice s červeným kolečkem v pravém horním rohu (počet nových)
                val cell = android.widget.FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
                cell.addView(tile, android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
                // Sváteční ozdoba na dlaždici: na některých zvonek / vajíčko / vločky v levém horním rohu (každý jinak
                // natočený), na některých sněhová čepice nahoře, některé nic. Jen ozdoba, na ťuknutí nic nedělá.
                val deco = season?.tileFor(rowIndex * 2 + i) ?: 0
                if (deco == R.drawable.vyzdoba_snih) cell.addView(decoImage(deco).apply { (this as android.widget.ImageView).scaleType = android.widget.ImageView.ScaleType.FIT_XY },
                    android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, dp(32), android.view.Gravity.TOP))
                else if (deco != 0) cell.addView(decoImage(deco).apply { rotation = Season.tilt(rowIndex * 2 + i) },
                    android.widget.FrameLayout.LayoutParams(dp(52), dp(52), android.view.Gravity.TOP or android.view.Gravity.START).apply { topMargin = dp(4); marginStart = dp(4) })
                if (t.count > 0) cell.addView(countBubble(t.count), android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                    android.view.Gravity.TOP or android.view.Gravity.END).apply { topMargin = dp(6); marginEnd = dp(6) })
                dragTile(tile, cell, t.id, ids)
                row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (i == 0) marginEnd = dp(14)
                })
            }
            // Lichá poslední dlaždice: stejná šířka jako ostatní
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            root.addView(row)
        }

        // Vánoce: stromeček s dárky, Velikonoce: košík s kraslicemi, kočičky a pomlázka. Jen obrázek, na ťuknutí nic nedělá.
        if (season != null) root.addView(android.widget.ImageView(this).apply {
            setImageResource(season.scene)
            adjustViewBounds = true
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) })
        spacer(root, 24)
        root.addView(Ui.button(this, "⚙️ Nastavení", Ui.BG, Ui.MUTED, sp = 16f) {
            startActivity(Intent(this, DruhyNazorActivity::class.java))
        })
    }

    /**
     * Podržet prst na dlaždici a posunout ji jinam (přání Staňi 13. 12. 2026). Pustí-li ji na jinou dlaždici,
     * zařadí se na její místo; pořadí se uloží a zůstane, dokud ho někdo zase sám nezmění.
     */
    private fun dragTile(tile: View, cell: android.widget.FrameLayout, id: String, ids: List<String>) {
        tile.setOnLongClickListener {
            val shadow = View.DragShadowBuilder(cell)
            val ok = cell.startDragAndDrop(android.content.ClipData.newPlainText("dlazdice", id), shadow, id, 0)
            if (ok) {
                cell.alpha = 0.3f
                Toast.makeText(this, "Posuňte dlaždici na nové místo a pusťte", Toast.LENGTH_SHORT).show()
            }
            ok
        }
        cell.setOnDragListener { v, e ->
            val dragged = e.localState as? String
            when (e.action) {
                android.view.DragEvent.ACTION_DRAG_STARTED -> dragged != null
                android.view.DragEvent.ACTION_DRAG_ENTERED -> { if (dragged != id) v.foreground = Ui.rounded(0x332F6FB0, 22, this, Ui.ACCENT); true }
                android.view.DragEvent.ACTION_DRAG_EXITED -> { v.foreground = null; true }
                android.view.DragEvent.ACTION_DROP -> {
                    v.foreground = null
                    if (dragged != null && dragged != id) TileOrder.move(this, ids, dragged, id)
                    true
                }
                android.view.DragEvent.ACTION_DRAG_ENDED -> {
                    v.foreground = null
                    v.alpha = 1f
                    // Překreslit až po skončení tahu (všechny dlaždice dostanou ENDED, stačí jedno překreslení)
                    if (dragged == id) v.post { if (screen == Screen.HOME && !isFinishing) render() }
                    true
                }
                else -> true
            }
        }
    }

    /** Malý ozdobný obrázek: na dotyk nereaguje a čtečka obrazovky ho přeskočí. */
    private fun decoImage(res: Int): View = android.widget.ImageView(this).apply {
        setImageResource(res)
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
    }

    /**
     * O Vánocích chvíli sněží přes úvodní obrazovku. Vrstva leží nad obsahem, ale dotyky propouští.
     * Jinde než na úvodní obrazovce (a mimo Vánoce nebo s vypnutou výzdobou) se vrstva odebere.
     */
    private var peek: Season.Peek? = null
    private var peekKind: List<Season.Peeker>? = null

    /** Mikuláš, andělíček, čert / zajíček občas vykoukne, jen na úvodní obrazovce, když je vidět. */
    private fun updatePeek() {
        val content = findViewById<android.widget.FrameLayout>(android.R.id.content) ?: return
        val kind = if (screen == Screen.HOME && resumed) Season.peekers(this) else null
        if (kind == peekKind && peek != null) return
        peek?.stop(); peek = null; peekKind = kind
        if (kind != null) peek = Season.Peek(content, kind) { tips() }.also { it.start() }
    }

    /**
     * Krátké rady, které postavička občas řekne v bublině (přání Staňi 13. 12. 2026), jen k tomu, co senior
     * na úvodní obrazovce opravdu má. Střídají se popořadě.
     */
    private fun tips(): List<String> {
        val t = mutableListOf("Dlaždice si můžete přeskládat. Podržte na ní prst a posuňte ji, kam chcete.")
        if (Care.enabled(this, Care.POMOC)) t += "Když vám není dobře, ťukněte nahoře na červené Pomoc. Zavolá rodině a pošle, kde jste."
        t += "Ve Zprávách jsou vaše SMS. Když je zpráva podezřelá, upozorním vás."
        if (Modules.DOPIS in Modules.installed(this)) t += "Přišel vám dopis a nevíte, co s ním? Ťukněte na Dopis a já vám ho přečtu."
        if (FamilyMail.enabled(this) && Prefs(this).familyContacts.isNotEmpty()) t += "V Od rodiny najdete fotky a vzkazy od vašich blízkých."
        if (Care.enabled(this, Care.LEKY)) t += "V Lécích máte prášky. Připomenu vám, kdy si je máte vzít."
        if (Care.enabled(this, Care.OK)) t += "Když se vás zeptám, jak se máte, ťukněte na Dobře. Rodina pak ví, že je vše v pořádku."
        if (Quiz.enabled(this)) t += "V Zábavě máte každý den nové hry, třeba pexeso."
        if (Weather.enabled(this)) t += "Ťukněte na Počasí a uvidíte, jak bude venku."
        if (Radio.enabled(this)) t += "Ťukněte na Rádio a pusťte si muziku."
        if (Care.enabled(this, Linka.ID)) t += "Chcete si popovídat? Ťukněte na Popovídat si a zavoláte na Linku seniorů."
        return t
    }

    private var resumed = false

    // Telefon se odemkl / rozsvítil a úvodní obrazovka je zase vidět: sníh i vykukování znovu rozběhnout
    // (dřív po zhasnutí a odemčení zůstaly stát, protože se onResume nezavolalo znovu).
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || !resumed || screen != Screen.HOME) return
        findViewById<View>(android.R.id.content)?.findViewWithTag<Season.SnowView>("vyzdoba")?.restart()
        if (peek?.running != true) { peek?.stop(); peek = null; peekKind = null; updatePeek() }
    }

    private fun updateFall() {
        updatePeek()
        val content = findViewById<android.widget.FrameLayout>(android.R.id.content) ?: return
        val old = content.findViewWithTag<Season.SnowView>("vyzdoba")
        val snow = screen == Screen.HOME && Season.current(this)?.snow == true
        if (!snow) { old?.let { content.removeView(it) }; return }
        if (old != null) { old.bringToFront(); return }
        content.addView(Season.SnowView(this).apply { tag = "vyzdoba" },
            android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
    }

    /** „1 nová zpráva“, „3 nové zprávy“, „5 nových zpráv“. */
    private fun newSmsText(n: Int) = when {
        n == 1 -> "1 nová zpráva"
        n in 2..4 -> "$n nové zprávy"
        else -> "$n nových zpráv"
    }

    /** Velké červené kolečko s bílým číslem (bílý okraj, ať je vidět i na modré dlaždici). */
    private fun countBubble(n: Int): View = Ui.text(this, Badges.label(n), 24f, bold = true, center = true,
        color = android.graphics.Color.WHITE).apply {
        gravity = android.view.Gravity.CENTER
        minWidth = dp(46); minHeight = dp(46)
        setPadding(dp(10), 0, dp(10), 0)
        includeFontPadding = false
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Ui.BAD); cornerRadius = dp(23).toFloat(); setStroke(dp(3), android.graphics.Color.WHITE)
        }
        elevation = dp(4).toFloat()
        contentDescription = "Nové: $n"
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Mávání ručičkou a jemné zvětšování dlaždice. Zastaví se samo, když dlaždice zmizí z obrazovky. */
    private fun wave(tile: View, hand: View) {
        hand.post { hand.pivotX = hand.width * 0.7f; hand.pivotY = hand.height * 0.9f }
        val anims = listOf(
            android.animation.ObjectAnimator.ofFloat(hand, View.ROTATION, -25f, 25f).apply {
                duration = 450; repeatCount = android.animation.ValueAnimator.INFINITE
                repeatMode = android.animation.ValueAnimator.REVERSE
            },
            android.animation.ObjectAnimator.ofPropertyValuesHolder(tile,
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.04f),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.04f)).apply {
                duration = 900; repeatCount = android.animation.ValueAnimator.INFINITE
                repeatMode = android.animation.ValueAnimator.REVERSE
            },
        )
        tile.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { anims.forEach { if (!it.isStarted) it.start() } }
            override fun onViewDetachedFromWindow(v: View) { anims.forEach { it.cancel() } }
        })
        if (tile.isAttachedToWindow) anims.forEach { it.start() }
    }

    /**
     * Ochrana není celá zapnutá: rodina dostane SMS, co ťuknout. Nejvýš jednou za den,
     * senior to nemusí nikomu říkat.
     */
    private fun alertFamilyIfNeeded() {
        val prefs = Prefs(this)
        if (DnSetupActivity.allDone(this) || prefs.familyContacts.isEmpty() || !canSms()) return
        val now = System.currentTimeMillis()
        if (now - prefs.setupAlertTime < DAY) return
        prefs.setupAlertTime = now
        Family.sms(this, "Nebojím se: Na telefonu ${prefs.seniorGenitive} není ochrana celá zapnutá. " +
            "Až tam budete: „Nebojím se“, Nastavení, Dokončit nastavení.")
    }

    /** Nový pomocník Dopisy: rodina to jednou dostane v SMS, senior nemusí nic vysvětlovat. */
    private fun announceLetters() {
        val prefs = Prefs(this)
        val p = getSharedPreferences("dopisy", MODE_PRIVATE)
        if (p.getBoolean("ohlaseno", false) || prefs.familyContacts.isEmpty() || !canSms()) return
        p.edit().putBoolean("ohlaseno", true).apply()
        Family.sms(this, "Nebojím se: Na telefonu ${prefs.seniorGenitive} přibyl pomocník Dopisy. Na úvodní obrazovce je dlaždice Dopis: " +
            "stačí namířit telefon na dopis a aplikace nahlas řekne, o co jde, jestli to není podvod a co udělat. " +
            "Tlačítkem Poslat rodině vám přijde SMS se shrnutím dopisu, fotku vám může poslat přes WhatsApp. Podezřelý dopis vám pošle sama.", maxParts = 3)
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        // Kontakt se uloží až po potvrzení v okénku, teprve pak jde průvodce dál
        FamilyUi.onResult(this, requestCode, resultCode, data) {
            if (screen == Screen.FAMILY && Prefs(this).familyContacts.isNotEmpty()) go(Screen.CALL) else render()
        }
        render()
    }

    companion object {
        private const val REQ_DN_SETUP = 20
        /** Zvýšit, když se změní, co se posílá ven. Senior pak souhlasí znovu. */
        const val CONSENT_VERSION = 5
        private const val DAY = 24L * 3600 * 1000
    }
}
