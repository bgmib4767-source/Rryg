package com.jarvis.assistant.ui.settings

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.jarvis.assistant.data.ApiProvider
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.live.GeminiLiveTester
import com.jarvis.assistant.live.OpenRouterTester
import com.jarvis.assistant.ui.theme.JarvisStatusStyle
import kotlinx.coroutines.launch

@Composable
fun ApiKeyScreen(
    initialProvider: ApiProvider,
    initialGeminiKey: String,
    initialOpenRouterKey: String,
    initialOpenRouterModel: String,
    onSaveGemini: (String) -> Unit,
    onSaveOpenRouter: (key: String, model: String) -> Unit,
    onSelectProvider: (ApiProvider) -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler(onBack = onCancel)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedProvider by remember { mutableStateOf(initialProvider) }
    var geminiInput by remember { mutableStateOf(initialGeminiKey) }
    var openRouterInput by remember { mutableStateOf(initialOpenRouterKey) }
    var openRouterModelInput by remember {
        mutableStateOf(initialOpenRouterModel.ifBlank { JarvisPreferences.DEFAULT_OPENROUTER_MODEL })
    }
    var testStatus by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }

    val activeInput = if (selectedProvider == ApiProvider.GEMINI) geminiInput else openRouterInput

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
                label = "cancel",
                onClick = onCancel,
                testTag = "api_key_cancel_button",
            )
            Text(
                text = "api key",
                style = JarvisStatusStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            MonochromeTextAction(
                label = "save",
                onClick = {
                    if (selectedProvider == ApiProvider.GEMINI) {
                        onSaveGemini(geminiInput.trim())
                    } else {
                        onSaveOpenRouter(
                            openRouterInput.trim(),
                            openRouterModelInput.trim().ifEmpty { JarvisPreferences.DEFAULT_OPENROUTER_MODEL },
                        )
                    }
                    onSelectProvider(selectedProvider)
                    onCancel()
                },
                testTag = "api_key_save_button",
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
        HairlineDivider()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ApiProvider.entries.forEach { provider ->
                val active = provider == selectedProvider
                MonochromeTextAction(
                    label = if (active) "* ${provider.label}" else "  ${provider.label}",
                    muted = !active,
                    onClick = {
                        selectedProvider = provider
                        testStatus = null
                    },
                    testTag = "provider_${provider.key}",
                )
            }
        }
        HairlineDivider()

        Spacer(modifier = Modifier.height(28.dp))

        Text(
            text = if (selectedProvider == ApiProvider.GEMINI) {
                "Enter your Gemini API key. It stays encrypted on this device."
            } else {
                "Enter your OpenRouter.ai API key. It stays encrypted on this device."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.height(20.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
        ) {
            if (activeInput.isEmpty()) {
                Text(
                    text = if (selectedProvider == ApiProvider.GEMINI) "AIza..." else "sk-or-v1-...",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            }
            BasicTextField(
                value = activeInput,
                onValueChange = { updated ->
                    if (selectedProvider == ApiProvider.GEMINI) {
                        geminiInput = updated
                    } else {
                        openRouterInput = updated
                    }
                    testStatus = null
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onBackground,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.onBackground),
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("api_key_input"),
            )
        }
        HairlineDivider()

        if (selectedProvider == ApiProvider.OPENROUTER) {
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = "model",
                style = JarvisStatusStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
            ) {
                if (openRouterModelInput.isEmpty()) {
                    Text(
                        text = JarvisPreferences.DEFAULT_OPENROUTER_MODEL,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    )
                }
                BasicTextField(
                    value = openRouterModelInput,
                    onValueChange = { openRouterModelInput = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onBackground,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.onBackground),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("openrouter_model_input"),
                )
            }
            HairlineDivider()
        }

        Spacer(modifier = Modifier.height(20.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MonochromeTextAction(
                label = "paste",
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val pasted = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                    if (!pasted.isNullOrBlank()) {
                        val trimmed = pasted.trim()
                        if (selectedProvider == ApiProvider.GEMINI) {
                            geminiInput = trimmed
                        } else {
                            openRouterInput = trimmed
                        }
                        testStatus = null
                    }
                },
                testTag = "api_key_paste_button",
            )
            MonochromeTextAction(
                label = "clear",
                onClick = {
                    if (selectedProvider == ApiProvider.GEMINI) {
                        geminiInput = ""
                    } else {
                        openRouterInput = ""
                    }
                    testStatus = null
                },
                muted = true,
                testTag = "api_key_clear_button",
            )
            MonochromeTextAction(
                label = if (testing) "testing" else "test",
                enabled = !testing && activeInput.isNotBlank(),
                onClick = {
                    testing = true
                    testStatus = null
                    val candidate = activeInput.trim()
                    val provider = selectedProvider
                    scope.launch {
                        val res = if (provider == ApiProvider.GEMINI) {
                            GeminiLiveTester.testApiKey(candidate)
                        } else {
                            OpenRouterTester.testApiKey(candidate)
                        }
                        testStatus = res.fold(
                            onSuccess = { "ok" },
                            onFailure = { it.message ?: "failed" },
                        )
                        testing = false
                    }
                },
                testTag = "api_key_test_button",
            )
        }

        if (testStatus != null) {
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = testStatus!!,
                style = JarvisStatusStyle,
                color = if (testStatus == "ok") {
                    MaterialTheme.colorScheme.onBackground
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.testTag("api_key_test_result"),
            )
        }
    }
}
