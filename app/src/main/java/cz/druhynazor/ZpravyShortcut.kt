package cz.druhynazor

import android.content.Context
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon

/**
 * Stará obálka Zprávy na ploše (připnutá zkratka, ne okénko). Telefon jí číslo sám neukáže,
 * tak jí aplikace po každé změně překreslí obrázek: obálka + červené kolečko s počtem nových SMS.
 * Díky tomu funguje i obálka, kterou rodina na ploše nevyměnila za nové okénko.
 */
object ZpravyShortcut {
    private const val ID = "zpravy"

    fun update(ctx: Context) {
        try {
            val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return
            if (sm.pinnedShortcuts.none { it.id == ID && it.isEnabled }) return
            val n = Badges.sms(ctx)
            val p = ctx.getSharedPreferences("odznaky", Context.MODE_PRIVATE)
            // Nepřekreslovat zbytečně (telefon počet změn zkratek omezuje)
            if (p.getInt("obalka_cislo", -1) == n) return
            val icon = if (n > 0) Icon.createWithAdaptiveBitmap(draw(ctx, n))
                       else Icon.createWithResource(ctx, R.drawable.ic_envelope)
            val info = ShortcutInfo.Builder(ctx, ID).setShortLabel("Zprávy").setIcon(icon).build()
            if (sm.updateShortcuts(listOf(info))) p.edit().putInt("obalka_cislo", n).apply()
        } catch (_: Exception) { }
    }

    /** Obálka 432 × 432 (108 dp × 4, jako ikonka telefonu) s červeným kolečkem vpravo nahoře. */
    private fun draw(ctx: Context, n: Int): Bitmap {
        val s = 432
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        ctx.getDrawable(R.drawable.ic_envelope)?.apply { setBounds(0, 0, s, s); draw(c) }
        // Kolečko ještě uvnitř tvaru ikonky (telefon okraje ořízne), s bílým okrajem
        val cx = 300f; val cy = 132f; val r = 62f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.WHITE
        c.drawCircle(cx, cy, r + 9f, paint)
        paint.color = Color.rgb(0xD7, 0x26, 0x1E)
        c.drawCircle(cx, cy, r, paint)
        val text = Badges.label(n)
        paint.color = Color.WHITE
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = if (text.length <= 1) 80f else if (text.length == 2) 64f else 46f
        c.drawText(text, cx, cy - (paint.descent() + paint.ascent()) / 2, paint)
        return bmp
    }
}
