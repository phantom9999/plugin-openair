package com.openair.ide.bridge

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.openair.session.AgentChange
import com.openair.session.AgentConfigChoice
import com.openair.session.AgentEntry
import com.openair.session.AgentImage
import com.openair.session.AgentTask
import com.openair.session.ProviderSnapshot
import com.openair.vcs.GitRepoInfo
import java.awt.Color

data class ThemeTokens(
    val isDark: Boolean,
    val bg: String,
    val surface: String,
    val surfaceHover: String,
    val border: String,
    val fg: String,
    val fgMuted: String,
    val accent: String,
    val accentFg: String,
    val codeBg: String,
    val fontFamily: String,
    val monoFontFamily: String,
    val fontSize: Int,
) {
    companion object {
        fun colorToHex(color: Color): String =
            "#%02x%02x%02x".format(color.red, color.green, color.blue)

        fun blend(a: Color, b: Color, ratioB: Double): Color {
            val r = ratioB.coerceIn(0.0, 1.0)
            val inv = 1.0 - r
            return Color(
                (a.red * inv + b.red * r).toInt().coerceIn(0, 255),
                (a.green * inv + b.green * r).toInt().coerceIn(0, 255),
                (a.blue * inv + b.blue * r).toInt().coerceIn(0, 255),
            )
        }
    }
}

data class UiSettings(
    val sendWith: String = "enter",
    val toolCallsDisplay: String = "grouped",
    val thinkingDisplay: String = "auto",
    val expandToolOutput: Boolean = false,
    val fitWindowWidth: Boolean = false,
    val showContextUsage: Boolean = true,
    val showCost: Boolean = false,
)

data class InitPayload(
    val tabKind: String,
    val taskId: String? = null,
    val title: String,
    val projectName: String,
    val projectPath: String,
    val theme: ThemeTokens,
    val providers: List<ProviderSnapshot>,
    val task: AgentTask? = null,
    val entries: List<AgentEntry>? = null,
    val changes: List<AgentChange>? = null,
    val gitInfo: GitRepoInfo? = null,
    val settings: UiSettings = UiSettings(),
)

sealed interface WebToHostMessage {
    data object Ready : WebToHostMessage
    data object RefreshProviders : WebToHostMessage
    data class DiscoverModels(val providerId: String, val force: Boolean) : WebToHostMessage
    data class SearchFiles(val id: String, val query: String) : WebToHostMessage
    data class CreateTask(
        val id: String,
        val providerId: String,
        val text: String,
        val config: List<AgentConfigChoice>,
        val files: List<String> = emptyList(),
        val images: List<AgentImage> = emptyList(),
        val isolation: String = "local",
        val baseBranch: String? = null,
    ) : WebToHostMessage
    data class SendMessage(
        val id: String,
        val taskId: String,
        val text: String,
        val files: List<String> = emptyList(),
        val images: List<AgentImage> = emptyList(),
    ) : WebToHostMessage
    data class StopTurn(val taskId: String) : WebToHostMessage
    data class AnswerPermission(val taskId: String, val permissionId: Int, val optionId: String?) : WebToHostMessage
    data class AnswerElicitation(
        val taskId: String,
        val elicitationId: Int,
        val action: String,
        val values: Map<String, Any?> = emptyMap(),
    ) : WebToHostMessage
    data class GetSubagentEntries(val id: String, val taskId: String, val subagentId: String) : WebToHostMessage
    data class ForkTask(val id: String, val taskId: String, val entryIndex: Int?) : WebToHostMessage
    data class RollbackToEntry(val id: String, val taskId: String, val entryIndex: Int) : WebToHostMessage
    data class RetryLastTurn(val taskId: String) : WebToHostMessage
    data class ApplyWorktree(val id: String, val taskId: String) : WebToHostMessage
    data class SetTaskConfig(val taskId: String, val optionId: String, val value: String) : WebToHostMessage
    data class RemoveQueued(val taskId: String, val queueId: String) : WebToHostMessage
    data class SendQueuedNow(val taskId: String, val queueId: String) : WebToHostMessage
    data class OpenFile(val path: String, val line: Int?) : WebToHostMessage
    data class OpenDiff(val taskId: String, val path: String) : WebToHostMessage
    data class RollbackFile(val id: String, val taskId: String, val path: String) : WebToHostMessage
    data class OpenSettings(val section: String? = null) : WebToHostMessage
    data object OpenNewTask : WebToHostMessage
    data class OpenSession(val taskId: String) : WebToHostMessage
    data class Unknown(val type: String) : WebToHostMessage
}

object BridgeProtocol {
    val gson: Gson = Gson()

    fun decodeWebMessage(rawJson: String): WebToHostMessage {
        val obj: JsonObject = JsonParser.parseString(rawJson).asJsonObject
        val type = obj.get("type")?.asString ?: ""
        return when (type) {
            "ready" -> WebToHostMessage.Ready
            "refreshProviders" -> WebToHostMessage.RefreshProviders
            "discoverModels" -> WebToHostMessage.DiscoverModels(
                providerId = obj.get("providerId")?.asString ?: "",
                force = obj.get("force")?.takeIf(JsonElement::isJsonPrimitive)?.asBoolean ?: false,
            )
            "searchFiles" -> WebToHostMessage.SearchFiles(
                id = obj.get("id")?.asString ?: "",
                query = obj.get("query")?.asString ?: "",
            )
            "createTask" -> {
                val choices = obj.get("config")?.takeIf(JsonElement::isJsonArray)?.asJsonArray?.mapNotNull { el ->
                    val c = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
                    val id = c.get("id")?.asString ?: return@mapNotNull null
                    val value = c.get("value")?.asString ?: return@mapNotNull null
                    AgentConfigChoice(id, value)
                }.orEmpty()
                WebToHostMessage.CreateTask(
                    id = obj.get("id")?.asString ?: "",
                    providerId = obj.get("providerId")?.asString ?: "claude-acp",
                    text = obj.get("text")?.asString ?: "",
                    config = choices,
                    files = parseStringList(obj.get("files")),
                    images = parseImages(obj.get("images")),
                    isolation = obj.get("isolation")?.takeIf { !it.isJsonNull }?.asString ?: "local",
                    baseBranch = obj.get("baseBranch")?.takeIf { !it.isJsonNull }?.asString,
                )
            }
            "sendMessage" -> WebToHostMessage.SendMessage(
                id = obj.get("id")?.asString ?: "",
                taskId = obj.get("taskId")?.asString ?: "",
                text = obj.get("text")?.asString ?: "",
                files = parseStringList(obj.get("files")),
                images = parseImages(obj.get("images")),
            )
            "stopTurn" -> WebToHostMessage.StopTurn(
                taskId = obj.get("taskId")?.asString ?: "",
            )
            "answerPermission" -> WebToHostMessage.AnswerPermission(
                taskId = obj.get("taskId")?.asString ?: "",
                permissionId = obj.get("permissionId")?.asInt ?: 0,
                optionId = obj.get("optionId")?.takeIf { !it.isJsonNull }?.asString,
            )
            "answerElicitation" -> {
                val valuesMap = LinkedHashMap<String, Any?>()
                obj.get("values")?.takeIf(JsonElement::isJsonObject)?.asJsonObject?.entrySet()?.forEach { (k, v) ->
                    valuesMap[k] = jsonToAny(v)
                }
                WebToHostMessage.AnswerElicitation(
                    taskId = obj.get("taskId")?.asString ?: "",
                    elicitationId = obj.get("elicitationId")?.asInt ?: 0,
                    action = obj.get("action")?.asString ?: "cancel",
                    values = valuesMap,
                )
            }
            "getSubagentEntries" -> WebToHostMessage.GetSubagentEntries(
                id = obj.get("id")?.asString ?: "",
                taskId = obj.get("taskId")?.asString ?: "",
                subagentId = obj.get("subagentId")?.asString ?: "",
            )
            "forkTask" -> WebToHostMessage.ForkTask(
                id = obj.get("id")?.asString ?: "",
                taskId = obj.get("taskId")?.asString ?: "",
                entryIndex = obj.get("entryIndex")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt,
            )
            "rollbackToEntry" -> WebToHostMessage.RollbackToEntry(
                id = obj.get("id")?.asString ?: "",
                taskId = obj.get("taskId")?.asString ?: "",
                entryIndex = obj.get("entryIndex")?.asInt ?: 0,
            )
            "retryLastTurn" -> WebToHostMessage.RetryLastTurn(
                taskId = obj.get("taskId")?.asString ?: "",
            )
            "applyWorktree" -> WebToHostMessage.ApplyWorktree(
                id = obj.get("id")?.asString ?: "",
                taskId = obj.get("taskId")?.asString ?: "",
            )
            "setTaskConfig" -> WebToHostMessage.SetTaskConfig(
                taskId = obj.get("taskId")?.asString ?: "",
                optionId = obj.get("optionId")?.asString ?: "",
                value = obj.get("value")?.asString ?: "",
            )
            "removeQueued" -> WebToHostMessage.RemoveQueued(
                taskId = obj.get("taskId")?.asString ?: "",
                queueId = obj.get("queueId")?.asString ?: "",
            )
            "sendQueuedNow" -> WebToHostMessage.SendQueuedNow(
                taskId = obj.get("taskId")?.asString ?: "",
                queueId = obj.get("queueId")?.asString ?: "",
            )
            "openFile" -> WebToHostMessage.OpenFile(
                path = obj.get("path")?.asString ?: "",
                line = obj.get("line")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asInt,
            )
            "openDiff" -> WebToHostMessage.OpenDiff(
                taskId = obj.get("taskId")?.asString ?: "",
                path = obj.get("path")?.asString ?: "",
            )
            "rollbackFile" -> WebToHostMessage.RollbackFile(
                id = obj.get("id")?.asString ?: "",
                taskId = obj.get("taskId")?.asString ?: "",
                path = obj.get("path")?.asString ?: "",
            )
            "openSettings" -> WebToHostMessage.OpenSettings(
                section = obj.get("section")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString,
            )
            "openNewTask" -> WebToHostMessage.OpenNewTask
            "openSession" -> WebToHostMessage.OpenSession(
                taskId = obj.get("taskId")?.asString ?: "",
            )
            else -> WebToHostMessage.Unknown(type)
        }
    }

    /**
     * Parses `path`, `path:42`, or `path#L10-25` into `(cleanPath, 1-based line?)`.
     */
    fun parseFileTarget(rawPath: String, explicitLine: Int?): Pair<String, Int?> {
        val trimmed = rawPath.trim().removePrefix("@")
        if (explicitLine != null && explicitLine > 0) {
            return trimmed.substringBefore('#').substringBeforeLast(':', trimmed) to explicitLine
        }
        val hashMatch = Regex("^(.+)#L(\\d+)(?:-\\d+)?$").find(trimmed)
        if (hashMatch != null) {
            return hashMatch.groupValues[1] to hashMatch.groupValues[2].toIntOrNull()
        }
        val colonMatch = Regex("^(.+):(\\d+)$").find(trimmed)
        if (colonMatch != null) {
            return colonMatch.groupValues[1] to colonMatch.groupValues[2].toIntOrNull()
        }
        return trimmed to null
    }

    private fun parseStringList(el: JsonElement?): List<String> =
        el?.takeIf(JsonElement::isJsonArray)?.asJsonArray?.mapNotNull {
            it.takeIf(JsonElement::isJsonPrimitive)?.asString?.trim()?.takeIf { s -> s.isNotEmpty() }
        }.orEmpty()

    private fun jsonToAny(el: JsonElement): Any? = when {
        el.isJsonNull -> null
        el.isJsonArray -> el.asJsonArray.map { jsonToAny(it) }
        el.isJsonPrimitive -> {
            val p = el.asJsonPrimitive
            when {
                p.isBoolean -> p.asBoolean
                p.isNumber -> p.asDouble
                else -> p.asString
            }
        }
        else -> el.toString()
    }

    private fun parseImages(el: JsonElement?): List<AgentImage> =
        el?.takeIf(JsonElement::isJsonArray)?.asJsonArray?.mapNotNull { item ->
            val obj = item.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
            val data = obj.get("data")?.asString ?: return@mapNotNull null
            val mime = obj.get("mimeType")?.asString ?: "image/png"
            val name = obj.get("name")?.takeIf { !it.isJsonNull }?.asString
            AgentImage(mimeType = mime, data = data, name = name)
        }.orEmpty()

    fun encodeInit(payload: InitPayload): String =
        gson.toJson(mapOf("type" to "init", "payload" to payload))

    fun encodeTheme(theme: ThemeTokens): String =
        gson.toJson(mapOf("type" to "theme", "payload" to theme))

    fun encodeSettings(settings: UiSettings): String =
        gson.toJson(mapOf("type" to "settings", "payload" to settings))

    fun encodeProviders(providers: List<ProviderSnapshot>): String =
        gson.toJson(mapOf("type" to "providers", "payload" to providers))

    fun encodeTaskUpdated(task: AgentTask): String =
        gson.toJson(mapOf("type" to "taskUpdated", "payload" to task))

    fun encodeEntriesUpdated(taskId: String, entries: List<AgentEntry>): String =
        gson.toJson(
            mapOf(
                "type" to "entriesUpdated",
                "payload" to mapOf("taskId" to taskId, "entries" to entries),
            ),
        )

    fun encodeChangesUpdated(taskId: String, changes: List<AgentChange>): String =
        gson.toJson(
            mapOf(
                "type" to "changesUpdated",
                "payload" to mapOf("taskId" to taskId, "changes" to changes),
            ),
        )

    fun encodeSubagentEntriesUpdated(taskId: String, subagentId: String, entries: List<AgentEntry>): String =
        gson.toJson(
            mapOf(
                "type" to "subagentEntriesUpdated",
                "payload" to mapOf("taskId" to taskId, "subagentId" to subagentId, "entries" to entries),
            ),
        )

    fun encodeInsertContext(snippet: String): String =
        gson.toJson(mapOf("type" to "insertContext", "payload" to mapOf("snippet" to snippet)))

    fun encodeFocusComposer(): String =
        gson.toJson(mapOf("type" to "focusComposer"))

    fun encodeCycleThoughtLevel(): String =
        gson.toJson(mapOf("type" to "cycleThoughtLevel"))

    fun encodeResponse(id: String, ok: Boolean, result: Any? = null, error: String? = null): String {
        val map = linkedMapOf<String, Any?>(
            "type" to "response",
            "id" to id,
            "ok" to ok,
        )
        if (ok) {
            map["result"] = result
        } else {
            map["error"] = error ?: "Unknown error"
        }
        return gson.toJson(map)
    }
}
