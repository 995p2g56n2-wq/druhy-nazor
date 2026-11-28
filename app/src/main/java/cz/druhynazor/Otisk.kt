package cz.druhynazor

/**
 * Otisk telefonního čísla pro společný seznam podvodů. Server nezveřejňuje čitelná čísla,
 * jen jejich otisky (GDPR: mezi nahlášenými může být i napodobené číslo nevinného člověka).
 * Telefon spočítá otisk příchozího čísla a porovná ho se seznamem.
 * Stejný výpočet je v server/seznam.py (funkce otisk), musí se měnit spolu.
 */
object Otisk {
    fun cisla(number: String): String {
        val d = java.security.MessageDigest.getInstance("SHA-256").digest(("postarano-cislo-v1:" + number).toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }.take(20)
    }
}
