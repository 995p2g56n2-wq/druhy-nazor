package cz.druhynazor

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import cz.druhynazor.Ui.dp

/**
 * Obrazovka pro seniora: nahoře má vždy dvě velká tlačítka, „Zpět“ a „Domů“.
 *
 * Senioři často neznají malou systémovou šipku dole na Androidu a zmatkují.
 * Proto je na každé obrazovce (kromě úvodní) na stejném místě a ve stejném
 * vzhledu velká šipka zpět a domeček, který vrátí na úvodní obrazovku.
 *
 * Obrazovky si obsah kreslí přes setContentView jako dřív, lišta se přidá sama.
 */
open class SeniorActivity : Activity() {

    private var wrap: NavWrap? = null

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
            return
        }
        val w = NavWrap(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            addView(navBar())
            addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        wrap = w
        super.setContentView(w)
    }

    private fun navBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(12), dp(10), dp(12), dp(6))
        val lp = { LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), 0, dp(4), 0) } }
        addView(Ui.button(this@SeniorActivity, "⬅  Zpět", Ui.CARD, Ui.ACCENT, sp = 24f) { goBack() }
            .apply { minHeight = dp(72); contentDescription = "Zpět" }, lp())
        addView(Ui.button(this@SeniorActivity, "🏠  Domů", Ui.CARD, Ui.ACCENT, sp = 24f) { goHome() }
            .apply { minHeight = dp(72); contentDescription = "Domů, na úvodní obrazovku" }, lp())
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
        /** Vlastní obsah obrazovky (bez lišty), ať už lištu má, nebo ne. */
        fun screenOf(a: Activity): View? {
            val first = a.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0)
            return if (first is NavWrap) first.getChildAt(1) else first
        }
    }
}
