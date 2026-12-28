package com.openair.settings

import kotlin.test.Test
import kotlin.test.assertEquals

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
}
