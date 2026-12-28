package com.openair.ide.bridge

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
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

data class InitPayload(
    val tabKind: String,
    val taskId: String? = null,
    val provider: String? = null,
    val title: String,
    val projectName: String,
    val projectPath: String,
    val theme: ThemeTokens,
)

data class StreamChunkPayload(
    val kind: String,
    val text: String? = null,
    val toolTitle: String? = null,
    val toolKind: String? = null,
    val toolStatus: String? = null,
)

data class PingResult(
    val ideVersion: String,
    val jbrVersion: String,
    val serverTime: String,
)

sealed interface WebToHostMessage {
    data object Ready : WebToHostMessage
    data class Ping(val id: String) : WebToHostMessage
    data class SimulateStream(val id: String, val prompt: String) : WebToHostMessage
    data object OpenNewTask : WebToHostMessage
    data class OpenSession(val taskId: String, val title: String, val provider: String?) : WebToHostMessage
    data class UpdateTitle(val title: String) : WebToHostMessage
    data class Unknown(val type: String) : WebToHostMessage
}

object BridgeProtocol {
    val gson: Gson = Gson()

    fun decodeWebMessage(rawJson: String): WebToHostMessage {
        val obj: JsonObject = JsonParser.parseString(rawJson).asJsonObject
        val type = obj.get("type")?.asString ?: ""
        return when (type) {
            "ready" -> WebToHostMessage.Ready
            "ping" -> WebToHostMessage.Ping(id = obj.get("id")?.asString ?: "")
            "simulateStream" -> WebToHostMessage.SimulateStream(
                id = obj.get("id")?.asString ?: "",
                prompt = obj.get("prompt")?.asString ?: "",
            )
            "openNewTask" -> WebToHostMessage.OpenNewTask
            "openSession" -> WebToHostMessage.OpenSession(
                taskId = obj.get("taskId")?.asString ?: "",
                title = obj.get("title")?.asString ?: "Session",
                provider = obj.get("provider")?.takeIf { !it.isJsonNull }?.asString,
            )
            "updateTitle" -> WebToHostMessage.UpdateTitle(
                title = obj.get("title")?.asString ?: "",
            )
            else -> WebToHostMessage.Unknown(type)
        }
    }

    fun encodeInit(payload: InitPayload): String =
        gson.toJson(mapOf("type" to "init", "payload" to payload))

    fun encodeTheme(theme: ThemeTokens): String =
        gson.toJson(mapOf("type" to "theme", "payload" to theme))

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

    fun encodeStreamChunk(payload: StreamChunkPayload): String =
        gson.toJson(mapOf("type" to "streamChunk", "payload" to payload))
}
