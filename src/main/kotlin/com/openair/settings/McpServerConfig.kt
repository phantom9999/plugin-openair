package com.openair.settings

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI

enum class McpTransport(val wireName: String) {
    STDIO("stdio"),
    HTTP("http"),
    SSE("sse");

    companion object {
        fun fromWire(value: String?): McpTransport = when (value?.lowercase()) {
            "http" -> HTTP
            "sse" -> SSE
            else -> STDIO
        }
    }
}

data class McpServerEntry(
    val name: String,
    val transport: McpTransport,
    val command: String = "",
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val enabled: Boolean = true,
) {
    fun summary(): String = when (transport) {
        McpTransport.STDIO -> (listOf(command) + args).joinToString(" ").trim()
        McpTransport.HTTP, McpTransport.SSE -> url.trim()
    }
}

/**
 * Structured representation and JSON round-trip helpers for external MCP servers.
 */
object McpServerConfig {
    private val prettyGson = GsonBuilder()
        .setPrettyPrinting()
        .disableHtmlEscaping()
        .create()

    private val secretKeyHints = listOf(
        "KEY",
        "TOKEN",
        "SECRET",
        "AUTH",
        "PASS",
        "BEARER",
        "COOKIE",
        "CREDENTIAL",
    )

    fun parseEntries(rawJson: String, disabledNames: Set<String> = emptySet()): List<McpServerEntry> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        val root = runCatching { JsonParser.parseString(trimmed).asJsonObject }.getOrNull() ?: return emptyList()
        val serversObj = root.get("mcpServers")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: root
        val result = mutableListOf<McpServerEntry>()
        for ((name, el) in serversObj.entrySet()) {
            val cfg = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: continue
            result.add(parseEntryObject(name, cfg, enabled = name !in disabledNames))
        }
        return result
    }

    fun serializeToJson(entries: List<McpServerEntry>): String {
        if (entries.isEmpty()) return ""
        val servers = JsonObject()
        for (entry in entries) {
            servers.add(entry.name.trim(), entryToJsonObject(entry))
        }
        val root = JsonObject().apply {
            add("mcpServers", servers)
        }
        return prettyGson.toJson(root)
    }

    fun serializeSingleToJson(entry: McpServerEntry): String {
        return prettyGson.toJson(entryToJsonObject(entry))
    }

    fun parseSingleFromJson(rawJson: String, fallbackName: String, enabled: Boolean): McpServerEntry {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("JSON cannot be empty.")
        }
        val el = JsonParser.parseString(trimmed)
        if (!el.isJsonObject) {
            throw IllegalArgumentException("Server JSON must be an object.")
        }
        val obj = el.asJsonObject
        // Allow either `{ "command": ... }` or `{ "name": { "command": ... } }` or `{ "mcpServers": { ... } }`.
        val hasDirectTarget = obj.has("command") || obj.has("url")
        if (hasDirectTarget) {
            return parseEntryObject(fallbackName, obj, enabled)
        }
        val inner = obj.get("mcpServers")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: obj
        val first = inner.entrySet().firstOrNull()
            ?: throw IllegalArgumentException("Server JSON must define either 'command' or 'url'.")
        if (!first.value.isJsonObject) {
            throw IllegalArgumentException("Server '${first.key}' must be a JSON object.")
        }
        return parseEntryObject(first.key, first.value.asJsonObject, enabled)
    }

    fun validateEntry(entry: McpServerEntry): String? {
        val name = entry.name.trim()
        if (name.isEmpty()) return "Server name is required."
        return when (entry.transport) {
            McpTransport.STDIO -> {
                if (entry.command.trim().isEmpty()) {
                    "Command is required for stdio transport."
                } else {
                    null
                }
            }
            McpTransport.HTTP, McpTransport.SSE -> {
                val url = entry.url.trim()
                if (url.isEmpty()) {
                    "URL is required for ${entry.transport.wireName} transport."
                } else {
                    val uri = runCatching { URI(url) }.getOrNull()
                    val scheme = uri?.scheme?.lowercase()
                    if (uri == null || (scheme != "http" && scheme != "https") || uri.host.isNullOrBlank()) {
                        "URL must be a valid http:// or https:// address."
                    } else {
                        null
                    }
                }
            }
        }
    }

    fun parseKeyValueLines(raw: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (lineRaw in raw.lines()) {
            val line = lineRaw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val eqIdx = line.indexOf('=')
            val colonIdx = line.indexOf(':')
            val sepIdx = when {
                eqIdx > 0 && colonIdx > 0 -> minOf(eqIdx, colonIdx)
                eqIdx > 0 -> eqIdx
                colonIdx > 0 -> colonIdx
                else -> -1
            }
            if (sepIdx <= 0) continue
            val key = line.substring(0, sepIdx).trim()
            if (key.isEmpty()) continue
            var value = line.substring(sepIdx + 1).trim()
            if (value.length >= 2 &&
                ((value.startsWith('"') && value.endsWith('"')) || (value.startsWith('\'') && value.endsWith('\'')))
            ) {
                value = value.substring(1, value.length - 1)
            }
            out[key] = value
        }
        return out
    }

    fun formatKeyValueLines(map: Map<String, String>, separator: String = "="): String {
        if (map.isEmpty()) return ""
        return map.entries.joinToString("\n") { (k, v) -> "$k$separator$v" }
    }

    fun maskSecretValue(key: String, value: String): String {
        val upper = key.uppercase()
        val isSecret = secretKeyHints.any { upper.contains(it) }
        if (!isSecret) return value
        return if (value.length > 8) {
            value.take(4) + "••••"
        } else {
            "••••"
        }
    }

    fun prettyFormatJson(rawJson: String): String {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return ""
        val el = JsonParser.parseString(trimmed)
        return prettyGson.toJson(el)
    }

    private fun parseEntryObject(name: String, cfg: JsonObject, enabled: Boolean): McpServerEntry {
        val url = cfg.get("url")?.takeIf(JsonElement::isJsonPrimitive)?.asString?.trim().orEmpty()
        val cmd = cfg.get("command")?.takeIf(JsonElement::isJsonPrimitive)?.asString?.trim().orEmpty()
        val typeStr = cfg.get("type")?.takeIf(JsonElement::isJsonPrimitive)?.asString
        return if (url.isNotEmpty()) {
            val transport = if (typeStr.equals("sse", ignoreCase = true)) McpTransport.SSE else McpTransport.HTTP
            val headers = jsonObjectToStringMap(cfg.get("headers")?.takeIf(JsonElement::isJsonObject)?.asJsonObject)
            McpServerEntry(
                name = name,
                transport = transport,
                url = url,
                headers = headers,
                enabled = enabled,
            )
        } else {
            val args = cfg.get("args")?.takeIf(JsonElement::isJsonArray)?.asJsonArray?.mapNotNull { el ->
                el.takeIf(JsonElement::isJsonPrimitive)?.asString
            }.orEmpty()
            val env = jsonObjectToStringMap(cfg.get("env")?.takeIf(JsonElement::isJsonObject)?.asJsonObject)
            McpServerEntry(
                name = name,
                transport = McpTransport.STDIO,
                command = cmd,
                args = args,
                env = env,
                enabled = enabled,
            )
        }
    }

    private fun entryToJsonObject(entry: McpServerEntry): JsonObject {
        val obj = JsonObject()
        when (entry.transport) {
            McpTransport.STDIO -> {
                obj.addProperty("command", entry.command.trim())
                if (entry.args.isNotEmpty()) {
                    val argsArr = JsonArray()
                    entry.args.forEach { argsArr.add(it) }
                    obj.add("args", argsArr)
                }
                if (entry.env.isNotEmpty()) {
                    obj.add("env", stringMapToJsonObject(entry.env))
                }
            }
            McpTransport.HTTP, McpTransport.SSE -> {
                obj.addProperty("type", entry.transport.wireName)
                obj.addProperty("url", entry.url.trim())
                if (entry.headers.isNotEmpty()) {
                    obj.add("headers", stringMapToJsonObject(entry.headers))
                }
            }
        }
        return obj
    }

    private fun jsonObjectToStringMap(obj: JsonObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for ((k, v) in obj.entrySet()) {
            if (v.isJsonPrimitive) {
                map[k] = v.asString
            }
        }
        return map
    }

    private fun stringMapToJsonObject(map: Map<String, String>): JsonObject {
        val obj = JsonObject()
        for ((k, v) in map) {
            obj.addProperty(k, v)
        }
        return obj
    }
}
