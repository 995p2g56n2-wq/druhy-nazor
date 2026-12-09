package cz.druhynazor

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews

/**
 * Ikonka „Nebojím se“ na ploše jako malé okénko (1 × 1). Připnutá zkratka by od telefonu dostala
 * v rohu ještě jednu malou ikonku (dvě ruce). Okénko ji nemá a navíc samo ukáže červené číslo,
 * kolik přišlo nových zpráv a věcí od rodiny.
 */
class AppIconWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) = update(ctx)

    companion object {
        /** Překreslí obě okénka na ploše: Nebojím se i obálku Zprávy. */
        fun update(ctx: Context) {
            draw(ctx, AppIconWidget::class.java, R.drawable.ikona_plocha, "Nebojím se", Badges.total(ctx), 78,
                Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
            draw(ctx, ZpravyWidget::class.java, R.drawable.obalka_plocha, "Zprávy", Badges.sms(ctx), 79,
                Intent(ctx, DruhyNazorActivity::class.java).setAction(Intent.ACTION_VIEW)
                    .putExtra(DruhyNazorActivity.EXTRA_ONLY_MESSAGES, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }

        private fun draw(ctx: Context, cls: Class<*>, image: Int, name: String, n: Int, code: Int, open: Intent) {
            try {
                val m = AppWidgetManager.getInstance(ctx) ?: return
                val ids = m.getAppWidgetIds(ComponentName(ctx, cls))
                if (ids.isEmpty()) return
                val tap = PendingIntent.getActivity(ctx, code, open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val views = RemoteViews(ctx.packageName, R.layout.widget_ikona).apply {
                    setOnClickPendingIntent(R.id.ikona, tap)
                    setImageViewResource(R.id.obrazek, image)
                    setTextViewText(R.id.nazev, name)
                    setContentDescription(R.id.obrazek, name)
                    setTextViewText(R.id.cislo, Badges.label(n))
                    setViewVisibility(R.id.cislo, if (n > 0) View.VISIBLE else View.GONE)
                    // Výzdoba podle data: obnoví se při každém otevření aplikace, nové SMS i kontrole Od rodiny
                    val season = Season.current(ctx)
                    if (season != null) setImageViewResource(R.id.vyzdoba, season.tile)
                    setViewVisibility(R.id.vyzdoba, if (season != null) View.VISIBLE else View.GONE)
                }
                for (id in ids) m.updateAppWidget(id, views)
            } catch (_: Exception) { }
        }

        /** Nabídne dát ikonku na plochu (telefon se zeptá okénkem Přidat). */
        fun pin(ctx: Context, cls: Class<*> = AppIconWidget::class.java): Boolean {
            val m = ctx.getSystemService(AppWidgetManager::class.java) ?: return false
            if (!m.isRequestPinAppWidgetSupported) return false
            return try { m.requestPinAppWidget(ComponentName(ctx, cls), null, null) } catch (e: Exception) { false }
        }

        fun placed(ctx: Context, cls: Class<*> = AppIconWidget::class.java): Boolean = try {
            ctx.getSystemService(AppWidgetManager::class.java)
                ?.getAppWidgetIds(ComponentName(ctx, cls))?.isNotEmpty() == true
        } catch (e: Exception) { false }
    }
}

/**
 * Obálka Zprávy na ploše jako okénko (1 × 1). Připnutá zkratka neumí ukázat číslo (telefon dává
 * čísla jen hlavní ikonce aplikace), okénko ukáže červené číslo nových SMS samo.
 */
class ZpravyWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) = AppIconWidget.update(ctx)
}
