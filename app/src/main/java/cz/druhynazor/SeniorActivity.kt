package cz.druhynazor

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import cz.druhynazor.Ui.dp

/**
 * Obrazovka pro seniora: nahoře má vždy velkou šipku „Zpět“ (pořád na stejném místě, vlevo).
 *
 * Senioři často neznají malou systémovou šipku dole na Androidu a zmatkují.
 * Domeček „Domů“ (vpravo vedle Zpět) je jen tam, kde vede jinam než Zpět: když se senior
 * dostal o obrazovku hlouběji (třeba ze Zpráv do jedné zprávy). Na obrazovkách
 * otevřených rovnou z úvodní obrazovky by Zpět i Domů vedly na stejné místo,
 * tak je tam jen jedno velké Zpět, které senior pochopí líp (přání Staňi po zkoušce 0.55).
 *
 * Vpravo je vždy „🔇 Ztlumit“ (přání Staňi 12. 12.): ztiší celou aplikaci, viz [Mute].
 *
 * Obrazovky si obsah kreslí přes setContentView jako dřív, lišta se přidá sama.
 */
open class SeniorActivity : Activity() {

    private var wrap: NavWrap? = null
    private var homeBtn: android.widget.Button? = null
    private var born = 0L

    /** Obrazovka je teď uvnitř o krok hlouběji (třeba pexeso v Hádance), Zpět ji vrátí o krok. */
    protected open val innerStep: Boolean get() = false

    /** Je zvuk tady důležitý? Hry, rádio a počasí ne: tam ztlumení vydrží i přes ráno. */
    open val importantSound: Boolean get() = true

    /** Má mít obrazovka lištu vůbec? (Odpočet u Pomoc ji nemá, tam vládne ZRUŠIT.) */
    protected open val showNav: Boolean get() = true
    private var navBarView: View? = null

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        born = ++counter
        alive.add(java.lang.ref.WeakReference(this))
    }

    override fun onResume() {
        super.onResume()
        // Ráno v 7 se zvuk zapnul sám: ukázat to
        refreshMute()
    }

    override fun onDestroy() {
        muteSpeaker?.shutdown()
        alive.removeAll { it.get().let { a -> a == null || a === this } }
        super.onDestroy()
    }

    /** Je pod touto obrazovkou ještě jiná naše obrazovka (ne úvodní)? Pak Zpět vede tam. */
    private fun screenBelow(): Boolean = alive.any { r ->
        val a = r.get()
        a != null && a !== this && !a.isFinishing && a.taskId == taskId && a.born < born
    }

    /** Ukázat domeček jen tam, kde vede jinam než Zpět. Zpět zůstává vždy. */
    fun refreshNav() {
        navBarView?.visibility = if (showNav) View.VISIBLE else View.GONE
        homeBtn?.visibility = if (innerStep || screenBelow()) View.VISIBLE else View.GONE
        refreshMute()
    }

    override fun setContentView(view: View) {
        val bg = (view.background as? ColorDrawable)?.color ?: Ui.BG
        val old = wrap
        val content = findViewById<ViewGroup>(android.R.id.content)
        if (old != null && content?.getChildAt(0) === old) {
            // Lišta zůstane, vymění se jen obsah pod ní (tlačítka se pod prstem nepřekreslí)
            if (old.childCount > 1) old.removeViewAt(1)
            old.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            old.setBackgroundColor(bg)
            content.setBackgroundColor(bg)
            refreshNav()
            return
        }
        val w = NavWrap(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            addView(navBar().also { navBarView = it })
            addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        wrap = w
        refreshNav()
        super.setContentView(w)
    }

    private var backBtn: android.widget.Button? = null
    private var muteBtn: android.widget.Button? = null
    private var muteSpeaker: Speaker? = null
    // Ťuknutí na Ztlumit na jiné obrazovce (nebo ranní zapnutí) se ukáže i tady
    private val muteListener = Mute.listen { refreshMute() }

    private fun navBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(8), dp(10), dp(8), dp(6))
        val lp = { LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(4), 0, dp(4), 0) } }
        // Zpět vždy vlevo, Domů vedle něj (jen na hlubších obrazovkách), Ztlumit vždy vpravo
        val back = Ui.button(this@SeniorActivity, "⬅  Zpět", Ui.CARD, Ui.ACCENT, sp = 22f) { goBack() }
            .apply { minHeight = dp(72); contentDescription = "Zpět" }
        backBtn = back
        addView(back, lp())
        val home = Ui.button(this@SeniorActivity, "🏠  Domů", Ui.CARD, Ui.ACCENT, sp = 22f) { goHome() }
            .apply { minHeight = dp(72); contentDescription = "Domů, na úvodní obrazovku" }
        homeBtn = home
        addView(home, lp())
        val mute = Ui.button(this@SeniorActivity, "", Ui.CARD, Ui.ACCENT, sp = 22f) { toggleMute() }
            .apply { minHeight = dp(72) }
        muteBtn = mute
        addView(mute, lp())
        refreshMute()
    }

    /** Ztlumit ↔ Zapnout zvuk. Ztlumené = oranžové tlačítko, ať je na první pohled vidět, že je ticho. */
    fun refreshMute() {
        val b = muteBtn ?: return
        val muted = Mute.on(this)
        val three = homeBtn?.visibility == View.VISIBLE
        val pad = dp(if (three) 4 else 12)
        // Tři tlačítka vedle sebe: obrázek nad slovem, ať se vejdou i s velkým písmem
        fun label(icon: String, word: String) = if (three) "$icon\n$word" else "$icon  $word"
        listOf(backBtn, homeBtn, b).forEach { it?.setPadding(pad, dp(12), pad, dp(12)) }
        backBtn?.text = label("⬅", "Zpět")
        homeBtn?.text = label("🏠", "Domů")
        b.text = if (muted) label("🔊", "Zapnout zvuk") else label("🔇", "Ztlumit")
        b.contentDescription = if (muted) "Zvuk je vypnutý. Ťuknutím ho zapnete." else "Ztlumit, aplikace nebude mluvit ani hrát"
        val bg = if (muted) Ui.WARN else Ui.CARD
        b.setTextColor(if (muted) android.graphics.Color.WHITE else Ui.ACCENT)
        b.background = Ui.rounded(bg, 18, this, if (muted) null else Ui.ACCENT)
        b.setPadding(pad, dp(12), pad, dp(12))
    }

    private fun toggleMute() {
        val muted = Mute.toggle(this)
        refreshMute()
        if (!muted) (muteSpeaker ?: Speaker(this).also { muteSpeaker = it }).say("Zvuk je zapnutý.")
        else android.widget.Toast.makeText(this, "Ztlumeno. Ráno v 7 zase promluví zprávy a léky. Hry a rádio zůstanou potichu.", android.widget.Toast.LENGTH_LONG).show()
    }

    /** Stejně jako systémová šipka: obrazovka sama ví, kam o krok zpátky. */
    private fun goBack() {
        @Suppress("DEPRECATION")
        onBackPressed()
    }

    /** Rovnou na úvodní obrazovku, odkudkoli (i z upozornění nebo ze zamčeného telefonu). */
    private fun goHome() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    /** Obal: lišta nahoře, obsah obrazovky pod ní. */
    class NavWrap(a: Activity) : LinearLayout(a)

    companion object {
        private var counter = 0L
        private val alive = mutableListOf<java.lang.ref.WeakReference<SeniorActivity>>()

        /** Vlastní obsah obrazovky (bez lišty), ať už lištu má, nebo ne. */
        fun screenOf(a: Activity): View? {
            val first = a.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0)
            return if (first is NavWrap) first.getChildAt(1) else first
        }
    }
}
