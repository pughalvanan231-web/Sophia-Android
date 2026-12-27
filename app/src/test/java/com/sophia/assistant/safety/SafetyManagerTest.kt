package com.sophia.assistant.safety

import com.sophia.assistant.model.SophiaActions
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SafetyManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `blocklist refuses force-stop on protected system packages`() {
        val logFile = tempFolder.newFile("actions.log")
        val safety = SafetyManager(logFile)

        val reason = safety.validateBeforeExecution(
            action = SophiaActions.FORCE_STOP_APP,
            args = mapOf("target" to "com.android.systemui"),
            confirmed = true
        )
        assertNotNull(reason)
        assertTrue(reason!!.contains("safety blocklist"))
        assertTrue(logFile.readText().contains("com.android.systemui"))
    }

    @Test
    fun `blocklist refuses dangerous shell commands`() {
        val safety = SafetyManager()
        val reason = safety.checkBlocklist(
            action = SophiaActions.SHELL_COMMAND,
            args = mapOf("command" to "rm -rf /sdcard")
        )
        assertNotNull(reason)
    }

    @Test
    fun `confirmation gate blocks destructive action when unconfirmed unless dryRun`() {
        val safety = SafetyManager()
        val unconfirmed = safety.validateBeforeExecution(
            action = SophiaActions.FORCE_STOP_APP,
            args = mapOf("target" to "com.android.chrome"),
            confirmed = false,
            dryRun = false
        )
        assertNotNull(unconfirmed)

        val confirmed = safety.validateBeforeExecution(
            action = SophiaActions.FORCE_STOP_APP,
            args = mapOf("target" to "com.android.chrome"),
            confirmed = true,
            dryRun = false
        )
        assertNull(confirmed)

        val dryRun = safety.validateBeforeExecution(
            action = SophiaActions.FORCE_STOP_APP,
            args = mapOf("target" to "com.android.chrome"),
            confirmed = false,
            dryRun = true
        )
        assertNull(dryRun)
    }
}
