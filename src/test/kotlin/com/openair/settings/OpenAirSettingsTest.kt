package com.openair.settings

import com.openair.acp.ProviderRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenAirSettingsTest {
    @Test
    fun `parses quoted and escaped extra arguments`() {
        val args = OpenAirSettings.parseArgs("""--flag "hello world" '--model=opus' path\ with\ space""")
        assertEquals(listOf("--flag", "hello world", "--model=opus", "path with space"), args)
        assertEquals(emptyList(), OpenAirSettings.parseArgs("   "))
    }

    @Test
    fun `parses environment variables from newlines and semicolons`() {
        val env = OpenAirSettings.parseEnv(
            """
            # comment line
            FOO=bar; BAZ="hello;world"
            EMPTY_VAL=
            SINGLE='1 2 3'
            """.trimIndent(),
        )
        assertEquals("bar", env["FOO"])
        assertEquals("hello;world", env["BAZ"])
        assertEquals("", env["EMPTY_VAL"])
        assertEquals("1 2 3", env["SINGLE"])
        assertEquals(4, env.size)
    }

    @Test
    fun `builds effective command preview and unique slug ids`() {
        val preview = ProviderRegistry.effectiveCommandPreview(
            baseCommand = "agy",
            baseArgs = listOf("acp"),
            customExecutable = "/opt/my dir/agy",
            extraArgs = """--profile "team one" --verbose""",
            resolvedExecutable = null,
        )
        assertEquals(""""/opt/my dir/agy" acp --profile "team one" --verbose""", preview)

        val resolvedPreview = ProviderRegistry.effectiveCommandPreview(
            baseCommand = "agy",
            baseArgs = listOf("acp"),
            customExecutable = "",
            extraArgs = "",
            resolvedExecutable = "/usr/local/bin/agy",
        )
        assertEquals("/usr/local/bin/agy acp", resolvedPreview)

        val existing = setOf("my-agent", "my-agent-2")
        assertEquals("my-agent-3", ProviderRegistry.slugifyId("My Agent!", existing))
    }

    @Test
    fun `returns safe default UiSettings without IDE application`() {
        val ui = OpenAirSettings.currentUiSettings()
        assertEquals(OpenAirSettings.SEND_ENTER, ui.sendWith)
        assertEquals(OpenAirSettings.TOOL_CALLS_GROUPED, ui.toolCallsDisplay)
        assertEquals(OpenAirSettings.THINKING_AUTO, ui.thinkingDisplay)
        assertFalse(ui.expandToolOutput)
        assertFalse(ui.fitWindowWidth)
        assertTrue(ui.showContextUsage)
        assertFalse(ui.showCost)
    }

    @Test
    fun `validates OTLP endpoint URLs`() {
        assertNull(OpenAirSettings.validateOtlpEndpoint(""))
        assertNull(OpenAirSettings.validateOtlpEndpoint("   "))
        assertNull(OpenAirSettings.validateOtlpEndpoint("http://127.0.0.1:4318/v1/traces"))
        assertNull(OpenAirSettings.validateOtlpEndpoint("https://otel.example.com/v1/traces"))
        assertNotNull(OpenAirSettings.validateOtlpEndpoint("ftp://otel.example.com/traces"))
        assertNotNull(OpenAirSettings.validateOtlpEndpoint("not a valid url"))
        assertNotNull(OpenAirSettings.validateOtlpEndpoint("http:///missing-host"))
    }

    @Test
    fun `imports acp json from array, map, and single object forms`() {
        val arrayJson = """
            {
              "agents": [
                { "id": "my-acp", "name": "My ACP", "command": "/usr/local/bin/my-acp", "args": ["serve", "--flag"], "env": { "FOO": "bar" } },
                { "id": "claude-acp", "name": "Claude Custom", "command": "claude-alt" }
              ]
            }
        """.trimIndent()
        val fromArray = ProviderRegistry.importAcpJson(arrayJson, setOf("claude-acp"))
        assertEquals(2, fromArray.size)
        assertEquals("my-acp", fromArray[0].id)
        assertEquals("serve --flag", fromArray[0].args)
        assertEquals("FOO=bar", fromArray[0].envText)
        assertEquals("claude-acp-2", fromArray[1].id)

        val mapJson = """
            {
              "custom-one": { "command": "bin-one", "args": "--port 9000" }
            }
        """.trimIndent()
        val fromMap = ProviderRegistry.importAcpJson(mapJson, emptySet())
        assertEquals(1, fromMap.size)
        assertEquals("custom-one", fromMap[0].id)
        assertEquals("bin-one", fromMap[0].command)
        assertEquals("--port 9000", fromMap[0].args)

        val singleJson = """{ "name": "Solo Agent", "command": "solo-acp" }"""
        val fromSingle = ProviderRegistry.importAcpJson(singleJson, emptySet())
        assertEquals(1, fromSingle.size)
        assertEquals("solo-agent", fromSingle[0].id)
    }
}
