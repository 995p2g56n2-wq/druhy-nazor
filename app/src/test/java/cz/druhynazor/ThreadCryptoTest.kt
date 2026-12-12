package cz.druhynazor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThreadCryptoTest {
    private val key = "AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA"

    @Test fun readsMessageFromJsmeTuPage() {
        // Zašifrováno stejně jako v prohlížeči (WebCrypto AES-GCM, přidaná data = schránka)
        val sifra = "ZGVmZ2hpamtsbW5v.G30Hbqug_RGXPY_83LecU9R9hW8QXngj3QGu9NVMoO6VAaj7W46XN-w"
        assertEquals("{\"t\":\"Ahoj dědo ❤️\"}", ThreadCrypto.decrypt(key, "BOXtest123", sifra))
    }

    @Test fun wrongBoxOrKeyGivesNothing() {
        val sifra = "ZGVmZ2hpamtsbW5v.G30Hbqug_RGXPY_83LecU9R9hW8QXngj3QGu9NVMoO6VAaj7W46XN-w"
        assertNull(ThreadCrypto.decrypt(key, "jinaSchranka", sifra))
        assertNull(ThreadCrypto.decrypt("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", "BOXtest123", sifra))
        assertNull(ThreadCrypto.decrypt(key, "BOXtest123", "nesmysl"))
    }

    @Test fun roundTrip() {
        val s = ThreadCrypto.encrypt(key, "BOX", "{\"t\":\"Mám se dobře\"}")
        assertEquals("{\"t\":\"Mám se dobře\"}", ThreadCrypto.decrypt(key, "BOX", s))
        // Formát, který server přijme: 16 znaků iv, tečka, šifra
        assert(Regex("^[A-Za-z0-9_-]{16}\\.[A-Za-z0-9_-]{20,}$").matches(s))
    }
}
