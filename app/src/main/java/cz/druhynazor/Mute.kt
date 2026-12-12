package cz.druhynazor

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.Calendar

/**
 * Tlačítko „Ztlumit“ (přání Staňi 12. 12.): babička si večer v posteli hraje vedle spícího dědy
 * a aplikace by mluvila. Jedno ťuknutí ztiší všechno, co aplikace sama pouští: předčítání,
 * hlas v hrách, vzkazy a videa od rodiny, rádio.
 *
 * Platí pro celou aplikaci (na každé obrazovce je stejné tlačítko) a vydrží i po zavření.
 * Ráno v 7:00 se zvuk sám zase zapne u důležitých věcí (zprávy, dopisy, léky, Jsem v pořádku,
 * Pomoc, od rodiny), aby babička druhý den nic nezmeškala, když zapomene, že ztlumila.
 * U věcí, kde zvuk potřeba není (hry, rádio, počasí), si aplikace ztlumení pamatuje,
 * dokud babička sama neťukne na Zapnout zvuk (přání Staňi 12. 12.).
 *
 * Výjimka: varování při podvodném hovoru mluví vždy (to je poplach, ne zábava).
 */
object Mute {
    private const val PREFS = "ztlumit"
    private const val KEY_UNTIL = "do"
    private const val KEY_FUN = "zabava"
    const val MORNING_HOUR = 7

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val listeners = mutableListOf<java.lang.ref.WeakReference<(Boolean) -> Unit>>()

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Je teď ztlumeno? [important] = zvuk je důležitý (ráno se zapne sám).
     * Bez udání se řídí obrazovkou: hry, rádio a počasí důležité nejsou ([SeniorActivity.importantSound]).
     */
    fun on(ctx: Context, important: Boolean = (ctx as? SeniorActivity)?.importantSound ?: true): Boolean =
        if (important) System.currentTimeMillis() < prefs(ctx).getLong(KEY_UNTIL, 0L)
        else prefs(ctx).getBoolean(KEY_FUN, false)

    fun set(ctx: Context, mute: Boolean) {
        val v = if (mute) nextMorning(System.currentTimeMillis()) else 0L
        prefs(ctx).edit().putLong(KEY_UNTIL, v).putBoolean(KEY_FUN, mute).apply()
        notifyAll(mute)
    }

    fun toggle(ctx: Context): Boolean { val now = !on(ctx); set(ctx, now); return now }

    /** Ráno: ztlumené jsou už jen hry, rádio a počasí. */
    fun onlyFun(ctx: Context): Boolean = on(ctx, important = false) && !on(ctx, important = true)

    /** Nejbližší 7:00 ráno (když je teď 2 v noci, tak dnešní 7:00). */
    fun nextMorning(now: Long): Long {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        c.set(Calendar.HOUR_OF_DAY, MORNING_HOUR); c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }

    /**
     * Kdo něco přehrává, se přihlásí a dostane vědět hned po ťuknutí na Ztlumit.
     * Drží se jen slabě: zavřená obrazovka se sama odhlásí. Vrácený objekt je potřeba
     * držet v poli (jinak ho Android hned zahodí).
     */
    fun listen(l: (Boolean) -> Unit): (Boolean) -> Unit {
        synchronized(listeners) { listeners.add(java.lang.ref.WeakReference(l)) }
        return l
    }

    private fun notifyAll(mute: Boolean) {
        val now = synchronized(listeners) {
            listeners.removeAll { it.get() == null }
            listeners.mapNotNull { it.get() }
        }
        main.post { now.forEach { try { it(mute) } catch (_: Exception) { } } }
    }
}
