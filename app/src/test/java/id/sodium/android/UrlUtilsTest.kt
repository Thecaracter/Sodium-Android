package id.sodium.android

import id.sodium.android.webview.UrlUtils
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlUtilsTest {

    private val serviceUrl = "https://web.whatsapp.com"

    @Test
    fun sameHostIsInternal() {
        assertFalse(UrlUtils.isExternalUrl(serviceUrl, "https://web.whatsapp.com/chat"))
    }

    @Test
    fun subdomainIsInternal() {
        assertFalse(UrlUtils.isExternalUrl(serviceUrl, "https://sub.web.whatsapp.com/x"))
    }

    @Test
    fun otherHostIsExternal() {
        assertTrue(UrlUtils.isExternalUrl(serviceUrl, "https://evil.com/x"))
    }

    @Test
    fun suffixTrickIsExternal() {
        // "evilweb.whatsapp.com" does not end with ".web.whatsapp.com",
        // so it is NOT a subdomain of "web.whatsapp.com".
        assertTrue(UrlUtils.isExternalUrl(serviceUrl, "https://evilweb.whatsapp.com/x"))
    }

    @Test
    fun invalidUrlIsExternal() {
        assertTrue(UrlUtils.isExternalUrl(serviceUrl, "not a url"))
    }

    @Test
    fun differentSchemeSameHostIsInternal() {
        assertFalse(UrlUtils.isExternalUrl(serviceUrl, "http://web.whatsapp.com/x"))
    }
}
