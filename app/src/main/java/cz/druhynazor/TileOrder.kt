package cz.druhynazor

import android.content.Context

/**
 * Dlaždice na úvodní obrazovce se řadí podle toho, jak často je senior používá (přání Staňi 13. 12. 2026):
 * co používá denně, je nahoře, co nepoužívá vůbec, je dole, ať nemusí posouvat.
 *
 * Klidně, aby se mu dlaždice „neutíkaly“ pod rukou: pořadí se přepočítá jen jednou za den,
 * při prvním otevření aplikace ten den. Během dne zůstává pořád stejné.
 * Starší ťuknutí pomalu ztrácejí váhu (za 14 dní poloviční), takže se pořadí časem přizpůsobí.
 * Jde vypnout v Nastavení, pak je pořadí pevné jako dřív.
 */
object TileOrder {
    const val HALF_LIFE_DAYS = 14.0

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("dlazdice", Context.MODE_PRIVATE)
    private fun today() = System.currentTimeMillis().let { java.util.TimeZone.getDefault().getOffset(it) + it } / 86_400_000L

    fun enabled(ctx: Context) = prefs(ctx).getBoolean("radit", true)
    fun setEnabled(ctx: Context, on: Boolean) {
        // Po zapnutí hned seřadit podle toho, co se zatím nasbíralo
        prefs(ctx).edit().putBoolean("radit", on).remove("den").apply()
    }

    /** Senior ťukl na dlaždici. Počítá se, i když je řazení vypnuté (po zapnutí to hned sedí). */
    fun record(ctx: Context, id: String) {
        val p = prefs(ctx)
        val d = today()
        val s = decayed(p.getFloat("s_$id", 0f).toDouble(), p.getLong("d_$id", d), d) + 1.0
        p.edit().putFloat("s_$id", s.toFloat()).putLong("d_$id", d).apply()
    }

    private fun score(ctx: Context, id: String, day: Long): Double {
        val p = prefs(ctx)
        return decayed(p.getFloat("s_$id", 0f).toDouble(), p.getLong("d_$id", day), day)
    }

    /**
     * Pořadí dlaždic. ids = výchozí pořadí. mayReorder = jen při návratu do aplikace, ne při překreslení,
     * když senior zrovna kouká (třeba přijde SMS).
     */
    fun order(ctx: Context, ids: List<String>, mayReorder: Boolean): List<String> {
        if (!enabled(ctx)) return ids
        val p = prefs(ctx)
        val day = today()
        var saved = p.getString("poradi", null)?.split(",")?.filter { it.isNotEmpty() }
        if (saved == null || (mayReorder && p.getLong("den", -1) != day)) {
            saved = sort(ids, ids.associateWith { score(ctx, it, day) })
            p.edit().putString("poradi", saved.joinToString(",")).putLong("den", day).apply()
        }
        return arrange(ids, saved)
    }

    /** Nejpoužívanější první; při stejném používání zůstane výchozí pořadí. */
    fun sort(ids: List<String>, scores: Map<String, Double>): List<String> =
        ids.withIndex().sortedWith(compareByDescending<IndexedValue<String>> { round(scores[it.value] ?: 0.0) }.thenBy { it.index })
            .map { it.value }

    /** Uložené pořadí; dlaždice, které tehdy nebyly (nově zapnuté), přijdou na konec. */
    fun arrange(ids: List<String>, saved: List<String>): List<String> =
        saved.filter { it in ids } + ids.filter { it !in saved }

    /** Dlaždice, kde je něco nového, jdou hned na začátek (i když je řazení podle používání vypnuté). */
    fun <T> newFirst(tiles: List<T>, isNew: (T) -> Boolean): List<T> =
        tiles.filter(isNew) + tiles.filterNot(isNew)

    fun decayed(s: Double, fromDay: Long, toDay: Long): Double =
        if (toDay <= fromDay) s else s * Math.pow(0.5, (toDay - fromDay) / HALF_LIFE_DAYS)

    // Malé rozdíly (pár ťuknutí) pořadím nehýbou, ať se dlaždice nepřehazují sem a tam
    private fun round(s: Double) = Math.floor(s / 2.0)
}
