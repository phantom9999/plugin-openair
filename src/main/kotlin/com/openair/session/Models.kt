package com.openair.session

import com.google.gson.annotations.SerializedName

enum class AgentStatus {
    @SerializedName("starting") STARTING,
    @SerializedName("running") RUNNING,
    @SerializedName("needsInput") NEEDS_INPUT,
    @SerializedName("ready") READY,
    @SerializedName("failed") FAILED,
    @SerializedName("limited") LIMITED,
    @SerializedName("archived") ARCHIVED;

    fun isBusy(): Boolean = this == STARTING || this == RUNNING || this == NEEDS_INPUT
}

enum class AgentConfigVia {
    @SerializedName("option") OPTION,
    @SerializedName("mode") MODE,
    @SerializedName("model") MODEL,
}

data class AgentConfigValue(
    val value: String,
    val name: String,
    val description: String? = null,
)

data class AgentConfigOption(
    val id: String,
    val name: String,
    val description: String? = null,
    val category: String? = null,
    val current: String? = null,
    val defaultValue: String? = null,
    val values: List<AgentConfigValue> = emptyList(),
    val via: AgentConfigVia = AgentConfigVia.OPTION,
    val isBoolean: Boolean = false,
)

data class AgentConfigChoice(
    val id: String,
    val value: String,
)

data class AgentCommand(
    val name: String,
    val description: String = "",
    val hint: String? = null,
    val source: String = "command",
)

data class AgentCost(
    val amount: Double,
    val currency: String = "USD",
)

data class AgentUsage(
    val used: Long,
    val size: Long,
    val cost: AgentCost? = null,
)

data class AgentCapabilities(
    val images: Boolean = false,
    val fork: Boolean = false,
    val loadSession: Boolean = false,
    val embeddedContext: Boolean = false,
)

data class AgentImage(
    val mimeType: String,
    val data: String,
    val name: String? = null,
)

data class AgentPromptPayload(
    val text: String,
    val files: List<String> = emptyList(),
    val images: List<AgentImage> = emptyList(),
)

data class AgentChange(
    val path: String,
    val status: String,
    val added: Int,
    val removed: Int,
    val canRollback: Boolean,
)

data class AgentQueued(
    val id: String,
    val text: String,
)

enum class AgentToolStatus {
    @SerializedName("pending") PENDING,
    @SerializedName("running") RUNNING,
    @SerializedName("completed") COMPLETED,
    @SerializedName("failed") FAILED,
}

data class AgentToolDiff(
    val path: String,
    val added: Int,
    val removed: Int,
    val patch: String? = null,
)

data class AgentPlanItem(
    val content: String,
    val status: String,
)

data class AgentPermissionOption(
    val id: String,
    val name: String,
    val kind: String,
)

data class AgentFormOption(
    val value: String,
    val label: String,
    val description: String = "",
)

data class AgentFormField(
    val name: String,
    val title: String,
    val description: String = "",
    val required: Boolean = false,
    val kind: String,
    val options: List<AgentFormOption> = emptyList(),
    val defaultValues: List<String> = emptyList(),
)

data class AgentUrlElicitation(
    val elicitationId: String,
    val url: String,
)

data class ExternalSessionInfo(
    val providerId: String,
    val sessionId: String,
    val title: String,
    val cwd: String,
    val updatedMs: Long? = null,
)

/**
 * Flat JSON-friendly representation of a conversation timeline entry.
 * `type` is one of: "user", "agent", "thought", "tool", "plan", "permission", "notice", "error".
 */
data class AgentEntry(
    val type: String,
    val text: String? = null,
    val attachments: List<String>? = null,
    val images: List<AgentImage>? = null,
    val sentMs: Long? = null,
    val doneMs: Long? = null,
    // thought
    val startedMs: Long? = null,
    // tool
    val id: String? = null,
    val title: String? = null,
    val kind: String? = null,
    val status: AgentToolStatus? = null,
    val locations: List<String>? = null,
    val output: String? = null,
    val diffs: List<AgentToolDiff>? = null,
    val endedMs: Long? = null,
    val command: String? = null,
    val description: String? = null,
    // plan
    val items: List<AgentPlanItem>? = null,
    val explanation: String? = null,
    // permission
    val permissionId: Int? = null,
    val options: List<AgentPermissionOption>? = null,
    val chosen: String? = null,
    // subagent
    val subagentId: String? = null,
    val subagentStatus: String? = null,
    val prompt: String? = null,
    val reply: String? = null,
    val toolsCount: Int? = null,
    val activity: String? = null,
    // elicitation
    val elicitationId: Int? = null,
    val formFields: List<AgentFormField>? = null,
    val urlElicitation: AgentUrlElicitation? = null,
    // notice / error
    val severity: String? = null,
    val message: String? = null,
    val warning: Boolean? = null,
) {
    companion object {
        fun user(
            text: String,
            sentMs: Long = System.currentTimeMillis(),
            attachments: List<String>? = null,
            images: List<AgentImage>? = null,
        ) = AgentEntry(
            type = "user",
            text = text,
            attachments = attachments?.takeIf { it.isNotEmpty() },
            images = images?.takeIf { it.isNotEmpty() },
            sentMs = sentMs,
        )

        fun agent(text: String, sentMs: Long = System.currentTimeMillis()) = AgentEntry(
            type = "agent",
            text = text,
            sentMs = sentMs,
        )

        fun thought(text: String, startedMs: Long = System.currentTimeMillis()) = AgentEntry(
            type = "thought",
            text = text,
            startedMs = startedMs,
        )

        fun tool(
            id: String,
            title: String,
            kind: String,
            status: AgentToolStatus,
            locations: List<String> = emptyList(),
            startedMs: Long? = System.currentTimeMillis(),
        ) = AgentEntry(
            type = "tool",
            id = id,
            title = title,
            kind = kind,
            status = status,
            locations = locations,
            diffs = emptyList(),
            startedMs = startedMs,
        )

        fun plan(items: List<AgentPlanItem>, explanation: String? = null) = AgentEntry(
            type = "plan",
            items = items,
            explanation = explanation,
        )

        fun permission(
            permissionId: Int,
            title: String,
            command: String? = null,
            options: List<AgentPermissionOption>,
            chosen: String? = null,
        ) = AgentEntry(
            type = "permission",
            permissionId = permissionId,
            title = title,
            command = command,
            options = options,
            chosen = chosen,
        )

        fun notice(title: String, description: String, severity: String = "info") = AgentEntry(
            type = "notice",
            title = title,
            description = description,
            severity = severity,
        )

        fun error(message: String, warning: Boolean = false) = AgentEntry(
            type = "error",
            message = message,
            warning = warning,
        )

        fun subagent(
            subagentId: String,
            title: String? = null,
            description: String? = null,
            subagentStatus: String = "running",
            startedMs: Long = System.currentTimeMillis(),
        ) = AgentEntry(
            type = "subagent",
            subagentId = subagentId,
            title = title,
            description = description,
            subagentStatus = subagentStatus,
            toolsCount = 0,
            startedMs = startedMs,
        )

        fun elicitation(
            elicitationId: Int,
            title: String,
            fields: List<AgentFormField>? = null,
            urlElicitation: AgentUrlElicitation? = null,
            chosen: String? = null,
        ) = AgentEntry(
            type = "elicitation",
            elicitationId = elicitationId,
            title = title,
            formFields = fields,
            urlElicitation = urlElicitation,
            chosen = chosen,
        )
    }
}

data class AgentTask(
    val id: String,
    val title: String,
    val provider: String,
    val model: String? = null,
    val status: AgentStatus = AgentStatus.STARTING,
    val cwd: String,
    val isolation: String = "local",
    val branch: String? = null,
    val baseBranch: String? = null,
    val applied: Boolean = false,
    val remoteSessionId: String? = null,
    val config: List<AgentConfigOption> = emptyList(),
    val commands: List<AgentCommand> = emptyList(),
    val usage: AgentUsage? = null,
    val queue: List<AgentQueued> = emptyList(),
    val capabilities: AgentCapabilities = AgentCapabilities(),
    val error: String? = null,
    val pinned: Boolean = false,
    val unread: Boolean = false,
    val createdMs: Long = System.currentTimeMillis(),
    val updatedMs: Long = System.currentTimeMillis(),
)

data class SavedTask(
    val task: AgentTask,
    val entries: List<AgentEntry>,
    val subagents: Map<String, List<AgentEntry>>? = null,
)

data class ProviderSnapshot(
    val id: String,
    val name: String,
    val command: String,
    val installed: Boolean,
    val loginHint: String,
    val agentVersion: String? = null,
    val protocol: String? = null,
    val config: List<AgentConfigOption> = emptyList(),
    val commands: List<AgentCommand> = emptyList(),
    val discovering: Boolean = false,
    val error: String? = null,
    val hidden: Boolean = false,
)
