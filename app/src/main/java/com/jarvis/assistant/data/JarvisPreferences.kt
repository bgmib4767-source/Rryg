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
    val hasApiKey: Boolean = false,
    val maskedApiKey: String = "not set",
    val voiceName: String = JarvisPreferences.DEFAULT_VOICE,
    val wakeWordEnabled: Boolean = true,
    val isDarkTheme: Boolean = true,
    val languageMode: LanguageMode = LanguageMode.AUTO,
    val fastResponseEnabled: Boolean = true,
    val userName: String = "",
    val batteryPromptShown: Boolean = false,
)

/** Stores the Gemini API key in EncryptedSharedPreferences and user preferences locally. */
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
        val key = runCatching { encryptedPrefs.getString(KEY_API_KEY, null) }.getOrNull().orEmpty().trim()
        val voice = normalizeVoice(appPrefs.getString(KEY_VOICE, DEFAULT_VOICE))
        val wake = appPrefs.getBoolean(KEY_WAKE_WORD, true)
        val dark = appPrefs.getBoolean(KEY_DARK_THEME, true)
        val lang = LanguageMode.fromKey(appPrefs.getString(KEY_LANGUAGE, LanguageMode.AUTO.key))
        val fast = appPrefs.getBoolean(KEY_FAST_RESPONSE, true)
        val userName = appPrefs.getString(KEY_USER_NAME, "").orEmpty()
        val batteryShown = appPrefs.getBoolean(KEY_BATTERY_PROMPT_SHOWN, false)
        return JarvisSettingsState(
            hasApiKey = key.isNotEmpty(),
            maskedApiKey = maskKey(key),
            voiceName = voice,
            wakeWordEnabled = wake,
            isDarkTheme = dark,
            languageMode = lang,
            fastResponseEnabled = fast,
            userName = userName,
            batteryPromptShown = batteryShown,
        )
    }

    fun getApiKey(): String {
        return runCatching { encryptedPrefs.getString(KEY_API_KEY, "") }.getOrNull().orEmpty().trim()
    }

    fun setApiKey(rawKey: String) {
        val clean = rawKey.trim()
        if (clean.isEmpty()) {
            encryptedPrefs.edit().remove(KEY_API_KEY).apply()
        } else {
            encryptedPrefs.edit().putString(KEY_API_KEY, clean).apply()
        }
        _state.update {
            it.copy(
                hasApiKey = clean.isNotEmpty(),
                maskedApiKey = maskKey(clean),
            )
        }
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
