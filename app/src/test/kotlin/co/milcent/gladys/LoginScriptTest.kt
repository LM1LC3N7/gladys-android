package co.milcent.gladys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginScriptTest {
    @Test
    fun `credentials become inert string literals`() {
        assertEquals("\"me@home.fr\"", LoginScript.jsString("me@home.fr"))
        assertEquals("\"a\\\"b\\\\c\"", LoginScript.jsString("a\"b\\c"))
        assertEquals("\"\\u000a\\u2028\\u003c/script\\u003e\"", LoginScript.jsString("\n\u2028</script>"))
        assertEquals("\"pàss wörd'\"", LoginScript.jsString("pàss wörd'"))
    }

    @Test
    fun `the script carries the values only as literals`() {
        val script = LoginScript.fill("x\");alert(1);//", "p")
        assertTrue(script.contains("(\"x\\\");alert(1);//\", \"p\")"))
        assertFalse(script.contains("(\"x\");alert"))
    }
}
