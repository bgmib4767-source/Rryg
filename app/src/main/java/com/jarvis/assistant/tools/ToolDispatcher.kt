package com.jarvis.assistant.tools

import android.content.Context
import com.google.gson.JsonObject
import com.jarvis.assistant.data.JarvisPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

data class ToolAuditEntry(
    val timestampMs: Long,
    val tool: String,
    val ok: Boolean,
)

/** Dispatches all tools with 25-step budget, 3-repeat stuck check, 5s timeout, cancel flag, exception isolation, and 50-entry log. */
class ToolDispatcher(
    context: Context,
    private val prefs: JarvisPreferences,
) {
    private val screenInspector = ScreenInspector(context.packageManager)
    private val directTools = DirectTools(context)
    private val cancelled = AtomicBoolean(false)
    private val auditLog = ArrayDeque<ToolAuditEntry>(50)

    @Volatile
    private var stepCount = 0
    @Volatile
    private var lastActionKey = ""
    @Volatile
    private var repeatFailCount = 0

    fun resetForNewSession() {
        cancelled.set(false)
        stepCount = 0
        lastActionKey = ""
        repeatFailCount = 0
    }

    fun cancelCurrentTask() {
        cancelled.set(true)
    }

    suspend fun dispatch(name: String, args: JsonObject): Map<String, Any> {
        if (cancelled.get()) {
            return record(name, mapOf("ok" to false, "error" to "cancelled"))
        }

        if (name != "task_done" && name != "set_voice") {
            stepCount += 1
            if (stepCount > MAX_STEPS) {
                return record(name, mapOf("ok" to false, "error" to "step_limit"))
            }
        }

        val actionKey = buildActionKey(name, args)
        val result = try {
            withTimeoutOrNull(TOOL_TIMEOUT_MS) {
                if (cancelled.get()) {
                    mapOf("ok" to false, "error" to "cancelled")
                } else {
                    executeTool(name, args)
                }
            } ?: mapOf("ok" to false, "error" to "timeout")
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            mapOf("ok" to false, "error" to (t.message?.ifBlank { null } ?: t.javaClass.simpleName))
        }

        val isOk = result["ok"] == true
        val changed = result["screen_changed"] != false
        if (!isOk || (name in SCREEN_MUTATING_TOOLS && !changed)) {
            if (actionKey == lastActionKey) {
                repeatFailCount += 1
            } else {
                lastActionKey = actionKey
                repeatFailCount = 1
            }
            if (repeatFailCount >= 3) {
                return record(name, mapOf("ok" to false, "error" to "stuck"))
            }
        } else {
            lastActionKey = ""
            repeatFailCount = 0
        }

        return record(name, result)
    }

    private suspend fun executeTool(name: String, args: JsonObject): Map<String, Any> {
        return when (name) {
            "inspect_screen" -> screenInspector.inspect()
            "tap" -> screenInspector.tap(
                number = args.optInt("number", -1),
                label = args.optString("label"),
                mode = args.optString("mode", "click"),
                userConfirmed = args.optBoolean("user_confirmed", false),
            )
            "type_text" -> screenInspector.typeText(
                number = args.optInt("number", -1),
                label = args.optString("label"),
                text = args.optString("text"),
                submit = args.optBoolean("submit", false),
                clearFirst = args.optBoolean("clear_first", false),
            )
            "scroll" -> screenInspector.scroll(
                direction = args.optString("direction", "down"),
                amount = args.optString("amount", "medium"),
            )
            "press_key" -> screenInspector.pressKey(
                key = args.optString("key"),
            )
            "wait" -> screenInspector.waitAndInspect(
                ms = args.optInt("ms", 800).toLong(),
            )
            "open_app" -> directTools.openApp(args.optString("app_name"))
            "open_url" -> directTools.openUrl(args.optString("url"))
            "web_search" -> directTools.webSearch(
                query = args.optString("query"),
                engine = args.optString("engine").ifEmpty { null },
            )
            "media_control" -> directTools.mediaControl(args.optString("action"))
            "set_volume" -> directTools.setVolume(
                percent = args.optNullableInt("percent"),
                direction = args.optString("direction").ifEmpty { null },
                streamName = args.optString("stream").ifEmpty { null },
            )
            "set_flashlight" -> {
                val on = args.optNullableBoolean("on")
                    ?: args.optNullableBoolean("enabled")
                    ?: args.optNullableBoolean("state")
                    ?: return mapOf("ok" to false, "error" to "missing_on_argument")
                directTools.setFlashlight(on)
            }
            "set_alarm" -> {
                val hour = args.optNullableInt("hour")
                    ?: return mapOf("ok" to false, "error" to "missing_hour")
                val minute = args.optNullableInt("minute") ?: 0
                directTools.setAlarm(
                    hour = hour,
                    minute = minute,
                    label = args.optString("label").ifEmpty { null },
                )
            }
            "set_timer" -> {
                val seconds = args.optNullableInt("seconds")
                    ?: return mapOf("ok" to false, "error" to "missing_duration")
                directTools.setTimer(
                    seconds = seconds,
                    label = args.optString("label").ifEmpty { null },
                )
            }
            "call_contact" -> directTools.callContact(
                nameOrNumber = args.optString("name"),
                userConfirmed = args.optBoolean("user_confirmed", false),
            )
            "set_voice" -> {
                val chosen = prefs.setVoice(args.optString("name"))
                if (chosen == null) {
                    mapOf("ok" to false, "error" to "invalid_voice")
                } else {
                    mapOf("ok" to true, "voice" to chosen)
                }
            }
            "task_done" -> {
                stepCount = 0
                lastActionKey = ""
                repeatFailCount = 0
                mapOf("ok" to true, "summary" to args.optString("summary"))
            }
            else -> mapOf("ok" to false, "error" to "unknown_tool", "tool" to name)
        }
    }

    private fun buildActionKey(name: String, args: JsonObject): String {
        return when (name) {
            "type_text" -> "$name:${args.optInt("number", -1)}:${args.optString("label")}"
            else -> "$name:${args}"
        }
    }

    private fun record(tool: String, result: Map<String, Any>): Map<String, Any> {
        synchronized(auditLog) {
            if (auditLog.size >= 50) auditLog.removeFirst()
            auditLog.addLast(
                ToolAuditEntry(
                    timestampMs = System.currentTimeMillis(),
                    tool = tool,
                    ok = result["ok"] == true,
                ),
            )
        }
        return result
    }

    fun recentAuditEntries(): List<ToolAuditEntry> = synchronized(auditLog) { auditLog.toList() }

    private fun JsonObject.optString(key: String, default: String = ""): String {
        val elem = get(key)?.takeIf { !it.isJsonNull } ?: return default
        return if (elem.isJsonPrimitive) elem.asString else default
    }

    private fun JsonObject.optInt(key: String, default: Int): Int {
        return optNullableInt(key) ?: default
    }

    private fun JsonObject.optNullableInt(key: String): Int? {
        val elem = get(key)?.takeIf { !it.isJsonNull } ?: return null
        if (!elem.isJsonPrimitive) return null
        val prim = elem.asJsonPrimitive
        return when {
            prim.isNumber -> runCatching { prim.asDouble.toInt() }.getOrNull()
            prim.isString -> prim.asString.trim().removeSuffix("%").toDoubleOrNull()?.toInt()
            else -> null
        }
    }

    private fun JsonObject.optBoolean(key: String, default: Boolean): Boolean {
        return optNullableBoolean(key) ?: default
    }

    private fun JsonObject.optNullableBoolean(key: String): Boolean? {
        val elem = get(key)?.takeIf { !it.isJsonNull } ?: return null
        if (!elem.isJsonPrimitive) return null
        val prim = elem.asJsonPrimitive
        return when {
            prim.isBoolean -> prim.asBoolean
            prim.isString -> when (prim.asString.trim().lowercase()) {
                "true", "1", "on", "yes" -> true
                "false", "0", "off", "no" -> false
                else -> null
            }
            prim.isNumber -> prim.asInt != 0
            else -> null
        }
    }

    companion object {
        private const val MAX_STEPS = 25
        private const val TOOL_TIMEOUT_MS = 5_000L
        private val SCREEN_MUTATING_TOOLS = setOf("tap", "type_text", "scroll", "press_key")
    }
}
