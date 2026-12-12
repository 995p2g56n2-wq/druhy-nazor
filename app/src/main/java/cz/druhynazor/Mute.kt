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
 * Ráno v 7:00 se zvuk sám zase zapne, aby babička druhý den nezmeškala připomínku léků,
 * když zapomene, že ztlumila.
 *
 * Výjimka: varování při podvodném hovoru mluví vždy (to je poplach, ne zábava).
 */
object Mute {
    private const val PREFS = "ztlumit"
    private const val KEY_UNTIL = "do"
    const val MORNING_HOUR = 7

    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<java.lang.ref.WeakReference<(Boolean) -> Unit>>()

    /** Je teď aplikace ztlumená? */
    fun on(ctx: Context): Boolean = System.currentTimeMillis() < until(ctx)

    private fun until(ctx: Context): Long =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_UNTIL, 0L)

    fun set(ctx: Context, mute: Boolean) {
        val v = if (mute) nextMorning(System.currentTimeMillis()) else 0L
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_UNTIL, v).apply()
        notifyAll(mute)
    }

    fun toggle(ctx: Context): Boolean { val now = !on(ctx); set(ctx, now); return now }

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
