package com.openair.ide.bridge

import java.awt.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BridgeProtocolTest {
    @Test
    fun `decodes ready ping and openSession messages`() {
        assertEquals(WebToHostMessage.Ready, BridgeProtocol.decodeWebMessage("""{"type":"ready"}"""))

        val ping = BridgeProtocol.decodeWebMessage("""{"type":"ping","id":"req-1"}""")
        assertEquals(WebToHostMessage.Ping("req-1"), ping)

        val open = BridgeProtocol.decodeWebMessage(
            """{"type":"openSession","taskId":"t-1","title":"Fix build","provider":"codex-acp"}""",
        )
        assertEquals(WebToHostMessage.OpenSession("t-1", "Fix build", "codex-acp"), open)
    }

    @Test
    fun `encodes response and theme tokens`() {
        val resp = BridgeProtocol.encodeResponse("req-2", ok = true, result = mapOf("pong" to true))
        assertTrue(resp.contains(""""type":"response""""))
        assertTrue(resp.contains(""""id":"req-2""""))
        assertTrue(resp.contains(""""ok":true"""))
        assertTrue(resp.contains(""""pong":true"""))

        assertEquals("#0a1b2c", ThemeTokens.colorToHex(Color(0x0A, 0x1B, 0x2C)))
    }

    @Test
    fun `resolves safe local resource paths and mime types`() {
        assertEquals("webview/index.html", LocalResourceSchemeHandler.resolveResourcePath("http://openair.local/"))
        assertEquals(
            "webview/assets/index.js",
            LocalResourceSchemeHandler.resolveResourcePath("http://openair.local/assets/index.js"),
        )
        assertNull(LocalResourceSchemeHandler.resolveResourcePath("http://openair.local/../secret"))
        assertEquals("application/javascript", LocalResourceSchemeHandler.mimeTypeFor("webview/assets/index.js"))
        assertEquals("text/css", LocalResourceSchemeHandler.mimeTypeFor("webview/assets/app.css"))
    }
}
