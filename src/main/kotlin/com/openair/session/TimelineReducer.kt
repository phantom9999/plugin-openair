package com.openair.session

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.openair.acp.arr
import com.openair.acp.obj
import com.openair.acp.str

/**
 * Folds ACP `session/update` notifications into a structured timeline of `AgentEntry`.
 * Mirrors OpenIDEA `crates/ide-agent/src/timeline.rs`.
 */
class TimelineReducer(initialEntries: List<AgentEntry> = emptyList()) {
    private val entries = initialEntries.toMutableList()
    private val toolsById = HashMap<String, Int>()
    private val subagentsById = HashMap<String, Int>()
    private var planIndex: Int? = null
    private var sealed = false

    init {
        rebuildIndexes()
    }

    private fun rebuildIndexes() {
        toolsById.clear()
        subagentsById.clear()
        planIndex = null
        entries.forEachIndexed { idx, entry ->
            when (entry.type) {
                "tool" -> entry.id?.let { toolsById[it] = idx }
                "subagent" -> entry.subagentId?.let { subagentsById[it] = idx }
                "plan" -> planIndex = idx
            }
        }
    }

    fun snapshot(): List<AgentEntry> = entries.toList()

    fun seal() {
        sealed = true
    }

    fun pushUser(text: String, attachments: List<String> = emptyList(), images: List<AgentImage> = emptyList()) {
        sealed = false
        entries.add(AgentEntry.user(text, attachments = attachments, images = images))
    }

    fun markLastUserDone(doneMs: Long = System.currentTimeMillis()) {
        val idx = entries.indexOfLast { it.type == "user" }
        if (idx >= 0) {
            entries[idx] = entries[idx].copy(doneMs = doneMs)
        }
    }

    fun pushPermission(
        permissionId: Int,
        title: String,
        command: String?,
        options: List<AgentPermissionOption>,
    ) {
        sealed = true
        entries.add(AgentEntry.permission(permissionId, title, command, options))
    }

    fun resolvePermission(permissionId: Int, chosenLabel: String): Boolean {
        val idx = entries.indexOfLast { it.type == "permission" && it.permissionId == permissionId }
        if (idx < 0) return false
        entries[idx] = entries[idx].copy(chosen = chosenLabel)
        return true
    }

    fun cancelPendingPermissions(): Boolean {
        var changed = false
        for (i in entries.indices) {
            val e = entries[i]
            if ((e.type == "permission" || e.type == "elicitation") && e.chosen == null) {
                entries[i] = e.copy(chosen = "Cancelled")
                changed = true
            }
        }
        return changed
    }

    fun pushElicitation(
        elicitationId: Int,
        title: String,
        fields: List<AgentFormField>?,
        urlElicitation: AgentUrlElicitation?,
    ) {
        sealed = true
        entries.add(AgentEntry.elicitation(elicitationId, title, fields, urlElicitation))
    }

    fun resolveElicitation(elicitationId: Int, chosenLabel: String): Boolean {
        val idx = entries.indexOfLast { it.type == "elicitation" && it.elicitationId == elicitationId }
        if (idx < 0) return false
        entries[idx] = entries[idx].copy(chosen = chosenLabel)
        return true
    }

    fun upsertSubagent(subagentId: String, update: JsonObject): Boolean {
        val stateObj = update.obj("state")
        val status = when (stateObj?.str("state")) {
            "running" -> "running"
            "idle" -> when (stateObj.str("stopReason")) {
                "error" -> "failed"
                "cancelled" -> "cancelled"
                else -> "done"
            }
            else -> null
        }
        val existingIdx = subagentsById[subagentId]
        if (existingIdx == null) {
            val card = AgentEntry.subagent(
                subagentId = subagentId,
                title = update.str("title"),
                description = update.str("description"),
                subagentStatus = status ?: "running",
            )
            subagentsById[subagentId] = entries.size
            entries.add(card)
            return true
        }
        val prev = entries[existingIdx]
        val nextStatus = status ?: prev.subagentStatus ?: "running"
        val endedMs = if (nextStatus != "running") (prev.endedMs ?: System.currentTimeMillis()) else null
        entries[existingIdx] = prev.copy(
            title = update.str("title") ?: prev.title,
            description = update.str("description") ?: prev.description,
            subagentStatus = nextStatus,
            endedMs = endedMs,
        )
        return true
    }

    fun updateSubagentStats(subagentId: String, toolsCount: Int, activity: String?, reply: String?) {
        val idx = subagentsById[subagentId] ?: return
        val prev = entries[idx]
        entries[idx] = prev.copy(
            toolsCount = toolsCount,
            activity = activity ?: prev.activity,
            reply = reply ?: prev.reply,
        )
    }

    fun truncateBefore(entryIndex: Int): String? {
        if (entryIndex !in entries.indices) return null
        val text = if (entries[entryIndex].type == "user") entries[entryIndex].text else null
        entries.subList(entryIndex, entries.size).clear()
        rebuildIndexes()
        sealed = true
        return text
    }

    fun lastUserText(): String? = entries.lastOrNull { it.type == "user" }?.text

    fun pushError(message: String, warning: Boolean = false) {
        sealed = true
        entries.add(AgentEntry.error(message, warning))
    }

    fun apply(update: JsonObject): Boolean {
        val kind = update.str("sessionUpdate") ?: return false
        return when (kind) {
            "agent_message_chunk", "agent_thought_chunk" -> {
                val text = contentText(update.get("content")) ?: return false
                appendText(isThought = kind == "agent_thought_chunk", text = text)
                true
            }

            "tool_call" -> {
                val id = update.str("toolCallId") ?: return false
                val base = AgentEntry.tool(
                    id = id,
                    title = update.str("title") ?: "",
                    kind = update.str("kind") ?: "other",
                    status = parseToolStatus(update.str("status")) ?: AgentToolStatus.PENDING,
                    locations = parseLocations(update.arr("locations")),
                )
                val merged = mergeTool(base, update)
                val existing = toolsById[id]
                if (existing != null) {
                    entries[existing] = merged
                } else {
                    toolsById[id] = entries.size
                    entries.add(merged)
                }
                true
            }

            "tool_call_update" -> {
                val id = update.str("toolCallId") ?: return false
                val idx = toolsById[id] ?: return false
                entries[idx] = mergeTool(entries[idx], update)
                true
            }

            "plan" -> {
                val items = update.arr("entries")?.mapNotNull { el ->
                    val o = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
                    AgentPlanItem(
                        content = o.str("content") ?: "",
                        status = o.str("status") ?: "pending",
                    )
                }.orEmpty()
                val explanation = update.str("explanation")?.trim()?.takeIf { it.isNotEmpty() }
                val entry = AgentEntry.plan(items, explanation)
                val existing = planIndex
                if (existing != null) {
                    entries[existing] = entry
                } else {
                    planIndex = entries.size
                    entries.add(entry)
                }
                true
            }

            "notice" -> {
                val title = update.str("title") ?: ""
                val description = update.str("description") ?: ""
                if (isIgnoredNotice(title, description)) {
                    return false
                }
                entries.add(
                    AgentEntry.notice(
                        title = title,
                        description = description,
                        severity = update.str("severity")?.takeIf { it.isNotBlank() } ?: "info",
                    ),
                )
                true
            }

            "subagent_update" -> {
                val subId = update.str("sessionId") ?: return false
                upsertSubagent(subId, update)
            }

            else -> false
        }
    }

    private fun appendText(isThought: Boolean, text: String) {
        val targetType = if (isThought) "thought" else "agent"
        val wasSealed = sealed
        sealed = false
        val last = entries.lastOrNull()
        if (!wasSealed && last != null && last.type == targetType) {
            entries[entries.lastIndex] = last.copy(text = (last.text ?: "") + text)
        } else {
            entries.add(if (isThought) AgentEntry.thought(text) else AgentEntry.agent(text))
        }
    }

    private fun mergeTool(base: AgentEntry, update: JsonObject): AgentEntry {
        var title = update.str("title") ?: base.title ?: ""
        var kind = update.str("kind") ?: base.kind ?: "other"
        var locations = update.arr("locations")?.let(::parseLocations) ?: base.locations.orEmpty()
        var status = parseToolStatus(update.str("status")) ?: base.status ?: AgentToolStatus.PENDING
        var endedMs = base.endedMs
        var command = base.command
        var description = base.description
        var output = base.output
        val diffs = base.diffs.orEmpty().toMutableList()

        val raw = update.obj("rawInput")
        if (kind == "other" && raw != null) {
            val filePath = raw.str("file_path")?.trim()?.takeIf { it.isNotEmpty() }
            val cmd = (raw.str("command") ?: raw.str("cmd"))?.trim()?.takeIf { it.isNotEmpty() }
            val pattern = raw.str("pattern")?.trim()?.takeIf { it.isNotEmpty() }
            val writes = listOf("content", "new_string", "old_string", "edits").any { raw.has(it) }
            when {
                filePath != null -> {
                    kind = if (writes) "edit" else "read"
                    if (filePath !in locations) locations = locations + filePath
                    if (isBareToolName(title)) title = filePath.substringAfterLast('/').substringAfterLast('\\')
                }
                cmd != null -> kind = "execute"
                pattern != null -> {
                    kind = "search"
                    if (isBareToolName(title)) title = pattern
                }
            }
        }

        if ((status == AgentToolStatus.COMPLETED || status == AgentToolStatus.FAILED) && endedMs == null) {
            endedMs = System.currentTimeMillis()
        }

        raw?.str("description")?.trim()?.takeIf { kind == "execute" && it.isNotEmpty() }?.let {
            description = it
        }
        val rawCmd = raw?.get("command") ?: raw?.get("cmd")
        if (rawCmd != null) {
            extractCommand(rawCmd)?.let { command = it }
        }

        update.arr("content")?.let { contentArr ->
            val texts = mutableListOf<String>()
            val newDiffs = mutableListOf<AgentToolDiff>()
            for (el in contentArr) {
                val item = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: continue
                when (item.str("type")) {
                    "content" -> contentText(item.get("content"))?.let(texts::add)
                    "text" -> item.str("text")?.let(texts::add)
                    "diff" -> parseDiff(item, raw)?.let(newDiffs::add)
                }
            }
            if (texts.isNotEmpty()) {
                output = truncateTail(texts.joinToString("\n"), MAX_OUTPUT)
            }
            if (newDiffs.isNotEmpty()) {
                diffs.clear()
                diffs.addAll(newDiffs)
            }
        }

        return base.copy(
            title = title,
            kind = kind,
            status = status,
            locations = locations,
            output = output,
            diffs = diffs,
            endedMs = endedMs,
            command = command,
            description = description,
        )
    }

    companion object {
        const val MAX_OUTPUT = 64 * 1024

        private fun parseToolStatus(raw: String?): AgentToolStatus? = when (raw) {
            "pending" -> AgentToolStatus.PENDING
            "in_progress", "running" -> AgentToolStatus.RUNNING
            "completed" -> AgentToolStatus.COMPLETED
            "failed", "error" -> AgentToolStatus.FAILED
            else -> null
        }

        private fun parseLocations(arr: JsonArray?): List<String> = arr?.mapNotNull { el ->
            el.takeIf(JsonElement::isJsonObject)?.asJsonObject?.str("path")?.takeIf { it.isNotBlank() }
        }.orEmpty()

        private fun contentText(content: JsonElement?): String? {
            if (content == null || content.isJsonNull) return null
            if (content.isJsonPrimitive && content.asJsonPrimitive.isString) return content.asString
            val obj = content.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return null
            if (obj.str("type") == "text") return obj.str("text")
            return obj.str("text")
        }

        private fun extractCommand(el: JsonElement): String? = when {
            el.isJsonPrimitive && el.asJsonPrimitive.isString -> el.asString.trim().takeIf { it.isNotEmpty() }
            el.isJsonArray -> el.asJsonArray.mapNotNull {
                it.takeIf(JsonElement::isJsonPrimitive)?.asString
            }.joinToString(" ").trim().takeIf { it.isNotEmpty() }
            else -> null
        }

        private fun splitDiffLines(text: String?): List<String> =
            if (text.isNullOrEmpty()) emptyList() else text.replace("\r\n", "\n").removeSuffix("\n").split('\n')

        private fun diffFromUnified(path: String, unified: String): AgentToolDiff {
            var added = 0
            var removed = 0
            val lines = unified.replace("\r\n", "\n").trimEnd('\n').lineSequence()
            for (line in lines) {
                when {
                    line.startsWith("+++") || line.startsWith("---") || line.startsWith("@@") -> Unit
                    line.startsWith("+") -> added++
                    line.startsWith("-") -> removed++
                }
            }
            return AgentToolDiff(
                path = path,
                added = added,
                removed = removed,
                patch = unified.replace("\r\n", "\n").trimEnd('\n').takeIf { it.isNotBlank() },
            )
        }

        private fun parseDiff(item: JsonObject, rawInput: JsonObject? = null): AgentToolDiff? {
            val path = item.str("path") ?: return null
            item.str("unifiedDiff")?.takeIf { it.isNotBlank() }?.let {
                return diffFromUnified(path, it)
            }
            var oldText = item.str("oldText") ?: item.str("old")
            var newText = item.str("newText") ?: item.str("new")
            if (oldText.isNullOrEmpty() && newText.isNullOrEmpty() && rawInput != null) {
                val rawPath = rawInput.str("file_path")
                if (rawPath == null || rawPath == path || path.endsWith("/$rawPath") || rawPath.endsWith("/$path")) {
                    oldText = rawInput.str("old_string") ?: oldText
                    newText = rawInput.str("new_string") ?: newText
                }
            }
            if (oldText.isNullOrEmpty() && newText.isNullOrEmpty()) {
                return AgentToolDiff(path = path, added = 0, removed = 0, patch = null)
            }
            val oldLines = splitDiffLines(oldText)
            val newLines = splitDiffLines(newText)
            var added = 0
            var removed = 0
            val patch = buildString {
                if (oldText != null) {
                    val maxLen = maxOf(oldLines.size, newLines.size)
                    var prefix = 0
                    while (prefix < oldLines.size && prefix < newLines.size && oldLines[prefix] == newLines[prefix]) {
                        prefix++
                    }
                    var suffix = 0
                    while (suffix < oldLines.size - prefix &&
                        suffix < newLines.size - prefix &&
                        oldLines[oldLines.size - 1 - suffix] == newLines[newLines.size - 1 - suffix]
                    ) {
                        suffix++
                    }
                    val oldStart = prefix
                    val oldEnd = oldLines.size - suffix
                    val newEnd = newLines.size - suffix
                    val ctxStart = maxOf(0, prefix - 2)
                    val ctxEnd = minOf(maxLen, suffix)
                    for (i in ctxStart until oldStart) {
                        append(" ").append(oldLines[i]).append("\n")
                    }
                    for (i in oldStart until oldEnd) {
                        removed++
                        append("-").append(oldLines[i]).append("\n")
                    }
                    for (i in oldStart until newEnd) {
                        added++
                        append("+").append(newLines[i]).append("\n")
                    }
                    val tailStart = newLines.size - suffix
                    for (i in tailStart until minOf(newLines.size, tailStart + minOf(2, ctxEnd))) {
                        append(" ").append(newLines[i]).append("\n")
                    }
                } else {
                    for (line in newLines) {
                        added++
                        append("+").append(line).append("\n")
                    }
                }
            }.trimEnd('\n')
            return AgentToolDiff(
                path = path,
                added = added,
                removed = removed,
                patch = patch.takeIf { it.isNotBlank() },
            )
        }

        private fun isBareToolName(title: String): Boolean =
            title.isBlank() || title.none { it == ' ' || it == '/' || it == '\\' || it == ':' }

        private fun isIgnoredNotice(title: String, description: String): Boolean {
            val combined = "$title\n$description"
            return combined.contains("auto-mode-classifier-billing") ||
                combined.contains("no longer charge for classifier requests")
        }

        internal fun truncateTail(text: String, maxChars: Int): String =
            if (text.length <= maxChars) text else "…(truncated)\n" + text.substring(text.length - maxChars)
    }
}
