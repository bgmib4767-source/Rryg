package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.service.JarvisController
import com.jarvis.assistant.ui.JarvisApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val prefs = JarvisPreferences.getInstance(applicationContext)
        val controller = JarvisController.getInstance(applicationContext)
        controller.prewarmWakeModel()

        setContent {
            JarvisApp(
                prefs = prefs,
                controller = controller,
            )
        }
    }
}
