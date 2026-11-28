package co.milcent.gladys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingTest {
    @Test
    fun `the typed address becomes an origin`() {
        assertEquals("http://gladys.lan", Urls.normalizeLocal("http://gladys.lan"))
        assertEquals(Config.DEFAULT_LOCAL, Urls.normalizeLocal("gladys.local"))
        assertEquals("http://gladys.lan", Urls.normalizeLocal("  gladys.lan/ "))
        assertEquals("http://gladys.lan", Urls.normalizeLocal("HTTP://Gladys.LAN:80"))
        assertEquals("http://192.168.1.20:8080", Urls.normalizeLocal("192.168.1.20:8080"))
        assertEquals("https://gladys.home.arpa", Urls.normalizeLocal("https://gladys.home.arpa:443/"))
        assertEquals("http://[fd00::20]", Urls.normalizeLocal("http://[fd00::20]"))
    }

    @Test
    fun `an address that is not an origin is refused`() {
        listOf(
            "",
            "   ",
            "ftp://gladys.lan",
            "http://gladys.lan/dashboard",
            "http://gladys.lan?x=1",
            "http://gladys.lan#top",
            "http://user:pass@gladys.lan",
            "http://gla dys.lan",
            "http://my_gladys.lan",
            "javascript:alert(1)",
        ).forEach { assertNull(it, Urls.normalizeLocal(it)) }
    }

    @Test
    fun `origins are compared without case or default port`() {
        assertEquals("https://plus.gladysassistant.com", Urls.originOf("https://PLUS.gladysassistant.com:443/dashboard?x#y"))
        assertNull(Urls.originOf("intent://scan/#Intent;scheme=zxing;end"))
        assertNull(Urls.originOf("not a url"))
    }

    @Test
    fun `the page is carried over without query nor fragment`() {
        assertEquals("/dashboard/2", Urls.pageOf("http://gladys.lan/dashboard/2?token=x#y"))
        assertEquals("/", Urls.pageOf("https://plus.gladysassistant.com"))
        assertEquals("/", Urls.pageOf(null))
        assertEquals("/", Urls.pageOf("http://gladys.lan//evil.example"))
    }

    @Test
    fun `home wins when it answers, Gladys Plus otherwise`() {
        val both = Config("http://gladys.lan", hasPlus = true)
        assertEquals(Target.LOCAL, both.decide(localAnswers = true))
        assertEquals(Target.PLUS, both.decide(localAnswers = false))

        val homeOnly = Config("http://gladys.lan", hasPlus = false)
        assertEquals(Target.LOCAL, homeOnly.decide(localAnswers = true))
        assertEquals(Target.UNREACHABLE, homeOnly.decide(localAnswers = false))

        val plusOnly = Config(null, hasPlus = true)
        assertEquals(Target.PLUS, plusOnly.decide(localAnswers = true))
    }

    @Test
    fun `a configuration without home nor Gladys Plus is not usable`() {
        assertFalse(Config(null, hasPlus = false).usable)
        assertTrue(Config(null, hasPlus = true).usable)
        assertNull(Config(null, hasPlus = true).originOf(Target.UNREACHABLE))
        assertEquals(Config.PLUS_ORIGIN, Config(null, hasPlus = true).originOf(Target.PLUS))
    }

    @Test
    fun `only the ping of Gladys is taken for Gladys`() {
        assertTrue(isPingAnswer("{\"status\":200}"))
        assertTrue(isPingAnswer("{ \"status\" : 200 }"))
        assertFalse(isPingAnswer("<html>Router login</html>"))
        assertFalse(isPingAnswer("{\"status\":2000}".replace("2000", "500")))
    }

    @Test
    fun `retries slow down up to thirty seconds`() {
        assertEquals(2_000L, Timing.retryDelay(1))
        assertEquals(4_000L, Timing.retryDelay(2))
        assertEquals(16_000L, Timing.retryDelay(4))
        assertEquals(30_000L, Timing.retryDelay(5))
        assertEquals(30_000L, Timing.retryDelay(50))
        assertEquals(2_000L, Timing.retryDelay(0))
    }

    @Test
    fun `login and sign up pages are told apart from Gladys itself`() {
        assertTrue(Urls.isAuthPage("http://gladys.local/login"))
        assertTrue(Urls.isAuthPage("https://plus.gladysassistant.com/login/"))
        assertTrue(Urls.isAuthPage("https://plus.gladysassistant.com/signup/create-account-local?x=1"))
        assertTrue(Urls.isAuthPage("http://gladys.local/reset-password#token"))
        assertFalse(Urls.isAuthPage("http://gladys.local/dashboard"))
        assertFalse(Urls.isAuthPage("http://gladys.local/loginx"))
        assertFalse(Urls.isAuthPage("http://gladys.local/"))
        assertFalse(Urls.isAuthPage(null))
    }

    @Test
    fun `back never lands on the root nor on a login page`() {
        assertTrue(Urls.isEntryPage("http://gladys.local/"))
        assertTrue(Urls.isEntryPage("https://plus.gladysassistant.com"))
        assertTrue(Urls.isEntryPage("http://gladys.local/login"))
        assertFalse(Urls.isEntryPage("http://gladys.local/dashboard/2"))
    }

    @Test
    fun `Gladys Plus is offered once, right after logging in at home`() {
        val both = Config("http://gladys.local", hasPlus = true)
        assertTrue(both.shouldPairPlus(Target.LOCAL, plusSession = false, pairingDone = false))
        assertFalse(both.shouldPairPlus(Target.LOCAL, plusSession = true, pairingDone = false))
        assertFalse(both.shouldPairPlus(Target.LOCAL, plusSession = false, pairingDone = true))
        assertFalse(both.shouldPairPlus(Target.PLUS, plusSession = false, pairingDone = false))
        assertFalse(Config("http://gladys.local", hasPlus = false).shouldPairPlus(Target.LOCAL, false, false))
        assertFalse(Config(null, hasPlus = true).shouldPairPlus(Target.LOCAL, false, false))
    }

    @Test
    fun `the login page is told apart from the other account pages`() {
        assertTrue(Urls.isLoginPage("http://gladys.lan/login"))
        assertTrue(Urls.isLoginPage("http://gladys.lan/login/?next=x"))
        assertFalse(Urls.isLoginPage("http://gladys.lan/forgot-password"))
        assertFalse(Urls.isLoginPage("http://gladys.lan/dashboard"))
    }
}
