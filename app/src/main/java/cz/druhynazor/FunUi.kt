package cz.druhynazor

import android.app.Activity
import android.content.Intent
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Toast

/** Karty v Pro rodinu pro pomocníky proti samotě a nudě: Od rodiny (a další přibydou). */
object FunUi {

    fun cards(a: Activity, into: android.widget.LinearLayout, onChanged: () -> Unit) {
        into.addView(Ui.text(a, "Proti samotě a nudě", 24f, bold = true))
        into.addView(familyMail(a, onChanged))
        into.addView(quiz(a, onChanged))
        into.addView(weather(a, onChanged))
        into.addView(radio(a, onChanged))
        into.addView(benefits(a, onChanged))
        into.addView(linka(a, onChanged))
    }

    private fun toggle(a: Activity, id: String, label: String, onChanged: () -> Unit) = Ui.onOff(a, label, Care.enabled(a, id)) { on ->
        Care.setEnabled(a, id, on)
        if (id == FamilyMail.ID) { FamilyMail.schedule(a); if (on) FamilyMail.checkNow(a) }
        if (id == Weather.ID) Weather.schedule(a)
        if (id == Radio.ID && !on) Radio.stop(a)
        onChanged()
    }

    // ---------- Od rodiny ----------

    private fun familyMail(a: Activity, onChanged: () -> Unit): View {
        val prefs = Prefs(a)
        val card = Ui.card(a)
        card.addView(Ui.title(a, "📷  Od rodiny",
            "Pošlete ${prefs.seniorGenitive.let { if (it == "vašeho blízkého") "svému blízkému" else "na telefon $it" }} fotku, krátké video, " +
                "hlasový nebo psaný vzkaz. Ukáže se přes celou obrazovku a přečte se nahlas. Odpovědět může srdíčkem nebo vám zavolá. " +
                "Každý z rodiny má vlastní odkaz, přijde mu jednou v SMS. Telefon se dívá na novinky každých 15 minut, potřebuje internet.",
            "Fotky a vzkazy se samy smažou po 30 dnech. Odkaz nikomu cizímu neposílejte."))
        card.addView(toggle(a, FamilyMail.ID, "Zapnout Od rodiny", onChanged))
        if (!FamilyMail.enabled(a)) return card
        if (prefs.familyContacts.isEmpty()) {
            card.addView(Ui.text(a, "Nejdřív přidejte někoho z rodiny (výše).", 17f, color = Ui.WARN))
            return card
        }
        val ok = FamilyMail.lastOk(a)
        card.addView(Ui.text(a,
            if (ok > 0) "✅ Spojení funguje." else "⏳ Ještě se nepodařilo spojit se serverem. Je telefon připojený k internetu?",
            17f, bold = true, color = if (ok > 0) Ui.OK else Ui.WARN))
        for (c in prefs.familyContacts) {
            card.addView(Ui.text(a, "${c.name}: " + if (FamilyMail.linkSent(a, c)) "odkaz poslán v SMS ✓" else "odkaz se pošle, až bude spojení",
                17f, bold = true))
            card.addView(Ui.button(a, "Poslat odkaz znovu v SMS: ${c.name}", Ui.CARD, Ui.ACCENT, sp = 16f) {
                Toast.makeText(a, "Posílám…", Toast.LENGTH_SHORT).show()
                FamilyMail.resend(a, c) { sent ->
                    Toast.makeText(a, if (sent) "Odkaz odešel: ${c.name}" else "Nepodařilo se. Má telefon internet a kredit?", Toast.LENGTH_LONG).show()
                    onChanged()
                }
            })
            card.addView(Ui.button(a, "Poslat odkaz jinak (WhatsApp, e-mail): ${c.name}", Ui.CARD, Ui.ACCENT, sp = 16f) {
                val i = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "Fotky a vzkazy na telefon ${prefs.seniorGenitive} posílejte sem: ${FamilyMail.link(a, c)}")
                a.startActivity(Intent.createChooser(i, "Poslat odkaz"))
            })
        }
        card.addView(Ui.button(a, "Podívat se teď na novinky", Ui.CARD, Ui.ACCENT, sp = 16f) {
            // Vždy otevřít obrazovku Od rodiny; sama se podívá na server a když nic není, napíše „Nic nového“
            a.startActivity(Intent(a, FamilyMailActivity::class.java))
        })
        return card
    }

    // ---------- Zábava (Hádanka dne, Pexeso) ----------

    private fun quiz(a: Activity, onChanged: () -> Unit): View {
        val card = Ui.card(a)
        card.addView(Ui.title(a, "🎲  Zábava",
            "Dlaždice Zábava na úvodní obrazovce. Po ťuknutí si vybere hru: Hádanka dne (každý den 3 otázky pro radost; " +
                "nikdy neřekne „špatně“, jen „Skoro, správně je…“), Křížovka dne s tajenkou, Osmisměrka dne nebo Pexeso (12, 16 nebo 20 kartiček). " +
                "Křížovka a osmisměrka jsou každý den nové, křížovka má obtížnost Lehká, Střední nebo Těžká. Vše funguje bez internetu a nic se nikam neposílá."))
        card.addView(toggle(a, Quiz.ID, "Ukázat Zábavu na úvodní obrazovce", onChanged))
        if (!Quiz.enabled(a)) return card
        val last = Quiz.lastPlayed(a)
        card.addView(Ui.text(a, when {
            Quiz.doneToday(a) -> "✅ Hádanka dnes hotová, správně ${Quiz.rightToday(a)} ze ${Quiz.PER_DAY}."
            last > 0 -> "Hádanka naposledy: " + java.text.SimpleDateFormat("d. M. H:mm", java.util.Locale("cs")).format(java.util.Date(last))
            else -> "Zatím se nehrálo."
        }, 17f, bold = true))
        card.addView(Ui.button(a, "Vyzkoušet Zábavu", Ui.CARD, Ui.ACCENT, sp = 16f) {
            a.startActivity(Intent(a, QuizActivity::class.java))
        })
        return card
    }

    // ---------- Počasí ----------

    private var placeDraft = ""
    private var otherPlaceOpen = false

    private fun weather(a: Activity, onChanged: () -> Unit): View {
        val card = Ui.card(a)
        card.addView(Ui.title(a, "☀️  Počasí a výstrahy",
            "Ráno v 8:00 se podívá na předpověď. Když hrozí vedro (od 31 °C), náledí, mráz, silný vítr nebo bouřky, " +
                "řekne nahlas jednou větou, co dělat. Dlaždice Počasí řekne předpověď na dnes a zítra kdykoli.",
            "Místo: počasí se hlásí tam, kde je telefon. Jen když chcete jiné místo, ťukněte na Jiné místo a napište obec.",
            "Předpověď: Open-Meteo.com (CC BY 4.0). Pošle se jen přibližné místo (asi na 1 km). " +
                "Varování jsou pomůcka, ne oficiální výstrahy ČHMÚ."))
        card.addView(toggle(a, Weather.ID, "Hlásit počasí", onChanged))
        if (!Weather.enabled(a)) return card

        val name = Weather.placeName(a)
        val manual = Weather.hasManualPlace(a)
        val allowed = Help.locationAllowed(a)
        card.addView(Ui.text(a, when {
            manual -> "📍 Místo: $name"
            allowed -> "📍 Místo: tam, kde je telefon" + if (name.isNotEmpty()) " (teď $name)" else ""
            else -> "📍 Místo: tam, kde je telefon. Telefon to ale ještě nesmí zjistit."
        }, 18f, bold = true, color = if (!manual && !allowed) Ui.WARN else Ui.INK))
        if (!manual && !allowed) {
            card.addView(Ui.button(a, "📍  Povolit polohu", Ui.OK, sp = 20f) {
                a.requestPermissions(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION), CareUi.REQ_HELP_PERMS)
            })
        }
        if (manual) {
            card.addView(Ui.button(a, "Raději tam, kde je telefon", Ui.CARD, Ui.ACCENT, sp = 16f) { Weather.clearPlace(a); onChanged() })
        }
        // Ruční obec jen jako záloha, schovaná
        card.addView(Ui.button(a, (if (otherPlaceOpen) "▾" else "▸") + "  Jiné místo (nepovinné)", Ui.BG, Ui.MUTED, sp = 15f) {
            otherPlaceOpen = !otherPlaceOpen; onChanged()
        })
        if (otherPlaceOpen) {
            val input = Ui.input(a, placeDraft, "Třeba Kladno")
            card.addView(input)
            val results = Ui.column(a, 0, 8)
            card.addView(Ui.button(a, "Najít obec", sp = 18f) {
                val q = input.text.toString().trim()
                placeDraft = q
                if (q.length < 2) { Toast.makeText(a, "Napište aspoň 2 písmena.", Toast.LENGTH_LONG).show(); return@button }
                Thread {
                    val found = try { Weather.search(q) } catch (e: Exception) { emptyList() }
                    a.runOnUiThread {
                        results.removeAllViews()
                        if (found.isEmpty()) results.addView(Ui.text(a, "Nic jsem nenašel. Je telefon na internetu? Zkuste jiný název.", 16f, color = Ui.WARN))
                        for (f in found) {
                            results.addView(Ui.button(a, f.name + if (f.detail.isNotEmpty()) " (${f.detail})" else "", Ui.CARD, Ui.ACCENT, sp = 16f) {
                                Weather.setPlace(a, f.name, f.lat, f.lon)
                                placeDraft = ""
                                otherPlaceOpen = false
                                Toast.makeText(a, "Uloženo: ${f.name}", Toast.LENGTH_LONG).show()
                                onChanged()
                            })
                        }
                    }
                }.start()
            })
            card.addView(results)
        }
        card.addView(CheckBox(a).apply {
            text = "Při velkém vedru (od 34 °C) nebo mrznoucím dešti poslat rodině SMS (nejvýš jednu za den)"
            textSize = 17f
            setTextColor(Ui.INK)
            isChecked = Weather.familySms(a)
            setOnCheckedChangeListener { _, on -> Weather.setFamilySms(a, on) }
        })
        card.addView(Ui.button(a, "Vyzkoušet Počasí", Ui.CARD, Ui.ACCENT, sp = 16f) {
            a.startActivity(Intent(a, WeatherActivity::class.java))
        })
        return card
    }

    // ---------- Rádio ----------

    private fun radio(a: Activity, onChanged: () -> Unit): View {
        val card = Ui.card(a)
        card.addView(Ui.title(a, "📻  Rádio",
            "Jedno ťuknutí na dlaždici Rádio a hraje, nic se neinstaluje. Poprvé Dvojka, pak naposledy poslouchaná stanice. " +
                "Na výběr je Dvojka, Radiožurnál, Pohoda, Vltava, Plus, D-dur a Jazz, a k tomu krajská stanice podle polohy telefonu, " +
                "nebo jiný kraj, který tady vyberete (vše Český rozhlas). Hraje i se zhasnutou obrazovkou, při odchodu z rádia se vypne, " +
                "při telefonátu ztichne. Potřebuje internet, asi 60 MB za hodinu."))
        card.addView(toggle(a, Radio.ID, "Ukázat Rádio na úvodní obrazovce", onChanged))
        if (!Radio.enabled(a)) return card
        val kraj = Radio.region(a)
        card.addView(Ui.text(a, "Krajská stanice (dechovky, písničková přání, zprávy z kraje):", 18f, bold = true))
        val label = when {
            kraj != null && Radio.regionAuto(a) -> "${kraj.name} (${kraj.about}), podle polohy telefonu"
            kraj != null -> "${kraj.name} (${kraj.about})"
            Radio.regionAuto(a) -> "Poloha zatím není známá, vyberte kraj"
            else -> "Žádná krajská stanice"
        }
        card.addView(Ui.button(a, "📍  $label  ▾", Ui.CARD, Ui.ACCENT, sp = 17f) {
            pickRegion(a, onChanged)
        })
        card.addView(Ui.button(a, "Vyzkoušet Rádio", Ui.CARD, Ui.ACCENT, sp = 16f) {
            a.startActivity(android.content.Intent(a, RadioActivity::class.java))
        })
        return card
    }

    private fun pickRegion(a: Activity, onChanged: () -> Unit) {
        val box = Ui.column(a, 16, 10)
        box.addView(Ui.text(a, "Který kraj?", 22f, bold = true, center = true))
        val d = android.app.AlertDialog.Builder(a).setView(android.widget.ScrollView(a).apply { addView(box) }).create()
        val auto = Radio.regionAuto(a)
        val now = Radio.region(a)
        fun option(label: String, on: Boolean, pick: () -> Unit) =
            box.addView(Ui.button(a, (if (on) "✓  " else "") + label,
                if (on) Ui.OK else Ui.CARD, if (on) android.graphics.Color.WHITE else Ui.ACCENT, sp = 17f) {
                pick(); d.dismiss(); onChanged()
            })
        option("📍 Podle polohy telefonu (samo)", auto) { Radio.setRegion(a, null) }
        box.addView(Ui.text(a, "Nebo kraj, ke kterému má vztah (třeba kde dřív žil):", 16f, color = Ui.MUTED))
        for (s in Radio.REGIONS) option("${s.about}\n${s.name}", !auto && s.id == now?.id) { Radio.setRegion(a, s) }
        option("Žádná krajská stanice", !auto && now == null) { Radio.setNoRegion(a) }
        d.show()
    }

    // ---------- Na co mám nárok ----------

    private fun benefits(a: Activity, onChanged: () -> Unit): View {
        val card = Ui.card(a)
        card.addView(Ui.title(a, "💰  Na co mám nárok",
            "Pár otázek ano / ne o bydlení a o pomoci druhého člověka. Pak řekne „možná máte nárok“ na superdávku " +
                "nebo příspěvek na péči a pošle vám SMS s odkazem na kalkulačku MPSV. Je to jen nápověda, rozhoduje Úřad práce."))
        card.addView(toggle(a, MainActivity.BENEFITS, "Ukázat na úvodní obrazovce", onChanged))
        if (!Care.enabled(a, MainActivity.BENEFITS)) return card
        card.addView(Ui.button(a, "Vyzkoušet", Ui.CARD, Ui.ACCENT, sp = 16f) {
            a.startActivity(Intent(a, BenefitsActivity::class.java))
        })
        return card
    }

    // ---------- Popovídat si (Linka seniorů) ----------

    private fun linka(a: Activity, onChanged: () -> Unit): View {
        val card = Ui.card(a)
        card.addView(Ui.title(a, "☎️  Popovídat si",
            "Dlaždice úplně dole. Po ťuknutí ukáže Linku seniorů 800 200 007: člověk na druhém konci, se kterým si " +
                "člověk popovídá, když je sám. Zdarma, anonymně, každý den od 8 do 20 hodin."))
        card.addView(toggle(a, Linka.ID, "Ukázat na úvodní obrazovce", onChanged))
        if (!Care.enabled(a, Linka.ID)) return card
        card.addView(Ui.button(a, "Vyzkoušet", Ui.CARD, Ui.ACCENT, sp = 16f) {
            a.startActivity(Intent(a, LinkaActivity::class.java))
        })
        return card
    }
}
