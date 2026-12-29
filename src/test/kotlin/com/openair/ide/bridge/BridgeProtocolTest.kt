package com.openair.ide.bridge

import java.awt.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BridgeProtocolTest {
    @Test
    fun `decodes ready createTask sendMessage and openFile messages`() {
        assertEquals(WebToHostMessage.Ready, BridgeProtocol.decodeWebMessage("""{"type":"ready"}"""))

        val create = BridgeProtocol.decodeWebMessage(
            """{"type":"createTask","id":"req-1","providerId":"antigravity-acp","text":"Hello","config":[{"id":"model","value":"pro"}]}""",
        ) as WebToHostMessage.CreateTask
        assertEquals("req-1", create.id)
        assertEquals("antigravity-acp", create.providerId)
        assertEquals("Hello", create.text)
        assertEquals("model", create.config.single().id)
        assertEquals("pro", create.config.single().value)

        val send = BridgeProtocol.decodeWebMessage(
            """{"type":"sendMessage","id":"req-2","taskId":"t-1","text":"Continue"}""",
        )
        assertEquals(WebToHostMessage.SendMessage("req-2", "t-1", "Continue"), send)

        val openFile = BridgeProtocol.decodeWebMessage(
            """{"type":"openFile","path":"src/main.cpp","line":42}""",
        )
        assertEquals(WebToHostMessage.OpenFile("src/main.cpp", 42), openFile)

        val search = BridgeProtocol.decodeWebMessage("""{"type":"searchFiles","id":"s-1","query":"main"}""")
        assertEquals(WebToHostMessage.SearchFiles("s-1", "main"), search)

        val diff = BridgeProtocol.decodeWebMessage("""{"type":"openDiff","taskId":"t-1","path":"src/main.cpp"}""")
        assertEquals(WebToHostMessage.OpenDiff("t-1", "src/main.cpp"), diff)

        val rollback = BridgeProtocol.decodeWebMessage("""{"type":"rollbackFile","id":"r-1","taskId":"t-1","path":"src/main.cpp"}""")
        assertEquals(WebToHostMessage.RollbackFile("r-1", "t-1", "src/main.cpp"), rollback)

        val elicit = BridgeProtocol.decodeWebMessage(
            """{"type":"answerElicitation","taskId":"t-1","elicitationId":9,"action":"accept","values":{"name":"Release"}}""",
        ) as WebToHostMessage.AnswerElicitation
        assertEquals("accept", elicit.action)
        assertEquals("Release", elicit.values["name"])

        val fork = BridgeProtocol.decodeWebMessage("""{"type":"forkTask","id":"f-1","taskId":"t-1","entryIndex":2}""")
        assertEquals(WebToHostMessage.ForkTask("f-1", "t-1", 2), fork)

        val rbEntry = BridgeProtocol.decodeWebMessage("""{"type":"rollbackToEntry","id":"rb-1","taskId":"t-1","entryIndex":0}""")
        assertEquals(WebToHostMessage.RollbackToEntry("rb-1", "t-1", 0), rbEntry)

        val applyWt = BridgeProtocol.decodeWebMessage("""{"type":"applyWorktree","id":"w-1","taskId":"t-1"}""")
        assertEquals(WebToHostMessage.ApplyWorktree("w-1", "t-1"), applyWt)

        assertEquals(
            WebToHostMessage.OpenSettings(null),
            BridgeProtocol.decodeWebMessage("""{"type":"openSettings"}"""),
        )
        assertEquals(
            WebToHostMessage.OpenSettings("agents"),
            BridgeProtocol.decodeWebMessage("""{"type":"openSettings","section":"agents"}"""),
        )

        assertEquals("src/main.cpp" to 10, BridgeProtocol.parseFileTarget("@src/main.cpp#L10-25", null))
        assertEquals("src/main.cpp" to 42, BridgeProtocol.parseFileTarget("src/main.cpp:42", null))
    }

    @Test
    fun `encodes response and theme tokens`() {
        val resp = BridgeProtocol.encodeResponse("req-2", ok = true, result = mapOf("pong" to true))
        assertTrue(resp.contains(""""type":"response""""))
        assertTrue(resp.contains(""""id":"req-2""""))
        assertTrue(resp.contains(""""ok":true"""))
        assertTrue(resp.contains(""""pong":true"""))

        val settingsJson = BridgeProtocol.encodeSettings(
            UiSettings(sendWith = "mod-enter", fitWindowWidth = true, showCost = true),
        )
        assertTrue(settingsJson.contains(""""type":"settings""""))
        assertTrue(settingsJson.contains(""""sendWith":"mod-enter""""))
        assertTrue(settingsJson.contains(""""fitWindowWidth":true"""))
        assertTrue(settingsJson.contains(""""showCost":true"""))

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
