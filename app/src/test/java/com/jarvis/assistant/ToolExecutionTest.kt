package com.jarvis.assistant

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.AlarmClock
import androidx.test.core.app.ApplicationProvider
import com.google.gson.JsonObject
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.live.ToolDeclarations
import com.jarvis.assistant.tools.DirectTools
import com.jarvis.assistant.tools.ToolDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.robolectric.shadows.ShadowCameraManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ToolExecutionTest {

    private lateinit var app: Application
    private lateinit var tools: DirectTools
    private lateinit var dispatcher: ToolDispatcher

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        tools = DirectTools(app)
        dispatcher = ToolDispatcher(app, JarvisPreferences.getInstance(app))
    }

    @Test
    fun openAppLaunchesYouTubeAndReportsRealFailureForMissingApp() = runTest {
        registerLauncherApp("com.google.android.youtube", "com.google.android.youtube.HomeActivity", "YouTube")
        registerLauncherApp("com.google.android.apps.youtube.music", "com.google.android.apps.youtube.music.MusicActivity", "YouTube Music")

        val ytRes = dispatcher.dispatch("open_app", JsonObject().apply { addProperty("app_name", "YouTube") })
        assertEquals(true, ytRes["ok"])
        assertEquals("com.google.android.youtube", ytRes["package"])
        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals("com.google.android.youtube", started.component?.packageName)

        val missingRes = dispatcher.dispatch("open_app", JsonObject().apply { addProperty("app_name", "NonExistentApp123") })
        assertEquals(false, missingRes["ok"])
        assertEquals("app_not_found", missingRes["error"])
    }

    @Test
    fun openAppYouTubeFallsBackToBrowserWhenYouTubeAppNotInstalled() = runTest {
        registerBrowser()

        val ytRes = dispatcher.dispatch("open_app", JsonObject().apply { addProperty("app_name", "YouTube") })
        assertEquals(true, ytRes["ok"])
        assertEquals("browser", ytRes["opened_via"])
        assertEquals("https://www.youtube.com", ytRes["url"])

        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("https://www.youtube.com", started.dataString)
    }

    @Test
    fun openUrlValidatesNormalizesAndReportsNoBrowser() = runTest {
        val noBrowserRes = dispatcher.dispatch("open_url", JsonObject().apply { addProperty("url", "https://example.com") })
        assertEquals(false, noBrowserRes["ok"])
        assertEquals("no_browser", noBrowserRes["error"])

        val invalidSchemeRes = dispatcher.dispatch("open_url", JsonObject().apply { addProperty("url", "javascript:alert(1)") })
        assertEquals(false, invalidSchemeRes["ok"])
        assertEquals("invalid_url", invalidSchemeRes["error"])

        registerBrowser()
        val bareDomainRes = dispatcher.dispatch("open_url", JsonObject().apply { addProperty("url", "youtube.com") })
        assertEquals(true, bareDomainRes["ok"])
        assertEquals("https://youtube.com", bareDomainRes["url"])
        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals("https://youtube.com", started.dataString)
    }

    @Test
    fun webSearchOpensEncodedGoogleAndYouTubeQueries() = runTest {
        registerBrowser()

        val googleRes = dispatcher.dispatch("web_search", JsonObject().apply { addProperty("query", "weather Hyderabad") })
        assertEquals(true, googleRes["ok"])
        assertEquals("google", googleRes["engine"])
        val googleIntent = shadowOf(app).nextStartedActivity
        assertNotNull(googleIntent)
        assertEquals("https://www.google.com/search?q=weather%20Hyderabad", googleIntent.dataString)

        val ytSearchRes = dispatcher.dispatch(
            "web_search",
            JsonObject().apply {
                addProperty("query", "lofi beats")
                addProperty("engine", "youtube")
            },
        )
        assertEquals(true, ytSearchRes["ok"])
        assertEquals("youtube", ytSearchRes["engine"])
        val ytIntent = shadowOf(app).nextStartedActivity
        assertNotNull(ytIntent)
        assertEquals("https://www.youtube.com/results?search_query=lofi%20beats", ytIntent.dataString)

        val emptyRes = dispatcher.dispatch("web_search", JsonObject().apply { addProperty("query", "  ") })
        assertEquals(false, emptyRes["ok"])
        assertEquals("missing_query", emptyRes["error"])
    }

    @Test
    fun volumeControlAdjustsAndReportsRealLevel() = runTest {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

        val setRes = dispatcher.dispatch("set_volume", JsonObject().apply { addProperty("percent", 60) })
        assertEquals(true, setRes["ok"])
        assertTrue((setRes["level"] as Int) in 0..max)

        val invalidRes = dispatcher.dispatch("set_volume", JsonObject())
        assertEquals(false, invalidRes["ok"])
        assertEquals("missing_volume_argument", invalidRes["error"])
    }

    @Test
    fun flashlightHandlesMissingCameraOrFlashSafelyAndTogglesWhenAvailable() = runTest {
        val noFlashRes = dispatcher.dispatch("set_flashlight", JsonObject().apply { addProperty("on", true) })
        assertEquals(false, noFlashRes["ok"])
        assertEquals("no_flashlight", noFlashRes["error"])

        val missingArgRes = dispatcher.dispatch("set_flashlight", JsonObject())
        assertEquals(false, missingArgRes["ok"])
        assertEquals("missing_on_argument", missingArgRes["error"])

        val cm = app.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val shadowCm: ShadowCameraManager = shadowOf(cm)
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadowChars = shadowOf(chars)
        shadowChars.set(CameraCharacteristics.FLASH_INFO_AVAILABLE, true)
        shadowChars.set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_BACK)
        shadowCm.addCamera("0", chars)

        val onRes = dispatcher.dispatch("set_flashlight", JsonObject().apply { addProperty("on", true) })
        assertEquals(true, onRes["ok"])
        assertEquals(true, onRes["on"])

        val offRes = dispatcher.dispatch("set_flashlight", JsonObject().apply { addProperty("on", "false") })
        assertEquals(true, offRes["ok"])
        assertEquals(false, offRes["on"])
    }

    @Test
    fun alarmAndTimerValidateInputsAndLaunchClockIntents() = runTest {
        registerClockApp()

        val badAlarm = dispatcher.dispatch("set_alarm", JsonObject().apply { addProperty("hour", 25); addProperty("minute", 0) })
        assertEquals(false, badAlarm["ok"])
        assertEquals("invalid_time", badAlarm["error"])

        val missingHour = dispatcher.dispatch("set_alarm", JsonObject().apply { addProperty("minute", 30) })
        assertEquals(false, missingHour["ok"])
        assertEquals("missing_hour", missingHour["error"])

        val okAlarm = dispatcher.dispatch(
            "set_alarm",
            JsonObject().apply {
                addProperty("hour", 7)
                addProperty("minute", 30)
                addProperty("label", "Wake up")
            },
        )
        assertEquals(true, okAlarm["ok"])
        val alarmIntent = shadowOf(app).nextStartedActivity
        assertNotNull(alarmIntent)
        assertEquals(AlarmClock.ACTION_SET_ALARM, alarmIntent.action)
        assertEquals(7, alarmIntent.getIntExtra(AlarmClock.EXTRA_HOUR, -1))
        assertEquals(30, alarmIntent.getIntExtra(AlarmClock.EXTRA_MINUTES, -1))

        val badTimer = dispatcher.dispatch("set_timer", JsonObject().apply { addProperty("seconds", 0) })
        assertEquals(false, badTimer["ok"])
        assertEquals("invalid_duration", badTimer["error"])

        val okTimer = dispatcher.dispatch("set_timer", JsonObject().apply { addProperty("seconds", 90) })
        assertEquals(true, okTimer["ok"])
        val timerIntent = shadowOf(app).nextStartedActivity
        assertNotNull(timerIntent)
        assertEquals(AlarmClock.ACTION_SET_TIMER, timerIntent.action)
        assertEquals(90, timerIntent.getIntExtra(AlarmClock.EXTRA_LENGTH, -1))
    }

    @Test
    fun unknownOrMalformedToolErrorsNeverCrashAndNextToolStillWorks() = runTest {
        val unknownRes = dispatcher.dispatch("non_existent_tool", JsonObject())
        assertEquals(false, unknownRes["ok"])
        assertEquals("unknown_tool", unknownRes["error"])

        // Ensure web_search is declared in ToolDeclarations
        val declNames = ToolDeclarations.buildToolsArray()
            .first().asJsonObject
            .getAsJsonArray("functionDeclarations")
            .map { it.asJsonObject.get("name").asString }
        assertTrue(declNames.contains("web_search"))
        assertTrue(declNames.contains("open_app"))
        assertTrue(declNames.contains("open_url"))

        // Next valid tool still executes normally after errors
        registerBrowser()
        val afterErrRes = dispatcher.dispatch("open_url", JsonObject().apply { addProperty("url", "https://example.org") })
        assertEquals(true, afterErrRes["ok"])
        assertFalse(dispatcher.recentAuditEntries().isEmpty())
    }

    private fun registerLauncherApp(pkg: String, cls: String, label: String) {
        val pm = shadowOf(app.packageManager)
        val component = ComponentName(pkg, cls)
        pm.addOrUpdateActivity(
            android.content.pm.ActivityInfo().apply {
                packageName = pkg
                name = cls
                applicationInfo = android.content.pm.ApplicationInfo().apply {
                    packageName = pkg
                    nonLocalizedLabel = label
                }
            },
        )
        pm.addIntentFilterForActivity(
            component,
            IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            },
        )
    }

    private fun registerBrowser() {
        val pm = shadowOf(app.packageManager)
        val component = ComponentName("com.android.chrome", "com.google.android.apps.chrome.Main")
        pm.addOrUpdateActivity(
            android.content.pm.ActivityInfo().apply {
                packageName = component.packageName
                name = component.className
                applicationInfo = android.content.pm.ApplicationInfo().apply {
                    packageName = component.packageName
                    nonLocalizedLabel = "Chrome"
                }
            },
        )
        pm.addIntentFilterForActivity(
            component,
            IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("https")
                addDataScheme("http")
            },
        )
    }

    private fun registerClockApp() {
        val pm = shadowOf(app.packageManager)
        val component = ComponentName("com.google.android.deskclock", "com.android.deskclock.HandleApiCalls")
        pm.addOrUpdateActivity(
            android.content.pm.ActivityInfo().apply {
                packageName = component.packageName
                name = component.className
                applicationInfo = android.content.pm.ApplicationInfo().apply {
                    packageName = component.packageName
                    nonLocalizedLabel = "Clock"
                }
            },
        )
        pm.addIntentFilterForActivity(
            component,
            IntentFilter(AlarmClock.ACTION_SET_ALARM).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            },
        )
        pm.addIntentFilterForActivity(
            component,
            IntentFilter(AlarmClock.ACTION_SET_TIMER).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            },
        )
    }
}
