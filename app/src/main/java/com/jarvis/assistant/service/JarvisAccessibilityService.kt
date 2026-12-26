package com.jarvis.assistant.service

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.HandlerThread
import android.view.accessibility.AccessibilityEvent

/** Accessibility service exposing window hierarchy inspection and gesture/action dispatch off the main thread. */
class JarvisAccessibilityService : AccessibilityService() {

    private var workerThread: HandlerThread? = null
    @Volatile
    var workerHandler: Handler? = null
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        val thread = HandlerThread("JarvisAccessibilityWorker").apply { start() }
        workerThread = thread
        workerHandler = Handler(thread.looper)
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // ScreenInspector pulls rootInActiveWindow on demand for lowest overhead.
    }

    override fun onInterrupt() {
        // No continuous feedback to interrupt.
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        workerHandler = null
        workerThread?.quitSafely()
        workerThread = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set
    }
}
