package com.openair.settings

import com.openair.acp.ProviderRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
    fun `builds effective command preview`() {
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
}
