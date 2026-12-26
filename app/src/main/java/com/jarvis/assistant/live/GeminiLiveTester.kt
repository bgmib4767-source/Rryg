package com.jarvis.assistant.live

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/** Tests a Gemini API key by opening a real BidiGenerateContent WebSocket and awaiting setupComplete. */
object GeminiLiveTester {

    suspend fun testApiKey(apiKey: String): Result<String> {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) return Result.failure(IllegalArgumentException("empty key"))

        val resultDeferred = CompletableDeferred<Result<String>>()
        val request = Request.Builder()
            .url(GeminiLiveConfig.buildWebSocketUrl(cleanKey))
            .build()

        val ws = GeminiLiveConfig.okHttpClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val setup = JsonObject().apply {
                        add(
                            "setup",
                            JsonObject().apply {
                                addProperty("model", GeminiLiveConfig.MODEL_ID)
                                add(
                                    "generationConfig",
                                    JsonObject().apply {
                                        add("responseModalities", JsonArray().apply { add("AUDIO") })
                                    },
                                )
                            },
                        )
                    }
                    webSocket.send(setup.toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handlePayload(webSocket, text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    handlePayload(webSocket, bytes.utf8())
                }

                private fun handlePayload(webSocket: WebSocket, jsonStr: String) {
                    val root = runCatching { JsonParser.parseString(jsonStr).asJsonObject }.getOrNull()
                    if (root?.has("setupComplete") == true) {
                        resultDeferred.complete(Result.success("ok"))
                        webSocket.close(1000, "test complete")
                    } else if (root?.has("error") == true) {
                        resultDeferred.complete(Result.failure(IllegalStateException("failed")))
                        webSocket.close(1000, "error")
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    if (!resultDeferred.isCompleted) {
                        val label = if (code == 1000) "ok" else "failed ($code)"
                        resultDeferred.complete(
                            if (code == 1000) Result.success("ok") else Result.failure(IllegalStateException(label))
                        )
                    }
                    webSocket.close(1000, null)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!resultDeferred.isCompleted) {
                        val code = response?.code
                        val label = if (code != null) "failed ($code)" else "failed"
                        resultDeferred.complete(Result.failure(IllegalStateException(label, t)))
                    }
                }
            },
        )

        val outcome = withTimeoutOrNull(9_000L) { resultDeferred.await() }
        if (outcome == null) {
            ws.cancel()
            return Result.failure(IllegalStateException("failed (timeout)"))
        }
        return outcome
    }
}
