package com.jarvis.assistant.live

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.audio.AudioSessionRouter
import com.jarvis.assistant.audio.ChimePlayer
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.data.LanguageMode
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Voice conversation session backed by OpenRouter.ai Chat Completions + ToolDispatcher,
 * using Android SpeechRecognizer for input and TextToSpeech (including Telugu te-IN) for output.
 */
class OpenRouterSession(
    private val context: Context,
    private val prefs: JarvisPreferences,
    private val toolDispatcher: ToolDispatcher,
    private val onStateChange: (OrbState) -> Unit,
    private val onAudioLevel: (Float) -> Unit,
    private val onTaskRunningChanged: (Boolean) -> Unit,
    private val onError: (String) -> Unit,
    private val onEnded: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val gson = Gson()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioRouter = AudioSessionRouter(appContext)
    private val stopped = AtomicBoolean(false)
    private val messages = mutableListOf<JsonObject>()

    @Volatile
    private var speechRecognizer: SpeechRecognizer? = null
    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var sessionJob: Job? = null
    @Volatile
    private var speakPulseJob: Job? = null

    fun start() {
        if (stopped.get()) return
        val apiKey = prefs.getOpenRouterApiKey()
        if (apiKey.isEmpty()) {
            onError("add your api key in settings")
            stop()
            return
        }

        audioRouter.acquire()
        ChimePlayer.playStartChime()

        val state = prefs.state.value
        val systemPrompt = PromptBuilder.build(
            userName = state.userName,
            languageMode = state.languageMode,
            fastResponseEnabled = state.fastResponseEnabled,
        )
        messages.clear()
        messages.add(
            JsonObject().apply {
                addProperty("role", "system")
                addProperty("content", systemPrompt)
            },
        )

        sessionJob = scope.launch {
            initTts()
            var emptyTurns = 0
            while (!stopped.get()) {
                onStateChange(OrbState.LISTENING)
                val heard = listenOnce()
                if (stopped.get()) break

                if (heard.isNullOrBlank()) {
                    emptyTurns += 1
                    if (emptyTurns >= 2) {
                        stop()
                        break
                    }
                    continue
                }

                emptyTurns = 0
                onAudioLevel(0f)
                onStateChange(OrbState.THINKING)

                val reply = runCompletionTurn(heard)
                if (stopped.get()) break

                if (!reply.isNullOrBlank()) {
                    onStateChange(OrbState.SPEAKING)
                    speakReply(reply)
                }
            }
        }
    }

    fun stop() {
        if (stopped.getAndSet(true)) return
        sessionJob?.cancel()
        speakPulseJob?.cancel()
        val sr = speechRecognizer
        speechRecognizer = null
        if (sr != null) {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                runCatching { sr.cancel() }
                runCatching { sr.destroy() }
            }
        }
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        audioRouter.release()
        onAudioLevel(0f)
        onTaskRunningChanged(false)
        onStateChange(OrbState.STANDBY)
        scope.cancel()
        onEnded()
    }

    private suspend fun initTts() {
        val ready = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main) {
            var engine: TextToSpeech? = null
            engine = TextToSpeech(appContext) { status ->
                if (stopped.get()) {
                    runCatching { engine?.shutdown() }
                    ready.complete(false)
                    return@TextToSpeech
                }
                if (status == TextToSpeech.SUCCESS) {
                    val langMode = prefs.state.value.languageMode
                    val locale = if (langMode == LanguageMode.TELUGU) {
                        Locale("te", "IN")
                    } else {
                        Locale.US
                    }
                    engine?.language = locale
                    tts = engine
                    ready.complete(true)
                } else {
                    ready.complete(false)
                }
            }
        }
        withTimeoutOrNull(3_000L) { ready.await() }
    }

    private suspend fun listenOnce(): String? {
        val available = withContext(Dispatchers.Main) {
            SpeechRecognizer.isRecognitionAvailable(appContext)
        }
        if (!available) {
            onError("speech recognizer unavailable")
            stop()
            return null
        }

        val deferred = CompletableDeferred<String?>()
        withContext(Dispatchers.Main) {
            if (stopped.get()) {
                deferred.complete(null)
                return@withContext
            }
            val sr = SpeechRecognizer.createSpeechRecognizer(appContext)
            speechRecognizer = sr
            sr.setRecognitionListener(
                object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {
                        val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                        onAudioLevel(norm)
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {
                        onAudioLevel(0f)
                    }

                    override fun onError(error: Int) {
                        onAudioLevel(0f)
                        if (!deferred.isCompleted) deferred.complete(null)
                    }

                    override fun onResults(results: Bundle?) {
                        val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        if (!deferred.isCompleted) deferred.complete(list?.firstOrNull())
                    }

                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                },
            )

            val langTag = when (prefs.state.value.languageMode) {
                LanguageMode.TELUGU -> "te-IN"
                LanguageMode.ENGLISH -> "en-US"
                LanguageMode.AUTO -> Locale.getDefault().toLanguageTag()
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            sr.startListening(intent)
        }

        val result = withTimeoutOrNull(8_000L) { deferred.await() }
        withContext(Dispatchers.Main) {
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
        return result
    }

    private suspend fun runCompletionTurn(userText: String): String? {
        messages.add(
            JsonObject().apply {
                addProperty("role", "user")
                addProperty("content", userText)
            },
        )

        val toolsPayload = buildOpenAiTools()
        val model = prefs.state.value.openRouterModel.ifEmpty { JarvisPreferences.DEFAULT_OPENROUTER_MODEL }
        val apiKey = prefs.getOpenRouterApiKey()

        repeat(10) {
            if (stopped.get()) return null
            val bodyJson = JsonObject().apply {
                addProperty("model", model)
                add("messages", JsonArray().apply { messages.forEach(::add) })
                add("tools", toolsPayload)
            }
            val request = Request.Builder()
                .url(CHAT_URL)
                .header("Authorization", "Bearer $apiKey")
                .header("X-Title", "Jarvis")
                .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val responseText = runCatching {
                GeminiLiveConfig.okHttpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("openrouter ${resp.code}")
                    }
                    resp.body?.string().orEmpty()
                }
            }.getOrElse { err ->
                onError(err.message ?: "openrouter failed")
                return null
            }

            val root = runCatching { JsonParser.parseString(responseText).asJsonObject }.getOrNull()
                ?: return null
            val choices = root.get("choices")?.takeIf { it.isJsonArray }?.asJsonArray
            val firstChoice = choices?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            val message = firstChoice?.get("message")?.takeIf { it.isJsonObject }?.asJsonObject
                ?: return null

            messages.add(message)

            val toolCallsElem = message.get("tool_calls")
            val toolCalls = if (toolCallsElem != null && toolCallsElem.isJsonArray) {
                toolCallsElem.asJsonArray
            } else {
                null
            }
            if (toolCalls != null && toolCalls.size() > 0) {
                onTaskRunningChanged(true)
                try {
                    for (elem in toolCalls) {
                        if (stopped.get()) break
                        if (!elem.isJsonObject) continue
                        val call = elem.asJsonObject
                        val callId = call.get("id")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val fnObj = call.get("function")?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                        val fnName = fnObj.get("name")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val argsElem = fnObj.get("arguments")
                        val argsJson = when {
                            argsElem == null || argsElem.isJsonNull -> JsonObject()
                            argsElem.isJsonObject -> argsElem.asJsonObject
                            argsElem.isJsonPrimitive -> runCatching {
                                JsonParser.parseString(argsElem.asString.ifBlank { "{}" }).asJsonObject
                            }.getOrElse { JsonObject() }
                            else -> JsonObject()
                        }

                        val toolResult = try {
                            toolDispatcher.dispatch(fnName, argsJson)
                        } catch (c: CancellationException) {
                            throw c
                        } catch (t: Throwable) {
                            mapOf("ok" to false, "error" to (t.message ?: "tool_error"))
                        }

                        messages.add(
                            JsonObject().apply {
                                addProperty("role", "tool")
                                addProperty("tool_call_id", callId)
                                addProperty("content", gson.toJson(toolResult))
                            },
                        )
                    }
                } finally {
                    onTaskRunningChanged(false)
                }
            } else {
                return message.get("content")?.takeIf { !it.isJsonNull }?.asString?.trim()
            }
        }
        return null
    }

    private suspend fun speakReply(text: String) {
        val engine = tts ?: return
        val done = CompletableDeferred<Unit>()
        val utteranceId = UUID.randomUUID().toString()

        val containsTelugu = text.any { it in '\u0C00'..'\u0C7F' }
        val targetLocale = if (containsTelugu || prefs.state.value.languageMode == LanguageMode.TELUGU) {
            Locale("te", "IN")
        } else {
            Locale.US
        }
        runCatching { engine.language = targetLocale }

        engine.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(id: String?) {
                    speakPulseJob?.cancel()
                    speakPulseJob = scope.launch {
                        var t = 0f
                        while (!stopped.get() && !done.isCompleted) {
                            t += 0.35f
                            val level = (0.45f + 0.35f * kotlin.math.sin(t)).coerceIn(0.15f, 0.9f)
                            onAudioLevel(level)
                            delay(45L)
                        }
                    }
                }

                override fun onDone(id: String?) {
                    if (!done.isCompleted) done.complete(Unit)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) {
                    if (!done.isCompleted) done.complete(Unit)
                }
            },
        )

        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        withTimeoutOrNull(20_000L) { done.await() }
        speakPulseJob?.cancel()
        onAudioLevel(0f)
    }

    private fun buildOpenAiTools(): JsonArray {
        val geminiTools = ToolDeclarations.buildToolsArray()
        val decls = geminiTools.firstOrNull()?.asJsonObject?.getAsJsonArray("functionDeclarations")
            ?: return JsonArray()
        val out = JsonArray()
        for (elem in decls) {
            val fn = elem.asJsonObject ?: continue
            out.add(
                JsonObject().apply {
                    addProperty("type", "function")
                    add("function", fn)
                },
            )
        }
        return out
    }

    companion object {
        private const val CHAT_URL = "https://openrouter.ai/api/v1/chat/completions"
    }
}
