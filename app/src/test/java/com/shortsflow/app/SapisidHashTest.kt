package com.shortsflow.app

import com.shortsflow.app.data.auth.AuthCookieStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SapisidHashTest {

    @Test
    fun extractsSapisidAndFallbackFromCookieHeader() {
        val cookie = "SID=abc; SAPISID=my_sapisid_value; HSID=xyz"
        assertEquals("my_sapisid_value", AuthCookieStore.extractSapisidFromCookieHeader(cookie))

        val secureOnly = "SOCS=CAI; __Secure-3PAPISID=secure_sapisid_123; PREF=tz=Asia.Tokyo"
        assertEquals("secure_sapisid_123", AuthCookieStore.extractSapisidFromCookieHeader(secureOnly))

        assertNull(AuthCookieStore.extractSapisidFromCookieHeader("SOCS=CAI; PREF=foo"))
        assertNull(AuthCookieStore.extractSapisidFromCookieHeader(""))
    }

    @Test
    fun generatesExpectedSapisidHashFormat() {
        // Known SHA-1 of "1700000000 test_sapisid https://www.youtube.com"
        val header = AuthCookieStore.generateSapisidHash(
            sapisid = "test_sapisid",
            origin = "https://www.youtube.com",
            timestampSeconds = 1700000000L
        )
        assertEquals(true, header.startsWith("SAPISIDHASH 1700000000_"))
        val hashPart = header.substringAfter("_")
        assertEquals(40, hashPart.length)
        assertEquals(true, hashPart.all { it in '0'..'9' || it in 'a'..'f' })
    }
}
