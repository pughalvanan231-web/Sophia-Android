package com.sophia.assistant.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.sophia.assistant.model.ActiveScreenContext
import com.sophia.assistant.model.ExecutionResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

class SophiaAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: SophiaAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _activeScreen = MutableStateFlow(ActiveScreenContext())
        val activeScreen: StateFlow<ActiveScreenContext> = _activeScreen.asStateFlow()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        val title = event.text?.firstOrNull()?.toString().orEmpty()
        if (pkg.isNotBlank()) {
            _activeScreen.value = ActiveScreenContext(
                packageName = pkg,
                windowTitle = title.ifBlank { _activeScreen.value.windowTitle },
                screenSummary = extractScreenSummary()
            )
        }
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        _isConnected.value = false
    }

    fun getActiveAppInfo(): ActiveScreenContext {
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString() ?: _activeScreen.value.packageName
        return ActiveScreenContext(
            packageName = pkg,
            windowTitle = _activeScreen.value.windowTitle,
            screenSummary = extractScreenSummary()
        )
    }

    private fun extractScreenSummary(maxItems: Int = 12): String {
        val root = rootInActiveWindow ?: return ""
        val labels = mutableListOf<String>()
        collectTextNodes(root, labels, maxItems)
        return labels.joinToString(" | ")
    }

    private fun collectTextNodes(node: AccessibilityNodeInfo?, out: MutableList<String>, maxItems: Int) {
        if (node == null || out.size >= maxItems) return
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val label = text.ifBlank { desc }
        if (label.isNotBlank() && label !in out) {
            out.add(label.take(40))
        }
        for (i in 0 until node.childCount) {
            collectTextNodes(node.getChild(i), out, maxItems)
            if (out.size >= maxItems) break
        }
    }

    suspend fun tapText(targetText: String): ExecutionResult {
        val root = rootInActiveWindow
            ?: return ExecutionResult(false, "Cannot access active window. Is Accessibility enabled?")

        val needle = targetText.trim()
        if (needle.isEmpty()) return ExecutionResult(false, "No tap target specified.")

        val node = findNodeByText(root, needle)
            ?: return ExecutionResult(false, "Could not find '$targetText' on screen.")

        // Try direct ACTION_CLICK on node or clickable ancestor
        var clickable: AccessibilityNodeInfo? = node
        while (clickable != null && !clickable.isClickable) {
            clickable = clickable.parent
        }
        if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return ExecutionResult(true, "Tapped '$targetText'.")
        }

        // Fallback: dispatch tap gesture at node center
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.isEmpty) {
            return ExecutionResult(false, "Found '$targetText' but its bounds are empty.")
        }
        val tapped = dispatchTapGesture(rect.exactCenterX(), rect.exactCenterY())
        return if (tapped) {
            ExecutionResult(true, "Tapped '$targetText' via gesture.")
        } else {
            ExecutionResult(false, "Failed to tap '$targetText'.")
        }
    }

    suspend fun waitAndTap(targetText: String, timeoutMs: Long = 5000L): ExecutionResult {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            val root = rootInActiveWindow
            if (root != null && findNodeByText(root, targetText.trim()) != null) {
                return tapText(targetText)
            }
            delay(250)
        }
        return ExecutionResult(false, "Timed out waiting for '$targetText'.")
    }

    fun typeText(text: String): ExecutionResult {
        val root = rootInActiveWindow
            ?: return ExecutionResult(false, "Cannot access active window to type text.")

        val targetNode = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditableNode(root)
            ?: return ExecutionResult(false, "No editable text field found on screen.")

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return ExecutionResult(true, "Typed text into active field.")
        }

        // Fallback: copy to clipboard and paste
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Sophia", text))
        val pasted = targetNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        return if (pasted) {
            ExecutionResult(true, "Pasted text into active field.")
        } else {
            ExecutionResult(false, "Failed to type or paste text into active field.")
        }
    }

    suspend fun swipe(direction: String, durationMs: Long = 300L): ExecutionResult {
        val metrics = resources.displayMetrics
        val w = metrics.widthPixels.toFloat()
        val h = metrics.heightPixels.toFloat()
        val cx = w / 2f
        val cy = h / 2f

        val (x1, y1, x2, y2) = when (direction.lowercase()) {
            "up" -> listOf(cx, h * 0.75f, cx, h * 0.25f)
            "down" -> listOf(cx, h * 0.25f, cx, h * 0.75f)
            "left" -> listOf(w * 0.80f, cy, w * 0.20f, cy)
            "right" -> listOf(w * 0.20f, cy, w * 0.80f, cy)
            else -> return ExecutionResult(false, "Unsupported swipe direction '$direction'.")
        }

        val ok = dispatchSwipeGesture(x1, y1, x2, y2, durationMs.coerceIn(100L, 1500L))
        return if (ok) {
            ExecutionResult(true, "Swiped $direction.")
        } else {
            ExecutionResult(false, "Swipe $direction failed.")
        }
    }

    suspend fun scroll(direction: String): ExecutionResult {
        val mapped = when (direction.lowercase()) {
            "down" -> "up"   // finger swipes up to scroll down
            "up" -> "down"   // finger swipes down to scroll up
            else -> direction
        }
        val res = swipe(mapped, 350L)
        return if (res.success) ExecutionResult(true, "Scrolled $direction.") else res
    }

    fun performGlobal(type: String): ExecutionResult {
        val actionId = when (type.uppercase()) {
            "BACK" -> GLOBAL_ACTION_BACK
            "HOME" -> GLOBAL_ACTION_HOME
            "RECENTS" -> GLOBAL_ACTION_RECENTS
            "NOTIFICATIONS" -> GLOBAL_ACTION_NOTIFICATIONS
            "QUICK_SETTINGS" -> GLOBAL_ACTION_QUICK_SETTINGS
            else -> return ExecutionResult(false, "Unknown global action '$type'.")
        }
        val ok = performGlobalAction(actionId)
        return if (ok) {
            ExecutionResult(true, "Performed $type.")
        } else {
            ExecutionResult(false, "Failed to perform $type.")
        }
    }

    suspend fun takeScreenshotAndSave(): ExecutionResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ExecutionResult(false, "Accessibility screenshots require Android 11 (API 30) or higher.")
        }

        return suspendCancellableCoroutine { cont ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        try {
                            val hwBitmap = Bitmap.wrapHardwareBuffer(
                                screenshot.hardwareBuffer,
                                screenshot.colorSpace
                            )
                            val softBitmap = hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                            screenshot.hardwareBuffer.close()
                            if (softBitmap == null) {
                                cont.resume(ExecutionResult(false, "Failed to decode screenshot bitmap."))
                                return
                            }
                            val savedUri = saveBitmapToPictures(softBitmap)
                            softBitmap.recycle()
                            if (savedUri != null) {
                                cont.resume(ExecutionResult(true, "Screenshot saved to Pictures/Sophia.", data = mapOf("uri" to savedUri)))
                            } else {
                                cont.resume(ExecutionResult(false, "Failed to save screenshot to Pictures/Sophia."))
                            }
                        } catch (t: Throwable) {
                            cont.resume(ExecutionResult(false, "Screenshot error: ${t.message}"))
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        cont.resume(ExecutionResult(false, "Screenshot failed with error code $errorCode."))
                    }
                }
            )
        }
    }

    private fun saveBitmapToPictures(bitmap: Bitmap): String? {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Sophia_$timestamp.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Sophia")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val resolver = contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        resolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        return uri.toString()
    }

    private fun findNodeByText(root: AccessibilityNodeInfo, needle: String): AccessibilityNodeInfo? {
        val lowerNeedle = needle.lowercase()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var partialCandidate: AccessibilityNodeInfo? = null

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val text = current.text?.toString()?.trim()?.lowercase().orEmpty()
            val desc = current.contentDescription?.toString()?.trim()?.lowercase().orEmpty()

            if (text == lowerNeedle || desc == lowerNeedle) {
                return current
            }
            if (partialCandidate == null && (text.contains(lowerNeedle) || desc.contains(lowerNeedle))) {
                partialCandidate = current
            }
            for (i in 0 until current.childCount) {
                current.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return partialCandidate
    }

    private fun findFirstEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (current.isEditable) return current
            for (i in 0 until current.childCount) {
                current.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private suspend fun dispatchTapGesture(x: Float, y: Float): Boolean =
        dispatchSwipeGesture(x, y, x, y, 60L)

    private suspend fun dispatchSwipeGesture(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long
    ): Boolean = suspendCancellableCoroutine { cont ->
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()

        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            },
            null
        )
        if (!dispatched && cont.isActive) {
            cont.resume(false)
        }
    }
}
