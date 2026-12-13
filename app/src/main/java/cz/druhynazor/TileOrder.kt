package cz.druhynazor

import android.content.Context

/**
 * Pořadí dlaždic na úvodní obrazovce si senior (nebo rodina) nastaví sám: podrží prst na dlaždici
 * a posune ji, kam chce (přání Staňi 13. 12. 2026). Samo se nic nepřehazuje, staří lidé jsou zvyklí
 * mít dlaždice pořád na svém místě.
 */
object TileOrder {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("dlazdice", Context.MODE_PRIVATE)

    private fun saved(ctx: Context): List<String> =
        prefs(ctx).getString("poradi", null)?.split(",")?.filter { it.isNotEmpty() } ?: emptyList()

    /** ids = výchozí pořadí (jen zapnuté dlaždice). */
    fun order(ctx: Context, ids: List<String>): List<String> = arrange(ids, saved(ctx))

    /** Dlaždici [id] přesunout na místo, kde je teď dlaždice [target]. */
    fun move(ctx: Context, ids: List<String>, id: String, target: String) {
        val now = order(ctx, ids)
        val moved = moveIn(now, id, target)
        // Pamatovat si i vypnuté dlaždice, ať se po zapnutí vrátí na své místo
        val rest = saved(ctx).filter { it !in moved }
        prefs(ctx).edit().putString("poradi", (moved + rest).joinToString(",")).apply()
    }

    fun custom(ctx: Context) = saved(ctx).isNotEmpty()
    fun reset(ctx: Context) = prefs(ctx).edit().remove("poradi").apply()

    /** Uložené pořadí; dlaždice, které v něm nejsou (nově zapnuté), na své výchozí místo, jinak na konec. */
    fun arrange(ids: List<String>, saved: List<String>): List<String> {
        if (saved.isEmpty()) return ids
        val known = saved.filter { it in ids }
        return known + ids.filter { it !in saved }
    }

    fun moveIn(list: List<String>, id: String, target: String): List<String> {
        if (id == target || id !in list || target !in list) return list
        val out = list.toMutableList()
        out.remove(id)
        // Posun dolů: za cíl; posun nahoru: před cíl (dlaždice skončí přesně tam, kde byl cíl)
        val t = out.indexOf(target) + if (list.indexOf(id) < list.indexOf(target)) 1 else 0
        out.add(t, id)
        return out
    }
}
