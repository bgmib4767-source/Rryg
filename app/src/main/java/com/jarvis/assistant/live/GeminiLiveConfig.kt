package com.jarvis.assistant.live

import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object GeminiLiveConfig {
    const val MODEL_ID = "models/gemini-3.1-flash-live-preview"
    private const val WS_ENDPOINT =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    /** Shared OkHttpClient with warm connection pool and heartbeat pings for fast WebSocket setup. */
    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(4, 2, TimeUnit.MINUTES))
            .pingInterval(15, TimeUnit.SECONDS)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    fun buildWebSocketUrl(apiKey: String): String {
        val encodedKey = URLEncoder.encode(apiKey.trim(), Charsets.UTF_8.name())
        return "$WS_ENDPOINT?key=$encodedKey"
    }
}
