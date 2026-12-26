package com.jarvis.assistant.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.jarvis.assistant.data.ApiProvider
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.live.LiveVoiceSession
import com.jarvis.assistant.live.OpenRouterSession
import com.jarvis.assistant.tools.ToolDispatcher
import com.jarvis.assistant.ui.orb.OrbState
import com.jarvis.assistant.wake.VoskModelLoader
import com.jarvis.assistant.wake.WakeWordEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serializes all microphone ownership transitions so only WakeWordEngine OR LiveVoiceSession
 * holds the microphone at any instant.
 */
class JarvisController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = JarvisPreferences.getInstance(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val micMutex = Mutex()
    private val toolDispatcher = ToolDispatcher(appContext, prefs)

    private val _orbState = MutableStateFlow(OrbState.STANDBY)
    val orbState: StateFlow<OrbState> = _orbState.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _transientError = MutableStateFlow<String?>(null)
    val transientError: StateFlow<String?> = _transientError.asStateFlow()

    @Volatile
    private var liveSession: LiveVoiceSession? = null
    @Volatile
    private var openRouterSession: OpenRouterSession? = null
    @Volatile
    private var wakeEngine: WakeWordEngine? = null
    @Volatile
    private var errorClearJob: Job? = null

    private fun hasActiveSession(): Boolean = liveSession != null || openRouterSession != null

    /** Pre-warms the Vosk model in background so first wake start or restart is fast. */
    fun prewarmWakeModel() {
        if (!prefs.state.value.wakeWordEnabled) return
        scope.launch(Dispatchers.IO) {
            VoskModelLoader.getOrLoadModel(appContext)
        }
    }

    fun syncForegroundServiceAndWake() {
        val hasMic = hasMicPermission()
        if (prefs.state.value.wakeWordEnabled && hasMic) {
            JarvisForegroundService.start(appContext)
        } else {
            JarvisForegroundService.stop(appContext)
            stopWakeListening()
        }
    }

    fun startWakeListeningIfEligible() {
        scope.launch {
            micMutex.withLock {
                if (hasActiveSession()) return@withLock
                if (!prefs.state.value.wakeWordEnabled || !hasMicPermission()) return@withLock
                if (wakeEngine != null) return@withLock

                val modelResult = VoskModelLoader.getOrLoadModel(appContext)
                val model = modelResult.getOrNull()
                if (model == null) {
                    showTransientError("wake model failed")
                    return@withLock
                }

                val engine = WakeWordEngine(
                    onWakeDetected = {
                        onWakePhraseHit()
                    },
                    onError = { msg ->
                        showTransientError(msg)
                    },
                )
                if (engine.start(model)) {
                    wakeEngine = engine
                    updateNotificationState(active = false)
                }
            }
        }
    }

    fun stopWakeListening() {
        scope.launch {
            micMutex.withLock {
                wakeEngine?.stopSynchronously()
                wakeEngine = null
            }
        }
    }

    fun toggleFromOrbTap() {
        scope.launch {
            val active = micMutex.withLock { hasActiveSession() }
            if (active) {
                stopLiveSessionInternal()
            } else {
                startLiveSessionInternal()
            }
        }
    }

    fun cancelActiveTaskOrSession() {
        toolDispatcher.cancelCurrentTask()
        scope.launch {
            stopLiveSessionInternal()
        }
    }

    fun showTransientError(message: String) {
        errorClearJob?.cancel()
        _transientError.value = message.lowercase()
        errorClearJob = scope.launch {
            delay(4_500L)
            _transientError.value = null
        }
    }

    private fun onWakePhraseHit() {
        scope.launch {
            startLiveSessionInternal()
        }
    }

    private suspend fun startLiveSessionInternal() {
        micMutex.withLock {
            if (hasActiveSession()) return

            // Strictly release wake AudioRecord & Recognizer BEFORE opening a voice session.
            wakeEngine?.stopSynchronously()
            wakeEngine = null

            val geminiKey = prefs.getApiKey()
            val openRouterKey = prefs.getOpenRouterApiKey()
            if (geminiKey.isEmpty() && openRouterKey.isEmpty()) {
                showTransientError("add your api key in settings")
                restartWakeIfNeededLocked()
                return
            }

            if (!hasMicPermission()) {
                showTransientError("microphone permission required")
                return
            }

            toolDispatcher.resetForNewSession()

            val useOpenRouter = when (prefs.state.value.apiProvider) {
                ApiProvider.OPENROUTER -> openRouterKey.isNotEmpty()
                ApiProvider.GEMINI -> geminiKey.isEmpty() && openRouterKey.isNotEmpty()
            }

            if (useOpenRouter) {
                var created: OpenRouterSession? = null
                val session = OpenRouterSession(
                    context = appContext,
                    prefs = prefs,
                    toolDispatcher = toolDispatcher,
                    onStateChange = { state -> _orbState.value = state },
                    onAudioLevel = { level -> _audioLevel.value = level },
                    onTaskRunningChanged = { running ->
                        updateNotificationState(active = true, taskRunning = running)
                    },
                    onError = { err -> showTransientError(err) },
                    onEnded = {
                        scope.launch {
                            micMutex.withLock {
                                if (openRouterSession === created) {
                                    openRouterSession = null
                                }
                                if (!hasActiveSession()) {
                                    _orbState.value = OrbState.STANDBY
                                    _audioLevel.value = 0f
                                    updateNotificationState(active = false)
                                    restartWakeIfNeededLocked()
                                }
                            }
                        }
                    },
                )
                created = session
                openRouterSession = session
                updateNotificationState(active = true, taskRunning = false)
                runCatching { session.start() }.onFailure { err ->
                    openRouterSession = null
                    _orbState.value = OrbState.STANDBY
                    _audioLevel.value = 0f
                    updateNotificationState(active = false)
                    showTransientError(err.message ?: "session failed")
                    restartWakeIfNeededLocked()
                }
            } else {
                var created: LiveVoiceSession? = null
                val session = LiveVoiceSession(
                    context = appContext,
                    prefs = prefs,
                    toolDispatcher = toolDispatcher,
                    onStateChange = { state -> _orbState.value = state },
                    onAudioLevel = { level -> _audioLevel.value = level },
                    onTaskRunningChanged = { running ->
                        updateNotificationState(active = true, taskRunning = running)
                    },
                    onError = { err -> showTransientError(err) },
                    onEnded = {
                        scope.launch {
                            micMutex.withLock {
                                if (liveSession === created) {
                                    liveSession = null
                                }
                                if (!hasActiveSession()) {
                                    _orbState.value = OrbState.STANDBY
                                    _audioLevel.value = 0f
                                    updateNotificationState(active = false)
                                    restartWakeIfNeededLocked()
                                }
                            }
                        }
                    },
                )
                created = session
                liveSession = session
                updateNotificationState(active = true, taskRunning = false)
                runCatching { session.start() }.onFailure { err ->
                    liveSession = null
                    _orbState.value = OrbState.STANDBY
                    _audioLevel.value = 0f
                    updateNotificationState(active = false)
                    showTransientError(err.message ?: "session failed")
                    restartWakeIfNeededLocked()
                }
            }
        }
    }

    private suspend fun stopLiveSessionInternal() {
        val (live, openRouter) = micMutex.withLock {
            val currentLive = liveSession
            val currentOr = openRouterSession
            liveSession = null
            openRouterSession = null
            currentLive to currentOr
        }
        live?.stop()
        openRouter?.stop()
    }

    private suspend fun restartWakeIfNeededLocked() {
        if (!prefs.state.value.wakeWordEnabled || !hasMicPermission() || hasActiveSession()) return
        val model = VoskModelLoader.getOrLoadModel(appContext).getOrNull() ?: return
        val engine = WakeWordEngine(
            onWakeDetected = { onWakePhraseHit() },
            onError = { msg -> showTransientError(msg) },
        )
        if (engine.start(model)) {
            wakeEngine = engine
        }
    }

    private fun updateNotificationState(active: Boolean, taskRunning: Boolean = false) {
        if (!prefs.state.value.wakeWordEnabled || !hasMicPermission()) return
        val text = when {
            taskRunning -> "running task"
            active -> "listening"
            else -> "listening for hey jarvis"
        }
        JarvisForegroundService.updateNotification(
            appContext,
            statusText = text,
            showStop = active || taskRunning,
        )
    }

    private fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        @Volatile
        private var instance: JarvisController? = null

        fun getInstance(context: Context): JarvisController {
            return instance ?: synchronized(this) {
                instance ?: JarvisController(context).also { instance = it }
            }
        }
    }
}
