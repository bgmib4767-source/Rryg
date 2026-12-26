package com.jarvis.assistant.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.service.JarvisController
import com.jarvis.assistant.ui.home.HomeScreen
import com.jarvis.assistant.ui.settings.SettingsScreen
import com.jarvis.assistant.ui.theme.JarvisTheme

private enum class JarvisRoute {
    HOME,
    SETTINGS,
}

@Composable
fun JarvisApp(
    prefs: JarvisPreferences,
    controller: JarvisController,
) {
    val settings by prefs.state.collectAsStateWithLifecycle()
    val orbState by controller.orbState.collectAsStateWithLifecycle()
    val audioLevel by controller.audioLevel.collectAsStateWithLifecycle()
    val transientError by controller.transientError.collectAsStateWithLifecycle()

    var route by remember { mutableStateOf(JarvisRoute.HOME) }

    JarvisTheme(darkTheme = settings.isDarkTheme) {
        AnimatedContent(
            targetState = route,
            transitionSpec = {
                fadeIn(tween(220)) togetherWith fadeOut(tween(180))
            },
            label = "jarvis_root_nav",
        ) { target ->
            when (target) {
                JarvisRoute.HOME -> {
                    HomeScreen(
                        settings = settings,
                        orbState = orbState,
                        audioLevel = audioLevel,
                        transientError = transientError,
                        onOrbTap = { controller.toggleFromOrbTap() },
                        onOpenSettings = { route = JarvisRoute.SETTINGS },
                        onPermissionsGranted = { controller.syncForegroundServiceAndWake() },
                        onBatteryPromptDismissed = { prefs.markBatteryPromptShown() },
                    )
                }
                JarvisRoute.SETTINGS -> {
                    SettingsScreen(
                        settings = settings,
                        rawApiKey = prefs.getApiKey(),
                        rawOpenRouterApiKey = prefs.getOpenRouterApiKey(),
                        onSaveApiKey = { key -> prefs.setApiKey(key) },
                        onSaveOpenRouterApiKey = { key, model -> prefs.setOpenRouterApiKey(key, model) },
                        onSelectApiProvider = { provider -> prefs.setApiProvider(provider) },
                        onSelectVoice = { voice -> prefs.setVoice(voice) },
                        onSelectLanguage = { lang -> prefs.setLanguageMode(lang) },
                        onToggleFastResponse = { fast -> prefs.setFastResponseEnabled(fast) },
                        onToggleWakeWord = { enabled ->
                            prefs.setWakeWordEnabled(enabled)
                            controller.syncForegroundServiceAndWake()
                        },
                        onToggleTheme = { dark -> prefs.setDarkTheme(dark) },
                        onBack = { route = JarvisRoute.HOME },
                    )
                }
            }
        }
    }
}
