package com.openair.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpServerConfigTest {
    @Test
    fun `parses and round-trips stdio, http, and sse entries`() {
        val raw = """
            {
              "mcpServers": {
                "fs": {
                  "command": "npx",
                  "args": ["-y", "@modelcontextprotocol/server-filesystem", "/my path"],
                  "env": { "DEBUG": "1", "API_TOKEN": "secret-123456" }
                },
                "remote": {
                  "url": "https://example.com/mcp",
                  "headers": { "Authorization": "Bearer abcdefghij" }
                },
                "events": {
                  "type": "sse",
                  "url": "https://example.com/sse"
                }
              }
            }
        """.trimIndent()

        val entries = McpServerConfig.parseEntries(raw, disabledNames = setOf("remote"))
        assertEquals(3, entries.size)

        val fs = entries[0]
        assertEquals(McpTransport.STDIO, fs.transport)
        assertEquals("npx", fs.command)
        assertEquals(listOf("-y", "@modelcontextprotocol/server-filesystem", "/my path"), fs.args)
        assertEquals("1", fs.env["DEBUG"])
        assertTrue(fs.enabled)

        val remote = entries[1]
        assertEquals(McpTransport.HTTP, remote.transport)
        assertEquals("https://example.com/mcp", remote.url)
        assertEquals("Bearer abcdefghij", remote.headers["Authorization"])
        assertEquals(false, remote.enabled)

        val events = entries[2]
        assertEquals(McpTransport.SSE, events.transport)

        val serialized = McpServerConfig.serializeToJson(entries)
        assertNull(OpenAirSettings.validateMcpServersJson(serialized))

        val reparsed = McpServerConfig.parseEntries(serialized, disabledNames = setOf("remote"))
        assertEquals(entries, reparsed)
    }

    @Test
    fun `filters disabled servers in OpenAirSettings parseMcpServers`() {
        val raw = """
            {
              "a": { "command": "srv-a" },
              "b": { "url": "https://example.com/mcp" }
            }
        """.trimIndent()
        val active = OpenAirSettings.parseMcpServers(
            rawJson = raw,
            allowStdio = true,
            allowHttp = true,
            disabledNames = setOf("a"),
        )
        assertEquals(1, active.size())
        assertEquals("b", active[0].asJsonObject.get("name").asString)
    }

    @Test
    fun `round-trips single server json and validates entries`() {
        val entry = McpServerEntry(
            name = "docs",
            transport = McpTransport.HTTP,
            url = "https://docs.example.com/mcp",
            headers = mapOf("X-Test" to "1"),
            enabled = true,
        )
        assertNull(McpServerConfig.validateEntry(entry))
        val singleJson = McpServerConfig.serializeSingleToJson(entry)
        val parsed = McpServerConfig.parseSingleFromJson(singleJson, fallbackName = "docs", enabled = true)
        assertEquals(entry, parsed)

        assertNotNull(McpServerConfig.validateEntry(entry.copy(name = "")))
        assertNotNull(McpServerConfig.validateEntry(entry.copy(url = "ftp://invalid")))
        assertNotNull(McpServerConfig.validateEntry(McpServerEntry(name = "s", transport = McpTransport.STDIO, command = "")))
    }

    @Test
    fun `masks secret values while leaving regular values readable`() {
        assertEquals("1", McpServerConfig.maskSecretValue("DEBUG", "1"))
        assertEquals("http://localhost:8080", McpServerConfig.maskSecretValue("BASE_URL", "http://localhost:8080"))
        assertEquals("••••", McpServerConfig.maskSecretValue("API_KEY", "short"))
        assertEquals("Bear••••", McpServerConfig.maskSecretValue("Authorization", "Bearer super-secret"))
        assertEquals("sk-1••••", McpServerConfig.maskSecretValue("OPENAI_API_KEY", "sk-1234567890"))
    }
}
