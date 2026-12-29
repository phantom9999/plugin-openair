package com.openair.settings

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.openair.acp.ShellEnvResolver
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.concurrent.TimeUnit

data class DiscoveredAgentPlugin(
    val id: String,
    val name: String = "",
    val displayName: String,
    val version: String?,
    val description: String,
    val author: String? = null,
    val marketplace: String? = null,
    val format: String = "plugin.json",
    val harness: String,
    val scope: String,
    val rootPath: String,
    val manifestPath: String? = null,
    val readmePath: String? = null,
    val skillCount: Int,
    val mcpCount: Int,
    val ruleCount: Int,
    val hookCount: Int,
    val subagentCount: Int = 0,
    val defaultEnabled: Boolean = true,
) {
    val requiresApproval: Boolean get() = hookCount > 0 || mcpCount > 0

    fun capabilitySummary(): String {
        val parts = mutableListOf<String>()
        if (skillCount > 0) parts.add("$skillCount 项技能")
        if (mcpCount > 0) parts.add("$mcpCount 个 MCP")
        if (ruleCount > 0) parts.add("$ruleCount 条规则")
        if (hookCount > 0) parts.add("$hookCount 个钩子")
        if (subagentCount > 0) parts.add("$subagentCount 个子智能体")
        return parts.joinToString(" · ")
    }

    fun listSubtitle(): String {
        val cap = capabilitySummary()
        return if (cap.isNotEmpty()) cap else description
    }
}

data class PluginScanRoot(
    val harness: String,
    val scope: String,
    val dir: Path,
)

data class DiscoveredMarketplace(
    val id: String,
    val name: String,
    val source: String,
    val localDir: Path?,
    val repoHint: String?,
    val discovered: Boolean,
) {
    override fun toString(): String = name
}

data class MarketplaceCandidate(
    val name: String,
    val displayName: String,
    val description: String,
    val version: String?,
    val marketplaceName: String,
    val repoLabel: String,
    val subpath: String,
    val localPluginDir: Path?,
)

/**
 * Pure Kotlin scanner for native agent plugin bundles and marketplaces across
 * Claude Code, Codex, and AGY / Gemini CLI.
 */
object AgentPluginScanner {
    const val HARNESS_CLAUDE = "Claude Code"
    const val HARNESS_CODEX = "Codex"
    const val HARNESS_GEMINI = "AGY / Gemini CLI"

    const val SCOPE_USER = "用户"
    const val SCOPE_WORKSPACE = "工作区"

    private val manifestCandidates = listOf(
        "plugin.json" to "plugin.json",
        ".openidea/plugin.json" to ".openidea/plugin.json",
        ".claude-plugin/plugin.json" to ".claude-plugin",
        ".codex-plugin/plugin.json" to ".codex-plugin",
        ".plugin/plugin.json" to ".plugin",
        "gemini-extension.json" to "gemini-extension",
    )

    private val marketplaceManifestCandidates = listOf(
        ".claude-plugin/marketplace.json",
        ".agents/plugins/marketplace.json",
        ".plugin/marketplace.json",
        ".github/plugin/marketplace.json",
        "marketplace.json",
    )

    private val markerFiles = manifestCandidates.map { it.first } + listOf(
        ".mcp.json",
        "mcp.json",
        "SKILL.md",
    )

    private val markerDirs = listOf("skills", "hooks", "rules", "agents")

    private val githubSlugRegex = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")

    fun defaultRoots(userHome: Path, projectRoot: Path?): List<PluginScanRoot> = buildList {
        add(PluginScanRoot(HARNESS_CLAUDE, SCOPE_USER, userHome.resolve(".claude/plugins/cache")))
        add(PluginScanRoot(HARNESS_CLAUDE, SCOPE_USER, userHome.resolve(".claude/plugins")))
        add(PluginScanRoot(HARNESS_CODEX, SCOPE_USER, userHome.resolve(".codex/plugins/cache")))
        add(PluginScanRoot(HARNESS_CODEX, SCOPE_USER, userHome.resolve(".codex/plugins")))
        add(PluginScanRoot(HARNESS_GEMINI, SCOPE_USER, userHome.resolve(".gemini/extensions")))
        if (projectRoot != null) {
            add(PluginScanRoot(HARNESS_CLAUDE, SCOPE_WORKSPACE, projectRoot.resolve(".claude/plugins")))
            add(PluginScanRoot(HARNESS_CODEX, SCOPE_WORKSPACE, projectRoot.resolve(".codex/plugins")))
            add(PluginScanRoot(HARNESS_GEMINI, SCOPE_WORKSPACE, projectRoot.resolve(".gemini/extensions")))
        }
    }

    /**
     * Legacy / simple root scan (handles 1-level and 2-level bundles).
     */
    fun scanRoots(roots: List<PluginScanRoot>): List<DiscoveredAgentPlugin> {
        val seenPaths = mutableSetOf<String>()
        val results = mutableListOf<DiscoveredAgentPlugin>()
        for (root in roots) {
            if (!Files.isDirectory(root.dir)) continue
            val children = listSubdirs(root.dir)
            for (child in children) {
                val childName = child.fileName?.toString()
                if (childName == "cache" || childName == "marketplaces") continue
                if (isPluginBundle(child)) {
                    addPluginIfNew(child, root, marketplace = null, defaultEnabled = true, seenPaths, results)
                } else {
                    for (nested in listSubdirs(child)) {
                        if (isPluginBundle(nested)) {
                            addPluginIfNew(nested, root, marketplace = childName, defaultEnabled = true, seenPaths, results)
                        }
                    }
                }
            }
        }
        return results.sortedWith(compareBy({ it.harness }, { it.displayName.lowercase() }))
    }

    /**
     * Full native plugin discovery matching OpenIDEA's multi-harness rules:
     * - Claude Code: `~/.claude/plugins/installed_plugins.json`, 3-level versioned cache, direct dirs, workspace dirs
     * - Codex: `~/.codex/config.toml` states, 3-level versioned cache (`local` wins), direct dirs, workspace dirs
     * - AGY / Gemini CLI: `~/.gemini/extensions/` and workspace dirs
     */
    fun discoverInstalled(userHome: Path, projectRoot: Path?): List<DiscoveredAgentPlugin> {
        val seenKeys = mutableSetOf<String>()
        val results = mutableListOf<DiscoveredAgentPlugin>()

        fun push(plugin: DiscoveredAgentPlugin) {
            val key = "${plugin.harness}|${plugin.scope}|${plugin.rootPath}"
            if (seenKeys.add(key)) {
                results.add(plugin)
            }
        }

        // 1. Claude Code
        val claudeDir = userHome.resolve(".claude")
        val claudeUserEnabled = readEnabledPluginsMap(claudeDir.resolve("settings.json"))
        val claudeWsEnabled = projectRoot?.let {
            readEnabledPluginsMap(it.resolve(".claude/settings.json"))
        }.orEmpty()
        val registeredClaudePaths = mutableSetOf<String>()
        val registeredClaudeParents = mutableSetOf<String>()

        val installedJson = claudeDir.resolve("plugins/installed_plugins.json")
        if (Files.isRegularFile(installedJson)) {
            val rootObj = readJsonObject(installedJson)
            val pluginsObj = rootObj?.get("plugins")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: rootObj
            if (pluginsObj != null) {
                for ((key, value) in pluginsObj.entrySet()) {
                    val (plugName, mkt) = splitPluginKey(key)
                    val entries = when {
                        value.isJsonArray -> value.asJsonArray.mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }
                        value.isJsonObject -> listOf(value.asJsonObject)
                        else -> emptyList()
                    }
                    for (entry in entries) {
                        val rawPath = (entry.strProp("installPath") ?: entry.strProp("path"))?.trim().orEmpty()
                        if (rawPath.isEmpty()) continue
                        val dir = Path.of(rawPath)
                        if (!Files.isDirectory(dir)) continue
                        val normDir = dir.toAbsolutePath().normalize()
                        registeredClaudePaths.add(normDir.toString())
                        normDir.parent?.let { registeredClaudeParents.add(it.toString()) }

                        val rawScope = entry.strProp("scope")?.lowercase()
                        val isProjectScope = rawScope == "project" || rawScope == "local"
                        val entryProjectPath = entry.strProp("projectPath")?.trim().orEmpty()
                        if (isProjectScope && projectRoot != null && entryProjectPath.isNotEmpty()) {
                            val normEntryProj = runCatching { Path.of(entryProjectPath).toAbsolutePath().normalize() }.getOrNull()
                            val normCurProj = projectRoot.toAbsolutePath().normalize()
                            if (normEntryProj != null && normEntryProj != normCurProj) continue
                        }
                        if (isProjectScope && projectRoot == null) continue

                        val scope = if (isProjectScope) SCOPE_WORKSPACE else SCOPE_USER
                        val enabledMap = if (isProjectScope) claudeWsEnabled else claudeUserEnabled
                        val enabled = lookupPluginBool(enabledMap, plugName, mkt) ?: true
                        push(
                            readPluginBundle(
                                dir = normDir,
                                normalizedPath = normDir.toString(),
                                root = PluginScanRoot(HARNESS_CLAUDE, scope, normDir.parent ?: normDir),
                                marketplace = mkt,
                                defaultEnabled = enabled,
                            ),
                        )
                    }
                }
            }
        }

        // Claude 3-level cache (`cache/<marketplace>/<plugin>/<version>`)
        for ((dir, mkt) in scanVersionedContainer(claudeDir.resolve("plugins/cache"), localWins = false)) {
            val normDir = dir.toAbsolutePath().normalize()
            if (normDir.toString() in registeredClaudePaths) continue
            if (normDir.parent?.toString() in registeredClaudeParents) continue
            val plugFolder = normDir.parent?.fileName?.toString().orEmpty()
            val en = lookupPluginBool(claudeUserEnabled, plugFolder, mkt) ?: true
            push(
                readPluginBundle(
                    dir = normDir,
                    normalizedPath = normDir.toString(),
                    root = PluginScanRoot(HARNESS_CLAUDE, SCOPE_USER, claudeDir.resolve("plugins/cache")),
                    marketplace = mkt,
                    defaultEnabled = en,
                ),
            )
        }

        // Claude direct user plugins (`~/.claude/plugins/<plugin>`)
        for (child in listSubdirs(claudeDir.resolve("plugins"))) {
            val childName = child.fileName?.toString()
            if (childName == "cache" || childName == "marketplaces") continue
            if (isPluginBundle(child)) {
                val normDir = child.toAbsolutePath().normalize()
                val en = lookupPluginBool(claudeUserEnabled, childName.orEmpty(), null) ?: true
                push(
                    readPluginBundle(
                        dir = normDir,
                        normalizedPath = normDir.toString(),
                        root = PluginScanRoot(HARNESS_CLAUDE, SCOPE_USER, claudeDir.resolve("plugins")),
                        marketplace = null,
                        defaultEnabled = en,
                    ),
                )
            }
        }

        // Claude workspace plugins
        if (projectRoot != null) {
            val wsClaude = projectRoot.resolve(".claude/plugins")
            for (child in listSubdirs(wsClaude)) {
                if (isPluginBundle(child)) {
                    val normDir = child.toAbsolutePath().normalize()
                    val en = lookupPluginBool(claudeWsEnabled, child.fileName?.toString().orEmpty(), null) ?: true
                    push(
                        readPluginBundle(
                            dir = normDir,
                            normalizedPath = normDir.toString(),
                            root = PluginScanRoot(HARNESS_CLAUDE, SCOPE_WORKSPACE, wsClaude),
                            marketplace = null,
                            defaultEnabled = en,
                        ),
                    )
                }
            }
        }

        // 2. Codex
        val codexDir = userHome.resolve(".codex")
        val codexEnabledMap = readCodexConfigPluginStates(codexDir.resolve("config.toml"))
        for ((dir, mkt) in scanVersionedContainer(codexDir.resolve("plugins/cache"), localWins = true)) {
            val normDir = dir.toAbsolutePath().normalize()
            val plugFolder = normDir.parent?.fileName?.toString().orEmpty()
            val en = lookupPluginBool(codexEnabledMap, plugFolder, mkt) ?: true
            push(
                readPluginBundle(
                    dir = normDir,
                    normalizedPath = normDir.toString(),
                    root = PluginScanRoot(HARNESS_CODEX, SCOPE_USER, codexDir.resolve("plugins/cache")),
                    marketplace = mkt,
                    defaultEnabled = en,
                ),
            )
        }
        for (child in listSubdirs(codexDir.resolve("plugins"))) {
            val childName = child.fileName?.toString()
            if (childName == "cache" || childName == "marketplaces") continue
            if (isPluginBundle(child)) {
                val normDir = child.toAbsolutePath().normalize()
                val en = lookupPluginBool(codexEnabledMap, childName.orEmpty(), null) ?: true
                push(
                    readPluginBundle(
                        dir = normDir,
                        normalizedPath = normDir.toString(),
                        root = PluginScanRoot(HARNESS_CODEX, SCOPE_USER, codexDir.resolve("plugins")),
                        marketplace = null,
                        defaultEnabled = en,
                    ),
                )
            }
        }
        if (projectRoot != null) {
            val wsCodex = projectRoot.resolve(".codex/plugins")
            for (child in listSubdirs(wsCodex)) {
                if (isPluginBundle(child)) {
                    val normDir = child.toAbsolutePath().normalize()
                    push(
                        readPluginBundle(
                            dir = normDir,
                            normalizedPath = normDir.toString(),
                            root = PluginScanRoot(HARNESS_CODEX, SCOPE_WORKSPACE, wsCodex),
                            marketplace = null,
                            defaultEnabled = true,
                        ),
                    )
                }
            }
        }

        // 3. AGY / Gemini CLI
        val geminiRoots = buildList {
            add(PluginScanRoot(HARNESS_GEMINI, SCOPE_USER, userHome.resolve(".gemini/extensions")))
            if (projectRoot != null) {
                add(PluginScanRoot(HARNESS_GEMINI, SCOPE_WORKSPACE, projectRoot.resolve(".gemini/extensions")))
            }
        }
        for (root in geminiRoots) {
            for (child in listSubdirs(root.dir)) {
                if (isPluginBundle(child)) {
                    val normDir = child.toAbsolutePath().normalize()
                    push(
                        readPluginBundle(
                            dir = normDir,
                            normalizedPath = normDir.toString(),
                            root = root,
                            marketplace = null,
                            defaultEnabled = true,
                        ),
                    )
                }
            }
        }

        return results.sortedWith(compareBy({ harnessOrder(it.harness) }, { it.scope }, { it.displayName.lowercase() }))
    }

    fun discoverMarketplaces(
        userHome: Path,
        projectRoot: Path?,
        configuredSources: List<String>,
    ): List<DiscoveredMarketplace> {
        val seenIds = mutableSetOf<String>()
        val out = mutableListOf<DiscoveredMarketplace>()

        fun add(
            name: String,
            source: String,
            localDir: Path?,
            repoHint: String?,
            discovered: Boolean,
        ) {
            val trimmedSource = source.trim()
            val id = name.trim().ifEmpty { trimmedSource }
            if (id.isEmpty() || !seenIds.add(id.lowercase())) return
            out.add(
                DiscoveredMarketplace(
                    id = id,
                    name = id,
                    source = trimmedSource.ifEmpty { localDir?.toString().orEmpty() },
                    localDir = localDir?.takeIf { Files.isDirectory(it) },
                    repoHint = repoHint?.takeIf { it.isNotBlank() },
                    discovered = discovered,
                ),
            )
        }

        // Claude's known_marketplaces.json
        val knownFile = userHome.resolve(".claude/plugins/known_marketplaces.json")
        if (Files.isRegularFile(knownFile)) {
            val map = readJsonObject(knownFile)
            if (map != null) {
                for ((mktName, el) in map.entrySet()) {
                    val obj = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: continue
                    val repo = obj.get("source")?.takeIf(JsonElement::isJsonObject)?.asJsonObject?.strProp("repo")
                    val installLoc = obj.strProp("installLocation")?.takeIf { it.isNotBlank() }?.let { Path.of(it) }
                    add(
                        name = mktName,
                        source = repo ?: installLoc?.toString().orEmpty(),
                        localDir = installLoc,
                        repoHint = repo,
                        discovered = true,
                    )
                }
            }
        }

        // Local clones under ~/.claude/plugins/marketplaces/*
        val localMarketRoot = userHome.resolve(".claude/plugins/marketplaces")
        for (dir in listSubdirs(localMarketRoot)) {
            if (findMarketplaceManifest(dir) != null) {
                val manifest = readJsonObject(findMarketplaceManifest(dir)!!)
                val name = manifest?.strProp("name")?.takeIf { it.isNotBlank() } ?: dir.fileName.toString()
                add(name = name, source = dir.toString(), localDir = dir, repoHint = null, discovered = true)
            }
        }

        // Project-local marketplaces
        if (projectRoot != null) {
            for (rel in listOf(".agents/plugins/marketplace.json", ".claude-plugin/marketplace.json")) {
                val file = projectRoot.resolve(rel)
                if (Files.isRegularFile(file)) {
                    val manifest = readJsonObject(file)
                    val rootDir = manifestRootDir(file)
                    val name = manifest?.strProp("name")?.takeIf { it.isNotBlank() } ?: rootDir.fileName.toString()
                    add(name = name, source = rootDir.toString(), localDir = rootDir, repoHint = null, discovered = true)
                }
            }
        }

        // User-configured sources
        for (raw in configuredSources) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val asPath = runCatching { Path.of(ShellEnvResolver.expandHome(trimmed)) }.getOrNull()
            val localDir = when {
                asPath != null && Files.isDirectory(asPath) -> asPath
                asPath != null && Files.isRegularFile(asPath) -> manifestRootDir(asPath)
                else -> null
            }
            val label = when {
                localDir != null -> localDir.fileName?.toString().orEmpty().ifEmpty { trimmed }
                githubSlugRegex.matches(trimmed) -> trimmed.substringAfterLast('/')
                else -> trimmed.removeSuffix("/").substringAfterLast('/').ifEmpty { trimmed }
            }
            add(
                name = label,
                source = trimmed,
                localDir = localDir,
                repoHint = if (githubSlugRegex.matches(trimmed)) trimmed else null,
                discovered = false,
            )
        }

        return out.sortedBy { it.name.lowercase() }
    }

    fun loadMarketplaceCandidates(marketplace: DiscoveredMarketplace): List<MarketplaceCandidate> {
        val localDir = marketplace.localDir
        if (localDir != null && Files.isDirectory(localDir)) {
            val manifestFile = findMarketplaceManifest(localDir)
                ?: throw IllegalStateException("未在 ${localDir} 中找到 marketplace.json。")
            val text = Files.readString(manifestFile)
            return parseMarketplaceJson(
                rawJson = text,
                marketplaceName = marketplace.name,
                defaultRepoLabel = marketplace.repoHint ?: marketplace.source,
                localRootDir = localDir,
            )
        }

        val repoSlug = marketplace.repoHint ?: marketplace.source.takeIf { githubSlugRegex.matches(it) }
        if (repoSlug != null) {
            val client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(15))
                .build()
            val candidateUrls = listOf(
                "https://raw.githubusercontent.com/$repoSlug/main/.claude-plugin/marketplace.json",
                "https://raw.githubusercontent.com/$repoSlug/main/marketplace.json",
                "https://raw.githubusercontent.com/$repoSlug/master/.claude-plugin/marketplace.json",
            )
            for (url in candidateUrls) {
                val req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .GET()
                    .build()
                val resp = runCatching { client.send(req, HttpResponse.BodyHandlers.ofString()) }.getOrNull() ?: continue
                if (resp.statusCode() in 200..299 && resp.body().isNotBlank()) {
                    return parseMarketplaceJson(
                        rawJson = resp.body(),
                        marketplaceName = marketplace.name,
                        defaultRepoLabel = repoSlug,
                        localRootDir = null,
                    )
                }
            }
            throw IllegalStateException("无法从 GitHub 仓库 $repoSlug 获取 marketplace.json。")
        }

        throw IllegalStateException("不支持的插件市场来源：${marketplace.source}")
    }

    fun parseMarketplaceJson(
        rawJson: String,
        marketplaceName: String,
        defaultRepoLabel: String,
        localRootDir: Path?,
    ): List<MarketplaceCandidate> {
        val root = JsonParser.parseString(rawJson).asJsonObject
        val resolvedMktName = root.strProp("name")?.takeIf { it.isNotBlank() } ?: marketplaceName
        val pluginRootPrefix = root.get("metadata")?.takeIf(JsonElement::isJsonObject)?.asJsonObject
            ?.strProp("pluginRoot")
            ?.trim()
            ?.removePrefix("./")
            ?.trim('/')
            .orEmpty()
        val arr = root.get("plugins")?.takeIf(JsonElement::isJsonArray)?.asJsonArray ?: return emptyList()

        val out = mutableListOf<MarketplaceCandidate>()
        for (item in arr) {
            val obj = item.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: continue
            val rawName = obj.strProp("name")?.trim().orEmpty()
            if (rawName.isEmpty()) continue
            val displayName = obj.strProp("displayName")?.takeIf { it.isNotBlank() }
                ?: obj.get("interface")?.takeIf(JsonElement::isJsonObject)?.asJsonObject?.strProp("displayName")?.takeIf { it.isNotBlank() }
                ?: rawName
            val description = obj.strProp("description").orEmpty().trim()
            val version = obj.strProp("version")?.takeIf { it.isNotBlank() }

            var repoLabel = defaultRepoLabel
            var subpath = ""
            var localPluginDir: Path? = null

            val srcEl = obj.get("source")
            when {
                srcEl != null && srcEl.isJsonPrimitive -> {
                    val rel = srcEl.asString.trim().removePrefix("./").trim('/')
                    subpath = joinRelative(pluginRootPrefix, rel)
                    if (localRootDir != null) {
                        val candidate = if (subpath.isEmpty()) localRootDir else localRootDir.resolve(subpath)
                        val norm = candidate.normalize()
                        if (norm.startsWith(localRootDir.normalize()) && Files.isDirectory(norm)) {
                            localPluginDir = norm
                        }
                    }
                }
                srcEl != null && srcEl.isJsonObject -> {
                    val srcObj = srcEl.asJsonObject
                    val kind = srcObj.strProp("source")?.lowercase().orEmpty()
                    when (kind) {
                        "local" -> {
                            val rel = srcObj.strProp("path")?.trim()?.removePrefix("./")?.trim('/').orEmpty()
                            subpath = joinRelative(pluginRootPrefix, rel)
                            if (localRootDir != null) {
                                val candidate = if (subpath.isEmpty()) localRootDir else localRootDir.resolve(subpath)
                                val norm = candidate.normalize()
                                if (norm.startsWith(localRootDir.normalize()) && Files.isDirectory(norm)) {
                                    localPluginDir = norm
                                }
                            }
                        }
                        "github" -> {
                            val repo = srcObj.strProp("repo").orEmpty().trim()
                            val ref = srcObj.strProp("ref")?.trim().orEmpty()
                            repoLabel = if (ref.isNotEmpty()) "$repo#$ref" else repo
                            subpath = srcObj.strProp("path")?.trim()?.removePrefix("./")?.trim('/').orEmpty()
                        }
                        "url" -> {
                            val url = srcObj.strProp("url").orEmpty().trim()
                            val ref = srcObj.strProp("ref")?.trim().orEmpty()
                            repoLabel = if (ref.isNotEmpty()) "$url#$ref" else url
                            subpath = srcObj.strProp("path")?.trim()?.removePrefix("./")?.trim('/').orEmpty()
                        }
                    }
                }
            }

            if (localPluginDir == null && localRootDir != null && subpath.isEmpty()) {
                val fallback = localRootDir.resolve(joinRelative(pluginRootPrefix, rawName)).normalize()
                if (fallback.startsWith(localRootDir.normalize()) && Files.isDirectory(fallback)) {
                    localPluginDir = fallback
                }
            }

            out.add(
                MarketplaceCandidate(
                    name = rawName,
                    displayName = displayName,
                    description = description,
                    version = version,
                    marketplaceName = resolvedMktName,
                    repoLabel = repoLabel,
                    subpath = subpath,
                    localPluginDir = localPluginDir,
                ),
            )
        }
        return out.sortedBy { it.displayName.lowercase() }
    }

    fun installMarketplaceCandidate(
        candidate: MarketplaceCandidate,
        harness: String,
        workspaceScope: Boolean,
        userHome: Path,
        projectRoot: Path?,
    ): String {
        val localSrc = candidate.localPluginDir
        if (localSrc != null && Files.isDirectory(localSrc)) {
            val baseDir = when (harness) {
                HARNESS_CODEX -> if (workspaceScope && projectRoot != null) projectRoot.resolve(".codex/plugins") else userHome.resolve(".codex/plugins")
                HARNESS_GEMINI -> if (workspaceScope && projectRoot != null) projectRoot.resolve(".gemini/extensions") else userHome.resolve(".gemini/extensions")
                else -> if (workspaceScope && projectRoot != null) projectRoot.resolve(".claude/plugins") else userHome.resolve(".claude/plugins")
            }
            val targetDir = baseDir.resolve(candidate.name).normalize()
            if (!targetDir.startsWith(baseDir.toAbsolutePath().normalize())) {
                throw IllegalStateException("非法插件名称：${candidate.name}")
            }
            copyDirectory(localSrc, targetDir)
            return targetDir.toString()
        }

        if (harness == HARNESS_CLAUDE) {
            val claudeCli = ShellEnvResolver.findExecutable("claude")
            if (claudeCli != null) {
                val scopeArg = if (workspaceScope) "project" else "user"
                val ref = "${candidate.name}@${candidate.marketplaceName}"
                val pb = ProcessBuilder(claudeCli, "plugin", "install", ref, "--scope", scopeArg)
                    .redirectErrorStream(true)
                if (projectRoot != null && Files.isDirectory(projectRoot)) {
                    pb.directory(projectRoot.toFile())
                }
                pb.environment().putAll(ShellEnvResolver.mergedEnv())
                val proc = pb.start()
                val output = proc.inputStream.bufferedReader(Charsets.UTF_8).readText()
                if (!proc.waitFor(90, TimeUnit.SECONDS)) {
                    proc.destroyForcibly()
                    throw IllegalStateException("安装超时：$ref")
                }
                if (proc.exitValue() != 0) {
                    throw IllegalStateException("claude plugin install 失败：\n${output.trim().takeLast(500)}")
                }
                return ref
            }
        }

        throw IllegalStateException(
            "无法直接安装 ${candidate.name}：该插件不在本地市场克隆中，且未检测到可用的 claude CLI。请先克隆仓库 ${candidate.repoLabel}。",
        )
    }

    private fun copyDirectory(src: Path, dst: Path) {
        val normSrc = src.toAbsolutePath().normalize()
        Files.walk(normSrc).use { stream ->
            stream.forEach { path ->
                val rel = normSrc.relativize(path)
                val target = dst.resolve(rel)
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target)
                } else {
                    Files.createDirectories(target.parent)
                    Files.copy(path, target, StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
    }

    private fun scanVersionedContainer(container: Path, localWins: Boolean): List<Pair<Path, String?>> {
        if (!Files.isDirectory(container)) return emptyList()
        val out = mutableListOf<Pair<Path, String?>>()
        for (marketDir in listSubdirs(container)) {
            val mktName = marketDir.fileName?.toString()?.takeIf { it != "_direct" }
            for (pluginDir in listSubdirs(marketDir)) {
                val versions = listSubdirs(pluginDir)
                if (versions.isEmpty()) continue
                if (localWins) {
                    val localVer = versions.firstOrNull { it.fileName?.toString() == "local" }
                    if (localVer != null) {
                        out.add(localVer to mktName)
                        continue
                    }
                }
                val best = versions.maxWithOrNull { a, b ->
                    compareVersionStrings(a.fileName.toString(), b.fileName.toString())
                }
                if (best != null) out.add(best to mktName)
            }
        }
        return out
    }

    private fun compareVersionStrings(a: String, b: String): Int {
        val pa = a.removePrefix("v").split('.', '-', '_')
        val pb = b.removePrefix("v").split('.', '-', '_')
        val len = maxOf(pa.size, pb.size)
        for (i in 0 until len) {
            val sa = pa.getOrElse(i) { "0" }
            val sb = pb.getOrElse(i) { "0" }
            val na = sa.toLongOrNull()
            val nb = sb.toLongOrNull()
            val cmp = if (na != null && nb != null) na.compareTo(nb) else sa.compareTo(sb)
            if (cmp != 0) return cmp
        }
        return 0
    }

    private fun readEnabledPluginsMap(settingsFile: Path): Map<String, Boolean> {
        val obj = readJsonObject(settingsFile) ?: return emptyMap()
        val mapObj = obj.get("enabledPlugins")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return emptyMap()
        val out = LinkedHashMap<String, Boolean>()
        for ((k, v) in mapObj.entrySet()) {
            if (v.isJsonPrimitive && v.asJsonPrimitive.isBoolean) {
                out[k] = v.asBoolean
            }
        }
        return out
    }

    private fun readCodexConfigPluginStates(configToml: Path): Map<String, Boolean> {
        if (!Files.isRegularFile(configToml)) return emptyMap()
        val out = LinkedHashMap<String, Boolean>()
        var currentPlugin: String? = null
        val sectionRegex = Regex("""^\s*\[plugins\.(?:"([^"]+)"|'([^']+)'|([^\]\s]+))]\s*$""")
        val enabledRegex = Regex("""^\s*enabled\s*=\s*(true|false)\s*$""")
        val lines = runCatching { Files.readAllLines(configToml) }.getOrDefault(emptyList())
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("[")) {
                val m = sectionRegex.find(line)
                currentPlugin = m?.let { it.groupValues[1].ifEmpty { it.groupValues[2].ifEmpty { it.groupValues[3] } } }
                continue
            }
            val plug = currentPlugin ?: continue
            val em = enabledRegex.find(line)
            if (em != null) {
                out[plug] = em.groupValues[1] == "true"
            }
        }
        return out
    }

    private fun lookupPluginBool(map: Map<String, Boolean>, name: String, marketplace: String?): Boolean? {
        if (!marketplace.isNullOrBlank()) {
            map["$name@$marketplace"]?.let { return it }
        }
        map[name]?.let { return it }
        val suffixMatch = map.entries.firstOrNull { it.key.startsWith("$name@") }
        return suffixMatch?.value
    }

    private fun splitPluginKey(key: String): Pair<String, String?> {
        val at = key.indexOf('@')
        return if (at > 0) {
            key.substring(0, at) to key.substring(at + 1).takeIf { it.isNotBlank() }
        } else {
            key to null
        }
    }

    private fun addPluginIfNew(
        dir: Path,
        root: PluginScanRoot,
        marketplace: String?,
        defaultEnabled: Boolean,
        seenPaths: MutableSet<String>,
        out: MutableList<DiscoveredAgentPlugin>,
    ) {
        val normalized = dir.toAbsolutePath().normalize().toString()
        if (!seenPaths.add(normalized)) return
        out.add(readPluginBundle(dir, normalized, root, marketplace, defaultEnabled))
    }

    private fun listSubdirs(dir: Path): List<Path> = try {
        if (!Files.isDirectory(dir)) return emptyList()
        Files.list(dir).use { stream ->
            stream.filter { Files.isDirectory(it) }.toList().sortedBy { it.fileName.toString().lowercase() }
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun isPluginBundle(dir: Path): Boolean {
        if (markerFiles.any { Files.isRegularFile(dir.resolve(it)) }) return true
        if (markerDirs.any { Files.isDirectory(dir.resolve(it)) }) return true
        return false
    }

    private fun readPluginBundle(
        dir: Path,
        normalizedPath: String,
        root: PluginScanRoot,
        marketplace: String?,
        defaultEnabled: Boolean,
    ): DiscoveredAgentPlugin {
        val (manifest, manifestPath, format) = findManifest(dir)
        val folderName = dir.fileName?.toString() ?: normalizedPath
        val rawName = manifest?.strProp("name")?.takeIf { it.isNotBlank() } ?: folderName
        val displayName = manifest?.strProp("displayName")?.takeIf { it.isNotBlank() }
            ?: manifest?.get("interface")?.takeIf(JsonElement::isJsonObject)?.asJsonObject?.strProp("displayName")?.takeIf { it.isNotBlank() }
            ?: rawName
        val version = manifest?.strProp("version")?.takeIf { it.isNotBlank() }
            ?: folderName.takeIf { it.matches(Regex("^v?\\d+\\..*")) }
        val description = manifest?.strProp("description").orEmpty().trim()
        val author = extractAuthor(manifest)
        val readmePath = findReadme(dir)

        val skillCount = countSkills(dir)
        val mcpCount = countMcpServers(dir, manifest)
        val ruleCount = countRules(dir)
        val hookCount = countHooks(dir, manifest)
        val subagentCount = countSubagents(dir, manifest)

        val id = "${root.harness}:${root.scope}:$rawName:$normalizedPath"
        return DiscoveredAgentPlugin(
            id = id,
            name = rawName,
            displayName = displayName,
            version = version,
            description = description,
            author = author,
            marketplace = marketplace,
            format = format,
            harness = root.harness,
            scope = root.scope,
            rootPath = normalizedPath,
            manifestPath = manifestPath,
            readmePath = readmePath,
            skillCount = skillCount,
            mcpCount = mcpCount,
            ruleCount = ruleCount,
            hookCount = hookCount,
            subagentCount = subagentCount,
            defaultEnabled = defaultEnabled,
        )
    }

    private fun extractAuthor(manifest: JsonObject?): String? {
        val el = manifest?.get("author") ?: return null
        return when {
            el.isJsonPrimitive -> el.asString.trim().takeIf { it.isNotEmpty() }
            el.isJsonObject -> el.asJsonObject.strProp("name")?.trim()?.takeIf { it.isNotEmpty() }
            else -> null
        }
    }

    private fun findManifest(dir: Path): Triple<JsonObject?, String?, String> {
        for ((rel, fmt) in manifestCandidates) {
            val file = dir.resolve(rel)
            if (Files.isRegularFile(file)) {
                val parsed = readJsonObject(file)
                if (parsed != null) return Triple(parsed, file.toAbsolutePath().normalize().toString(), fmt)
            }
        }
        return Triple(null, null, "plugin.json")
    }

    private fun findMarketplaceManifest(dir: Path): Path? {
        for (rel in marketplaceManifestCandidates) {
            val f = dir.resolve(rel)
            if (Files.isRegularFile(f)) return f
        }
        return null
    }

    private fun manifestRootDir(manifestFile: Path): Path {
        val parent = manifestFile.parent ?: return manifestFile
        val parentName = parent.fileName?.toString()
        if (parentName == ".claude-plugin" || parentName == ".plugin") {
            return parent.parent ?: parent
        }
        if (parentName == "plugins" && parent.parent?.fileName?.toString() == ".agents") {
            return parent.parent?.parent ?: parent
        }
        if (parentName == "plugin" && parent.parent?.fileName?.toString() == ".github") {
            return parent.parent?.parent ?: parent
        }
        return parent
    }

    private fun findReadme(dir: Path): String? {
        for (name in listOf("README.md", "readme.md", "README.MD")) {
            val f = dir.resolve(name)
            if (Files.isRegularFile(f)) return f.toAbsolutePath().normalize().toString()
        }
        return null
    }

    private fun readJsonObject(file: Path): JsonObject? = runCatching {
        JsonParser.parseString(Files.readString(file)).asJsonObject
    }.getOrNull()

    private fun joinRelative(prefix: String, rel: String): String {
        val p = prefix.trim('/')
        val r = rel.trim('/')
        return when {
            p.isEmpty() -> r
            r.isEmpty() -> p
            else -> "$p/$r"
        }
    }

    private fun harnessOrder(harness: String): Int = when (harness) {
        HARNESS_CLAUDE -> 0
        HARNESS_CODEX -> 1
        HARNESS_GEMINI -> 2
        else -> 3
    }

    private fun countSkills(dir: Path): Int {
        var count = 0
        if (Files.isRegularFile(dir.resolve("SKILL.md"))) count++
        val skillsDir = dir.resolve("skills")
        if (Files.isDirectory(skillsDir)) {
            count += try {
                Files.walk(skillsDir, 3).use { stream ->
                    stream.filter {
                        Files.isRegularFile(it) && it.fileName?.toString().equals("SKILL.md", ignoreCase = true)
                    }.count().toInt()
                }
            } catch (_: Exception) {
                0
            }
        }
        return count
    }

    private fun countMcpServers(dir: Path, manifest: JsonObject?): Int {
        var total = 0
        val manifestMcp = manifest?.get("mcpServers")
        if (manifestMcp != null && manifestMcp.isJsonObject) {
            total += manifestMcp.asJsonObject.size()
        }
        for (name in listOf("mcp.json", ".mcp.json")) {
            val f = dir.resolve(name)
            if (!Files.isRegularFile(f)) continue
            val obj = readJsonObject(f) ?: continue
            val servers = obj.get("mcpServers")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: obj
            total += servers.entrySet().count { it.value.isJsonObject }
        }
        return total
    }

    private fun countRules(dir: Path): Int {
        var count = 0
        for (file in listOf("AGENTS.md", "CLAUDE.md")) {
            if (Files.isRegularFile(dir.resolve(file))) count++
        }
        val rulesDir = dir.resolve("rules")
        if (Files.isDirectory(rulesDir)) {
            count += try {
                Files.walk(rulesDir, 2).use { stream ->
                    stream.filter {
                        Files.isRegularFile(it) && it.fileName?.toString()?.lowercase()?.endsWith(".md") == true
                    }.count().toInt()
                }
            } catch (_: Exception) {
                0
            }
        }
        return count
    }

    private fun countHooks(dir: Path, manifest: JsonObject?): Int {
        var count = 0
        val manifestHooks = manifest?.get("hooks")
        if (manifestHooks != null) {
            count += when {
                manifestHooks.isJsonObject -> manifestHooks.asJsonObject.size()
                manifestHooks.isJsonArray -> manifestHooks.asJsonArray.size()
                manifestHooks.isJsonPrimitive -> 1
                else -> 0
            }
        }
        val hooksDir = dir.resolve("hooks")
        if (Files.isDirectory(hooksDir)) {
            count += try {
                Files.list(hooksDir).use { stream ->
                    stream.filter { Files.isRegularFile(it) }.count().toInt()
                }
            } catch (_: Exception) {
                0
            }
        }
        return count
    }

    private fun countSubagents(dir: Path, manifest: JsonObject?): Int {
        var count = 0
        val manifestAgents = manifest?.get("agents")
        if (manifestAgents != null) {
            count += when {
                manifestAgents.isJsonArray -> manifestAgents.asJsonArray.size()
                manifestAgents.isJsonObject -> manifestAgents.asJsonObject.size()
                else -> 0
            }
        }
        val agentsDir = dir.resolve("agents")
        if (Files.isDirectory(agentsDir)) {
            count += try {
                Files.list(agentsDir).use { stream ->
                    stream.filter {
                        Files.isRegularFile(it) && it.fileName?.toString()?.lowercase()?.endsWith(".md") == true
                    }.count().toInt()
                }
            } catch (_: Exception) {
                0
            }
        }
        return count
    }

    private fun JsonObject.strProp(key: String): String? =
        get(key)?.takeIf(JsonElement::isJsonPrimitive)?.asString
}
