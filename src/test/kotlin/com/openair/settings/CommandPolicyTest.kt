package com.openair.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CommandPolicyTest {
    @Test
    fun `matches exact commands, extra args, and wildcards`() {
        assertTrue(CommandPolicy.matchesPattern("cmake --build", "cmake --build"))
        assertTrue(CommandPolicy.matchesPattern("cmake --build build --target all", "cmake --build"))
        assertFalse(CommandPolicy.matchesPattern("cmake --build-all", "cmake --build"))
        assertTrue(CommandPolicy.matchesPattern("ctest -R foo_bar", "ctest -R foo?bar"))
        assertTrue(CommandPolicy.matchesPattern("rm -rf /tmp/foo", "rm -rf *"))
        assertFalse(CommandPolicy.matchesPattern("echo hi", "   "))
    }

    @Test
    fun `evaluates blocked precedence over allowed`() {
        val allowed = listOf("git *", "rm *")
        val blocked = listOf("rm -rf *", "git push --force")

        assertEquals(CommandDecision.ALLOW, CommandPolicy.evaluate("git status", allowed, blocked))
        assertEquals(CommandDecision.BLOCK, CommandPolicy.evaluate("rm -rf /tmp/cache", allowed, blocked))
        assertEquals(CommandDecision.BLOCK, CommandPolicy.evaluate("git push --force origin main", allowed, blocked))
        assertEquals(CommandDecision.ASK, CommandPolicy.evaluate("ls -la", allowed, blocked))
        assertEquals(CommandDecision.ASK, CommandPolicy.evaluate("   ", allowed, blocked))
    }

    @Test
    fun `forces ask for shell substitutions, redirections, chaining, and env assignments`() {
        val allowed = listOf("echo *", "cmake --build *")
        val blocked = listOf("rm -rf *")

        assertEquals(CommandDecision.ASK, CommandPolicy.evaluate("echo $(whoami)", allowed, blocked))
        assertEquals(CommandDecision.ASK, CommandPolicy.evaluate("echo `date`", allowed, blocked))
        assertEquals(CommandDecision.ASK, CommandPolicy.evaluate("echo hi > out.txt", allowed, blocked))
        assertEquals(CommandDecision.ASK, CommandPolicy.evaluate("echo hi | cat", allowed, blocked))
        assertEquals(CommandDecision.ASK, CommandPolicy.evaluate("echo hi; ls", allowed, blocked))
        assertEquals(CommandDecision.ASK, CommandPolicy.evaluate("echo hi && ls", allowed, blocked))
        assertEquals(CommandDecision.ASK, CommandPolicy.evaluate("echo hi || ls", allowed, blocked))
        assertEquals(CommandDecision.ASK, CommandPolicy.evaluate("FOO=1 cmake --build build", allowed, blocked))
        assertEquals(CommandDecision.ASK, CommandPolicy.evaluate("echo a\necho b", allowed, blocked))

        // Blocked still wins even with shell metacharacters.
        assertEquals(CommandDecision.BLOCK, CommandPolicy.evaluate("echo hi && rm -rf /", allowed, listOf("*rm -rf*")))
    }
}
