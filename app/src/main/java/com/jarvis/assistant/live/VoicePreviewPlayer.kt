package com.jarvis.assistant.live

import android.content.Context
import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.audio.AudioSessionRouter
import com.jarvis.assistant.audio.PcmPlayer
import com.jarvis.assistant.data.LanguageMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/** Plays a live voice preview from Gemini Live for the chosen voice in English or Telugu. */
class VoicePreviewPlayer(context: Context) {

    private val appContext = context.applicationContext

    suspend fun previewVoice(
        apiKey: String,
        voiceName: String,
        languageMode: LanguageMode,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) return@withContext Result.failure(IllegalStateException("no api key"))

        val router = AudioSessionRouter(appContext)
        val player = PcmPlayer()
        val done = CompletableDeferred<Result<Unit>>()
        var webSocket: WebSocket? = null

        try {
            router.acquire()
            player.start()

            val previewPhrase = when (languageMode) {
                LanguageMode.TELUGU -> "Say only: నమస్కారం, నేను జార్విస్. ఇది నా కొత్త వాయిస్."
                LanguageMode.AUTO -> "Say only: Hi, this is my new voice. నమస్కారం."
                LanguageMode.ENGLISH -> "Say only: Hi, this is my new voice."
            }

            val request = Request.Builder()
                .url(GeminiLiveConfig.buildWebSocketUrl(cleanKey))
                .build()

            webSocket = GeminiLiveConfig.okHttpClient.newWebSocket(
                request,
                object : WebSocketListener() {
                    override fun onOpen(ws: WebSocket, response: Response) {
                        val setup = JsonObject().apply {
                            add(
                                "setup",
                                JsonObject().apply {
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
                                },
                            )
                        }
                        ws.send(setup.toString())
                    }

                    override fun onMessage(ws: WebSocket, text: String) {
                        handleMessage(ws, text)
                    }

                    override fun onMessage(ws: WebSocket, bytes: ByteString) {
                        handleMessage(ws, bytes.utf8())
                    }

                    private fun handleMessage(ws: WebSocket, raw: String) {
                        val root = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
                            ?: return

                        if (root.has("setupComplete")) {
                            val prompt = JsonObject().apply {
                                add(
                                    "clientContent",
                                    JsonObject().apply {
                                        add(
                                            "turns",
                                            JsonArray().apply {
                                                add(
                                                    JsonObject().apply {
                                                        addProperty("role", "user")
                                                        add(
                                                            "parts",
                                                            JsonArray().apply {
                                                                add(JsonObject().apply {
                                                                    addProperty("text", previewPhrase)
                                                                })
                                                            },
                                                        )
                                                    },
                                                )
                                            },
                                        )
                                        addProperty("turnComplete", true)
                                    },
                                )
                            }
                            ws.send(prompt.toString())
                            return
                        }

                        val serverContent = root.getAsJsonObject("serverContent") ?: return
                        val modelTurn = serverContent.getAsJsonObject("modelTurn")
                        val parts = modelTurn?.getAsJsonArray("parts")
                        if (parts != null) {
                            for (elem in parts) {
                                val inline = elem.asJsonObject?.getAsJsonObject("inlineData") ?: continue
                                val mime = inline.get("mimeType")?.asString.orEmpty()
                                val data = inline.get("data")?.asString.orEmpty()
                                if (mime.startsWith("audio/pcm") && data.isNotEmpty()) {
                                    val bytes = Base64.decode(data, Base64.DEFAULT)
                                    player.enqueue(bytes)
                                }
                            }
                        }

                        if (serverContent.get("turnComplete")?.asBoolean == true) {
                            done.complete(Result.success(Unit))
                        }
                    }

                    override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                        if (!done.isCompleted) {
                            if (code == 1000) {
                                done.complete(Result.success(Unit))
                            } else {
                                done.complete(Result.failure(IllegalStateException("failed ($code)")))
                            }
                        }
                        ws.close(1000, null)
                    }

                    override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                        if (!done.isCompleted) {
                            val code = response?.code
                            val msg = if (code != null) "failed ($code)" else "failed"
                            done.complete(Result.failure(IllegalStateException(msg, t)))
                        }
                    }
                },
            )

            val outcome = withTimeoutOrNull(12_000L) { done.await() }
                ?: Result.failure(IllegalStateException("preview timeout"))

            if (outcome.isSuccess) {
                player.waitUntilDrained(6_000L)
            }
            outcome
        } finally {
            runCatching { webSocket?.close(1000, "preview done") }
            player.stop()
            router.release()
        }
    }
}
