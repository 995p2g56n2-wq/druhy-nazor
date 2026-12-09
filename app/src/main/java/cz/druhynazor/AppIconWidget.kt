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
        fun update(ctx: Context) {
            try {
                val m = AppWidgetManager.getInstance(ctx) ?: return
                val ids = m.getAppWidgetIds(ComponentName(ctx, AppIconWidget::class.java))
                if (ids.isEmpty()) return
                val tap = PendingIntent.getActivity(ctx, 78,
                    Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_LAUNCHER)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val n = Badges.total(ctx)
                val views = RemoteViews(ctx.packageName, R.layout.widget_ikona).apply {
                    setOnClickPendingIntent(R.id.ikona, tap)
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
        fun pin(ctx: Context): Boolean {
            val m = ctx.getSystemService(AppWidgetManager::class.java) ?: return false
            if (!m.isRequestPinAppWidgetSupported) return false
            return try { m.requestPinAppWidget(ComponentName(ctx, AppIconWidget::class.java), null, null) } catch (e: Exception) { false }
        }

        fun placed(ctx: Context): Boolean = try {
            ctx.getSystemService(AppWidgetManager::class.java)
                ?.getAppWidgetIds(ComponentName(ctx, AppIconWidget::class.java))?.isNotEmpty() == true
        } catch (e: Exception) { false }
    }
}
