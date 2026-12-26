package com.jarvis.assistant.live

import android.content.Context
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.audio.AudioSessionRouter
import com.jarvis.assistant.audio.ChimePlayer
import com.jarvis.assistant.audio.MicRecorder
import com.jarvis.assistant.audio.PcmPlayer
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.tools.ToolDispatcher
import com.jarvis.assistant.ui.orb.OrbState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Full-duplex Gemini Live WebSocket session with low-latency PCM I/O, barge-in interruption,
 * 10s silence auto-end, transient/goAway reconnects, and mid-conversation set_voice switching.
 */
class LiveVoiceSession(
    private val context: Context,
    private val prefs: JarvisPreferences,
    private val toolDispatcher: ToolDispatcher,
    private val onStateChange: (OrbState) -> Unit,
    private val onAudioLevel: (Float) -> Unit,
    private val onTaskRunningChanged: (Boolean) -> Unit,
    private val onError: (String) -> Unit,
    private val onEnded: () -> Unit,
) {
    private val gson = Gson()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioRouter = AudioSessionRouter(context)
    private val stopped = AtomicBoolean(false)
    private val lastActivityMs = AtomicLong(System.currentTimeMillis())

    @Volatile
    private var webSocket: WebSocket? = null
    @Volatile
    private var setupReady = false
    @Volatile
    private var pendingVoiceSwitch: String? = null
    @Volatile
    private var reconnectAttempts = 0
    @Volatile
    private var awaitingReconnect = false
    @Volatile
    private var silenceWatchJob: Job? = null
    @Volatile
    private var currentVoice: String = prefs.state.value.voiceName
    @Volatile
    private var isThinkingOrActing = false

    private val pcmPlayer = PcmPlayer(
        onAudioLevel = { level ->
            if (!stopped.get() && level > 0.005f) {
                onAudioLevel(level)
            }
        },
        onPlaybackIdle = {
            if (!stopped.get() && !isThinkingOrActing) {
                touchActivity()
                onStateChange(OrbState.LISTENING)
            }
        },
    )

    private val micRecorder = MicRecorder(
        muteInitialMs = 110L,
        onAudioLevel = { level ->
            if (!stopped.get() && !pcmPlayer.hasPendingAudio() && !isThinkingOrActing) {
                onAudioLevel(level)
            }
            if (level > 0.06f) {
                touchActivity()
            }
        },
        onPcmChunk = { chunk ->
            sendAudioChunk(chunk)
        },
        onError = { msg ->
            onError(msg)
            stop()
        },
    )

    fun start() {
        if (stopped.get()) return
        val apiKey = prefs.getApiKey()
        if (apiKey.isEmpty()) {
            onError("add your api key in settings")
            stop()
            return
        }

        currentVoice = prefs.state.value.voiceName
        audioRouter.acquire()
        pcmPlayer.start()
        ChimePlayer.playStartChime()
        onStateChange(OrbState.LISTENING)

        if (!micRecorder.start()) {
            stop()
            return
        }

        touchActivity()
        startSilenceWatchdog()
        openWebSocket(apiKey, currentVoice)
    }

    fun stop() {
        if (stopped.getAndSet(true)) return
        silenceWatchJob?.cancel()
        runCatching { webSocket?.close(1000, "session ended") }
        webSocket = null
        micRecorder.stop()
        pcmPlayer.stop()
        audioRouter.release()
        onAudioLevel(0f)
        onTaskRunningChanged(false)
        onStateChange(OrbState.STANDBY)
        scope.cancel()
        onEnded()
    }

    private fun touchActivity() {
        lastActivityMs.set(System.currentTimeMillis())
    }

    private fun startSilenceWatchdog() {
        silenceWatchJob?.cancel()
        silenceWatchJob = scope.launch {
            while (!stopped.get()) {
                delay(500L)
                if (pcmPlayer.hasPendingAudio() || isThinkingOrActing) {
                    touchActivity()
                    continue
                }
                val idleMs = System.currentTimeMillis() - lastActivityMs.get()
                if (idleMs >= SILENCE_TIMEOUT_MS) {
                    stop()
                    break
                }
            }
        }
    }

    private fun openWebSocket(apiKey: String, voiceName: String) {
        if (stopped.get()) return
        setupReady = false
        awaitingReconnect = false
        val request = Request.Builder()
            .url(GeminiLiveConfig.buildWebSocketUrl(apiKey))
            .build()

        webSocket = GeminiLiveConfig.okHttpClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(ws: WebSocket, response: Response) {
                    if (stopped.get()) {
                        ws.close(1000, null)
                        return
                    }
                    ws.send(buildSetupPayload(voiceName))
                }

                override fun onMessage(ws: WebSocket, text: String) {
                    handleServerMessage(ws, text)
                }

                override fun onMessage(ws: WebSocket, bytes: ByteString) {
                    handleServerMessage(ws, bytes.utf8())
                }

                override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                    ws.close(1000, null)
                    if (stopped.get()) return
                    if (awaitingReconnect) return
                    if (code != 1000 && code != 1001) {
                        handleSocketDisconnect("socket $code")
                    } else if (pendingVoiceSwitch == null) {
                        stop()
                    }
                }

                override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                    if (stopped.get() || awaitingReconnect) return
                    val httpCode = response?.code
                    val errText = if (httpCode != null) "error $httpCode" else "connection lost"
                    handleSocketDisconnect(errText)
                }
            },
        )
    }

    private fun handleSocketDisconnect(reason: String) {
        if (stopped.get()) return
        val isAuthOrPayloadError =
            reason.contains("401") || reason.contains("403") || reason.contains("1007") || reason.contains("1008")
        if (!isAuthOrPayloadError && reconnectAttempts < MAX_RECONNECTS) {
            reconnectAttempts += 1
            awaitingReconnect = true
            scope.launch {
                delay(250L)
                if (!stopped.get()) {
                    openWebSocket(prefs.getApiKey(), currentVoice)
                }
            }
        } else {
            onError(reason)
            stop()
        }
    }

    private fun handleServerMessage(ws: WebSocket, rawJson: String) {
        if (stopped.get()) return
        val root = runCatching { JsonParser.parseString(rawJson).asJsonObject }.getOrNull() ?: return

        if (root.has("setupComplete")) {
            setupReady = true
            reconnectAttempts = 0
            touchActivity()
            onStateChange(OrbState.LISTENING)
            return
        }

        if (root.has("goAway")) {
            quietReconnect(currentVoice)
            return
        }

        val toolCall = root.getAsJsonObject("toolCall")
        if (toolCall != null) {
            handleToolCalls(ws, toolCall)
            return
        }

        val serverContent = root.getAsJsonObject("serverContent") ?: return

        if (serverContent.get("interrupted")?.asBoolean == true) {
            pcmPlayer.interrupt()
            isThinkingOrActing = false
            touchActivity()
            onStateChange(OrbState.LISTENING)
            if (pendingVoiceSwitch != null) {
                val nextVoice = pendingVoiceSwitch!!
                pendingVoiceSwitch = null
                quietReconnect(nextVoice)
            }
            return
        }

        val inputTranscription = serverContent.getAsJsonObject("inputTranscription")
        if (inputTranscription != null && !inputTranscription.get("text")?.asString.isNullOrBlank()) {
            touchActivity()
        }

        val modelTurn = serverContent.getAsJsonObject("modelTurn")
        val parts = modelTurn?.getAsJsonArray("parts")
        if (parts != null) {
            var enqueuedAudio = false
            for (elem in parts) {
                val inline = elem.asJsonObject?.getAsJsonObject("inlineData") ?: continue
                val mime = inline.get("mimeType")?.asString.orEmpty()
                val data = inline.get("data")?.asString.orEmpty()
                if (mime.startsWith("audio/pcm") && data.isNotEmpty()) {
                    val bytes = Base64.decode(data, Base64.DEFAULT)
                    pcmPlayer.enqueue(bytes)
                    enqueuedAudio = true
                }
            }
            if (enqueuedAudio) {
                isThinkingOrActing = false
                touchActivity()
                onStateChange(OrbState.SPEAKING)
            }
        }

        if (serverContent.get("turnComplete")?.asBoolean == true) {
            isThinkingOrActing = false
            touchActivity()
            val switchTo = pendingVoiceSwitch
            if (switchTo != null) {
                pendingVoiceSwitch = null
                scope.launch {
                    pcmPlayer.waitUntilDrained(5_000L)
                    if (!stopped.get()) {
                        quietReconnect(switchTo)
                    }
                }
            } else if (!pcmPlayer.hasPendingAudio()) {
                onStateChange(OrbState.LISTENING)
            }
        }
    }

    private fun handleToolCalls(ws: WebSocket, toolCall: JsonObject) {
        val calls = toolCall.getAsJsonArray("functionCalls") ?: return
        isThinkingOrActing = true
        touchActivity()
        onStateChange(OrbState.THINKING)
        onTaskRunningChanged(true)

        scope.launch {
            try {
                val responses = JsonArray()
                for (elem in calls) {
                    if (stopped.get()) break
                    if (!elem.isJsonObject) continue
                    val callObj = elem.asJsonObject
                    val id = callObj.get("id")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    val name = callObj.get("name")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    val argsElem = callObj.get("args")
                    val args = if (argsElem != null && argsElem.isJsonObject) {
                        argsElem.asJsonObject
                    } else {
                        JsonObject()
                    }

                    val resultMap = try {
                        toolDispatcher.dispatch(name, args)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        mapOf("ok" to false, "error" to (t.message ?: "tool_error"))
                    }

                    if (name == "set_voice" && resultMap["ok"] == true) {
                        val newVoice = resultMap["voice"] as? String
                        if (!newVoice.isNullOrEmpty()) {
                            pendingVoiceSwitch = newVoice
                        }
                    }

                    val respWrapper = JsonObject().apply {
                        if (id.isNotEmpty()) addProperty("id", id)
                        addProperty("name", name)
                        add("response", gson.toJsonTree(resultMap))
                    }
                    responses.add(respWrapper)
                }

                if (!stopped.get() && responses.size() > 0) {
                    val payload = JsonObject().apply {
                        add(
                            "toolResponse",
                            JsonObject().apply {
                                add("functionResponses", responses)
                            },
                        )
                    }
                    runCatching { ws.send(payload.toString()) }
                    touchActivity()
                }
            } finally {
                onTaskRunningChanged(false)
            }
        }
    }

    private fun quietReconnect(voiceName: String) {
        if (stopped.get()) return
        currentVoice = voiceName
        awaitingReconnect = true
        setupReady = false
        val oldSocket = webSocket
        webSocket = null
        runCatching { oldSocket?.close(1000, "reconnect") }
        val key = prefs.getApiKey()
        if (key.isEmpty()) {
            stop()
            return
        }
        openWebSocket(key, voiceName)
    }

    private fun sendAudioChunk(pcmBytes: ByteArray) {
        if (!setupReady || stopped.get()) return
        val ws = webSocket ?: return
        val encoded = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        val payload = """{"realtimeInput":{"audio":{"mimeType":"audio/pcm;rate=16000","data":"$encoded"}}}"""
        ws.send(payload)
    }

    private fun buildSetupPayload(voiceName: String): String {
        val state = prefs.state.value
        val instruction = PromptBuilder.build(
            userName = state.userName,
            languageMode = state.languageMode,
            fastResponseEnabled = state.fastResponseEnabled,
        )
        val silenceMs = if (state.fastResponseEnabled) 420 else 600

        val setup = JsonObject().apply {
            addProperty("model", GeminiLiveConfig.MODEL_ID)
            add(
                "generationConfig",
                JsonObject().apply {
                    add("responseModalities", JsonArray().apply { add("AUDIO") })
                    add(
                        "speechConfig",
                        JsonObject().apply {
                            add(
                                "voiceConfig",
                                JsonObject().apply {
                                    add(
                                        "prebuiltVoiceConfig",
                                        JsonObject().apply {
                                            addProperty("voiceName", voiceName)
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
            add(
                "systemInstruction",
                JsonObject().apply {
                    add(
                        "parts",
                        JsonArray().apply {
                            add(JsonObject().apply { addProperty("text", instruction) })
                        },
                    )
                },
            )
            add(
                "realtimeInputConfig",
                JsonObject().apply {
                    add(
                        "automaticActivityDetection",
                        JsonObject().apply {
                            addProperty("disabled", false)
                            addProperty("startOfSpeechSensitivity", "START_SENSITIVITY_HIGH")
                            addProperty("endOfSpeechSensitivity", "END_SENSITIVITY_HIGH")
                            addProperty("prefixPaddingMs", 120)
                            addProperty("silenceDurationMs", silenceMs)
                        },
                    )
                },
            )
            add("inputAudioTranscription", JsonObject())
            add("tools", ToolDeclarations.buildToolsArray())
        }

        return JsonObject().apply { add("setup", setup) }.toString()
    }

    companion object {
        private const val SILENCE_TIMEOUT_MS = 10_000L
        private const val MAX_RECONNECTS = 2
    }
}
