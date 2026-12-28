package com.openair.acp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.openair.session.AgentCommand
import com.openair.session.AgentConfigOption
import com.openair.session.AgentConfigValue
import com.openair.session.AgentConfigVia
import com.openair.session.AgentCost
import com.openair.session.AgentUsage

object AcpConfigParser {
    fun optionsOf(response: JsonObject): List<AgentConfigOption> {
        val fromConfig = response.arr("configOptions")?.let { parseOptions(it) }.orEmpty()
        if (fromConfig.isNotEmpty()) {
            return fromConfig
        }
        val legacy = mutableListOf<AgentConfigOption>()
        parseLegacyModes(response.obj("modes"))?.let { legacy.add(it) }
        parseLegacyModels(response.obj("models"))?.let { legacy.add(it) }
        return legacy
    }

    fun parseOptions(options: JsonArray): List<AgentConfigOption> = options.mapNotNull { el ->
        val o = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
        val type = o.str("type")
        if (type != null && type != "select" && type != "boolean") return@mapNotNull null
        val id = o.str("id") ?: o.str("configId") ?: return@mapNotNull null
        val isBoolean = type == "boolean"
        val values = mutableListOf<AgentConfigValue>()
        if (isBoolean) {
            values.add(AgentConfigValue(value = "false", name = "Off"))
            values.add(AgentConfigValue(value = "true", name = "On"))
        } else {
            o.arr("options")?.forEach { vEl ->
                val vObj = vEl.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@forEach
                val groupOptions = vObj.arr("options")
                if (groupOptions != null) {
                    groupOptions.mapNotNullTo(values) { gEl ->
                        gEl.takeIf(JsonElement::isJsonObject)?.asJsonObject?.let(::valueOf)
                    }
                } else {
                    valueOf(vObj)?.let(values::add)
                }
            }
        }
        if (values.isEmpty()) return@mapNotNull null
        val current = if (isBoolean) {
            boolString(o, "currentValue") ?: boolString(o, "currentBool")
        } else {
            o.str("currentValue")
        }
        val defaultValue = if (isBoolean) {
            boolString(o, "default") ?: current
        } else {
            o.str("defaultValue") ?: current
        }
        val category = o.str("category") ?: when (id) {
            "model", "mode" -> id
            "effort", "reasoning_effort", "thinking", "reasoning" -> "thought_level"
            "fast", "context", "context_tier", "contextTier" -> "model_config"
            else -> null
        }
        AgentConfigOption(
            id = id,
            name = o.str("name") ?: id,
            description = o.str("description"),
            category = category,
            current = current,
            defaultValue = defaultValue,
            values = values,
            via = AgentConfigVia.OPTION,
            isBoolean = isBoolean,
        )
    }

    fun mergeUpdate(current: List<AgentConfigOption>, updateOptions: JsonArray): List<AgentConfigOption> {
        val fresh = parseOptions(updateOptions)
        if (fresh.isEmpty()) return current
        val freshCategories = fresh.mapNotNull { it.category }.toSet()
        val keptLegacy = current.filter { it.via != AgentConfigVia.OPTION && it.category !in freshCategories }
        return fresh + keptLegacy
    }

    fun applyModeUpdate(current: List<AgentConfigOption>, modeId: String): List<AgentConfigOption> =
        current.map { opt ->
            if (opt.category == "mode") opt.copy(current = modeId) else opt
        }

    fun buildSetRequest(option: AgentConfigOption, value: String): Pair<String, JsonObject> = when {
        option.via == AgentConfigVia.OPTION && option.isBoolean -> {
            "session/set_config_option" to JsonObject().apply {
                addProperty("configId", option.id)
                addProperty("type", "boolean")
                addProperty("value", value == "true")
            }
        }
        option.via == AgentConfigVia.OPTION -> {
            "session/set_config_option" to JsonObject().apply {
                addProperty("configId", option.id)
                addProperty("value", value)
            }
        }
        option.via == AgentConfigVia.MODE -> {
            "session/set_mode" to JsonObject().apply {
                addProperty("modeId", value)
            }
        }
        option.via == AgentConfigVia.MODEL -> {
            "session/set_model" to JsonObject().apply {
                addProperty("modelId", value)
            }
        }
        else -> {
            "session/set_config_option" to JsonObject().apply {
                addProperty("configId", option.id)
                addProperty("value", value)
            }
        }
    }

    fun commandsOf(update: JsonObject, providerId: String): List<AgentCommand> {
        val arr = update.arr("availableCommands") ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
            val rawName = obj.str("name")?.trimStart('/') ?: return@mapNotNull null
            val source = if (providerId == "codex-acp" && rawName.startsWith("$")) {
                "skill"
            } else {
                obj.str("source") ?: "command"
            }
            val hint = obj.obj("input")?.str("hint")?.takeIf { it.isNotBlank() }
            AgentCommand(
                name = rawName,
                description = obj.str("description") ?: "",
                hint = hint,
                source = source,
            )
        }
    }

    fun usageOf(update: JsonObject): AgentUsage? {
        val used = update.num("used")?.toLong() ?: return null
        val size = update.num("size")?.toLong() ?: return null
        val costObj = update.obj("cost")
        val cost = if (costObj != null) {
            val amount = costObj.num("amount")
            val currency = costObj.str("currency") ?: "USD"
            if (amount != null) AgentCost(amount = amount, currency = currency) else null
        } else {
            null
        }
        return AgentUsage(used = used, size = size, cost = cost)
    }

    private fun parseLegacyModes(modes: JsonObject?): AgentConfigOption? {
        if (modes == null) return null
        val values = modes.arr("availableModes")?.mapNotNull { el ->
            val obj = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            AgentConfigValue(value = id, name = obj.str("name") ?: id, description = obj.str("description"))
        }.orEmpty()
        if (values.isEmpty()) return null
        val current = modes.str("currentModeId") ?: values.first().value
        return AgentConfigOption(
            id = "mode",
            name = "Mode",
            category = "mode",
            current = current,
            defaultValue = current,
            values = values,
            via = AgentConfigVia.MODE,
        )
    }

    private fun parseLegacyModels(models: JsonObject?): AgentConfigOption? {
        if (models == null) return null
        val values = models.arr("availableModels")?.mapNotNull { el ->
            val obj = el.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@mapNotNull null
            val id = obj.str("modelId") ?: obj.str("id") ?: return@mapNotNull null
            AgentConfigValue(value = id, name = obj.str("name") ?: id, description = obj.str("description"))
        }.orEmpty()
        if (values.isEmpty()) return null
        val current = models.str("currentModelId") ?: values.first().value
        return AgentConfigOption(
            id = "model",
            name = "Model",
            category = "model",
            current = current,
            defaultValue = current,
            values = values,
            via = AgentConfigVia.MODEL,
        )
    }

    private fun valueOf(obj: JsonObject): AgentConfigValue? {
        val value = obj.str("value") ?: obj.str("id") ?: return null
        return AgentConfigValue(
            value = value,
            name = obj.str("name") ?: value,
            description = obj.str("description"),
        )
    }

    private fun boolString(obj: JsonObject, key: String): String? =
        obj.bool(key)?.let { if (it) "true" else "false" } ?: obj.str(key)
}
