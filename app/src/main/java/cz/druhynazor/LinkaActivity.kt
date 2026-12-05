package cz.druhynazor

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.ScrollView
import cz.druhynazor.Ui.dp

/**
 * Popovídat si: vlastní dlaždice úplně dole na úvodní obrazovce (dřív byla schovaná v Od rodiny).
 * Jedno velké tlačítko Zavolat otevře vytáčení Linky seniorů.
 */
class LinkaActivity : SeniorActivity() {

    private lateinit var speaker: Speaker

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        speaker = Speaker(this)
        val root = Ui.column(this, 20, 16).apply { setBackgroundColor(Ui.BG) }
        root.addView(Ui.text(this, "☎️ Popovídat si", 32f, bold = true, center = true))
        val line = "Linka seniorů. Na druhém konci je hodný člověk, se kterým si můžete popovídat. " +
            "Je to zdarma, každý den od 8 do 20 hodin."
        root.addView(Ui.text(this, line, 24f, center = true))
        root.addView(Ui.button(this, "📞  Zavolat", Ui.OK, sp = 30f) { Linka.call(this) }.apply { minHeight = dp(110) })
        root.addView(Ui.text(this, "Linka seniorů 800 200 007", 20f, center = true, color = Ui.MUTED))
        root.addView(Ui.button(this, "Zavřít", Ui.BG, Ui.MUTED, sp = 18f) { finish() })
        setContentView(ScrollView(this).apply { setBackgroundColor(Ui.BG); isFillViewport = true; addView(root) })
        speaker.say(line + " Když chcete, ťukněte na zelené tlačítko Zavolat.")
    }

    override fun onPause() { super.onPause(); speaker.stop() }
    override fun onDestroy() { speaker.shutdown(); super.onDestroy() }
}

/** Linka seniorů (Elpida): bezplatná, anonymní, každý den 8–20 h. Ověřeno na elpida.cz 28. 11. 2026. */
object Linka {
    /** Zapnutí dlaždice Popovídat si (Care.enabled, výchozí zapnuto). */
    const val ID = "li"
    const val NUMBER = "800200007"
    fun call(a: Activity) {
        try { a.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$NUMBER"))) } catch (_: Exception) { }
    }
}
