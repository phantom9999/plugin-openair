package com.openair.session

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.util.concurrency.AppExecutorUtil
import com.openair.acp.AcpClient
import com.openair.acp.AcpConfigParser
import com.openair.acp.AcpEventListener
import com.openair.acp.ModelDiscoveryService
import com.openair.acp.ProviderRegistry
import com.openair.acp.arr
import com.openair.acp.obj
import com.openair.acp.str
import com.openair.settings.OpenAirSettings
import com.openair.vcs.ChangeTracker
import com.openair.vcs.NativeDiffOpener
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

interface TaskManagerListener {
    fun onTasksChanged() {}
    fun onTaskUpdated(task: AgentTask) {}
    fun onEntriesUpdated(taskId: String, entries: List<AgentEntry>) {}
    fun onChangesUpdated(taskId: String, changes: List<AgentChange>) {}
    fun onTaskDeleted(taskId: String) {}
    fun onProvidersChanged(providers: List<ProviderSnapshot>) {}
}

@Service(Service.Level.PROJECT)
class TaskManager(private val project: Project) : Disposable {
    private val store = TaskStore(project.basePath ?: "")
    private val discovery: ModelDiscoveryService
        get() = project.service<ModelDiscoveryService>()

    private val tasks = ConcurrentHashMap<String, TaskHolder>()
    private val listeners = CopyOnWriteArrayList<TaskManagerListener>()
    private val nextPermissionId = AtomicInteger(1)
    private val disposed = AtomicBoolean(false)
    private val workerExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "openair-task-worker").apply { isDaemon = true }
    }

    private class PendingPermission(
        val future: CompletableFuture<JsonObject>,
        val options: List<AgentPermissionOption>,
    )

    private class LiveSession(
        val client: AcpClient,
        val remoteSessionId: String,
    )

    private class TaskHolder(
        @Volatile var task: AgentTask,
        val timeline: TimelineReducer,
        val changeTracker: ChangeTracker = ChangeTracker(),
    ) {
        val lock = Any()
        @Volatile var live: LiveSession? = null
        val pendingPermissions = ConcurrentHashMap<Int, PendingPermission>()
        var pendingChoices: MutableList<AgentConfigChoice> = mutableListOf()
        var flushFuture: ScheduledFuture<*>? = null
        var saveFuture: ScheduledFuture<*>? = null
        var idleFuture: ScheduledFuture<*>? = null
        @Volatile var cancelRequested = false
        @Volatile var dirtyEntries = false
    }

    init {
        for (saved in store.loadAll()) {
            tasks[saved.task.id] = TaskHolder(saved.task, TimelineReducer(saved.entries))
        }
    }

    fun addListener(listener: TaskManagerListener) {
        listeners.add(listener)
    }

    fun removeListener(listener: TaskManagerListener) {
        listeners.remove(listener)
    }

    fun listTasks(): List<AgentTask> = tasks.values
        .map { it.task }
        .sortedWith(compareByDescending<AgentTask> { it.pinned }.thenByDescending { it.updatedMs })

    fun getTask(taskId: String): AgentTask? = tasks[taskId]?.task

    fun getEntries(taskId: String): List<AgentEntry> = tasks[taskId]?.let { h ->
        synchronized(h.lock) { h.timeline.snapshot() }
    }.orEmpty()

    fun getChanges(taskId: String): List<AgentChange> {
        val holder = tasks[taskId] ?: return emptyList()
        val entries = synchronized(holder.lock) { holder.timeline.snapshot() }
        return holder.changeTracker.listChanges(Path.of(holder.task.cwd), entries)
    }

    fun openChangeDiff(taskId: String, relativePath: String) {
        val holder = tasks[taskId] ?: return
        val cwd = Path.of(holder.task.cwd)
        val snap = holder.changeTracker.getSnapshot(cwd, relativePath)
        NativeDiffOpener.openDiff(project, cwd, relativePath, snap?.content)
    }

    fun rollbackChange(taskId: String, relativePath: String): List<AgentChange> {
        val holder = tasks[taskId] ?: return emptyList()
        val cwd = Path.of(holder.task.cwd)
        val snap = holder.changeTracker.getSnapshot(cwd, relativePath) ?: return getChanges(taskId)
        val ok = NativeDiffOpener.rollbackFile(cwd, relativePath, snap)
        if (ok) {
            holder.changeTracker.clearSnapshot(cwd, relativePath)
        }
        val updated = getChanges(taskId)
        notifyChangesUpdated(taskId, updated)
        return updated
    }

    fun cycleThoughtLevel(taskId: String): Boolean {
        val holder = tasks[taskId] ?: return false
        val opt = synchronized(holder.lock) {
            holder.task.config.firstOrNull { it.category == "thought_level" && it.values.size > 1 }
        } ?: return false
        val idx = opt.values.indexOfFirst { it.value == opt.current }
        val nextValue = opt.values[(idx + 1) % opt.values.size].value
        setTaskConfig(taskId, opt.id, nextValue)
        return true
    }

    fun providerSnapshots(): List<ProviderSnapshot> = discovery.snapshots()

    fun discoverModels(providerId: String, force: Boolean = false) {
        discovery.discoverAsync(providerId, force) {
            notifyProvidersChanged()
        }
    }

    fun refreshProviders() {
        notifyProvidersChanged()
    }

    fun createTask(
        providerId: String,
        promptText: String,
        choices: List<AgentConfigChoice> = emptyList(),
    ): AgentTask = createTask(providerId, AgentPromptPayload(text = promptText), choices)

    fun createTask(
        providerId: String,
        payload: AgentPromptPayload,
        choices: List<AgentConfigChoice> = emptyList(),
    ): AgentTask {
        val spec = ProviderRegistry.findSpec(providerId)
            ?: throw IllegalArgumentException("Unknown agent provider: $providerId")
        val now = System.currentTimeMillis()
        val id = "task-${UUID.randomUUID().toString().take(8)}"
        val title = deriveTitle(payload.text)
        val cachedConfig = discovery.cachedConfig(providerId)
        val appliedConfig = applyChoices(cachedConfig, choices)
        val selectedModel = appliedConfig.firstOrNull { it.category == "model" }?.current
            ?: choices.firstOrNull { it.id == "model" }?.value
        val cwd = project.basePath ?: System.getProperty("user.home")

        val task = AgentTask(
            id = id,
            title = title,
            provider = spec.id,
            model = selectedModel,
            status = AgentStatus.STARTING,
            cwd = cwd,
            config = appliedConfig,
            createdMs = now,
            updatedMs = now,
        )
        val holder = TaskHolder(task, TimelineReducer())
        synchronized(holder.lock) {
            holder.pendingChoices.addAll(choices)
            holder.timeline.pushUser(payload.text, payload.files, payload.images)
        }
        tasks[id] = holder
        persistNow(holder)
        notifyTasksChanged()
        notifyEntries(holder)
        notifyTaskUpdated(holder)

        workerExecutor.submit {
            runTurn(holder, payload)
        }
        return task
    }

    fun sendMessage(taskId: String, text: String) =
        sendMessage(taskId, AgentPromptPayload(text = text))

    fun sendMessage(taskId: String, payload: AgentPromptPayload) {
        val trimmed = payload.text.trim()
        if (trimmed.isEmpty() && payload.files.isEmpty() && payload.images.isEmpty()) return
        val normalized = payload.copy(text = trimmed)
        val holder = tasks[taskId] ?: return
        val shouldQueue: Boolean
        synchronized(holder.lock) {
            cancelIdleTimer(holder)
            if (holder.task.status.isBusy()) {
                val queued = AgentQueued(id = "q-${UUID.randomUUID().toString().take(8)}", text = trimmed)
                holder.task = holder.task.copy(
                    queue = holder.task.queue + queued,
                    updatedMs = System.currentTimeMillis(),
                )
                shouldQueue = true
            } else {
                holder.timeline.pushUser(normalized.text, normalized.files, normalized.images)
                holder.task = holder.task.copy(
                    status = AgentStatus.RUNNING,
                    error = null,
                    unread = false,
                    updatedMs = System.currentTimeMillis(),
                )
                shouldQueue = false
            }
        }
        if (shouldQueue) {
            scheduleSave(holder)
            notifyTaskUpdated(holder)
            notifyTasksChanged()
            return
        }
        persistNow(holder)
        notifyEntries(holder)
        notifyTaskUpdated(holder)
        notifyTasksChanged()
        workerExecutor.submit {
            runTurn(holder, normalized)
        }
    }

    fun stopTurn(taskId: String) {
        val holder = tasks[taskId] ?: return
        holder.cancelRequested = true
        val live = holder.live
        if (live != null) {
            live.client.cancel(live.remoteSessionId)
        }
        cancelAllPermissions(holder)
        synchronized(holder.lock) {
            if (holder.task.status == AgentStatus.NEEDS_INPUT) {
                holder.task = holder.task.copy(
                    status = AgentStatus.RUNNING,
                    updatedMs = System.currentTimeMillis(),
                )
            }
        }
        notifyEntries(holder)
        notifyTaskUpdated(holder)
    }

    fun answerPermission(taskId: String, permissionId: Int, optionId: String?) {
        val holder = tasks[taskId] ?: return
        val pending = holder.pendingPermissions.remove(permissionId) ?: return
        val chosenOption = optionId?.let { id -> pending.options.firstOrNull { it.id == id } }
        val response = if (chosenOption != null) {
            JsonObject().apply {
                add("outcome", JsonObject().apply {
                    addProperty("outcome", "selected")
                    addProperty("optionId", chosenOption.id)
                })
            }
        } else {
            JsonObject().apply {
                add("outcome", JsonObject().apply {
                    addProperty("outcome", "cancelled")
                })
            }
        }
        val label = chosenOption?.name ?: "Cancelled"
        synchronized(holder.lock) {
            holder.timeline.resolvePermission(permissionId, label)
            if (holder.pendingPermissions.isEmpty() && holder.task.status == AgentStatus.NEEDS_INPUT) {
                holder.task = holder.task.copy(
                    status = AgentStatus.RUNNING,
                    updatedMs = System.currentTimeMillis(),
                )
            }
        }
        pending.future.complete(response)
        scheduleSave(holder)
        notifyEntries(holder)
        notifyTaskUpdated(holder)
        notifyTasksChanged()
    }

    fun setTaskConfig(taskId: String, optionId: String, value: String) {
        val holder = tasks[taskId] ?: return
        val option: AgentConfigOption?
        val live: LiveSession?
        synchronized(holder.lock) {
            val updated = holder.task.config.map { opt ->
                if (opt.id == optionId) opt.copy(current = value) else opt
            }
            option = holder.task.config.firstOrNull { it.id == optionId }
            val model = updated.firstOrNull { it.category == "model" }?.current ?: holder.task.model
            holder.task = holder.task.copy(
                config = updated,
                model = model,
                updatedMs = System.currentTimeMillis(),
            )
            val existingChoiceIdx = holder.pendingChoices.indexOfFirst { it.id == optionId }
            if (existingChoiceIdx >= 0) {
                holder.pendingChoices[existingChoiceIdx] = AgentConfigChoice(optionId, value)
            } else {
                holder.pendingChoices.add(AgentConfigChoice(optionId, value))
            }
            live = holder.live
        }
        scheduleSave(holder)
        notifyTaskUpdated(holder)

        if (live != null && option != null && !live.client.isClosed()) {
            workerExecutor.submit {
                try {
                    val reply = live.client.setConfig(live.remoteSessionId, option, value)
                        .get(CONFIG_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    reply.arr("configOptions")?.let { arr ->
                        synchronized(holder.lock) {
                            val merged = AcpConfigParser.mergeUpdate(holder.task.config, arr)
                            val model = merged.firstOrNull { it.category == "model" }?.current ?: holder.task.model
                            holder.task = holder.task.copy(config = merged, model = model)
                        }
                        notifyTaskUpdated(holder)
                    }
                } catch (_: Exception) {
                    // Choice stays pending for next session reload if live setter failed.
                }
            }
        }
    }

    fun removeQueued(taskId: String, queueId: String) {
        val holder = tasks[taskId] ?: return
        synchronized(holder.lock) {
            holder.task = holder.task.copy(
                queue = holder.task.queue.filterNot { it.id == queueId },
                updatedMs = System.currentTimeMillis(),
            )
        }
        scheduleSave(holder)
        notifyTaskUpdated(holder)
    }

    fun sendQueuedNow(taskId: String, queueId: String) {
        val holder = tasks[taskId] ?: return
        val item = synchronized(holder.lock) {
            val found = holder.task.queue.firstOrNull { it.id == queueId } ?: return
            holder.task = holder.task.copy(
                queue = listOf(found) + holder.task.queue.filterNot { it.id == queueId },
            )
            found
        }
        if (holder.task.status.isBusy()) {
            stopTurn(taskId)
        } else {
            removeQueued(taskId, item.id)
            sendMessage(taskId, item.text)
        }
    }

    fun renameTask(taskId: String, newTitle: String) {
        val title = newTitle.trim()
        if (title.isEmpty()) return
        val holder = tasks[taskId] ?: return
        synchronized(holder.lock) {
            holder.task = holder.task.copy(title = title, updatedMs = System.currentTimeMillis())
        }
        scheduleSave(holder)
        notifyTaskUpdated(holder)
        notifyTasksChanged()
    }

    fun setPinned(taskId: String, pinned: Boolean) {
        val holder = tasks[taskId] ?: return
        synchronized(holder.lock) {
            holder.task = holder.task.copy(pinned = pinned, updatedMs = System.currentTimeMillis())
        }
        scheduleSave(holder)
        notifyTaskUpdated(holder)
        notifyTasksChanged()
    }

    fun setArchived(taskId: String, archived: Boolean) {
        val holder = tasks[taskId] ?: return
        synchronized(holder.lock) {
            if (archived && holder.task.status.isBusy()) {
                return
            }
            holder.task = holder.task.copy(
                status = if (archived) AgentStatus.ARCHIVED else AgentStatus.READY,
                unread = false,
                updatedMs = System.currentTimeMillis(),
            )
        }
        if (archived) releaseLive(holder)
        scheduleSave(holder)
        notifyTaskUpdated(holder)
        notifyTasksChanged()
    }

    fun deleteTask(taskId: String) {
        val holder = tasks.remove(taskId) ?: return
        cancelFlushAndSave(holder)
        cancelIdleTimer(holder)
        cancelAllPermissions(holder)
        releaseLive(holder)
        store.delete(taskId)
        listeners.forEach { it.onTaskDeleted(taskId) }
        notifyTasksChanged()
    }

    fun markRead(taskId: String) {
        val holder = tasks[taskId] ?: return
        val changed = synchronized(holder.lock) {
            if (!holder.task.unread) false
            else {
                holder.task = holder.task.copy(unread = false)
                true
            }
        }
        if (changed) {
            scheduleSave(holder)
            notifyTaskUpdated(holder)
            notifyTasksChanged()
        }
    }

    private fun runTurn(holder: TaskHolder, payload: AgentPromptPayload) {
        holder.cancelRequested = false
        try {
            val live = ensureLiveSession(holder)
            applyPendingChoices(holder, live)

            synchronized(holder.lock) {
                holder.timeline.seal()
                holder.task = holder.task.copy(
                    status = AgentStatus.RUNNING,
                    error = null,
                    updatedMs = System.currentTimeMillis(),
                )
            }
            notifyTaskUpdated(holder)
            notifyTasksChanged()

            live.client.prompt(live.remoteSessionId, payload, Path.of(holder.task.cwd)).get()

            synchronized(holder.lock) {
                holder.timeline.markLastUserDone()
                holder.task = holder.task.copy(
                    status = AgentStatus.READY,
                    unread = true,
                    updatedMs = System.currentTimeMillis(),
                )
            }
        } catch (e: Exception) {
            val msg = e.cause?.message ?: e.message ?: "Turn failed"
            if (!holder.cancelRequested && !disposed.get()) {
                synchronized(holder.lock) {
                    holder.timeline.pushError(msg)
                    holder.task = holder.task.copy(
                        status = AgentStatus.FAILED,
                        error = msg,
                        unread = true,
                        updatedMs = System.currentTimeMillis(),
                    )
                }
            } else {
                synchronized(holder.lock) {
                    holder.timeline.markLastUserDone()
                    holder.task = holder.task.copy(
                        status = AgentStatus.READY,
                        updatedMs = System.currentTimeMillis(),
                    )
                }
            }
        } finally {
            cancelAllPermissions(holder)
            flushNow(holder)
            persistNow(holder)
            notifyTaskUpdated(holder)
            notifyTasksChanged()
            notifyChangesUpdated(holder.task.id, getChanges(holder.task.id))
            runCatching { VirtualFileManager.getInstance().asyncRefresh() }

            if (!disposed.get()) {
                val next = synchronized(holder.lock) {
                    if (holder.task.queue.isNotEmpty() && !holder.cancelRequested) {
                        val first = holder.task.queue.first()
                        holder.task = holder.task.copy(
                            queue = holder.task.queue.drop(1),
                            status = AgentStatus.RUNNING,
                            updatedMs = System.currentTimeMillis(),
                        )
                        holder.timeline.pushUser(first.text)
                        first
                    } else {
                        null
                    }
                }
                if (next != null) {
                    notifyEntries(holder)
                    notifyTaskUpdated(holder)
                    workerExecutor.submit { runTurn(holder, AgentPromptPayload(text = next.text)) }
                } else {
                    scheduleIdleRelease(holder)
                }
            }
        }
    }

    private fun ensureLiveSession(holder: TaskHolder): LiveSession {
        holder.live?.let { existing ->
            if (!existing.client.isClosed()) return existing
        }
        val spec = ProviderRegistry.findSpec(holder.task.provider)
            ?: throw IllegalStateException("Unknown agent provider: ${holder.task.provider}")
        val cwd = Path.of(holder.task.cwd)
        val listener = object : AcpEventListener {
            override fun onSessionUpdate(sessionId: String, update: JsonObject) {
                handleSessionUpdate(holder, update)
            }

            override fun onPermissionRequest(sessionId: String, params: JsonObject): JsonObject {
                return handlePermissionRequest(holder, params)
            }

            override fun onClosed(stderrTail: String) {
                holder.live = null
                cancelAllPermissions(holder)
            }
        }
        val client = AcpClient.connect(spec, cwd, listener)
        val existingRemoteId = holder.task.remoteSessionId
        val sessionResp = if (existingRemoteId != null && client.negotiated.loadSession) {
            try {
                client.loadOrResumeSession(existingRemoteId, cwd).get(SESSION_OPEN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (_: Exception) {
                client.newSession(cwd).get(SESSION_OPEN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }
        } else {
            client.newSession(cwd).get(SESSION_OPEN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        }
        val remoteId = sessionResp.str("sessionId") ?: existingRemoteId
            ?: throw IllegalStateException("${spec.name} did not return a sessionId.")

        val options = AcpConfigParser.optionsOf(sessionResp)
        val commands = AcpConfigParser.commandsOf(sessionResp, spec.id)
        synchronized(holder.lock) {
            val finalConfig = if (options.isNotEmpty()) options else holder.task.config
            val model = finalConfig.firstOrNull { it.category == "model" }?.current ?: holder.task.model
            holder.task = holder.task.copy(
                remoteSessionId = remoteId,
                config = finalConfig,
                commands = if (commands.isNotEmpty()) commands else holder.task.commands,
                model = model,
                capabilities = AgentCapabilities(
                    images = client.negotiated.supportsImage,
                    fork = client.negotiated.supportsFork,
                    loadSession = client.negotiated.loadSession,
                    embeddedContext = client.negotiated.supportsEmbeddedContext,
                ),
                updatedMs = System.currentTimeMillis(),
            )
        }
        val live = LiveSession(client, remoteId)
        holder.live = live
        notifyTaskUpdated(holder)
        return live
    }

    private fun applyPendingChoices(holder: TaskHolder, live: LiveSession) {
        val choices: List<AgentConfigChoice>
        synchronized(holder.lock) {
            choices = holder.pendingChoices.toList()
            holder.pendingChoices.clear()
        }
        for (choice in choices) {
            val opt = holder.task.config.firstOrNull { it.id == choice.id } ?: continue
            if (opt.current == choice.value) continue
            try {
                val reply = live.client.setConfig(live.remoteSessionId, opt, choice.value)
                    .get(CONFIG_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                synchronized(holder.lock) {
                    val freshArr = reply.arr("configOptions")
                    val nextConfig = if (freshArr != null) {
                        AcpConfigParser.mergeUpdate(holder.task.config, freshArr)
                    } else {
                        holder.task.config.map { if (it.id == choice.id) it.copy(current = choice.value) else it }
                    }
                    val model = nextConfig.firstOrNull { it.category == "model" }?.current ?: holder.task.model
                    holder.task = holder.task.copy(config = nextConfig, model = model)
                }
            } catch (_: Exception) {
                // Keep session usable if a single config option was rejected.
            }
        }
    }

    private fun handleSessionUpdate(holder: TaskHolder, update: JsonObject) {
        when (update.str("sessionUpdate")) {
            "config_option_update" -> {
                val arr = update.arr("configOptions") ?: return
                synchronized(holder.lock) {
                    val merged = AcpConfigParser.mergeUpdate(holder.task.config, arr)
                    val model = merged.firstOrNull { it.category == "model" }?.current ?: holder.task.model
                    holder.task = holder.task.copy(config = merged, model = model)
                }
                notifyTaskUpdated(holder)
            }

            "current_mode_update" -> {
                val modeId = update.str("currentModeId") ?: return
                synchronized(holder.lock) {
                    holder.task = holder.task.copy(
                        config = AcpConfigParser.applyModeUpdate(holder.task.config, modeId),
                    )
                }
                notifyTaskUpdated(holder)
            }

            "available_commands_update" -> {
                val cmds = AcpConfigParser.commandsOf(update, holder.task.provider)
                synchronized(holder.lock) {
                    holder.task = holder.task.copy(commands = cmds)
                }
                notifyTaskUpdated(holder)
            }

            "usage_update" -> {
                val usage = AcpConfigParser.usageOf(update) ?: return
                synchronized(holder.lock) {
                    holder.task = holder.task.copy(usage = usage)
                }
                notifyTaskUpdated(holder)
            }

            "session_info_update" -> {
                val title = update.str("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return
                synchronized(holder.lock) {
                    holder.task = holder.task.copy(title = title)
                }
                notifyTaskUpdated(holder)
                notifyTasksChanged()
            }

            else -> {
                // Capture pre-edit snapshots before the tool mutates files on disk.
                val updateKind = update.str("sessionUpdate")
                if (updateKind == "tool_call" || updateKind == "tool_call_update") {
                    val toolKind = update.str("kind")
                    val cwd = Path.of(holder.task.cwd)
                    if (toolKind in listOf("edit", "delete", "move")) {
                        update.arr("locations")?.forEach { el ->
                            el.takeIf(JsonElement::isJsonObject)?.asJsonObject?.str("path")?.let {
                                holder.changeTracker.recordBeforeIfAbsent(cwd, it)
                            }
                        }
                    }
                    update.arr("content")?.forEach { el ->
                        val item = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@forEach
                        if (item.str("type") == "diff") {
                            item.str("path")?.let { holder.changeTracker.recordBeforeIfAbsent(cwd, it) }
                        }
                    }
                }
                val changed = synchronized(holder.lock) {
                    holder.timeline.apply(update)
                }
                if (changed) {
                    scheduleFlush(holder)
                    scheduleSave(holder)
                    if (updateKind == "tool_call_update" && update.str("status") == "completed") {
                        notifyChangesUpdated(holder.task.id, getChanges(holder.task.id))
                    }
                }
            }
        }
    }

    private fun handlePermissionRequest(holder: TaskHolder, params: JsonObject): JsonObject {
        val id = nextPermissionId.getAndIncrement()
        val tool = params.obj("toolCall")
        val title = tool?.str("title") ?: params.str("title") ?: "Permission required"
        val rawInput = tool?.obj("rawInput")
        val command = (rawInput?.str("command") ?: rawInput?.str("cmd"))?.takeIf { it.isNotBlank() }
        val options = params.arr("options")?.mapNotNull { el ->
            val o = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
            val optId = o.str("optionId") ?: o.str("id") ?: return@mapNotNull null
            AgentPermissionOption(
                id = optId,
                name = o.str("name") ?: optId,
                kind = o.str("kind") ?: "allow_once",
            )
        }.orEmpty()

        // Auto-approve when default approval mode is configured as bypass.
        val autoBypass = OpenAirSettings.instanceOrNull()?.state?.defaultApprovalMode == OpenAirSettings.APPROVAL_BYPASS
        if (autoBypass) {
            val allowOption = options.firstOrNull { it.kind.startsWith("allow") }
            if (allowOption != null) {
                synchronized(holder.lock) {
                    holder.timeline.pushPermission(id, title, command, options)
                    holder.timeline.resolvePermission(id, "Auto-approved (${allowOption.name})")
                }
                scheduleFlush(holder)
                scheduleSave(holder)
                return JsonObject().apply {
                    add("outcome", JsonObject().apply {
                        addProperty("outcome", "selected")
                        addProperty("optionId", allowOption.id)
                    })
                }
            }
        }

        val future = CompletableFuture<JsonObject>()
        holder.pendingPermissions[id] = PendingPermission(future, options)

        synchronized(holder.lock) {
            holder.timeline.pushPermission(id, title, command, options)
            holder.task = holder.task.copy(
                status = AgentStatus.NEEDS_INPUT,
                unread = true,
                updatedMs = System.currentTimeMillis(),
            )
        }
        flushNow(holder)
        notifyTaskUpdated(holder)
        notifyTasksChanged()
        scheduleSave(holder)

        return try {
            future.get()
        } catch (_: Exception) {
            JsonObject().apply {
                add("outcome", JsonObject().apply { addProperty("outcome", "cancelled") })
            }
        } finally {
            holder.pendingPermissions.remove(id)
        }
    }

    private fun cancelAllPermissions(holder: TaskHolder) {
        val cancelled = JsonObject().apply {
            add("outcome", JsonObject().apply { addProperty("outcome", "cancelled") })
        }
        holder.pendingPermissions.entries.toList().forEach { (id, pending) ->
            if (holder.pendingPermissions.remove(id, pending)) {
                pending.future.complete(cancelled)
            }
        }
        synchronized(holder.lock) {
            holder.timeline.cancelPendingPermissions()
        }
    }

    private fun scheduleFlush(holder: TaskHolder) {
        synchronized(holder.lock) {
            holder.dirtyEntries = true
            if (holder.flushFuture?.isDone == false) return
            holder.flushFuture = AppExecutorUtil.getAppScheduledExecutorService().schedule({
                flushNow(holder)
            }, FLUSH_DELAY_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun flushNow(holder: TaskHolder) {
        val snapshot: List<AgentEntry>?
        synchronized(holder.lock) {
            holder.flushFuture?.cancel(false)
            holder.flushFuture = null
            snapshot = if (holder.dirtyEntries) {
                holder.dirtyEntries = false
                holder.timeline.snapshot()
            } else {
                null
            }
        }
        if (snapshot != null) {
            listeners.forEach { it.onEntriesUpdated(holder.task.id, snapshot) }
        }
    }

    private fun scheduleSave(holder: TaskHolder) {
        synchronized(holder.lock) {
            holder.saveFuture?.cancel(false)
            holder.saveFuture = AppExecutorUtil.getAppScheduledExecutorService().schedule({
                persistNow(holder)
            }, SAVE_DELAY_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun persistNow(holder: TaskHolder) {
        val task: AgentTask
        val entries: List<AgentEntry>
        synchronized(holder.lock) {
            holder.saveFuture?.cancel(false)
            holder.saveFuture = null
            task = holder.task
            entries = holder.timeline.snapshot()
        }
        store.save(task, entries)
    }

    private fun scheduleIdleRelease(holder: TaskHolder) {
        val minutes = OpenAirSettings.instanceOrNull()?.state?.idleReleaseMinutes?.toLong() ?: IDLE_RELEASE_MINUTES
        if (minutes <= 0L) return
        synchronized(holder.lock) {
            cancelIdleTimer(holder)
            val live = holder.live ?: return
            if (!live.client.negotiated.loadSession) return
            holder.idleFuture = AppExecutorUtil.getAppScheduledExecutorService().schedule({
                if (!holder.task.status.isBusy()) {
                    releaseLive(holder)
                }
            }, minutes, TimeUnit.MINUTES)
        }
    }

    private fun cancelIdleTimer(holder: TaskHolder) {
        holder.idleFuture?.cancel(false)
        holder.idleFuture = null
    }

    private fun cancelFlushAndSave(holder: TaskHolder) {
        synchronized(holder.lock) {
            holder.flushFuture?.cancel(false)
            holder.flushFuture = null
            holder.saveFuture?.cancel(false)
            holder.saveFuture = null
        }
    }

    private fun releaseLive(holder: TaskHolder) {
        val live = holder.live ?: return
        holder.live = null
        runCatching { live.client.closeSession(live.remoteSessionId) }
        runCatching { live.client.close() }
    }

    private fun notifyTasksChanged() {
        listeners.forEach { it.onTasksChanged() }
    }

    private fun notifyTaskUpdated(holder: TaskHolder) {
        val t = holder.task
        listeners.forEach { it.onTaskUpdated(t) }
    }

    private fun notifyEntries(holder: TaskHolder) {
        val snap = synchronized(holder.lock) { holder.timeline.snapshot() }
        listeners.forEach { it.onEntriesUpdated(holder.task.id, snap) }
    }

    private fun notifyChangesUpdated(taskId: String, changes: List<AgentChange>) {
        listeners.forEach { it.onChangesUpdated(taskId, changes) }
    }

    private fun notifyProvidersChanged() {
        val snaps = discovery.snapshots()
        listeners.forEach { it.onProvidersChanged(snaps) }
    }

    override fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        for (holder in tasks.values) {
            cancelFlushAndSave(holder)
            cancelIdleTimer(holder)
            cancelAllPermissions(holder)
            persistNow(holder)
            releaseLive(holder)
        }
        workerExecutor.shutdownNow()
    }

    companion object {
        private const val FLUSH_DELAY_MS = 40L
        private const val SAVE_DELAY_MS = 250L
        private const val IDLE_RELEASE_MINUTES = 5L
        private const val SESSION_OPEN_TIMEOUT_SECONDS = 60L
        private const val CONFIG_TIMEOUT_SECONDS = 30L

        internal fun deriveTitle(prompt: String): String {
            val line = prompt.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "New Task"
            return if (line.length <= 48) line else line.take(47) + "…"
        }

        internal fun applyChoices(
            options: List<AgentConfigOption>,
            choices: List<AgentConfigChoice>,
        ): List<AgentConfigOption> {
            if (choices.isEmpty()) return options
            val byId = choices.associate { it.id to it.value }
            return options.map { opt ->
                val chosen = byId[opt.id]
                if (chosen != null && opt.values.any { it.value == chosen }) {
                    opt.copy(current = chosen)
                } else {
                    opt
                }
            }
        }
    }
}
