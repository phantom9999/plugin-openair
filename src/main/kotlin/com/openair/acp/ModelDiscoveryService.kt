package com.openair.acp

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.openair.session.AgentCommand
import com.openair.session.AgentConfigOption
import com.openair.session.ProviderSnapshot
import com.openair.settings.OpenAirSettings
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class CachedDiscovery(
    val providerId: String,
    val agentVersion: String? = null,
    val protocol: String? = null,
    val config: List<AgentConfigOption> = emptyList(),
    val commands: List<AgentCommand> = emptyList(),
    val fetchedAtMs: Long = 0L,
)

/**
 * Discovers models, modes, thought levels, and slash commands without sending a prompt.
 * Results are cached for 15 minutes with a 30-second manual refresh cooldown.
 */
@Service(Service.Level.PROJECT)
class ModelDiscoveryService(private val project: Project) {
    private val gson = Gson()
    private val cache = ConcurrentHashMap<String, CachedDiscovery>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val errors = ConcurrentHashMap<String, String>()
    private val lastAttemptMs = ConcurrentHashMap<String, Long>()
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "openair-model-discovery").apply { isDaemon = true }
    }

    init {
        loadCache()
    }

    fun snapshots(): List<ProviderSnapshot> {
        val settingsState = OpenAirSettings.instanceOrNull()?.state
        return ProviderRegistry.listSpecs().map { spec ->
            val cached = cache[spec.id]
            val defaults = if (spec.source == "custom") {
                settingsState?.customProviders?.firstOrNull { it.id == spec.id }?.defaultOptions
            } else {
                settingsState?.providers?.get(spec.id)?.defaultOptions
            }.orEmpty()
            val effectiveConfig = cached?.config.orEmpty().map { opt ->
                val savedVal = defaults[opt.id]
                if (!savedVal.isNullOrBlank() && opt.values.any { it.value == savedVal }) {
                    opt.copy(current = savedVal)
                } else {
                    opt
                }
            }
            ProviderSnapshot(
                id = spec.id,
                name = spec.name,
                command = spec.displayCommand(),
                installed = ProviderRegistry.isInstalled(spec),
                loginHint = spec.loginHint,
                agentVersion = cached?.agentVersion,
                protocol = cached?.protocol,
                config = effectiveConfig,
                commands = cached?.commands.orEmpty(),
                discovering = inFlight.contains(spec.id),
                error = errors[spec.id],
                hidden = spec.hidden,
            )
        }
    }

    fun isDiscovering(providerId: String): Boolean = inFlight.contains(providerId)

    fun discoveryError(providerId: String): String? = errors[providerId]

    fun cachedConfig(providerId: String): List<AgentConfigOption> = cache[providerId]?.config.orEmpty()

    fun cachedDiscovery(providerId: String): CachedDiscovery? = cache[providerId]

    fun discoverAsync(providerId: String, force: Boolean = false, onUpdate: () -> Unit) {
        val spec = ProviderRegistry.findSpec(providerId) ?: return
        if (!ProviderRegistry.isInstalled(spec)) {
            errors[providerId] = "Not found on PATH: ${spec.command}. ${spec.loginHint}"
            onUpdate()
            return
        }
        val now = System.currentTimeMillis()
        val cached = cache[providerId]
        if (!force && cached != null && now - cached.fetchedAtMs < CACHE_TTL_MS) {
            return
        }
        val lastAttempt = lastAttemptMs[providerId] ?: 0L
        if (force && now - lastAttempt < REFRESH_COOLDOWN_MS) {
            return
        }
        if (!inFlight.add(providerId)) return
        lastAttemptMs[providerId] = now
        errors.remove(providerId)
        onUpdate()

        executor.submit {
            try {
                val result = probe(spec)
                cache[providerId] = result
                saveCache()
                errors.remove(providerId)
            } catch (e: Exception) {
                errors[providerId] = e.message ?: "Discovery failed"
            } finally {
                inFlight.remove(providerId)
                onUpdate()
            }
        }
    }

    private fun probe(spec: ProviderSpec): CachedDiscovery {
        val cwd = project.basePath?.let { Path.of(it) } ?: Path.of(System.getProperty("user.home"))
        var lateCommands: List<AgentCommand>? = null
        var lateConfigOptions: List<AgentConfigOption>? = null

        val listener = object : AcpEventListener {
            override fun onSessionUpdate(sessionId: String, update: JsonObject) {
                when (update.str("sessionUpdate")) {
                    "available_commands_update" -> {
                        lateCommands = AcpConfigParser.commandsOf(update, spec.id)
                    }
                    "config_option_update" -> {
                        val arr = update.arr("configOptions")
                        if (arr != null) {
                            lateConfigOptions = AcpConfigParser.parseOptions(arr)
                        }
                    }
                }
            }

            override fun onPermissionRequest(sessionId: String, params: JsonObject): JsonObject =
                JsonObject().apply {
                    add("outcome", JsonObject().apply {
                        addProperty("outcome", "cancelled")
                    })
                }
        }

        val client = AcpClient.connect(spec, cwd, listener)
        client.use { c ->
            val sessionResp = c.newSession(cwd, ephemeral = true).get(DISCOVER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            val sessionId = sessionResp.str("sessionId")
            val parsedOptions = AcpConfigParser.optionsOf(sessionResp).ifEmpty {
                lateConfigOptions.orEmpty()
            }
            val commands = lateCommands ?: AcpConfigParser.commandsOf(sessionResp, spec.id)
            if (sessionId != null) {
                c.closeSession(sessionId)
            }
            return CachedDiscovery(
                providerId = spec.id,
                agentVersion = c.negotiated.agentVersion,
                protocol = "ACP v${c.negotiated.generation}",
                config = parsedOptions,
                commands = commands,
                fetchedAtMs = System.currentTimeMillis(),
            )
        }
    }

    private fun cacheFile(): Path = PathManager.getSystemPath().let {
        Path.of(it, "openair", "discovery-cache.json")
    }

    private fun loadCache() {
        try {
            val file = cacheFile()
            if (!Files.exists(file)) return
            val type = object : TypeToken<Map<String, CachedDiscovery>>() {}.type
            val loaded = gson.fromJson<Map<String, CachedDiscovery>>(Files.readString(file), type)
            if (loaded != null) cache.putAll(loaded)
        } catch (_: Exception) {
        }
    }

    private fun saveCache() {
        try {
            val file = cacheFile()
            Files.createDirectories(file.parent)
            Files.writeString(file, gson.toJson(cache))
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val CACHE_TTL_MS = 15 * 60_000L
        private const val REFRESH_COOLDOWN_MS = 30_000L
        private const val DISCOVER_TIMEOUT_SECONDS = 45L
    }
}
