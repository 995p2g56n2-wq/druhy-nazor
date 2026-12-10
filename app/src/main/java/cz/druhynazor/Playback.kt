package cz.druhynazor

/**
 * Právě hraje hlasový vzkaz nebo video od rodiny. Připomínky (Léky, Jsem v pořádku) do toho
 * nemluví: počkají a ozvou se za 5 minut znovu (přání Staňi 10. 12.: „ať do toho nekecají“).
 * Platí jen do odhadnutého konce přehrávání, takže se nikdy nezasekne napořád.
 */
object Playback {
    @Volatile private var until = 0L

    /** Hraje (nebo za chvilku začne hrát) ještě asi [ms] milisekund. */
    fun playing(ms: Long) { until = System.currentTimeMillis() + ms.coerceIn(0L, 30 * 60_000L) }

    fun stopped() { until = 0L }

    fun busy(): Boolean = System.currentTimeMillis() < until
}
