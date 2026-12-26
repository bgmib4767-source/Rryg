package com.jarvis.assistant.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class VoiceGender { FEMALE, MALE }

data class JarvisVoice(
    val name: String,
    val gender: VoiceGender,
)

enum class ApiProvider(val key: String, val label: String) {
    GEMINI("gemini", "gemini"),
    OPENROUTER("openrouter", "openrouter");

    companion object {
        fun fromKey(value: String?): ApiProvider =
            entries.firstOrNull { it.key.equals(value, ignoreCase = true) } ?: GEMINI
    }
}

enum class LanguageMode(val key: String, val label: String) {
    AUTO("auto", "auto"),
    TELUGU("telugu", "telugu"),
    ENGLISH("english", "english");

    companion object {
        fun fromKey(value: String?): LanguageMode =
            entries.firstOrNull { it.key.equals(value, ignoreCase = true) } ?: AUTO
    }
}

data class JarvisSettingsState(
    val apiProvider: ApiProvider = ApiProvider.GEMINI,
    val hasApiKey: Boolean = false,
    val maskedApiKey: String = "not set",
    val hasGeminiKey: Boolean = false,
    val maskedGeminiKey: String = "not set",
    val hasOpenRouterKey: Boolean = false,
    val maskedOpenRouterKey: String = "not set",
    val openRouterModel: String = JarvisPreferences.DEFAULT_OPENROUTER_MODEL,
    val voiceName: String = JarvisPreferences.DEFAULT_VOICE,
    val wakeWordEnabled: Boolean = true,
    val isDarkTheme: Boolean = true,
    val languageMode: LanguageMode = LanguageMode.AUTO,
    val fastResponseEnabled: Boolean = true,
    val userName: String = "",
    val batteryPromptShown: Boolean = false,
)

/** Stores Gemini and OpenRouter API keys in EncryptedSharedPreferences and user preferences locally. */
class JarvisPreferences private constructor(context: Context) {

    private val appContext = context.applicationContext

    private val encryptedPrefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            ENCRYPTED_PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private val appPrefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(APP_PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val _state = MutableStateFlow(readInitialState())
    val state: StateFlow<JarvisSettingsState> = _state.asStateFlow()

    private fun readInitialState(): JarvisSettingsState {
        val geminiKey = runCatching { encryptedPrefs.getString(KEY_API_KEY, null) }.getOrNull().orEmpty().trim()
        val openRouterKey = runCatching { encryptedPrefs.getString(KEY_OPENROUTER_API_KEY, null) }
            .getOrNull().orEmpty().trim()
        val savedProvider = ApiProvider.fromKey(appPrefs.getString(KEY_API_PROVIDER, ApiProvider.GEMINI.key))
        val effectiveProvider = when {
            savedProvider == ApiProvider.OPENROUTER && openRouterKey.isNotEmpty() -> ApiProvider.OPENROUTER
            savedProvider == ApiProvider.GEMINI && geminiKey.isEmpty() && openRouterKey.isNotEmpty() ->
                ApiProvider.OPENROUTER
            else -> savedProvider
        }
        val orModel = appPrefs.getString(KEY_OPENROUTER_MODEL, DEFAULT_OPENROUTER_MODEL)
            .orEmpty().trim().ifEmpty { DEFAULT_OPENROUTER_MODEL }
        val voice = normalizeVoice(appPrefs.getString(KEY_VOICE, DEFAULT_VOICE))
        val wake = appPrefs.getBoolean(KEY_WAKE_WORD, true)
        val dark = appPrefs.getBoolean(KEY_DARK_THEME, true)
        val lang = LanguageMode.fromKey(appPrefs.getString(KEY_LANGUAGE, LanguageMode.AUTO.key))
        val fast = appPrefs.getBoolean(KEY_FAST_RESPONSE, true)
        val userName = appPrefs.getString(KEY_USER_NAME, "").orEmpty()
        val batteryShown = appPrefs.getBoolean(KEY_BATTERY_PROMPT_SHOWN, false)

        return buildSettingsState(
            provider = effectiveProvider,
            geminiKey = geminiKey,
            openRouterKey = openRouterKey,
            openRouterModel = orModel,
            voice = voice,
            wake = wake,
            dark = dark,
            lang = lang,
            fast = fast,
            userName = userName,
            batteryShown = batteryShown,
        )
    }

    fun getApiKey(): String {
        return runCatching { encryptedPrefs.getString(KEY_API_KEY, "") }.getOrNull().orEmpty().trim()
    }

    fun getOpenRouterApiKey(): String {
        return runCatching { encryptedPrefs.getString(KEY_OPENROUTER_API_KEY, "") }
            .getOrNull().orEmpty().trim()
    }

    fun setApiKey(rawKey: String) {
        val clean = rawKey.trim()
        if (clean.isEmpty()) {
            encryptedPrefs.edit().remove(KEY_API_KEY).apply()
        } else {
            encryptedPrefs.edit().putString(KEY_API_KEY, clean).apply()
        }
        val openRouterKey = getOpenRouterApiKey()
        val nextProvider = if (clean.isEmpty() && openRouterKey.isNotEmpty()) {
            ApiProvider.OPENROUTER
        } else if (clean.isNotEmpty()) {
            ApiProvider.GEMINI
        } else {
            _state.value.apiProvider
        }
        appPrefs.edit().putString(KEY_API_PROVIDER, nextProvider.key).apply()
        refreshKeysInState(nextProvider, clean, openRouterKey)
    }

    fun setOpenRouterApiKey(rawKey: String, model: String = _state.value.openRouterModel) {
        val clean = rawKey.trim()
        val cleanModel = model.trim().ifEmpty { DEFAULT_OPENROUTER_MODEL }
        if (clean.isEmpty()) {
            encryptedPrefs.edit().remove(KEY_OPENROUTER_API_KEY).apply()
        } else {
            encryptedPrefs.edit().putString(KEY_OPENROUTER_API_KEY, clean).apply()
        }
        appPrefs.edit().putString(KEY_OPENROUTER_MODEL, cleanModel).apply()

        val geminiKey = getApiKey()
        val nextProvider = if (clean.isNotEmpty()) {
            ApiProvider.OPENROUTER
        } else if (geminiKey.isNotEmpty()) {
            ApiProvider.GEMINI
        } else {
            _state.value.apiProvider
        }
        appPrefs.edit().putString(KEY_API_PROVIDER, nextProvider.key).apply()
        _state.update {
            buildSettingsState(
                provider = nextProvider,
                geminiKey = geminiKey,
                openRouterKey = clean,
                openRouterModel = cleanModel,
                voice = it.voiceName,
                wake = it.wakeWordEnabled,
                dark = it.isDarkTheme,
                lang = it.languageMode,
                fast = it.fastResponseEnabled,
                userName = it.userName,
                batteryShown = it.batteryPromptShown,
            )
        }
    }

    fun setApiProvider(provider: ApiProvider) {
        appPrefs.edit().putString(KEY_API_PROVIDER, provider.key).apply()
        refreshKeysInState(provider, getApiKey(), getOpenRouterApiKey())
    }

    private fun refreshKeysInState(
        provider: ApiProvider,
        geminiKey: String,
        openRouterKey: String,
    ) {
        _state.update {
            buildSettingsState(
                provider = provider,
                geminiKey = geminiKey,
                openRouterKey = openRouterKey,
                openRouterModel = it.openRouterModel,
                voice = it.voiceName,
                wake = it.wakeWordEnabled,
                dark = it.isDarkTheme,
                lang = it.languageMode,
                fast = it.fastResponseEnabled,
                userName = it.userName,
                batteryShown = it.batteryPromptShown,
            )
        }
    }

    private fun buildSettingsState(
        provider: ApiProvider,
        geminiKey: String,
        openRouterKey: String,
        openRouterModel: String,
        voice: String,
        wake: Boolean,
        dark: Boolean,
        lang: LanguageMode,
        fast: Boolean,
        userName: String,
        batteryShown: Boolean,
    ): JarvisSettingsState {
        val activeHasKey = when (provider) {
            ApiProvider.GEMINI -> geminiKey.isNotEmpty()
            ApiProvider.OPENROUTER -> openRouterKey.isNotEmpty()
        }
        val activeMasked = when (provider) {
            ApiProvider.GEMINI -> maskKey(geminiKey)
            ApiProvider.OPENROUTER ->
                if (openRouterKey.isEmpty()) "not set" else "or · ${maskKey(openRouterKey)}"
        }
        return JarvisSettingsState(
            apiProvider = provider,
            hasApiKey = activeHasKey || geminiKey.isNotEmpty() || openRouterKey.isNotEmpty(),
            maskedApiKey = activeMasked,
            hasGeminiKey = geminiKey.isNotEmpty(),
            maskedGeminiKey = maskKey(geminiKey),
            hasOpenRouterKey = openRouterKey.isNotEmpty(),
            maskedOpenRouterKey = maskKey(openRouterKey),
            openRouterModel = openRouterModel,
            voiceName = voice,
            wakeWordEnabled = wake,
            isDarkTheme = dark,
            languageMode = lang,
            fastResponseEnabled = fast,
            userName = userName,
            batteryPromptShown = batteryShown,
        )
    }

    fun setVoice(name: String): String? {
        val matched = VOICES.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }?.name
            ?: return null
        appPrefs.edit().putString(KEY_VOICE, matched).apply()
        _state.update { it.copy(voiceName = matched) }
        return matched
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        appPrefs.edit().putBoolean(KEY_WAKE_WORD, enabled).apply()
        _state.update { it.copy(wakeWordEnabled = enabled) }
    }

    fun setDarkTheme(dark: Boolean) {
        appPrefs.edit().putBoolean(KEY_DARK_THEME, dark).apply()
        _state.update { it.copy(isDarkTheme = dark) }
    }

    fun setLanguageMode(mode: LanguageMode) {
        appPrefs.edit().putString(KEY_LANGUAGE, mode.key).apply()
        _state.update { it.copy(languageMode = mode) }
    }

    fun setFastResponseEnabled(enabled: Boolean) {
        appPrefs.edit().putBoolean(KEY_FAST_RESPONSE, enabled).apply()
        _state.update { it.copy(fastResponseEnabled = enabled) }
    }

    fun markBatteryPromptShown() {
        appPrefs.edit().putBoolean(KEY_BATTERY_PROMPT_SHOWN, true).apply()
        _state.update { it.copy(batteryPromptShown = true) }
    }

    companion object {
        const val DEFAULT_VOICE = "Kore"
        const val DEFAULT_OPENROUTER_MODEL = "google/gemini-2.5-flash"

        val VOICES = listOf(
            JarvisVoice("Aoede", VoiceGender.FEMALE),
            JarvisVoice("Charon", VoiceGender.MALE),
            JarvisVoice("Kore", VoiceGender.FEMALE),
            JarvisVoice("Fenrir", VoiceGender.MALE),
            JarvisVoice("Puck", VoiceGender.MALE),
            JarvisVoice("Leda", VoiceGender.FEMALE),
            JarvisVoice("Orus", VoiceGender.MALE),
            JarvisVoice("Zephyr", VoiceGender.FEMALE),
        )

        private const val ENCRYPTED_PREFS_NAME = "jarvis_secure_prefs"
        private const val APP_PREFS_NAME = "jarvis_prefs"
        private const val KEY_API_KEY = "gemini_api_key"
        private const val KEY_OPENROUTER_API_KEY = "openrouter_api_key"
        private const val KEY_API_PROVIDER = "api_provider"
        private const val KEY_OPENROUTER_MODEL = "openrouter_model"
        private const val KEY_VOICE = "voice_name"
        private const val KEY_WAKE_WORD = "wake_word_enabled"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_LANGUAGE = "language_mode"
        private const val KEY_FAST_RESPONSE = "fast_response"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_BATTERY_PROMPT_SHOWN = "battery_prompt_shown"

        @Volatile
        private var instance: JarvisPreferences? = null

        fun getInstance(context: Context): JarvisPreferences {
            return instance ?: synchronized(this) {
                instance ?: JarvisPreferences(context).also { instance = it }
            }
        }

        fun normalizeVoice(raw: String?): String {
            return VOICES.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }?.name
                ?: DEFAULT_VOICE
        }

        fun maskKey(key: String): String {
            if (key.isEmpty()) return "not set"
            val tail = if (key.length > 4) key.takeLast(4) else key
            return "........$tail"
        }
    }
}
