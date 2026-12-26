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
import com.jarvis.assistant.live.GeminiLiveTester
import com.jarvis.assistant.ui.theme.JarvisStatusStyle
import kotlinx.coroutines.launch

@Composable
fun ApiKeyScreen(
    initialKey: String,
    onSave: (String) -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler(onBack = onCancel)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var keyInput by remember { mutableStateOf(initialKey) }
    var testStatus by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }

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
                    onSave(keyInput.trim())
                    onCancel()
                },
                testTag = "api_key_save_button",
            )
        }

        Spacer(modifier = Modifier.height(40.dp))

        Text(
            text = "Enter your Gemini API key. It stays encrypted on this device.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.height(24.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
        ) {
            if (keyInput.isEmpty()) {
                Text(
                    text = "AIza...",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            }
            BasicTextField(
                value = keyInput,
                onValueChange = {
                    keyInput = it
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
                        keyInput = pasted.trim()
                        testStatus = null
                    }
                },
                testTag = "api_key_paste_button",
            )
            MonochromeTextAction(
                label = "clear",
                onClick = {
                    keyInput = ""
                    testStatus = null
                },
                muted = true,
                testTag = "api_key_clear_button",
            )
            MonochromeTextAction(
                label = if (testing) "testing" else "test",
                enabled = !testing && keyInput.isNotBlank(),
                onClick = {
                    testing = true
                    testStatus = null
                    val candidate = keyInput.trim()
                    scope.launch {
                        val res = GeminiLiveTester.testApiKey(candidate)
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
