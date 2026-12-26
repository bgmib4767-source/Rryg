package com.jarvis.assistant.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jarvis.assistant.ui.theme.JarvisStatusStyle

@Composable
fun HairlineDivider(modifier: Modifier = Modifier) {
    val onePx = with(LocalDensity.current) { 1.toDp() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(onePx)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

@Composable
fun MonochromeTextAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    muted: Boolean = false,
    testTag: String? = null,
) {
    val color = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
        muted -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onBackground
    }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = label.lowercase(),
            style = JarvisStatusStyle,
            color = color,
        )
    }
}

@Composable
fun MonochromeSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    contentDescriptionText: String,
    modifier: Modifier = Modifier,
    testTag: String? = null,
) {
    val onePx = with(LocalDensity.current) { 1.toDp() }
    val fg = MaterialTheme.colorScheme.onBackground
    val bg = MaterialTheme.colorScheme.background
    val borderColor = if (checked) fg else MaterialTheme.colorScheme.onSurfaceVariant

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .semantics {
                role = Role.Switch
                contentDescription = contentDescriptionText
            }
            .clickable(role = Role.Switch) { onCheckedChange(!checked) }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(22.dp)
                .background(if (checked) fg else bg)
                .border(onePx, borderColor),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .offset(x = if (checked) 24.dp else 3.dp)
                    .size(16.dp)
                    .background(if (checked) bg else MaterialTheme.colorScheme.onSurfaceVariant),
            )
        }
    }
}
