package com.openair.acp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.util.Base64

/**
 * Normalizes ACP v2 `session/update` notifications into the unified v1 shape
 * expected by `TimelineReducer`. Mirrors OpenIDEA `crates/ide-agent/src/acp/normalize.rs`.
 */
class AcpNormalizer {
    private val sessions = HashMap<String, SessionState>()

    private class Terminal {
        val output = StringBuilder()
        val tools = LinkedHashSet<String>()
    }

    private class SessionState {
        val tools = HashMap<String, MutableList<JsonElement>>()
        val messages = HashMap<Pair<String, String>, String>()
        val terminals = HashMap<String, Terminal>()
        var planId: String? = null
        val compactions = HashMap<String, StringBuilder>()

        fun linkTerminals(toolId: String) {
            val items = tools[toolId] ?: return
            for (item in items) {
                val obj = item.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                if (obj.str("type") == "terminal") {
                    val termId = obj.str("terminalId") ?: continue
                    terminals.getOrPut(termId) { Terminal() }.tools.add(toolId)
                }
            }
        }

        fun v1ContentArray(toolId: String): JsonArray {
            val content = tools[toolId].orEmpty()
            return v1Content(content) { termId -> terminals[termId]?.output?.toString() }
        }
    }

    fun normalize(sessionId: String, update: JsonObject): List<JsonObject> {
        val kind = update.str("sessionUpdate") ?: return emptyList()
        val s = sessions.getOrPut(sessionId) { SessionState() }
        return when (kind) {
            "user_message" -> emptyList()

            "agent_message_chunk", "agent_thought_chunk", "user_message_chunk" -> {
                val msgId = update.str("messageId")
                val text = update.get("content")?.takeIf { it.isJsonObject }?.asJsonObject?.str("text")
                if (msgId != null && text != null) {
                    val key = kind to msgId
                    s.messages[key] = (s.messages[key] ?: "") + text
                }
                listOf(update.deepCopy())
            }

            "agent_message", "agent_thought" -> {
                val chunkKind = "${kind}_chunk"
                val msgId = update.str("messageId") ?: ""
                val text = messageText(update.get("content"))
                val key = chunkKind to msgId
                val seen = s.messages[key] ?: ""
                val delta = if (text.startsWith(seen)) text.substring(seen.length) else text
                s.messages[key] = text
                if (delta.isEmpty()) {
                    emptyList()
                } else {
                    listOf(
                        JsonObject().apply {
                            addProperty("sessionUpdate", chunkKind)
                            add("content", JsonObject().apply {
                                addProperty("type", "text")
                                addProperty("text", delta)
                            })
                        },
                    )
                }
            }

            "tool_call_update" -> {
                val id = update.str("toolCallId") ?: return emptyList()
                val first = !s.tools.containsKey(id)
                val stored = s.tools.getOrPut(id) { mutableListOf() }
                val out = JsonObject()
                for ((k, v) in update.entrySet()) {
                    if (!v.isJsonNull && k != "content") {
                        out.add(k, v.deepCopy())
                    }
                }
                val hasContent = update.has("content")
                if (hasContent) {
                    stored.clear()
                    val arr = update.get("content")?.takeIf { it.isJsonArray }?.asJsonArray
                    if (arr != null) {
                        for (el in arr) stored.add(el.deepCopy())
                    }
                }
                if (first) {
                    out.addProperty("sessionUpdate", "tool_call")
                    if (!out.has("title")) {
                        out.addProperty("title", update.str("name") ?: "")
                    }
                }
                if (hasContent || first) {
                    s.linkTerminals(id)
                    out.add("content", s.v1ContentArray(id))
                }
                listOf(out)
            }

            "tool_call_content_chunk" -> {
                val id = update.str("toolCallId") ?: return emptyList()
                val item = update.get("content") ?: return emptyList()
                val first = !s.tools.containsKey(id)
                s.tools.getOrPut(id) { mutableListOf() }.add(item.deepCopy())
                s.linkTerminals(id)
                val out = JsonObject().apply {
                    addProperty("sessionUpdate", if (first) "tool_call" else "tool_call_update")
                    addProperty("toolCallId", id)
                    if (first) addProperty("title", "")
                    add("content", s.v1ContentArray(id))
                }
                listOf(out)
            }

            "terminal_update", "terminal_output_chunk" -> {
                val id = update.str("terminalId") ?: return emptyList()
                val terminal = s.terminals.getOrPut(id) { Terminal() }
                val encoded = if (kind == "terminal_update") {
                    update.get("output")?.takeIf { it.isJsonObject }?.asJsonObject?.str("data")
                } else {
                    update.str("data")
                } ?: return emptyList()
                val decoded = decodeBase64Utf8(encoded)
                if (kind == "terminal_update") {
                    terminal.output.setLength(0)
                    terminal.output.append(decoded)
                } else {
                    terminal.output.append(decoded)
                }
                truncateTail(terminal.output, MAX_TERMINAL)
                terminal.tools.map { toolId ->
                    JsonObject().apply {
                        addProperty("sessionUpdate", "tool_call_update")
                        addProperty("toolCallId", toolId)
                        add("content", s.v1ContentArray(toolId))
                    }
                }
            }

            "plan_update" -> {
                val plan = update.get("plan")?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyList()
                if (plan.str("type") != "items") return emptyList()
                s.planId = plan.str("planId")
                val entries = plan.get("entries")?.takeIf { it.isJsonArray }?.deepCopy() ?: JsonArray()
                listOf(
                    JsonObject().apply {
                        addProperty("sessionUpdate", "plan")
                        add("entries", entries)
                    },
                )
            }

            "plan_removed" -> {
                val removedId = update.str("planId")
                if (s.planId == null || s.planId != removedId) return emptyList()
                s.planId = null
                listOf(
                    JsonObject().apply {
                        addProperty("sessionUpdate", "plan")
                        add("entries", JsonArray())
                    },
                )
            }

            "compaction_update", "compaction_summary_chunk" -> {
                val id = update.str("compactionId") ?: return emptyList()
                val toolId = "compaction:$id"
                val first = !s.compactions.containsKey(id)
                val summary = s.compactions.getOrPut(id) { StringBuilder() }
                val stopped = update.str("status") == "cancelled"
                val out = JsonObject().apply {
                    addProperty("sessionUpdate", if (first) "tool_call" else "tool_call_update")
                    addProperty("toolCallId", toolId)
                    if (first) {
                        addProperty("title", "Compact conversation")
                        addProperty("kind", "other")
                    }
                    add("_meta", JsonObject().apply {
                        add("openidea", JsonObject().apply {
                            add("compaction", JsonObject().apply {
                                addProperty("stopped", stopped)
                            })
                        })
                    })
                }
                if (kind == "compaction_summary_chunk") {
                    update.get("content")?.takeIf { it.isJsonObject }?.asJsonObject?.str("text")?.let {
                        summary.append(it)
                    }
                } else {
                    val blocks = update.get("summary")?.takeIf { it.isJsonArray }
                    if (blocks != null) {
                        summary.setLength(0)
                        summary.append(messageText(blocks))
                    }
                    val status = when (update.str("status")) {
                        "completed" -> "completed"
                        "failed", "cancelled" -> "failed"
                        else -> "in_progress"
                    }
                    out.addProperty("status", status)
                    update.str("error")?.let { summary.append(it) }
                }
                if (summary.isNotEmpty()) {
                    out.add("content", JsonArray().apply {
                        add(JsonObject().apply {
                            addProperty("type", "content")
                            add("content", JsonObject().apply {
                                addProperty("type", "text")
                                addProperty("text", summary.toString())
                            })
                        })
                    })
                }
                listOf(out)
            }

            "state_update" -> emptyList()

            else -> listOf(update.deepCopy())
        }
    }

    companion object {
        const val MAX_TERMINAL = 64 * 1024

        fun v1Content(content: List<JsonElement>, terminalLookup: (String) -> String?): JsonArray {
            val out = JsonArray()
            for (el in content) {
                val obj = el.takeIf { it.isJsonObject }?.asJsonObject
                if (obj == null) {
                    out.add(el.deepCopy())
                    continue
                }
                when (obj.str("type")) {
                    "terminal" -> {
                        val termId = obj.str("terminalId")
                        val text = termId?.let(terminalLookup)?.takeIf { it.isNotEmpty() }
                        if (text != null) {
                            out.add(JsonObject().apply {
                                addProperty("type", "content")
                                add("content", JsonObject().apply {
                                    addProperty("type", "text")
                                    addProperty("text", text)
                                })
                            })
                        }
                    }

                    "diff" if obj.has("changes") -> {
                        out.addAll(v1Diffs(obj))
                    }

                    else -> out.add(obj.deepCopy())
                }
            }
            return out
        }

        private fun v1Diffs(diff: JsonObject): JsonArray {
            val out = JsonArray()
            val patchEl = diff.get("patch")
            val patchText = when {
                patchEl == null || patchEl.isJsonNull -> ""
                patchEl.isJsonPrimitive && patchEl.asJsonPrimitive.isString -> patchEl.asString
                patchEl.isJsonObject -> patchEl.asJsonObject.str("text") ?: ""
                else -> ""
            }
            val files = parsePatchFiles(patchText)
            val changes = diff.get("changes")?.takeIf { it.isJsonArray }?.asJsonArray ?: return out
            for (changeEl in changes) {
                val change = changeEl.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val path = change.str("path") ?: continue
                val matched = files
                    .filter { f -> f.path.isNotEmpty() && (f.path == path || path.endsWith("/${f.path}") || f.path.endsWith("/$path")) }
                    .maxByOrNull { it.path.length }
                    ?: if (files.size == 1 && changes.size() == 1) files.first() else null
                out.add(JsonObject().apply {
                    addProperty("type", "diff")
                    addProperty("path", path)
                    if (matched != null) {
                        addProperty("oldText", matched.old)
                        addProperty("newText", matched.new)
                        addProperty("unifiedDiff", matched.patch)
                    } else {
                        val oldText = change.str("oldText") ?: change.str("old") ?: ""
                        val newText = change.str("newText") ?: change.str("new") ?: ""
                        addProperty("oldText", oldText)
                        addProperty("newText", newText)
                    }
                })
            }
            return out
        }

        private class PatchedFile(
            var path: String = "",
            val oldBuf: StringBuilder = StringBuilder(),
            val newBuf: StringBuilder = StringBuilder(),
            val patchBuf: StringBuilder = StringBuilder(),
        ) {
            val old: String get() = oldBuf.toString()
            val new: String get() = newBuf.toString()
            val patch: String get() = patchBuf.toString()
        }

        private fun appendLine(sb: StringBuilder, line: String) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(line)
        }

        private fun parsePatchFiles(patch: String): List<PatchedFile> {
            if (patch.isBlank()) return emptyList()
            val files = mutableListOf<PatchedFile>()
            var inHunk = false
            for (rawLine in patch.replace("\r\n", "\n").lineSequence()) {
                if (rawLine.startsWith("diff --git ")) {
                    files.add(PatchedFile())
                    inHunk = false
                    continue
                }
                if (!inHunk && (rawLine.startsWith("+++ ") || rawLine.startsWith("--- "))) {
                    val rawPath = rawLine.substring(4).substringBefore('\t').trimEnd()
                    val clean = when {
                        rawPath.startsWith("b/") -> rawPath.substring(2)
                        rawPath.startsWith("a/") -> rawPath.substring(2)
                        else -> rawPath
                    }
                    if (files.isEmpty()) files.add(PatchedFile())
                    if (clean != "/dev/null" && clean.isNotEmpty()) {
                        files.last().path = clean
                    }
                    continue
                }
                if (rawLine.startsWith("@@")) {
                    inHunk = true
                    if (files.isEmpty()) files.add(PatchedFile())
                }
                val file = files.lastOrNull()?.takeIf { inHunk } ?: continue
                appendLine(file.patchBuf, rawLine)
                when {
                    rawLine.startsWith("-") -> appendLine(file.oldBuf, rawLine.substring(1))
                    rawLine.startsWith("+") -> appendLine(file.newBuf, rawLine.substring(1))
                    rawLine.startsWith(" ") -> {
                        val content = rawLine.substring(1)
                        appendLine(file.oldBuf, content)
                        appendLine(file.newBuf, content)
                    }
                }
            }
            return files
        }

        private fun messageText(content: JsonElement?): String {
            if (content == null || content.isJsonNull) return ""
            if (content.isJsonObject) {
                return content.asJsonObject.str("text") ?: ""
            }
            if (content.isJsonArray) {
                return content.asJsonArray.mapNotNull { el ->
                    el.takeIf { it.isJsonObject }?.asJsonObject?.str("text")
                }.joinToString("")
            }
            return ""
        }

        private fun decodeBase64Utf8(data: String): String = try {
            String(Base64.getDecoder().decode(data.trim()), Charsets.UTF_8)
        } catch (_: Exception) {
            data
        }

        internal fun truncateTail(sb: StringBuilder, maxChars: Int) {
            if (sb.length > maxChars) {
                sb.delete(0, sb.length - maxChars)
            }
        }
    }
}

internal fun JsonObject.str(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

internal fun JsonObject.bool(key: String): Boolean? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

internal fun JsonObject.obj(key: String): JsonObject? =
    get(key)?.takeIf { it.isJsonObject }?.asJsonObject

internal fun JsonObject.arr(key: String): JsonArray? =
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray

internal fun JsonObject.num(key: String): Double? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
