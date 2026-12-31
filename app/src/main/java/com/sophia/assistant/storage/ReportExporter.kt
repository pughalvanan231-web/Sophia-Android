package com.sophia.assistant.storage

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.sophia.assistant.model.TaskHistoryItem
import com.sophia.assistant.voice.ChatLogEntry
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ReportExporter {

    fun buildReportText(
        appVersion: String,
        deviceModel: String,
        androidVersion: String,
        providerName: String,
        modelOverride: String,
        llmKeyConfigured: Boolean = false,
        lastLlmStatus: String = "",
        dryRun: Boolean,
        permissionsSummary: Map<String, Boolean>,
        chatLog: List<ChatLogEntry>,
        taskHistory: List<TaskHistoryItem>,
        generatedAtMs: Long = System.currentTimeMillis()
    ): String {
        val fullDateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US)
        val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

        return buildString {
            appendLine("=== Sophia Android Development Report ===")
            appendLine("Generated: ${fullDateFmt.format(Date(generatedAtMs))}")
            appendLine("App Version: v$appVersion")
            appendLine("Device: $deviceModel (Android $androidVersion)")
            appendLine("LLM Provider: $providerName" + if (modelOverride.isNotBlank()) " ($modelOverride)" else "")
            appendLine("LLM Key Configured: $llmKeyConfigured")
            if (lastLlmStatus.isNotBlank()) {
                appendLine("Last LLM Status: $lastLlmStatus")
            }
            appendLine("Dry Run Mode: $dryRun")
            appendLine()

            appendLine("--- Permissions & Services ---")
            if (permissionsSummary.isEmpty()) {
                appendLine("(none)")
            } else {
                permissionsSummary.forEach { (key, granted) ->
                    appendLine("$key: $granted")
                }
            }
            appendLine()

            appendLine("--- Chat History (${chatLog.size}) ---")
            if (chatLog.isEmpty()) {
                appendLine("(no chat messages recorded)")
            } else {
                chatLog.forEach { entry ->
                    val who = if (entry.isUser) "USER" else "SOPHIA"
                    val ts = timeFmt.format(Date(entry.timestampMs))
                    appendLine("[$ts] $who: ${entry.text}")
                }
            }
            appendLine()

            appendLine("--- Command Execution History (${taskHistory.size}) ---")
            if (taskHistory.isEmpty()) {
                appendLine("(no commands executed)")
            } else {
                taskHistory.forEachIndexed { idx, item ->
                    val ts = timeFmt.format(Date(item.timestampMs))
                    val status = if (item.success) "OK" else "FAIL"
                    appendLine("${idx + 1}. [$ts] [$status] \"${item.rawCommand}\"")
                    appendLine("   action=${item.intent.action}, args=${item.intent.args}, steps=${item.intent.steps?.size ?: 0}")
                    appendLine("   result=${item.message}")
                }
            }
        }
    }

    fun saveReportToDownloads(
        context: Context,
        reportText: String,
        nowMs: Long = System.currentTimeMillis()
    ): Result<String> = runCatching {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(nowMs))
        val fileName = "sophia-report-$stamp.txt"
        val bytes = reportText.toByteArray(Charsets.UTF_8)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed to create file in Downloads")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                } ?: error("Failed to open output stream for $uri")
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
            "Downloads/$fileName"
        } else {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: context.filesDir
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, fileName)
            file.writeBytes(bytes)
            file.absolutePath
        }
    }
}
