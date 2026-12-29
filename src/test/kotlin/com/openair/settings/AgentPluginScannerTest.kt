package com.openair.settings

import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentPluginScannerTest {
    @Test
    fun `scans claude codex and gemini bundles with capabilities and approval flags`() {
        val tempRoot = Files.createTempDirectory("openair-plugins-test")
        try {
            val home = tempRoot.resolve("home")
            val project = tempRoot.resolve("project")

            // Claude plugin under cache/<marketplace>/<plugin> with hooks + mcp + skill + rule
            val claudePlugin = home.resolve(".claude/plugins/cache/mkt/review-kit").createDirectories()
            claudePlugin.resolve(".claude-plugin").createDirectories()
            claudePlugin.resolve(".claude-plugin/plugin.json").writeText(
                """
                {
                  "name": "review-kit",
                  "displayName": "Review Kit",
                  "version": "1.2.0",
                  "description": "Code review helpers"
                }
                """.trimIndent(),
            )
            claudePlugin.resolve("skills/review").createDirectories()
            claudePlugin.resolve("skills/review/SKILL.md").writeText("# review")
            claudePlugin.resolve("hooks").createDirectories()
            claudePlugin.resolve("hooks/pre-commit.sh").writeText("#!/bin/sh")
            claudePlugin.resolve("mcp.json").writeText("""{"mcpServers":{"linter":{"command":"lint-mcp"}}}""")
            claudePlugin.resolve("AGENTS.md").writeText("# rules")

            // Codex workspace plugin with only a skill (no approval required)
            val codexPlugin = project.resolve(".codex/plugins/helper-skill").createDirectories()
            codexPlugin.resolve("plugin.json").writeText("""{"name":"helper-skill","version":"0.3.0"}""")
            codexPlugin.resolve("SKILL.md").writeText("# helper")

            // Gemini extension
            val geminiPlugin = home.resolve(".gemini/extensions/ext-one").createDirectories()
            geminiPlugin.resolve("gemini-extension.json").writeText(
                """{"name":"ext-one","description":"Gemini extension","mcpServers":{"g":{"url":"https://example.com/mcp"}}}""",
            )

            val roots = AgentPluginScanner.defaultRoots(home, project)
            val found = AgentPluginScanner.scanRoots(roots)
            assertEquals(3, found.size)

            val review = found.first { it.displayName == "Review Kit" }
            assertEquals(AgentPluginScanner.HARNESS_CLAUDE, review.harness)
            assertEquals(AgentPluginScanner.SCOPE_USER, review.scope)
            assertEquals("1.2.0", review.version)
            assertEquals(1, review.skillCount)
            assertEquals(1, review.mcpCount)
            assertEquals(1, review.ruleCount)
            assertEquals(1, review.hookCount)
            assertTrue(review.requiresApproval)

            val helper = found.first { it.displayName == "helper-skill" }
            assertEquals(AgentPluginScanner.HARNESS_CODEX, helper.harness)
            assertEquals(AgentPluginScanner.SCOPE_WORKSPACE, helper.scope)
            assertEquals(1, helper.skillCount)
            assertFalse(helper.requiresApproval)

            val gem = found.first { it.displayName == "ext-one" }
            assertEquals(AgentPluginScanner.HARNESS_GEMINI, gem.harness)
            assertEquals(1, gem.mcpCount)
            assertTrue(gem.requiresApproval)
        } finally {
            tempRoot.toFile().deleteRecursively()
        }
    }

    @Test
    fun `discovers native 3-level caches, config enabled flags, author, readme, and subagents`() {
        val tempRoot = Files.createTempDirectory("openair-plugins-native-test")
        try {
            val home = tempRoot.resolve("home")
            val project = tempRoot.resolve("project")

            // Claude installed plugin + settings.json
            val claudePlugDir = home.resolve(".claude/plugins/cache/claude-plugins-official/claude-code-setup/1.0.1")
                .createDirectories()
            claudePlugDir.resolve(".claude-plugin").createDirectories()
            claudePlugDir.resolve(".claude-plugin/plugin.json").writeText(
                """
                {
                  "name": "claude-code-setup",
                  "version": "1.0.1",
                  "description": "Analyze codebases",
                  "author": { "name": "Anthropic" }
                }
                """.trimIndent(),
            )
            claudePlugDir.resolve("README.md").writeText("# Setup")
            claudePlugDir.resolve("skills/s1").createDirectories()
            claudePlugDir.resolve("skills/s1/SKILL.md").writeText("# s1")
            claudePlugDir.resolve("agents").createDirectories()
            claudePlugDir.resolve("agents/helper.md").writeText("# agent")

            home.resolve(".claude/plugins").createDirectories()
            home.resolve(".claude/plugins/installed_plugins.json").writeText(
                """
                {
                  "plugins": {
                    "claude-code-setup@claude-plugins-official": [
                      { "installPath": "${claudePlugDir.toString().replace("\\", "\\\\")}", "scope": "user" }
                    ]
                  }
                }
                """.trimIndent(),
            )
            home.resolve(".claude/settings.json").writeText(
                """{ "enabledPlugins": { "claude-code-setup@claude-plugins-official": false } }""",
            )

            // Codex 3-level versioned cache with config.toml state
            val codexOld = home.resolve(".codex/plugins/cache/openai/browser/1.0.0").createDirectories()
            codexOld.resolve(".codex-plugin").createDirectories()
            codexOld.resolve(".codex-plugin/plugin.json").writeText("""{"name":"browser","version":"1.0.0"}""")

            val codexNew = home.resolve(".codex/plugins/cache/openai/browser/2.0.0").createDirectories()
            codexNew.resolve(".codex-plugin").createDirectories()
            codexNew.resolve(".codex-plugin/plugin.json").writeText("""{"name":"browser","version":"2.0.0"}""")
            codexNew.resolve("hooks").createDirectories()
            codexNew.resolve("hooks/pre.sh").writeText("#!/bin/sh")

            home.resolve(".codex").createDirectories()
            home.resolve(".codex/config.toml").writeText(
                """
                [plugins."browser@openai"]
                enabled = true
                """.trimIndent(),
            )

            val found = AgentPluginScanner.discoverInstalled(home, project)
            assertEquals(2, found.size)

            val claude = found.first { it.harness == AgentPluginScanner.HARNESS_CLAUDE }
            assertEquals("claude-code-setup", claude.displayName)
            assertEquals("claude-plugins-official", claude.marketplace)
            assertEquals(".claude-plugin", claude.format)
            assertEquals("Anthropic", claude.author)
            assertEquals(1, claude.skillCount)
            assertEquals(1, claude.subagentCount)
            assertEquals(false, claude.defaultEnabled)
            assertTrue(claude.readmePath?.endsWith("README.md") == true)
            assertTrue(claude.manifestPath?.endsWith("plugin.json") == true)

            val codex = found.first { it.harness == AgentPluginScanner.HARNESS_CODEX }
            assertEquals("2.0.0", codex.version)
            assertEquals(".codex-plugin", codex.format)
            assertEquals(1, codex.hookCount)
            assertTrue(codex.requiresApproval)
            assertTrue(codex.defaultEnabled)
        } finally {
            tempRoot.toFile().deleteRecursively()
        }
    }

    @Test
    fun `discovers marketplaces and parses local marketplace json candidates`() {
        val tempRoot = Files.createTempDirectory("openair-marketplaces-test")
        try {
            val home = tempRoot.resolve("home")
            val mktDir = home.resolve(".claude/plugins/marketplaces/official").createDirectories()
            mktDir.resolve(".claude-plugin").createDirectories()
            mktDir.resolve("plugins/my-local").createDirectories()
            mktDir.resolve(".claude-plugin/marketplace.json").writeText(
                """
                {
                  "name": "claude-plugins-official",
                  "metadata": { "pluginRoot": "plugins" },
                  "plugins": [
                    {
                      "name": "my-local",
                      "description": "Local plugin",
                      "source": "./my-local"
                    },
                    {
                      "name": "api-sec",
                      "description": "API security",
                      "source": { "source": "github", "repo": "Acme/sec-plugins", "ref": "v1.5.5", "path": "plugins/api-sec" }
                    }
                  ]
                }
                """.trimIndent(),
            )
            home.resolve(".claude/plugins/known_marketplaces.json").writeText(
                """
                {
                  "claude-plugins-official": {
                    "source": { "repo": "anthropics/claude-plugins-official" },
                    "installLocation": "${mktDir.toString().replace("\\", "\\\\")}"
                  }
                }
                """.trimIndent(),
            )

            val markets = AgentPluginScanner.discoverMarketplaces(home, null, emptyList())
            assertEquals(1, markets.size)
            assertEquals("claude-plugins-official", markets[0].name)

            val candidates = AgentPluginScanner.loadMarketplaceCandidates(markets[0])
            assertEquals(2, candidates.size)

            val apiSec = candidates.first { it.name == "api-sec" }
            assertEquals("Acme/sec-plugins#v1.5.5", apiSec.repoLabel)
            assertEquals("plugins/api-sec", apiSec.subpath)

            val local = candidates.first { it.name == "my-local" }
            assertEquals("plugins/my-local", local.subpath)
            assertTrue(local.localPluginDir != null)
        } finally {
            tempRoot.toFile().deleteRecursively()
        }
    }
}
