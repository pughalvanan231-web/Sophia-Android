package com.sophia.assistant.storage

import com.sophia.assistant.model.ParsedIntent
import com.sophia.assistant.model.TaskHistoryItem
import com.sophia.assistant.voice.ChatLogEntry
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportExporterTest {

    @Test
    fun `buildReportText includes chat history and failed command details`() {
        val chat = listOf(
            ChatLogEntry(id = 1L, isUser = true, text = "open snake game", timestampMs = 1_700_000_000_000L),
            ChatLogEntry(id = 2L, isUser = false, text = "Could not find app", timestampMs = 1_700_000_001_000L)
        )
        val tasks = listOf(
            TaskHistoryItem(
                rawCommand = "open snake game",
                intent = ParsedIntent(action = "open_app", args = mapOf("app" to "snake game")),
                success = false,
                message = "Package not found",
                timestampMs = 1_700_000_001_000L
            )
        )

        val report = ReportExporter.buildReportText(
            appVersion = "1.0.1",
            deviceModel = "Xiaomi Redmi",
            androidVersion = "14 (SDK 34)",
            providerName = "Groq",
            modelOverride = "",
            dryRun = false,
            permissionsSummary = mapOf("accessibilityEnabled" to true, "shizukuRunning" to false),
            chatLog = chat,
            taskHistory = tasks,
            generatedAtMs = 1_700_000_002_000L
        )

        assertTrue(report.contains("App Version: v1.0.1"))
        assertTrue(report.contains("USER: open snake game"))
        assertTrue(report.contains("SOPHIA: Could not find app"))
        assertTrue(report.contains("[FAIL] \"open snake game\""))
        assertTrue(report.contains("action=open_app"))
        assertTrue(report.contains("result=Package not found"))
        assertTrue(report.contains("accessibilityEnabled: true"))
    }
}
