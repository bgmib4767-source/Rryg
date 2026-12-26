package com.jarvis.assistant.ui.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.core.content.ContextCompat
import com.jarvis.assistant.data.JarvisSettingsState
import com.jarvis.assistant.ui.orb.FibonacciOrbCanvas
import com.jarvis.assistant.ui.orb.OrbState
import com.jarvis.assistant.ui.settings.MonochromeTextAction
import com.jarvis.assistant.ui.theme.JarvisStatusStyle

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    settings: JarvisSettingsState,
    orbState: OrbState,
    audioLevel: Float,
    transientError: String?,
    onOrbTap: () -> Unit,
    onOpenSettings: () -> Unit,
    onPermissionsGranted: () -> Unit,
    onBatteryPromptDismissed: () -> Unit,
) {
    val context = LocalContext.current
    var showDebug by remember { mutableStateOf(false) }
    var debugState by remember { mutableStateOf<OrbState?>(null) }
    var debugAudio by remember { mutableFloatStateOf(0.45f) }
    var debugPulse by remember { mutableStateOf(true) }

    var showBatteryPrompt by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants[Manifest.permission.RECORD_AUDIO] == true) {
            onPermissionsGranted()
            if (!settings.batteryPromptShown && !isIgnoringBatteryOptimizations(context)) {
                showBatteryPrompt = true
            }
        }
    }

    LaunchedEffect(Unit) {
        val perms = buildList {
            if (!hasPermission(context, Manifest.permission.RECORD_AUDIO)) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (perms.isNotEmpty()) {
            permissionLauncher.launch(perms.toTypedArray())
        } else {
            onPermissionsGranted()
            if (settings.wakeWordEnabled && !settings.batteryPromptShown && !isIgnoringBatteryOptimizations(context)) {
                showBatteryPrompt = true
            }
        }
    }

    val effectiveState = if (showDebug && debugState != null) debugState!! else orbState
    val effectiveAudio = if (showDebug && debugState != null) debugAudio else audioLevel

    val statusText = when {
        transientError != null -> transientError
        !settings.hasApiKey && effectiveState == OrbState.STANDBY -> "add your api key in settings"
        else -> effectiveState.label
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        // Top-right plain text link "settings" (word only, no gear icon)
        MonochromeTextAction(
            label = "settings",
            onClick = onOpenSettings,
            muted = true,
            testTag = "settings_button",
            modifier = Modifier.align(Alignment.TopEnd),
        )

        // Centered orb + one monospace status line underneath
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = 520.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val orbSize = min(maxWidth * 0.92f, 360.dp)
                FibonacciOrbCanvas(
                    state = effectiveState,
                    audioLevel = effectiveAudio,
                    pulseEnabled = debugPulse,
                    onTap = {
                        if (!hasPermission(context, Manifest.permission.RECORD_AUDIO)) {
                            permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                        } else {
                            onOrbTap()
                        }
                    },
                    modifier = Modifier
                        .size(orbSize)
                        .testTag("jarvis_orb"),
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = statusText,
                style = JarvisStatusStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .combinedClickable(
                        onClick = {},
                        onLongClick = { showDebug = !showDebug },
                    )
                    .padding(horizontal = 12.dp, vertical = 12.dp)
                    .testTag("status_line"),
            )
        }

        // Hidden debug row toggled by long-pressing the status line
        if (showDebug) {
            val onePx = with(LocalDensity.current) { 1.toDp() }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .background(MaterialTheme.colorScheme.background)
                    .border(onePx, MaterialTheme.colorScheme.outlineVariant)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .testTag("debug_row"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OrbState.entries.forEach { stateOption ->
                        val active = (debugState ?: orbState) == stateOption
                        MonochromeTextAction(
                            label = stateOption.label.take(5),
                            muted = !active,
                            onClick = { debugState = stateOption },
                        )
                    }
                    MonochromeTextAction(
                        label = if (debugPulse) "pulse:on" else "pulse:off",
                        muted = !debugPulse,
                        onClick = { debugPulse = !debugPulse },
                    )
                }
                Slider(
                    value = debugAudio,
                    onValueChange = {
                        debugAudio = it
                        if (debugState == null) debugState = OrbState.SPEAKING
                    },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.onBackground,
                        activeTrackColor = MaterialTheme.colorScheme.onBackground,
                        inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant,
                    ),
                )
            }
        } else if (showBatteryPrompt) {
            val onePx = with(LocalDensity.current) { 1.toDp() }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .background(MaterialTheme.colorScheme.background)
                    .border(onePx, MaterialTheme.colorScheme.outlineVariant)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "allow unrestricted battery for wake word",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MonochromeTextAction(
                        label = "open",
                        onClick = {
                            showBatteryPrompt = false
                            onBatteryPromptDismissed()
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                                )
                            }
                        },
                    )
                    MonochromeTextAction(
                        label = "later",
                        muted = true,
                        onClick = {
                            showBatteryPrompt = false
                            onBatteryPromptDismissed()
                        },
                    )
                }
            }
        }
    }
}

private fun hasPermission(context: Context, permission: String): Boolean {
    return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

private fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}
