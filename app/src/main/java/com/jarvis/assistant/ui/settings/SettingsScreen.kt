package com.jarvis.assistant.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.jarvis.assistant.data.AccessibilityStatus
import com.jarvis.assistant.data.ApiProvider
import com.jarvis.assistant.data.JarvisSettingsState
import com.jarvis.assistant.data.LanguageMode
import com.jarvis.assistant.ui.theme.JarvisStatusStyle

private enum class SettingsSubView {
    ROOT,
    API_KEY,
    VOICE,
    ACCESSIBILITY,
}

@Composable
fun SettingsScreen(
    settings: JarvisSettingsState,
    rawApiKey: String,
    rawOpenRouterApiKey: String,
    onSaveApiKey: (String) -> Unit,
    onSaveOpenRouterApiKey: (key: String, model: String) -> Unit,
    onSelectApiProvider: (ApiProvider) -> Unit,
    onSelectVoice: (String) -> Unit,
    onSelectLanguage: (LanguageMode) -> Unit,
    onToggleFastResponse: (Boolean) -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onToggleTheme: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var subView by remember { mutableStateOf(SettingsSubView.ROOT) }
    var accessibilityEnabled by remember {
        mutableStateOf(AccessibilityStatus.isServiceEnabled(context))
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        accessibilityEnabled = AccessibilityStatus.isServiceEnabled(context)
    }

    AnimatedContent(
        targetState = subView,
        transitionSpec = {
            fadeIn(tween(220)) togetherWith fadeOut(tween(180))
        },
        label = "settings_subview",
    ) { activeView ->
        when (activeView) {
            SettingsSubView.ROOT -> {
                BackHandler(onBack = onBack)
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .safeDrawingPadding()
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MonochromeTextAction(
                            label = "back",
                            onClick = onBack,
                            testTag = "settings_back_button",
                        )
                        Text(
                            text = "settings",
                            style = JarvisStatusStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.padding(horizontal = 20.dp))
                    }

                    Spacer(modifier = Modifier.height(28.dp))
                    HairlineDivider()

                    // Row 1 - api key
                    SettingsRow(
                        title = "api key",
                        value = settings.maskedApiKey,
                        onClick = { subView = SettingsSubView.API_KEY },
                        testTag = "settings_row_api_key",
                    )
                    HairlineDivider()

                    // Row 2 - voice
                    val voiceSummary = if (settings.languageMode == LanguageMode.TELUGU) {
                        "${settings.voiceName.lowercase()} · telugu"
                    } else {
                        settings.voiceName.lowercase()
                    }
                    SettingsRow(
                        title = "voice",
                        value = voiceSummary,
                        onClick = { subView = SettingsSubView.VOICE },
                        testTag = "settings_row_voice",
                    )
                    HairlineDivider()

                    // Row 3 - wake word
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 72.dp)
                            .testTag("settings_row_wake_word"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "wake word",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        MonochromeSwitch(
                            checked = settings.wakeWordEnabled,
                            onCheckedChange = onToggleWakeWord,
                            contentDescriptionText = "Toggle wake word",
                            testTag = "wake_word_switch",
                        )
                    }
                    HairlineDivider()

                    // Row 4 - theme
                    SettingsRow(
                        title = "theme",
                        value = if (settings.isDarkTheme) "black" else "white",
                        onClick = { onToggleTheme(!settings.isDarkTheme) },
                        testTag = "settings_row_theme",
                    )
                    HairlineDivider()

                    // Row 5 - phone control
                    SettingsRow(
                        title = "phone control",
                        value = if (accessibilityEnabled) "on" else "off",
                        onClick = { subView = SettingsSubView.ACCESSIBILITY },
                        testTag = "settings_row_phone_control",
                    )
                    HairlineDivider()
                }
            }

            SettingsSubView.API_KEY -> {
                ApiKeyScreen(
                    initialProvider = settings.apiProvider,
                    initialGeminiKey = rawApiKey,
                    initialOpenRouterKey = rawOpenRouterApiKey,
                    initialOpenRouterModel = settings.openRouterModel,
                    onSaveGemini = onSaveApiKey,
                    onSaveOpenRouter = onSaveOpenRouterApiKey,
                    onSelectProvider = onSelectApiProvider,
                    onCancel = { subView = SettingsSubView.ROOT },
                )
            }

            SettingsSubView.VOICE -> {
                VoicePickerScreen(
                    selectedVoice = settings.voiceName,
                    languageMode = settings.languageMode,
                    fastResponseEnabled = settings.fastResponseEnabled,
                    apiKey = rawApiKey,
                    onSelectVoice = onSelectVoice,
                    onSelectLanguage = onSelectLanguage,
                    onToggleFastResponse = onToggleFastResponse,
                    onBack = { subView = SettingsSubView.ROOT },
                )
            }

            SettingsSubView.ACCESSIBILITY -> {
                AccessibilityExplainerView(
                    enabled = accessibilityEnabled,
                    onBack = { subView = SettingsSubView.ROOT },
                )
            }
        }
    }
}

@Composable
private fun SettingsRow(
    title: String,
    value: String,
    onClick: () -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .testTag(testTag)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = value,
            style = JarvisStatusStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
