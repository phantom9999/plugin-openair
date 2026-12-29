package com.openair.acp

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

data class ManagedInstall(
    val executable: String,
    val args: List<String> = emptyList(),
    val version: String? = null,
)

sealed interface RegistryTarget {
    val version: String

    data class BinaryArchive(
        override val version: String,
        val archiveUrl: String,
        val cmd: String,
        val args: List<String>,
    ) : RegistryTarget

    data class NpxPackage(
        override val version: String,
        val packageSpec: String,
        val args: List<String>,
    ) : RegistryTarget
}

/**
 * Installs built-in ACP agents into an OpenAir-managed directory under
 * `<systemPath>/openair/tools/<agentId>/` without polluting user repositories.
 */
object AgentInstaller {
    const val ACP_REGISTRY_URL = "https://cdn.agentclientprotocol.com/registry/v1/latest/registry.json"
    private const val INSTALL_MANIFEST = "installed.json"
    private const val CLAUDE_NPM_PKG = "@agentclientprotocol/claude-agent-acp"
    private const val CODEX_NPM_PKG = "@agentclientprotocol/codex-acp"

    private val gson = Gson()
    private val isWindows = System.getProperty("os.name").lowercase().contains("win")

    fun canInstall(agentId: String): Boolean =
        agentId == "claude-acp" || agentId == "codex-acp" || agentId == "antigravity-acp"

    fun defaultToolsRoot(): Path? {
        if (ApplicationManager.getApplication() == null) return null
        return runCatching {
            Path.of(PathManager.getSystemPath(), "openair", "tools")
        }.getOrNull()
    }

    fun isManagedPath(path: String, toolsRoot: Path? = defaultToolsRoot()): Boolean {
        val root = toolsRoot ?: return false
        return runCatching {
            Path.of(path).toAbsolutePath().normalize().startsWith(root.toAbsolutePath().normalize())
        }.getOrDefault(false)
    }

    fun findManagedInstall(agentId: String, toolsRoot: Path? = defaultToolsRoot()): ManagedInstall? {
        val root = toolsRoot ?: return null
        val manifest = root.resolve(agentId).resolve(INSTALL_MANIFEST)
        if (!Files.isRegularFile(manifest)) return null
        return runCatching {
            val parsed = gson.fromJson(Files.readString(manifest), ManagedInstall::class.java) ?: return null
            val exePath = Path.of(parsed.executable)
            if (!Files.isRegularFile(exePath)) return null
            if (!isWindows && !Files.isExecutable(exePath)) return null
            parsed
        }.getOrNull()
    }

    fun writeManagedInstall(
        agentId: String,
        install: ManagedInstall,
        toolsRoot: Path,
    ) {
        val dir = toolsRoot.resolve(agentId)
        Files.createDirectories(dir)
        Files.writeString(dir.resolve(INSTALL_MANIFEST), gson.toJson(install))
    }

    fun platformKey(
        osName: String = System.getProperty("os.name"),
        osArch: String = System.getProperty("os.arch"),
    ): String? {
        val os = osName.lowercase()
        val arch = osArch.lowercase()
        val osPart = when {
            os.contains("mac") || os.contains("darwin") -> "darwin"
            os.contains("win") -> "windows"
            os.contains("linux") -> "linux"
            else -> return null
        }
        val archPart = when {
            arch == "aarch64" || arch == "arm64" -> "aarch64"
            arch == "x86_64" || arch == "amd64" || arch == "x64" -> "x86_64"
            else -> return null
        }
        return "$osPart-$archPart"
    }

    fun parseRegistryTarget(
        rawJson: String,
        agentId: String,
        platform: String,
    ): RegistryTarget? {
        val root = runCatching { JsonParser.parseString(rawJson).asJsonObject }.getOrNull() ?: return null
        val agents = root.get("agents")?.takeIf(JsonElement::isJsonArray)?.asJsonArray ?: return null
        val matched = agents.mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }.firstOrNull { obj ->
            val id = obj.strProp("id") ?: return@firstOrNull false
            id == agentId || (agentId == "antigravity-acp" && id.contains("antigravity", ignoreCase = true))
        } ?: return null

        val version = matched.strProp("version").orEmpty()
        val dist = matched.get("distribution")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return null

        val binaryMap = dist.get("binary")?.takeIf(JsonElement::isJsonObject)?.asJsonObject
        val binTarget = binaryMap?.get(platform)?.takeIf(JsonElement::isJsonObject)?.asJsonObject
        if (binTarget != null) {
            val archiveUrl = binTarget.strProp("archive").orEmpty()
            val cmd = binTarget.strProp("cmd").orEmpty()
            if (archiveUrl.isNotBlank() && cmd.isNotBlank()) {
                val args = binTarget.get("args")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
                    ?.mapNotNull { it.takeIf(JsonElement::isJsonPrimitive)?.asString }
                    .orEmpty()
                return RegistryTarget.BinaryArchive(
                    version = version,
                    archiveUrl = archiveUrl,
                    cmd = cmd,
                    args = args,
                )
            }
        }

        val npxObj = dist.get("npx")?.takeIf(JsonElement::isJsonObject)?.asJsonObject
        if (npxObj != null) {
            val pkg = npxObj.strProp("package").orEmpty()
            if (pkg.isNotBlank()) {
                val args = npxObj.get("args")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
                    ?.mapNotNull { it.takeIf(JsonElement::isJsonPrimitive)?.asString }
                    .orEmpty()
                return RegistryTarget.NpxPackage(
                    version = version,
                    packageSpec = pkg,
                    args = args,
                )
            }
        }

        return null
    }

    fun install(
        agentId: String,
        onProgress: (String) -> Unit,
        isCancelled: () -> Boolean,
        toolsRoot: Path? = defaultToolsRoot(),
    ): ManagedInstall {
        val root = toolsRoot ?: throw IllegalStateException("无法确定 OpenAir 工具安装目录。")
        return when (agentId) {
            "claude-acp" -> installNpmAgent(
                agentId = agentId,
                packageSpec = CLAUDE_NPM_PKG,
                binName = "claude-agent-acp",
                extraArgs = emptyList(),
                toolsRoot = root,
                onProgress = onProgress,
                isCancelled = isCancelled,
            )
            "codex-acp" -> installNpmAgent(
                agentId = agentId,
                packageSpec = CODEX_NPM_PKG,
                binName = "codex-acp",
                extraArgs = emptyList(),
                toolsRoot = root,
                onProgress = onProgress,
                isCancelled = isCancelled,
            )
            "antigravity-acp" -> installFromRegistry(
                agentId = agentId,
                toolsRoot = root,
                onProgress = onProgress,
                isCancelled = isCancelled,
            )
            else -> throw IllegalArgumentException("不支持自动安装该 Agent：$agentId")
        }
    }

    private fun installNpmAgent(
        agentId: String,
        packageSpec: String,
        binName: String?,
        extraArgs: List<String>,
        toolsRoot: Path,
        onProgress: (String) -> Unit,
        isCancelled: () -> Boolean,
        version: String? = null,
    ): ManagedInstall {
        if (isCancelled()) throw InterruptedException("已取消安装")
        val npm = ShellEnvResolver.findExecutable("npm")
            ?: throw IllegalStateException("未在 PATH 中找到 npm，请先安装 Node.js 后再试。")
        val installDir = if (!version.isNullOrBlank()) {
            toolsRoot.resolve(agentId).resolve(version)
        } else {
            toolsRoot.resolve(agentId)
        }
        Files.createDirectories(installDir)

        onProgress("正在通过 npm 安装 $packageSpec…")
        val cmd = listOf(npm, "install", "--prefix", installDir.toString(), "--no-audit", "--no-fund", packageSpec)
        runCommand(cmd, installDir, isCancelled) { line ->
            val trimmed = line.trim()
            if (trimmed.isNotEmpty()) {
                onProgress(trimmed.take(96))
            }
        }

        val binDir = installDir.resolve("node_modules").resolve(".bin")
        val executable = resolveNpmBin(binDir, binName)
            ?: throw IllegalStateException("npm 安装完成，但未找到可执行文件（目录：$binDir）。")

        val installed = ManagedInstall(
            executable = executable.toAbsolutePath().normalize().toString(),
            args = extraArgs,
            version = version,
        )
        writeManagedInstall(agentId, installed, toolsRoot)
        onProgress("安装完成")
        return installed
    }

    private fun resolveNpmBin(binDir: Path, preferredName: String?): Path? {
        if (!Files.isDirectory(binDir)) return null
        val candidates = if (isWindows) {
            listOfNotNull(preferredName?.let { "$it.cmd" }, preferredName?.let { "$it.exe" }, preferredName)
        } else {
            listOfNotNull(preferredName)
        }
        for (name in candidates) {
            val p = binDir.resolve(name)
            if (Files.isRegularFile(p)) return p
        }
        return try {
            Files.list(binDir).use { stream ->
                stream.filter { Files.isRegularFile(it) }.toList().firstOrNull()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun installFromRegistry(
        agentId: String,
        toolsRoot: Path,
        onProgress: (String) -> Unit,
        isCancelled: () -> Boolean,
    ): ManagedInstall {
        val platform = platformKey()
            ?: throw IllegalStateException("当前系统架构不支持从 ACP Registry 自动安装。")
        onProgress("正在查询 ACP Registry…")
        val client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(20))
            .build()

        val req = HttpRequest.newBuilder(URI.create(ACP_REGISTRY_URL))
            .timeout(Duration.ofSeconds(30))
            .GET()
            .build()
        val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
        if (resp.statusCode() !in 200..299) {
            throw IllegalStateException("查询 ACP Registry 失败（HTTP ${resp.statusCode()}）。")
        }
        if (isCancelled()) throw InterruptedException("已取消安装")

        val target = parseRegistryTarget(resp.body(), agentId, platform)
            ?: throw IllegalStateException("ACP Registry 中未找到适用于 $platform 的 $agentId 安装包。")

        return when (target) {
            is RegistryTarget.BinaryArchive -> installBinaryArchive(client, agentId, target, toolsRoot, onProgress, isCancelled)
            is RegistryTarget.NpxPackage -> installNpmAgent(
                agentId = agentId,
                packageSpec = target.packageSpec,
                binName = null,
                extraArgs = target.args,
                toolsRoot = toolsRoot,
                onProgress = onProgress,
                isCancelled = isCancelled,
                version = target.version.ifBlank { null },
            )
        }
    }

    private fun installBinaryArchive(
        client: HttpClient,
        agentId: String,
        target: RegistryTarget.BinaryArchive,
        toolsRoot: Path,
        onProgress: (String) -> Unit,
        isCancelled: () -> Boolean,
    ): ManagedInstall {
        val versionDirName = target.version.ifBlank { "latest" }
        val extractDir = toolsRoot.resolve(agentId).resolve(versionDirName)
        Files.createDirectories(extractDir)

        val lowerUrl = target.archiveUrl.lowercase()
        val suffix = when {
            lowerUrl.endsWith(".tar.gz") -> ".tar.gz"
            lowerUrl.endsWith(".tgz") -> ".tgz"
            lowerUrl.endsWith(".zip") -> ".zip"
            else -> ".archive"
        }
        val tmpFile = Files.createTempFile("openair-$agentId-", suffix)
        try {
            onProgress("正在下载 ${target.version.ifBlank { agentId }} 安装包…")
            val dlReq = HttpRequest.newBuilder(URI.create(target.archiveUrl))
                .timeout(Duration.ofMinutes(5))
                .GET()
                .build()
            val dlResp = client.send(dlReq, HttpResponse.BodyHandlers.ofFile(tmpFile))
            if (dlResp.statusCode() !in 200..299) {
                throw IllegalStateException("下载安装包失败（HTTP ${dlResp.statusCode()}）。")
            }
            if (isCancelled()) throw InterruptedException("已取消安装")

            onProgress("正在解压安装包…")
            if (suffix == ".zip") {
                extractZipSafely(tmpFile, extractDir)
            } else {
                val tarBin = ShellEnvResolver.findExecutable("tar") ?: "tar"
                runCommand(listOf(tarBin, "-xzf", tmpFile.toString(), "-C", extractDir.toString()), extractDir, isCancelled) {}
            }

            val cleanCmd = target.cmd.removePrefix("./").removePrefix(".\\")
            val exePath = extractDir.resolve(cleanCmd).normalize()
            if (!exePath.startsWith(extractDir.normalize()) || !Files.isRegularFile(exePath)) {
                throw IllegalStateException("解压完成，但未找到启动文件：$cleanCmd")
            }
            if (!isWindows) {
                exePath.toFile().setExecutable(true)
            }

            val installed = ManagedInstall(
                executable = exePath.toAbsolutePath().normalize().toString(),
                args = target.args,
                version = target.version.ifBlank { null },
            )
            writeManagedInstall(agentId, installed, toolsRoot)
            onProgress("安装完成")
            return installed
        } finally {
            runCatching { Files.deleteIfExists(tmpFile) }
        }
    }

    private fun extractZipSafely(zipFile: Path, targetDir: Path) {
        val normRoot = targetDir.toAbsolutePath().normalize()
        Files.newInputStream(zipFile).use { fis ->
            ZipInputStream(fis).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val outPath = normRoot.resolve(entry.name).normalize()
                    if (!outPath.startsWith(normRoot)) {
                        throw IllegalStateException("压缩包包含不安全路径：${entry.name}")
                    }
                    if (entry.isDirectory) {
                        Files.createDirectories(outPath)
                    } else {
                        Files.createDirectories(outPath.parent)
                        Files.copy(zis, outPath, StandardCopyOption.REPLACE_EXISTING)
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
    }

    private fun runCommand(
        cmd: List<String>,
        workDir: Path,
        isCancelled: () -> Boolean,
        onLine: (String) -> Unit,
    ) {
        val pb = ProcessBuilder(cmd)
            .directory(workDir.toFile())
            .redirectErrorStream(true)
        pb.environment().putAll(ShellEnvResolver.mergedEnv())

        val proc = pb.start()
        val tail = ArrayDeque<String>()
        val readerThread = Thread {
            runCatching {
                BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        synchronized(tail) {
                            tail.addLast(line)
                            while (tail.size > 12) tail.removeFirst()
                        }
                        onLine(line)
                        line = reader.readLine()
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        while (!proc.waitFor(200, TimeUnit.MILLISECONDS)) {
            if (isCancelled()) {
                proc.destroyForcibly()
                throw InterruptedException("已取消安装")
            }
        }
        runCatching { readerThread.join(1000) }
        val exitCode = proc.exitValue()
        if (exitCode != 0) {
            val detail = synchronized(tail) { tail.joinToString("\n") }
            throw IllegalStateException("命令执行失败（退出码 $exitCode）：\n$detail")
        }
    }

    private fun JsonObject.strProp(key: String): String? =
        get(key)?.takeIf(JsonElement::isJsonPrimitive)?.asString
}
