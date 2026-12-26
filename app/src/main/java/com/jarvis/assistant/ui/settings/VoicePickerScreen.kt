package com.jarvis.assistant.ui.settings

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.data.LanguageMode
import com.jarvis.assistant.data.VoiceGender
import com.jarvis.assistant.live.VoicePreviewPlayer
import com.jarvis.assistant.ui.theme.JarvisStatusStyle
import kotlinx.coroutines.launch

@Composable
fun VoicePickerScreen(
    selectedVoice: String,
    languageMode: LanguageMode,
    fastResponseEnabled: Boolean,
    apiKey: String,
    onSelectVoice: (String) -> Unit,
    onSelectLanguage: (LanguageMode) -> Unit,
    onToggleFastResponse: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val previewPlayer = remember { VoicePreviewPlayer(context) }

    var previewingVoice by remember { mutableStateOf<String?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }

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
                testTag = "voice_back_button",
            )
            Text(
                text = "voice",
                style = JarvisStatusStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.padding(horizontal = 20.dp))
        }

        Spacer(modifier = Modifier.height(16.dp))
        HairlineDivider()

        // Language selector row (auto / telugu / english)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "language",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                LanguageMode.entries.forEach { mode ->
                    val active = mode == languageMode
                    MonochromeTextAction(
                        label = mode.label,
                        muted = !active,
                        onClick = { onSelectLanguage(mode) },
                        testTag = "language_${mode.key}",
                    )
                }
            }
        }
        HairlineDivider()

        // Response pace row (fast / normal)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "pace",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                MonochromeTextAction(
                    label = "fast",
                    muted = !fastResponseEnabled,
                    onClick = { onToggleFastResponse(true) },
                    testTag = "pace_fast",
                )
                MonochromeTextAction(
                    label = "normal",
                    muted = fastResponseEnabled,
                    onClick = { onToggleFastResponse(false) },
                    testTag = "pace_normal",
                )
            }
        }
        HairlineDivider()

        if (previewError != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = previewError!!,
                style = JarvisStatusStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(JarvisPreferences.VOICES, key = { it.name }) { voice ->
                val isSelected = voice.name.equals(selectedVoice, ignoreCase = true)
                val isPlaying = previewingVoice == voice.name

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .clickable { onSelectVoice(voice.name) }
                        .testTag("voice_row_${voice.name.lowercase()}"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = if (isSelected) "* ${voice.name.lowercase()}" else "  ${voice.name.lowercase()}",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = if (voice.gender == VoiceGender.FEMALE) "female" else "male",
                            style = JarvisStatusStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    MonochromeTextAction(
                        label = if (isPlaying) "playing" else "play",
                        enabled = previewingVoice == null,
                        onClick = {
                            onSelectVoice(voice.name)
                            if (apiKey.isBlank()) {
                                previewError = "add api key first"
                                return@MonochromeTextAction
                            }
                            previewError = null
                            previewingVoice = voice.name
                            scope.launch {
                                val res = previewPlayer.previewVoice(
                                    apiKey = apiKey,
                                    voiceName = voice.name,
                                    languageMode = languageMode,
                                )
                                if (res.isFailure) {
                                    previewError = res.exceptionOrNull()?.message ?: "preview failed"
                                }
                                previewingVoice = null
                            }
                        },
                        testTag = "voice_play_${voice.name.lowercase()}",
                    )
                }
                HairlineDivider()
            }
        }
    }
}
