package com.jarvis.assistant.tools

import android.Manifest
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.jarvis.assistant.service.JarvisAccessibilityService
import kotlin.math.roundToInt

/** Executes fast direct Android intents and system controls with real execution verification. */
class DirectTools(private val context: Context) {

    private val calledNumbersInSession = mutableSetOf<String>()

    fun openApp(appName: String): Map<String, Any> {
        val query = appName.trim()
        if (query.isEmpty()) return mapOf("ok" to false, "error" to "missing_app_name")

        val pm = context.packageManager
        val normalizedQuery = normalizeAppName(query)

        val apps = queryLauncherActivities(pm)
        val matched = findBestAppMatch(pm, apps, query, normalizedQuery)

        if (matched != null) {
            val pkg = matched.activityInfo.packageName
            val label = runCatching { matched.loadLabel(pm).toString() }.getOrDefault(pkg)
            if (BlockedApps.isBlockedPackageOrApp(pkg, label)) {
                return mapOf("ok" to false, "error" to "blocked_app", "app" to label)
            }
            val launchIntent = buildLaunchIntent(pm, pkg, matched.activityInfo.name)
                ?: return mapOf("ok" to false, "error" to "cannot_launch", "app" to label)
            return launchActivityResult(
                intent = launchIntent,
                errorKey = "launch_failed",
                successPayload = mapOf("ok" to true, "app" to label, "package" to pkg),
            )
        }

        // Check known package aliases (including YouTube) directly in case launcher query omitted them.
        val aliasPackages = KNOWN_APP_PACKAGES[normalizedQuery].orEmpty()
        for (pkg in aliasPackages) {
            val pkgIntent = pm.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }
            if (pkgIntent != null) {
                val label = resolvePackageLabel(pm, pkg, query)
                if (BlockedApps.isBlockedPackageOrApp(pkg, label)) {
                    return mapOf("ok" to false, "error" to "blocked_app", "app" to label)
                }
                return launchActivityResult(
                    intent = pkgIntent,
                    errorKey = "launch_failed",
                    successPayload = mapOf("ok" to true, "app" to label, "package" to pkg),
                )
            }
        }

        // Dedicated system/web fallbacks for universal requests when no launcher icon matched.
        if (normalizedQuery == "settings") {
            val settingsIntent = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (settingsIntent.resolveActivity(pm) != null) {
                return launchActivityResult(
                    intent = settingsIntent,
                    errorKey = "launch_failed",
                    successPayload = mapOf("ok" to true, "app" to "Settings"),
                )
            }
        }

        if (normalizedQuery in YOUTUBE_ALIASES) {
            val webResult = openUrl("https://www.youtube.com")
            if (webResult["ok"] == true) {
                return mapOf(
                    "ok" to true,
                    "app" to "YouTube",
                    "opened_via" to "browser",
                    "url" to "https://www.youtube.com",
                )
            }
        }

        return mapOf("ok" to false, "error" to "app_not_found", "app" to query)
    }

    fun openUrl(url: String): Map<String, Any> {
        val raw = url.trim()
        if (raw.isEmpty()) return mapOf("ok" to false, "error" to "missing_url")

        val normalized = normalizeHttpUrl(raw)
            ?: return mapOf("ok" to false, "error" to "invalid_url", "url" to raw)

        val uri = runCatching { Uri.parse(normalized) }.getOrNull()
        val scheme = uri?.scheme?.lowercase()
        if (uri == null || (scheme != "http" && scheme != "https") || uri.host.isNullOrBlank()) {
            return mapOf("ok" to false, "error" to "invalid_url", "url" to raw)
        }

        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val pm = context.packageManager
        val resolved = intent.resolveActivity(pm)
            ?: return mapOf("ok" to false, "error" to "no_browser", "url" to normalized)

        return launchActivityResult(
            intent = intent,
            errorKey = "open_url_failed",
            successPayload = mapOf(
                "ok" to true,
                "url" to normalized,
                "package" to resolved.packageName,
            ),
        )
    }

    fun webSearch(query: String, engine: String? = null): Map<String, Any> {
        val clean = query.trim()
        if (clean.isEmpty()) return mapOf("ok" to false, "error" to "missing_query")

        val normalizedEngine = when (engine?.trim()?.lowercase()) {
            "youtube", "yt" -> "youtube"
            else -> "google"
        }
        val encoded = Uri.encode(clean)
        val searchUrl = if (normalizedEngine == "youtube") {
            "https://www.youtube.com/results?search_query=$encoded"
        } else {
            "https://www.google.com/search?q=$encoded"
        }

        val urlResult = openUrl(searchUrl)
        if (urlResult["ok"] == true) {
            return mapOf(
                "ok" to true,
                "query" to clean,
                "engine" to normalizedEngine,
                "url" to searchUrl,
            )
        }

        if (normalizedEngine == "google") {
            val webSearchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                putExtra(SearchManager.QUERY, clean)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (webSearchIntent.resolveActivity(context.packageManager) != null) {
                return launchActivityResult(
                    intent = webSearchIntent,
                    errorKey = "web_search_failed",
                    successPayload = mapOf(
                        "ok" to true,
                        "query" to clean,
                        "engine" to "system_search",
                    ),
                )
            }
        }

        return urlResult + ("query" to clean)
    }

    fun mediaControl(action: String): Map<String, Any> {
        val normalized = action.trim().lowercase()
        val keyCode = when (normalized) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return mapOf("ok" to false, "error" to "invalid_media_action")
        }
        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            mapOf("ok" to true, "action" to normalized)
        }.getOrElse { err ->
            mapOf("ok" to false, "error" to (err.message ?: "media_control_failed"))
        }
    }

    fun setVolume(
        percent: Int?,
        direction: String?,
        streamName: String? = null,
    ): Map<String, Any> {
        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (am.isVolumeFixed) {
                return@runCatching mapOf("ok" to false, "error" to "volume_is_fixed")
            }

            val (stream, resolvedStreamName) = when (streamName?.trim()?.lowercase()) {
                "ring", "ringer" -> AudioManager.STREAM_RING to "ring"
                "alarm" -> AudioManager.STREAM_ALARM to "alarm"
                "notification", "notifications" -> AudioManager.STREAM_NOTIFICATION to "notification"
                "call", "voice" -> AudioManager.STREAM_VOICE_CALL to "call"
                else -> AudioManager.STREAM_MUSIC to "media"
            }

            val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            val min = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                am.getStreamMinVolume(stream).coerceAtLeast(0)
            } else {
                0
            }
            val flags = AudioManager.FLAG_SHOW_UI

            when {
                percent != null -> {
                    val clamped = percent.coerceIn(0, 100)
                    val target = ((clamped / 100f) * max).roundToInt().coerceIn(min, max)
                    am.setStreamVolume(stream, target, flags)
                }
                direction.equals("up", true) -> am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, flags)
                direction.equals("down", true) -> am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, flags)
                direction.equals("mute", true) -> am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, flags)
                direction.equals("unmute", true) -> am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, flags)
                direction.equals("max", true) -> am.setStreamVolume(stream, max, flags)
                else -> return@runCatching mapOf("ok" to false, "error" to "missing_volume_argument")
            }

            val current = am.getStreamVolume(stream)
            val actualPercent = ((current * 100f) / max).roundToInt()
            val muted = runCatching { am.isStreamMute(stream) }.getOrDefault(current == 0)
            mapOf(
                "ok" to true,
                "stream" to resolvedStreamName,
                "percent" to actualPercent,
                "level" to current,
                "max" to max,
                "muted" to muted,
            )
        }.getOrElse { err ->
            val reason = if (err is SecurityException) {
                "dnd_permission_required"
            } else {
                err.message?.ifBlank { null } ?: "volume_control_failed"
            }
            mapOf("ok" to false, "error" to reason)
        }
    }

    fun setFlashlight(on: Boolean): Map<String, Any> {
        return runCatching {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return@runCatching mapOf("ok" to false, "error" to "no_flashlight")

            val ids = runCatching { cm.cameraIdList }.getOrElse { emptyArray() }
            var fallbackId: String? = null
            var backFlashId: String? = null

            for (id in ids) {
                val chars = runCatching { cm.getCameraCharacteristics(id) }.getOrNull() ?: continue
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                if (!hasFlash) continue
                if (fallbackId == null) fallbackId = id
                val facingBack = chars.get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
                if (facingBack) {
                    backFlashId = id
                    break
                }
            }

            val cameraId = backFlashId ?: fallbackId
                ?: return@runCatching mapOf("ok" to false, "error" to "no_flashlight")

            cm.setTorchMode(cameraId, on)
            mapOf("ok" to true, "on" to on)
        }.getOrElse { err ->
            val reason = when (err) {
                is CameraAccessException -> when (err.reason) {
                    CameraAccessException.CAMERA_IN_USE,
                    CameraAccessException.MAX_CAMERAS_IN_USE -> "camera_in_use"
                    CameraAccessException.CAMERA_DISABLED -> "camera_disabled"
                    else -> "flashlight_unavailable"
                }
                is SecurityException -> "flashlight_permission_denied"
                else -> "flashlight_unavailable"
            }
            mapOf("ok" to false, "error" to reason)
        }
    }

    fun setAlarm(hour: Int, minute: Int, label: String?): Map<String, Any> {
        if (hour !in 0..23 || minute !in 0..59) {
            return mapOf("ok" to false, "error" to "invalid_time")
        }
        val cleanLabel = label?.trim().orEmpty()
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            if (cleanLabel.isNotEmpty()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, cleanLabel)
            }
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(context.packageManager) == null) {
            return mapOf("ok" to false, "error" to "no_alarm_app")
        }
        return launchActivityResult(
            intent = intent,
            errorKey = "alarm_failed",
            successPayload = buildMap {
                put("ok", true)
                put("hour", hour)
                put("minute", minute)
                if (cleanLabel.isNotEmpty()) put("label", cleanLabel)
            },
        )
    }

    fun setTimer(seconds: Int, label: String?): Map<String, Any> {
        if (seconds <= 0) return mapOf("ok" to false, "error" to "invalid_duration")
        val cleanLabel = label?.trim().orEmpty()
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            if (cleanLabel.isNotEmpty()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, cleanLabel)
            }
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(context.packageManager) == null) {
            return mapOf("ok" to false, "error" to "no_timer_app")
        }
        return launchActivityResult(
            intent = intent,
            errorKey = "timer_failed",
            successPayload = buildMap {
                put("ok", true)
                put("seconds", seconds)
                if (cleanLabel.isNotEmpty()) put("label", cleanLabel)
            },
        )
    }

    fun callContact(nameOrNumber: String, userConfirmed: Boolean): Map<String, Any> {
        val query = nameOrNumber.trim()
        if (query.isEmpty()) return mapOf("ok" to false, "error" to "missing_contact")

        val resolved = runCatching { resolvePhoneNumber(query) }.getOrNull()
        val number = resolved?.second ?: query.takeIf { looksLikePhoneNumber(it) }
            ?: return mapOf("ok" to false, "error" to "contact_not_found")
        val display = resolved?.first ?: number

        val normalizedDigits = number.filter { it.isDigit() || it == '+' }
        if (normalizedDigits.isEmpty()) return mapOf("ok" to false, "error" to "invalid_phone_number")

        val isKnownInContacts = resolved != null
        val calledBefore = normalizedDigits in calledNumbersInSession

        if (!isKnownInContacts && !calledBefore && !userConfirmed) {
            return mapOf(
                "ok" to false,
                "error" to "needs_confirmation",
                "target" to display,
            )
        }

        calledNumbersInSession.add(normalizedDigits)
        val telUri = "tel:${Uri.encode(normalizedDigits)}"
        val hasCallPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE,
        ) == PackageManager.PERMISSION_GRANTED

        if (hasCallPermission) {
            val callIntent = Intent(Intent.ACTION_CALL, Uri.parse(telUri)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (callIntent.resolveActivity(context.packageManager) != null) {
                val res = launchActivityResult(
                    intent = callIntent,
                    errorKey = "call_failed",
                    successPayload = mapOf("ok" to true, "contact" to display, "action" to "call"),
                )
                if (res["ok"] == true) return res
            }
        }

        return runCatching {
            PermissionProxyActivity.launchCall(activeLaunchContext(), telUri)
            mapOf("ok" to true, "contact" to display, "action" to "dial_or_call")
        }.getOrElse { err ->
            mapOf("ok" to false, "error" to (err.message ?: "call_failed"))
        }
    }

    private fun queryLauncherActivities(pm: PackageManager): List<ResolveInfo> {
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    mainIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
            }
        }.getOrElse {
            pm.queryIntentActivities(mainIntent, 0)
        }
    }

    private fun findBestAppMatch(
        pm: PackageManager,
        apps: List<ResolveInfo>,
        rawQuery: String,
        normalizedQuery: String,
    ): ResolveInfo? {
        val preferredPackages = KNOWN_APP_PACKAGES[normalizedQuery].orEmpty()
        if (preferredPackages.isNotEmpty()) {
            val pkgMatch = apps.firstOrNull { it.activityInfo.packageName in preferredPackages }
            if (pkgMatch != null) return pkgMatch
        }

        val labeled = apps.map { info ->
            val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault("")
            Triple(info, label, normalizeAppName(label))
        }

        return labeled.firstOrNull { (_, label, _) -> label.equals(rawQuery, ignoreCase = true) }?.first
            ?: labeled.firstOrNull { (_, _, norm) -> norm == normalizedQuery && normalizedQuery.isNotEmpty() }?.first
            ?: labeled.firstOrNull { (_, label, _) -> label.startsWith(rawQuery, ignoreCase = true) }?.first
            ?: labeled.firstOrNull { (_, _, norm) -> normalizedQuery.isNotEmpty() && norm.startsWith(normalizedQuery) }?.first
            ?: labeled.firstOrNull { (_, label, _) -> label.contains(rawQuery, ignoreCase = true) }?.first
            ?: labeled.firstOrNull { (_, _, norm) -> normalizedQuery.isNotEmpty() && norm.contains(normalizedQuery) }?.first
    }

    private fun buildLaunchIntent(pm: PackageManager, pkg: String, activityName: String): Intent? {
        val base = pm.getLaunchIntentForPackage(pkg)
            ?: Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setClassName(pkg, activityName)
            }
        return base.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
    }

    private fun resolvePackageLabel(pm: PackageManager, pkg: String, fallback: String): String {
        return runCatching {
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info).toString()
        }.getOrDefault(fallback)
    }

    private fun activeLaunchContext(): Context {
        return JarvisAccessibilityService.instance ?: context
    }

    private fun launchActivityResult(
        intent: Intent,
        errorKey: String,
        successPayload: Map<String, Any>,
    ): Map<String, Any> {
        return runCatching {
            activeLaunchContext().startActivity(intent)
            successPayload
        }.getOrElse { err ->
            val reason = when (err) {
                is SecurityException -> "${errorKey}_permission_denied"
                else -> err.message?.takeIf { it.isNotBlank() } ?: errorKey
            }
            mapOf("ok" to false, "error" to reason)
        }
    }

    private fun normalizeHttpUrl(raw: String): String? {
        if (raw.contains(' ')) return null
        if (raw.contains("://")) {
            val scheme = raw.substringBefore("://").lowercase()
            return if (scheme == "http" || scheme == "https") raw else null
        }
        val colonIdx = raw.indexOf(':')
        if (colonIdx > 0 && !raw.substring(0, colonIdx).contains('.')) {
            return null // Reject custom non-http schemes like javascript:, file:, intent:, tel:
        }
        return if (raw.contains('.') || raw.startsWith("localhost", ignoreCase = true)) {
            "https://$raw"
        } else {
            null
        }
    }

    private fun normalizeAppName(name: String): String {
        return name.lowercase().replace(Regex("[^a-z0-9]"), "")
    }

    private fun resolvePhoneNumber(query: String): Pair<String, String>? {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return null

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%$query%"),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getString(0).orEmpty()
                val number = cursor.getString(1).orEmpty()
                if (number.isNotBlank()) return name to number
            }
        }
        return null
    }

    private fun looksLikePhoneNumber(value: String): Boolean {
        val digits = value.count { it.isDigit() }
        return digits >= 5 && value.all { it.isDigit() || it in "+-() " }
    }

    companion object {
        private val YOUTUBE_ALIASES = setOf("youtube", "yt", "youtubeapp")
        private val KNOWN_APP_PACKAGES = mapOf(
            "youtube" to listOf("com.google.android.youtube"),
            "yt" to listOf("com.google.android.youtube"),
            "youtubeapp" to listOf("com.google.android.youtube"),
            "youtubemusic" to listOf("com.google.android.apps.youtube.music"),
            "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
            "chrome" to listOf("com.android.chrome"),
            "maps" to listOf("com.google.android.apps.maps"),
            "googlemaps" to listOf("com.google.android.apps.maps"),
            "gmail" to listOf("com.google.android.gm"),
            "spotify" to listOf("com.spotify.music"),
            "instagram" to listOf("com.instagram.android"),
            "settings" to listOf("com.android.settings"),
            "clock" to listOf("com.google.android.deskclock", "com.android.deskclock"),
        )
    }
}
