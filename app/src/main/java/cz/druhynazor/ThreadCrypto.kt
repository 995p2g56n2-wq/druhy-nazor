package cz.druhynazor

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Šifrování společného vlákna rodiny (Mezi námi), stejné jako na stránce Jsme tu:
 * AES-GCM, klíč 32 bajtů, „iv.šifra“ v base64url, přidaná data = číslo schránky.
 */
object ThreadCrypto {
    private val dec = Base64.getUrlDecoder()
    private val enc = Base64.getUrlEncoder().withoutPadding()

    fun decrypt(key: String, aad: String, sifra: String): String? = try {
        val parts = sifra.split(".")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(dec.decode(key), "AES"), GCMParameterSpec(128, dec.decode(parts[0])))
        c.updateAAD(aad.toByteArray(Charsets.UTF_8))
        String(c.doFinal(dec.decode(parts[1])), Charsets.UTF_8)
    } catch (e: Exception) { null }

    fun encrypt(key: String, aad: String, plain: String): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(dec.decode(key), "AES"), GCMParameterSpec(128, iv))
        c.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return enc.encodeToString(iv) + "." + enc.encodeToString(c.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }
}
