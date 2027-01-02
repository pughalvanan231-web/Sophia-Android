package com.sophia.assistant.automation

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.sophia.assistant.model.ExecutionResult
import com.sophia.assistant.model.IntentStep
import com.sophia.assistant.model.ParsedIntent
import com.sophia.assistant.model.SophiaActions
import com.sophia.assistant.safety.SafetyManager
import kotlinx.coroutines.delay
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

class ActionExecutor(
    private val context: Context,
    private val safetyManager: SafetyManager,
    private val shizukuExecutor: ShizukuExecutor = ShizukuExecutor()
) {
    suspend fun executeIntent(
        intent: ParsedIntent,
        confirmed: Boolean = false,
        dryRun: Boolean = false,
        confirmationGateEnabled: Boolean = true,
        confirmLockScreen: Boolean = false
    ): ExecutionResult {
        val steps = intent.steps
        if (!steps.isNullOrEmpty()) {
            return executeSteps(
                steps = steps,
                confirmed = confirmed,
                dryRun = dryRun,
                confirmationGateEnabled = confirmationGateEnabled,
                confirmLockScreen = confirmLockScreen
            )
        }
        return executeSingle(
            action = intent.action,
            args = intent.args,
            confirmed = confirmed,
            dryRun = dryRun,
            confirmationGateEnabled = confirmationGateEnabled,
            confirmLockScreen = confirmLockScreen
        )
    }

    private suspend fun executeSteps(
        steps: List<IntentStep>,
        confirmed: Boolean,
        dryRun: Boolean,
        confirmationGateEnabled: Boolean,
        confirmLockScreen: Boolean
    ): ExecutionResult {
        val results = mutableListOf<ExecutionResult>()
        for ((index, step) in steps.withIndex()) {
            val res = executeSingle(
                action = step.action,
                args = step.args,
                confirmed = confirmed,
                dryRun = dryRun,
                confirmationGateEnabled = confirmationGateEnabled,
                confirmLockScreen = confirmLockScreen
            )
            results.add(res)
            if (!res.success) {
                return ExecutionResult(
                    success = false,
                    message = res.message,
                    blocked = res.blocked,
                    data = mapOf("stepIndex" to index, "failedAction" to step.action)
                )
            }
            if (step.action == SophiaActions.OPEN_APP && index < steps.lastIndex && !dryRun) {
                delay(900L)
            }
        }
        return ExecutionResult(
            success = true,
            message = results.lastOrNull()?.message ?: "Done."
        )
    }

    suspend fun executeSingle(
        action: String,
        args: Map<String, Any?>,
        confirmed: Boolean = false,
        dryRun: Boolean = false,
        confirmationGateEnabled: Boolean = true,
        confirmLockScreen: Boolean = false
    ): ExecutionResult {
        val effectiveArgs = enrichArgs(action, args)

        val safetyFailure = safetyManager.validateBeforeExecution(
            action = action,
            args = effectiveArgs,
            confirmed = confirmed,
            dryRun = dryRun,
            confirmationGateEnabled = confirmationGateEnabled,
            confirmLockScreen = confirmLockScreen
        )
        if (safetyFailure != null) {
            return ExecutionResult(success = false, message = safetyFailure, blocked = true)
        }

        if (dryRun) {
            val msg = "[DRY RUN] Would execute '$action' with $effectiveArgs"
            safetyManager.writeAuditLog(action, effectiveArgs, success = true, confirmed = confirmed, message = msg)
            return ExecutionResult(success = true, message = msg, data = effectiveArgs)
        }

        val result = dispatchTier(action, effectiveArgs)
        safetyManager.writeAuditLog(action, effectiveArgs, result.success, confirmed, result.message)
        return result
    }

    private fun enrichArgs(action: String, args: Map<String, Any?>): Map<String, Any?> {
        if (action == SophiaActions.FORCE_STOP_APP) {
            val rawTarget = (args["target"] ?: "").toString()
            val resolved = AppAliasRegistry.resolvePackage(context, rawTarget)
                ?: AppAliasRegistry.getPrimaryAliasPackage(rawTarget)
                ?: rawTarget
            return args + ("resolved_package" to resolved)
        }
        return args
    }

    private suspend fun dispatchTier(action: String, args: Map<String, Any?>): ExecutionResult {
        return when (action) {
            // Tier 1: Android Intents & Hardware APIs
            SophiaActions.OPEN_APP -> openApp((args["target"] ?: args["path_or_name"] ?: "").toString())
            SophiaActions.OPEN_URL -> openUrl((args["url"] ?: "").toString())
            SophiaActions.SEARCH_WEB -> searchWeb((args["query"] ?: "").toString())
            SophiaActions.DIAL -> dial((args["number"] ?: "").toString())
            SophiaActions.SEND_SMS -> sendSms((args["number"] ?: "").toString(), (args["text"] ?: "").toString())
            SophiaActions.SET_ALARM -> setAlarm(
                hour = (args["hour"] as? Number)?.toInt() ?: 7,
                minute = (args["minute"] as? Number)?.toInt() ?: 0,
                label = (args["label"] ?: "Sophia Alarm").toString()
            )
            SophiaActions.SET_TIMER -> setTimer(
                seconds = (args["seconds"] as? Number)?.toInt() ?: 60,
                label = (args["label"] ?: "Sophia Timer").toString()
            )
            SophiaActions.FLASHLIGHT -> setFlashlight((args["state"] ?: "on").toString().equals("on", ignoreCase = true))
            SophiaActions.VOLUME -> adjustVolume(
                mode = (args["mode"] ?: "up").toString(),
                percent = (args["percent"] as? Number)?.toInt()
            )
            SophiaActions.MEDIA_CONTROL -> controlMedia((args["command"] ?: "toggle").toString())
            SophiaActions.OPEN_SETTINGS -> openSettingsPanel((args["panel"] ?: "general").toString())

            // Tier 2: AccessibilityService & Device Admin
            SophiaActions.TAP_TEXT -> withAccessibility { it.tapText((args["text"] ?: "").toString()) }
            SophiaActions.OPEN_CHAT -> withAccessibility { it.openChat((args["contact"] ?: args["text"] ?: "").toString()) }
            SophiaActions.WAIT_AND_TAP -> withAccessibility {
                val timeout = (args["timeout_ms"] as? Number)?.toLong() ?: 5000L
                it.waitAndTap((args["text"] ?: "").toString(), timeout)
            }
            SophiaActions.TYPE_TEXT -> withAccessibility { it.typeText((args["text"] ?: "").toString()) }
            SophiaActions.SWIPE -> withAccessibility {
                val dir = (args["direction"] ?: "up").toString()
                val dur = (args["duration_ms"] as? Number)?.toLong() ?: 300L
                it.swipe(dir, dur)
            }
            SophiaActions.SCROLL -> withAccessibility { it.scroll((args["direction"] ?: "down").toString()) }
            SophiaActions.GLOBAL_ACTION -> withAccessibility { it.performGlobal((args["type"] ?: "BACK").toString()) }
            SophiaActions.OPEN_NOTIFICATIONS -> withAccessibility { it.performGlobal("NOTIFICATIONS") }
            SophiaActions.SCREENSHOT -> withAccessibility { it.takeScreenshotAndSave() }
            SophiaActions.LOCK_SCREEN -> lockScreen()

            // Tier 3: Shizuku (Non-root ADB shell)
            SophiaActions.FORCE_STOP_APP -> {
                val pkg = (args["resolved_package"] ?: args["target"] ?: "").toString()
                shizukuExecutor.forceStopApp(pkg)
            }
            SophiaActions.SHELL_COMMAND -> {
                shizukuExecutor.shellCommand((args["command"] ?: "").toString())
            }

            else -> ExecutionResult(false, "Action '$action' is not executable directly.")
        }
    }

    private suspend fun withAccessibility(block: suspend (SophiaAccessibilityService) -> ExecutionResult): ExecutionResult {
        val service = SophiaAccessibilityService.instance
            ?: return ExecutionResult(
                success = false,
                message = "Accessibility Service is not enabled. Please enable Sophia Screen Automation in Settings."
            )
        return block(service)
    }

    private suspend fun openApp(target: String): ExecutionResult {
        val pkg = AppAliasRegistry.resolvePackage(context, target)
        if (pkg == null) {
            // Smart fallback: if user says "open reels" while inside an app, try tapping that tab/button on screen
            val a11y = SophiaAccessibilityService.instance
            if (a11y != null) {
                val tapResult = a11y.tapText(target)
                if (tapResult.success) {
                    return tapResult
                }
            }
            return ExecutionResult(false, "Could not find an installed app or on-screen button matching '$target'.")
        }
        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: return ExecutionResult(false, "App '$pkg' has no launchable activity.")
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        return ExecutionResult(true, "Opened $target ($pkg).", data = mapOf("package" to pkg))
    }

    private fun controlMedia(command: String): ExecutionResult {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val keyCode = when (command.trim().lowercase()) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return ExecutionResult(true, "Media command '$command' sent.")
    }

    private fun openSettingsPanel(panel: String): ExecutionResult {
        val action = when (panel.trim().lowercase()) {
            "wifi", "wi-fi", "internet" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth", "bt" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display", "brightness", "screen" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "audio", "volume" -> Settings.ACTION_SOUND_SETTINGS
            "battery", "power" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "location", "gps" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "apps", "applications" -> Settings.ACTION_APPLICATION_SETTINGS
            "network", "mobile data" -> Settings.ACTION_WIRELESS_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        return try {
            context.startActivity(intent)
            ExecutionResult(true, "Opened $panel settings.")
        } catch (t: Throwable) {
            ExecutionResult(false, "Failed to open $panel settings: ${t.message}")
        }
    }

    private fun openUrl(rawUrl: String): ExecutionResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ExecutionResult(false, "No URL provided.")
        val normalized = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return ExecutionResult(true, "Opened $normalized.")
    }

    private fun searchWeb(query: String): ExecutionResult {
        if (query.isBlank()) return ExecutionResult(false, "No search query provided.")
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
        return openUrl("https://www.google.com/search?q=$encoded")
    }

    private fun dial(numberOrName: String): ExecutionResult {
        val cleaned = numberOrName.trim()
        if (cleaned.isEmpty()) return ExecutionResult(false, "No phone number or contact name provided.")

        val isPhoneNumber = Regex("^[+\\d\\s()-]+$").matches(cleaned) && cleaned.any { it.isDigit() }
        val resolvedNumber = if (isPhoneNumber) {
            cleaned
        } else {
            val hasPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CONTACTS
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasPerm) {
                return ExecutionResult(
                    false,
                    "Contacts permission is required to call '$cleaned'. Please grant Contacts in the Setup tab."
                )
            }
            lookupContactNumber(cleaned)
                ?: return ExecutionResult(false, "Could not find a contact named '$cleaned'.")
        }

        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$resolvedNumber")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return ExecutionResult(true, "Opened dialer for $cleaned ($resolvedNumber).")
    }

    private fun lookupContactNumber(nameQuery: String): String? {
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val selectionArgs = arrayOf("%$nameQuery%")
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                if (idx >= 0) return cursor.getString(idx)?.trim()
            }
        }
        return null
    }

    private fun sendSms(number: String, text: String): ExecutionResult {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${number.trim()}")).apply {
            putExtra("sms_body", text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return ExecutionResult(true, "Opened SMS composer for ${number.ifBlank { "recipient" }}.")
    }

    private fun setAlarm(hour: Int, minute: Int, label: String): ExecutionResult {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ExecutionResult(true, "Setting alarm for $hour:${minute.toString().padStart(2, '0')}.")
        } catch (t: Throwable) {
            ExecutionResult(false, "Could not set alarm: ${t.message}")
        }
    }

    private fun setTimer(seconds: Int, label: String): ExecutionResult {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceAtLeast(1))
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            ExecutionResult(true, "Setting timer for $seconds seconds.")
        } catch (t: Throwable) {
            ExecutionResult(false, "Could not set timer: ${t.message}")
        }
    }

    private fun setFlashlight(on: Boolean): ExecutionResult {
        return try {
            val camManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = camManager.cameraIdList.firstOrNull { id ->
                camManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return ExecutionResult(false, "No camera flash found on this device.")
            camManager.setTorchMode(cameraId, on)
            ExecutionResult(true, if (on) "Flashlight turned on." else "Flashlight turned off.")
        } catch (t: Throwable) {
            ExecutionResult(false, "Flashlight error: ${t.message}")
        }
    }

    private fun adjustVolume(mode: String, percent: Int?): ExecutionResult {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return when (mode.lowercase()) {
            "up" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                ExecutionResult(true, "Volume increased.")
            }
            "down" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                ExecutionResult(true, "Volume decreased.")
            }
            "mute" -> {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                ExecutionResult(true, "Volume muted.")
            }
            "set" -> {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val target = (((percent ?: 50).coerceIn(0, 100) / 100f) * max).toInt()
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
                ExecutionResult(true, "Volume set to ${percent ?: 50}%.")
            }
            else -> ExecutionResult(false, "Unknown volume mode '$mode'.")
        }
    }

    private fun lockScreen(): ExecutionResult {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = ComponentName(context, SophiaDeviceAdminReceiver::class.java)
        return if (dpm.isAdminActive(admin)) {
            dpm.lockNow()
            ExecutionResult(true, "Phone locked.")
        } else {
            ExecutionResult(
                success = false,
                message = "Device Admin is not enabled for Sophia. Enable it in Settings to lock the screen."
            )
        }
    }
}
