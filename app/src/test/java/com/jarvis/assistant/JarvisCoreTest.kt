package com.jarvis.assistant

import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.data.LanguageMode
import com.jarvis.assistant.live.PromptBuilder
import com.jarvis.assistant.tools.BlockedApps
import com.jarvis.assistant.ui.orb.FibonacciSphere
import com.jarvis.assistant.wake.WakeWordEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class JarvisCoreTest {

    @Test
    fun fibonacciSphereGenerates700UnitPoints() {
        val sphere = FibonacciSphere(700)
        assertEquals(700, sphere.count)
        for (i in 0 until sphere.count) {
            val len = sqrt(
                sphere.xs[i] * sphere.xs[i] +
                    sphere.ys[i] * sphere.ys[i] +
                    sphere.zs[i] * sphere.zs[i],
            )
            assertEquals(1f, len, 0.001f)
        }
    }

    @Test
    fun wakeWordMatchesOnlyExactPhrases() {
        assertTrue(WakeWordEngine.isExactWakeMatch("""{"text":"hey jarvis"}"""))
        assertTrue(WakeWordEngine.isExactWakeMatch("""{"text":"ok jarvis"}"""))
        assertTrue(WakeWordEngine.isExactWakeMatch("""{"text":"jarvis"}"""))
        assertFalse(WakeWordEngine.isExactWakeMatch("""{"text":"jarvis open"}"""))
        assertFalse(WakeWordEngine.isExactWakeMatch("""{"text":"[unk]"}"""))
        assertFalse(WakeWordEngine.isExactWakeMatch("""{"partial":"hey jarvis"}"""))
    }

    @Test
    fun promptBuilderSubstitutesAllPlaceholdersIncludingTelugu() {
        val prompt = PromptBuilder.build(
            userName = "",
            languageMode = LanguageMode.TELUGU,
            fastResponseEnabled = true,
        )
        assertFalse(prompt.contains("{{DATE_TIME}}"))
        assertFalse(prompt.contains("{{USER_NAME}}"))
        assertFalse(prompt.contains("{{LANGUAGE}}"))
        assertTrue(prompt.contains("(not set)"))
        assertTrue(prompt.contains("Telugu"))
    }

    @Test
    fun blockedAppsAndTextSafetyChecks() {
        assertTrue(BlockedApps.isBlockedPackageOrApp("com.phonepe.app", "PhonePe"))
        assertTrue(BlockedApps.isBlockedPackageOrApp("com.example.mybank", "My Bank"))
        assertFalse(BlockedApps.isBlockedPackageOrApp("com.whatsapp", "WhatsApp"))

        assertTrue(BlockedApps.isBlockedTextInput(true, "input", "hello"))
        assertTrue(BlockedApps.isBlockedTextInput(false, "Enter CVV", "123"))
        assertTrue(BlockedApps.isBlockedTextInput(false, "Note", "4111111111111111"))
        assertFalse(BlockedApps.isBlockedTextInput(false, "Message", "On my way"))

        assertTrue(BlockedApps.isRiskyTapLabel("Send"))
        assertTrue(BlockedApps.isRiskyTapLabel("Place Order"))
        assertFalse(BlockedApps.isRiskyTapLabel("Next"))
    }

    @Test
    fun preferencesMasksKeysAndNormalizesVoices() {
        assertEquals("not set", JarvisPreferences.maskKey(""))
        assertEquals("........9xyz", JarvisPreferences.maskKey("AIzaSyDummyKey9xyz"))
        assertEquals("........abcd", JarvisPreferences.maskKey("sk-or-v1-123456abcd"))
        assertEquals("Kore", JarvisPreferences.normalizeVoice("unknown"))
        assertEquals("Aoede", JarvisPreferences.normalizeVoice("aoede"))
    }

    @Test
    fun apiProviderParsesKeysWithGeminiDefault() {
        assertEquals(com.jarvis.assistant.data.ApiProvider.OPENROUTER, com.jarvis.assistant.data.ApiProvider.fromKey("openrouter"))
        assertEquals(com.jarvis.assistant.data.ApiProvider.OPENROUTER, com.jarvis.assistant.data.ApiProvider.fromKey("OPENROUTER"))
        assertEquals(com.jarvis.assistant.data.ApiProvider.GEMINI, com.jarvis.assistant.data.ApiProvider.fromKey("gemini"))
        assertEquals(com.jarvis.assistant.data.ApiProvider.GEMINI, com.jarvis.assistant.data.ApiProvider.fromKey(null))
        assertEquals(com.jarvis.assistant.data.ApiProvider.GEMINI, com.jarvis.assistant.data.ApiProvider.fromKey("invalid"))
    }
}
