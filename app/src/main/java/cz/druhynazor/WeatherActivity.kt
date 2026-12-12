package cz.druhynazor

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import cz.druhynazor.Ui.dp

/** Počasí: dnes a zítra jednou větou, nahlas, a co dělat, když něco hrozí. */
class WeatherActivity : SeniorActivity() {
    // Zvuk tu není důležitý: ztlumení vydrží i přes ráno (Mute)
    override val importantSound: Boolean get() = false

    private lateinit var speaker: Speaker
    private var days: List<WeatherDay>? = null
    private var loading = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)
        load()
    }

    override fun onPause() { super.onPause(); speaker.stop() }
    override fun onDestroy() { speaker.shutdown(); super.onDestroy() }

    /** Proč nejde zjistit místo: null = jde, jinak co má senior udělat. */
    private enum class NoPlace { PERMISSION, OFF, UNKNOWN }
    private var noPlace: NoPlace? = null

    private fun load() {
        loading = true
        noPlace = null
        render()
        if (Weather.place(this) == null) {
            when {
                !Help.locationAllowed(this) -> { stop(NoPlace.PERMISSION); return }
                !Weather.locationOn(this) -> { stop(NoPlace.OFF); return }
                else -> {
                    // Telefon polohu zatím nezná: zjistit ji teď (chvilku to trvá) a pak počasí
                    Weather.locateNow(this) { ok -> if (!isFinishing) { if (ok) fetch() else stop(NoPlace.UNKNOWN) } }
                    return
                }
            }
        }
        fetch()
    }

    private fun stop(why: NoPlace) {
        noPlace = why; loading = false; days = null
        render(); speak()
    }

    private fun fetch() {
        Thread {
            val d = try { Weather.forecast(this) } catch (e: Exception) { null }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                days = d; loading = false
                render()
                speak()
            }
        }.start()
    }

    private fun speak() {
        val d = days ?: run {
            speaker.say(when (noPlace) {
                NoPlace.PERMISSION -> "Abych věděl, kde jste, ťukněte dole na Povolit polohu. Pak v okénku ťukněte na Při používání aplikace."
                NoPlace.OFF -> "Poloha v telefonu je vypnutá. Ťukněte dole na Zapnout polohu a pak na vypínač Poloha."
                NoPlace.UNKNOWN -> "Telefon teď neví, kde jste. Zkuste to za chvilku, nejlépe u okna."
                null -> "Počasí se teď nepodařilo zjistit. Je telefon připojený k internetu?"
            })
            return
        }
        val today = d.firstOrNull() ?: return
        val parts = mutableListOf(Weather.sentence(today, true))
        parts += Weather.warnings(today, this).map { it.text }
        d.getOrNull(1)?.let { parts += Weather.sentence(it, false) }
        speaker.say(parts.joinToString(" "))
    }

    private fun render() {
        val root = Ui.column(this, 20, 16).apply { setBackgroundColor(Ui.BG) }
        val place = Weather.placeName(this)
        root.addView(Ui.text(this, "Počasí" + if (place.isNotEmpty()) ": $place" else "", 28f, bold = true, center = true))
        val d = days
        when {
            loading -> root.addView(Ui.text(this, "Chvilku, zjišťuji, kde jste a jaké bude počasí…", 24f, center = true))
            noPlace == NoPlace.PERMISSION -> {
                root.addView(Ui.text(this, "📍", 72f, center = true))
                root.addView(Ui.text(this, "Abych věděl, kde jste, ťukněte dole na Povolit polohu.", 26f, bold = true, center = true))
                root.addView(Ui.text(this, "Pak v okénku ťukněte na Při používání aplikace.", 22f, center = true))
                root.addView(Ui.text(this, "👇", 40f, center = true))
                root.addView(Ui.button(this, "📍  Povolit polohu", Ui.OK, sp = 26f) {
                    requestPermissions(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION,
                        android.Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC)
                }.apply { minHeight = dp(100) })
            }
            noPlace == NoPlace.OFF -> {
                root.addView(Ui.text(this, "📍", 72f, center = true))
                root.addView(Ui.text(this, "Poloha v telefonu je vypnutá.", 26f, bold = true, center = true))
                root.addView(Ui.text(this, "Ťukněte dole na Zapnout polohu a pak na vypínač Poloha. Nakonec zmáčkněte Zpět.", 22f, center = true))
                root.addView(Ui.button(this, "📍  Zapnout polohu", Ui.OK, sp = 26f) {
                    try { startActivity(android.content.Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)) } catch (_: Exception) { }
                }.apply { minHeight = dp(100) })
            }
            d == null || d.isEmpty() -> {
                root.addView(Ui.text(this, "🌡️", 72f, center = true))
                root.addView(Ui.text(this,
                    if (noPlace == NoPlace.UNKNOWN) "Telefon teď neví, kde jste. Zkuste to za chvilku, nejlépe u okna."
                    else "Počasí se teď nepodařilo zjistit. Je telefon připojený k internetu?", 22f, center = true))
                root.addView(Ui.button(this, "Zkusit znovu", sp = 22f) { load() })
            }
            else -> {
                val today = d[0]
                val (icon, _) = Weather.sky(today.code)
                root.addView(Ui.text(this, icon, 90f, center = true))
                root.addView(Ui.text(this, Weather.sentence(today, true), 28f, bold = true, center = true))
                for (w in Weather.warnings(today, this)) {
                    val card = Ui.card(this).apply {
                        background = Ui.rounded(if (w.level >= 2) Ui.BAD_SOFT else Ui.WARN_SOFT, 20, this@WeatherActivity)
                    }
                    card.addView(Ui.text(this, (if (w.level >= 2) "⚠️ " else "👉 ") + w.text, 24f, bold = true,
                        color = if (w.level >= 2) Ui.BAD else Ui.WARN))
                    root.addView(card)
                }
                d.getOrNull(1)?.let {
                    val card = Ui.card(this)
                    card.addView(Ui.text(this, Weather.sky(it.code).first + "  " + Weather.sentence(it, false), 22f))
                    root.addView(card)
                }
                root.addView(Ui.button(this, "🔊  Říct znovu", Ui.CARD, Ui.ACCENT, sp = 21f) { speak() })
            }
        }
        root.addView(Ui.button(this, "Zavřít", Ui.BG, Ui.MUTED, sp = 18f) { finish() })
        root.addView(Ui.text(this, "Předpověď: Open-Meteo.com (CC BY 4.0). Varování jsou pomůcka, ne oficiální výstrahy ČHMÚ.",
            13f, center = true, color = Ui.MUTED))
        setContentView(ScrollView(this).apply { setBackgroundColor(Ui.BG); isFillViewport = true; addView(root) })
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOC) load()
    }

    override fun onRestart() {
        super.onRestart()
        // Vrátil se z nastavení polohy: zkusit to znovu
        if (noPlace == NoPlace.OFF) load()
    }

    companion object { private const val REQ_LOC = 62 }
}
