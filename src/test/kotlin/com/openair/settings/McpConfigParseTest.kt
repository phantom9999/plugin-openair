package com.openair.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class McpConfigParseTest {
    @Test
    fun `parses stdio and http mcp servers and respects capabilities`() {
        val raw = """
            {
              "mcpServers": {
                "fs": {
                  "command": "npx",
                  "args": ["-y", "@modelcontextprotocol/server-filesystem", "."],
                  "env": { "DEBUG": "1" }
                },
                "remote": {
                  "url": "https://example.com/mcp",
                  "headers": { "Authorization": "Bearer abc" }
                }
              }
            }
        """.trimIndent()
        assertNull(OpenAirSettings.validateMcpServersJson(raw))

        val both = OpenAirSettings.parseMcpServers(raw, allowStdio = true, allowHttp = true)
        assertEquals(2, both.size())

        val stdioOnly = OpenAirSettings.parseMcpServers(raw, allowStdio = true, allowHttp = false)
        assertEquals(1, stdioOnly.size())
        assertEquals("fs", stdioOnly[0].asJsonObject.get("name").asString)
    }

    @Test
    fun `rejects invalid mcp json`() {
        assertNotNull(OpenAirSettings.validateMcpServersJson("{broken"))
        assertNotNull(OpenAirSettings.validateMcpServersJson("""{"bad":{}}"""))
        assertNull(OpenAirSettings.validateMcpServersJson(""))
    }
}
