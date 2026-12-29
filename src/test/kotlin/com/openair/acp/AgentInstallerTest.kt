package com.openair.acp

import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentInstallerTest {
    @Test
    fun `maps os and arch to ACP registry platform keys`() {
        assertEquals("darwin-aarch64", AgentInstaller.platformKey("Mac OS X", "aarch64"))
        assertEquals("darwin-x86_64", AgentInstaller.platformKey("Mac OS X", "x86_64"))
        assertEquals("linux-x86_64", AgentInstaller.platformKey("Linux", "amd64"))
        assertEquals("linux-aarch64", AgentInstaller.platformKey("Linux", "arm64"))
        assertEquals("windows-x86_64", AgentInstaller.platformKey("Windows 11", "x86_64"))
        assertNull(AgentInstaller.platformKey("FreeBSD", "riscv64"))
    }

    @Test
    fun `parses binary archive and npx fallback targets from registry json`() {
        val binaryJson = """
            {
              "agents": [
                {
                  "id": "antigravity-acp",
                  "version": "1.5.32",
                  "distribution": {
                    "binary": {
                      "darwin-aarch64": {
                        "archive": "https://example.com/agy-mac.tar.gz",
                        "cmd": "./antigravity",
                        "args": ["acp"]
                      }
                    }
                  }
                }
              ]
            }
        """.trimIndent()
        val bin = AgentInstaller.parseRegistryTarget(binaryJson, "antigravity-acp", "darwin-aarch64")
        assertIs<RegistryTarget.BinaryArchive>(bin)
        assertEquals("1.5.32", bin.version)
        assertEquals("https://example.com/agy-mac.tar.gz", bin.archiveUrl)
        assertEquals("./antigravity", bin.cmd)
        assertEquals(listOf("acp"), bin.args)

        assertNull(AgentInstaller.parseRegistryTarget(binaryJson, "antigravity-acp", "windows-x86_64"))

        val npxJson = """
            {
              "agents": [
                {
                  "id": "antigravity-acp",
                  "version": "1.6.0",
                  "distribution": {
                    "npx": {
                      "package": "@example/antigravity-acp@1.6.0",
                      "args": ["--stdio"]
                    }
                  }
                }
              ]
            }
        """.trimIndent()
        val npx = AgentInstaller.parseRegistryTarget(npxJson, "antigravity-acp", "linux-x86_64")
        assertIs<RegistryTarget.NpxPackage>(npx)
        assertEquals("@example/antigravity-acp@1.6.0", npx.packageSpec)
        assertEquals(listOf("--stdio"), npx.args)
    }

    @Test
    fun `writes and reads managed install manifest only when executable exists`() {
        val tempRoot = Files.createTempDirectory("openair-installer-test")
        try {
            val exe = tempRoot.resolve("claude-acp/bin/claude-agent-acp")
            Files.createDirectories(exe.parent)
            exe.writeText("#!/bin/sh\necho ok\n")
            exe.toFile().setExecutable(true)

            val saved = ManagedInstall(
                executable = exe.toAbsolutePath().normalize().toString(),
                args = listOf("acp"),
                version = "1.0.0",
            )
            AgentInstaller.writeManagedInstall("claude-acp", saved, tempRoot)

            val loaded = AgentInstaller.findManagedInstall("claude-acp", tempRoot)
            assertNotNull(loaded)
            assertEquals(saved, loaded)
            assertTrue(AgentInstaller.isManagedPath(loaded.executable, tempRoot))

            Files.delete(exe)
            assertNull(AgentInstaller.findManagedInstall("claude-acp", tempRoot))
        } finally {
            tempRoot.toFile().deleteRecursively()
        }
    }
}
