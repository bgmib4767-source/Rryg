package com.jarvis.assistant.data

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.jarvis.assistant.service.JarvisAccessibilityService

object AccessibilityStatus {
    fun isServiceEnabled(context: Context): Boolean {
        val expected = ComponentName(context, JarvisAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false

        val splitter = android.text.TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val component = ComponentName.unflattenFromString(splitter.next())
            if (component == expected) return true
        }
        return false
    }
}
