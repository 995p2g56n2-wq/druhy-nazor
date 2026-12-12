package cz.druhynazor

import android.app.Activity
import android.media.AudioManager
import android.os.Bundle
import cz.druhynazor.Ui.dp

/**
 * Rádio: velká tlačítka stanic, jedno ťuknutí a hraje. Z úvodní dlaždice se rovnou pustí naposledy
 * poslouchaná stanice (poprvé Dvojka). Velké tlačítko Vypnout, hlasitost Tišeji / Hlasitěji.
 */
class RadioActivity : SeniorActivity() {
    // Zvuk tu není důležitý: ztlumení vydrží i přes ráno (Mute)
    override val importantSound: Boolean get() = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_AUTOPLAY, false) && !Radio.playing) {
            Radio.play(this, Radio.last(this))
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        Radio.listener = { if (!isFinishing) update() }
        update()
    }

    override fun onPause() {
        super.onPause()
        Radio.listener = null
    }

    // Odejde z rádia (Zpět, Domů, jiná aplikace) = rádio přestane hrát, ať senior neslyší hudbu odnikud.
    // Jen když zhasne displej, hraje dál.
    override fun onStop() {
        super.onStop()
        val screenOn = getSystemService(android.os.PowerManager::class.java).isInteractive
        if (screenOn && !isChangingConfigurations) Radio.stop(this)
    }

    // Obrazovka se postaví jednou a při přepínání stanic se jen mění texty a barvy (dřív se celá
    // překreslovala při každé změně stavu, a proto problikávala).
    private lateinit var status: android.widget.TextView
    private lateinit var controls: android.view.View
    private val stationButtons = mutableListOf<Pair<Radio.Station, android.widget.Button>>()
    private var shown = ""

    private fun render() {
        val root = Ui.column(this, 20, 14).apply { setBackgroundColor(Ui.BG) }
        root.addView(Ui.text(this, "📻 Rádio", 32f, bold = true, center = true))
        status = Ui.text(this, "", 24f, bold = true, center = true)
        root.addView(status)

        val box = Ui.column(this, 0, 14)
        box.addView(Ui.button(this, "⏹  Vypnout rádio", Ui.BAD, sp = 28f) { Radio.stop(this) }.apply { minHeight = dp(110) })
        val audio = getSystemService(AudioManager::class.java)
        // Obě tlačítka stejná: ikona nahoře, slovo dole, stejná výška (baselineAligned=false, jinak se posunou)
        val row = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }
        val lp = { android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(6); marginStart = dp(6) } }
        row.addView(Ui.button(this, "🔉\nTišeji", Ui.CARD, Ui.ACCENT, sp = 21f) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        }, lp())
        row.addView(Ui.button(this, "🔊\nHlasitěji", Ui.CARD, Ui.ACCENT, sp = 21f) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
        }, lp())
        box.addView(row, android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
        controls = box
        root.addView(box)

        root.addView(Ui.text(this, "Stanice Českého rozhlasu:", 20f, color = Ui.MUTED))
        stationButtons.clear()
        for (s in Radio.shown(this)) {
            val b = Ui.button(this, s.name, Ui.ACCENT, sp = 24f) {
                if (!(Radio.current?.id == s.id && Radio.playing)) Radio.play(this, s)
            }.apply { minHeight = dp(100) }
            stationButtons += s to b
            root.addView(b)
        }
        root.addView(android.widget.LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            addView(Ui.helpLink(this@RadioActivity, "📻 Rádio",
                "Když odejdete z této obrazovky, rádio se vypne. Se zhasnutým displejem hraje dál.",
                "Spotřebuje asi 60 MB dat za hodinu, na Wi-Fi je zdarma.",
                "Vysílání: Český rozhlas"))
        })
        root.addView(Ui.button(this, "Zpět", Ui.BG, Ui.MUTED, sp = 20f) { finish() })
        Ui.show(this, root, keep = false)
        shown = ""
        update()
    }

    private fun update() {
        val now = Radio.current
        val key = "${Radio.state}|${now?.id}"
        if (key == shown) return
        shown = key
        status.text = when (Radio.state) {
            Radio.State.PLAYING -> "▶ Hraje: ${now?.name}"
            Radio.State.LOADING -> "⏳ Ladím: ${now?.name}…"
            Radio.State.ERROR -> "Rádio teď nejde pustit. Je telefon připojený k internetu?"
            Radio.State.OFF -> "Ťukněte na stanici, kterou chcete poslouchat."
        }
        status.setTextColor(when (Radio.state) { Radio.State.PLAYING -> Ui.OK; Radio.State.ERROR -> Ui.WARN; else -> Ui.INK })
        // Místo zmizení jen zneviditelnit, ať stanice pod tím neskáčou nahoru a dolů
        controls.visibility = if (Radio.playing) android.view.View.VISIBLE else android.view.View.GONE
        for ((s, b) in stationButtons) {
            val on = now?.id == s.id && Radio.playing
            b.text = (if (on) "▶  " else "") + "${s.name}\n${s.about}"
            b.background = Ui.rounded(if (on) Ui.OK else Ui.ACCENT, 18, this)
        }
    }

    companion object {
        const val EXTRA_AUTOPLAY = "hned"
    }
}
