package com.jarvis.assistant.live

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request

/** Verifies an OpenRouter.ai API key against https://openrouter.ai/api/v1/auth/key. */
object OpenRouterTester {

    private const val AUTH_KEY_URL = "https://openrouter.ai/api/v1/auth/key"

    suspend fun testApiKey(apiKey: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) return@withContext Result.failure(IllegalArgumentException("empty key"))

        val outcome = withTimeoutOrNull(9_000L) {
            runCatching {
                val request = Request.Builder()
                    .url(AUTH_KEY_URL)
                    .header("Authorization", "Bearer $cleanKey")
                    .header("X-Title", "Jarvis")
                    .get()
                    .build()

                GeminiLiveConfig.okHttpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        "ok"
                    } else {
                        throw IllegalStateException("failed (${response.code})")
                    }
                }
            }
        }

        outcome ?: Result.failure(IllegalStateException("failed (timeout)"))
    }
}
