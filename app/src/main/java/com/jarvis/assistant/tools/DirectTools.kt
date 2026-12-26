package com.jarvis.assistant.tools

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.view.KeyEvent
import androidx.core.content.ContextCompat

/** Executes fast direct Android intents and system controls without tapping through UI. */
class DirectTools(private val context: Context) {

    private val calledNumbersInSession = mutableSetOf<String>()

    fun openApp(appName: String): Map<String, Any> {
        val query = appName.trim()
        if (query.isEmpty()) return mapOf("ok" to false, "error" to "missing_app_name")

        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)

        val match = apps.firstOrNull {
            it.loadLabel(pm).toString().equals(query, ignoreCase = true)
        } ?: apps.firstOrNull {
            it.loadLabel(pm).toString().contains(query, ignoreCase = true)
        } ?: return mapOf("ok" to false, "error" to "app_not_found")

        val pkg = match.activityInfo.packageName
        val label = match.loadLabel(pm).toString()
        if (BlockedApps.isBlockedPackageOrApp(pkg, label)) {
            return mapOf("ok" to false, "error" to "blocked_app", "app" to label)
        }

        val launchIntent = pm.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return mapOf("ok" to false, "error" to "cannot_launch")

        context.startActivity(launchIntent)
        return mapOf("ok" to true, "app" to label, "package" to pkg)
    }

    fun openUrl(url: String): Map<String, Any> {
        val trimmed = url.trim()
        val uri = runCatching { Uri.parse(trimmed) }.getOrNull()
        val scheme = uri?.scheme?.lowercase()
        if (uri == null || (scheme != "http" && scheme != "https")) {
            return mapOf("ok" to false, "error" to "invalid_url")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            mapOf("ok" to true, "url" to trimmed)
        }.getOrElse {
            mapOf("ok" to false, "error" to "no_browser")
        }
    }

    fun mediaControl(action: String): Map<String, Any> {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val keyCode = when (action.lowercase()) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return mapOf("ok" to false, "error" to "invalid_media_action")
        }
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return mapOf("ok" to true, "action" to action.lowercase())
    }

    fun setVolume(percent: Int?, direction: String?): Map<String, Any> {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = AudioManager.STREAM_MUSIC
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)

        when {
            percent != null -> {
                val target = ((percent.coerceIn(0, 100) / 100f) * max).toInt().coerceIn(0, max)
                am.setStreamVolume(stream, target, 0)
            }
            direction.equals("up", true) -> am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, 0)
            direction.equals("down", true) -> am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, 0)
            direction.equals("mute", true) -> am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0)
            else -> return mapOf("ok" to false, "error" to "missing_volume_argument")
        }

        val current = am.getStreamVolume(stream)
        val actualPercent = ((current * 100f) / max).toInt()
        return mapOf("ok" to true, "percent" to actualPercent)
    }

    fun setFlashlight(on: Boolean): Map<String, Any> {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = cm.cameraIdList.firstOrNull { id ->
            val chars = cm.getCameraCharacteristics(id)
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val facingBack = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            hasFlash && facingBack
        } ?: cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return mapOf("ok" to false, "error" to "no_flashlight")

        return runCatching {
            cm.setTorchMode(cameraId, on)
            mapOf("ok" to true, "on" to on)
        }.getOrElse {
            mapOf("ok" to false, "error" to "flashlight_unavailable")
        }
    }

    fun setAlarm(hour: Int, minute: Int, label: String?): Map<String, Any> {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            if (!label.isNullOrBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, label.trim())
            }
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            mapOf("ok" to true, "hour" to hour, "minute" to minute)
        }.getOrElse {
            mapOf("ok" to false, "error" to "no_alarm_app")
        }
    }

    fun setTimer(seconds: Int, label: String?): Map<String, Any> {
        if (seconds <= 0) return mapOf("ok" to false, "error" to "invalid_duration")
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            if (!label.isNullOrBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, label.trim())
            }
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            mapOf("ok" to true, "seconds" to seconds)
        }.getOrElse {
            mapOf("ok" to false, "error" to "no_timer_app")
        }
    }

    fun callContact(nameOrNumber: String, userConfirmed: Boolean): Map<String, Any> {
        val query = nameOrNumber.trim()
        if (query.isEmpty()) return mapOf("ok" to false, "error" to "missing_contact")

        val resolved = resolvePhoneNumber(query)
        val number = resolved?.second ?: query.takeIf { looksLikePhoneNumber(it) }
            ?: return mapOf("ok" to false, "error" to "contact_not_found")
        val display = resolved?.first ?: number

        val normalizedDigits = number.filter { it.isDigit() || it == '+' }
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
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_CALL, Uri.parse(telUri)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            }.onFailure {
                PermissionProxyActivity.launchCall(context, telUri)
            }
        } else {
            PermissionProxyActivity.launchCall(context, telUri)
        }
        return mapOf("ok" to true, "contact" to display)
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
}
