package com.sophia.assistant.safety

import com.sophia.assistant.model.SophiaActions
import org.json.JSONObject
import java.io.File
import java.time.Instant

class SafetyManager(
    private val logFile: File? = null
) {
    companion object {
        val BLOCKED_STOP_PACKAGES: Set<String> = setOf(
            "com.android.systemui",
            "android",
            "com.android.phone",
            "com.android.settings"
        )

        private val DANGEROUS_SHELL_PATTERNS: List<Regex> = listOf(
            Regex("\\brm\\s+-rf\\b", RegexOption.IGNORE_CASE),
            Regex("\\bmkfs\\b", RegexOption.IGNORE_CASE),
            Regex("\\bdd\\s+if=", RegexOption.IGNORE_CASE),
            Regex("\\breboot\\b", RegexOption.IGNORE_CASE),
            Regex("\\bshutdown\\b", RegexOption.IGNORE_CASE),
            Regex("\\bsu\\b", RegexOption.IGNORE_CASE),
            Regex("\\bpm\\s+uninstall\\b", RegexOption.IGNORE_CASE),
            Regex("\\bam\\s+kill-all\\b", RegexOption.IGNORE_CASE)
        )
    }

    fun checkBlocklist(action: String, args: Map<String, Any?>): String? {
        if (action == SophiaActions.FORCE_STOP_APP) {
            val rawTarget = (args["resolved_package"] ?: args["target"] ?: "").toString().trim().lowercase()
            if (rawTarget in BLOCKED_STOP_PACKAGES) {
                return "Refused to force-stop '$rawTarget': it is a protected Android system package on the safety blocklist."
            }
        }

        if (action == SophiaActions.SHELL_COMMAND) {
            val cmd = (args["command"] ?: "").toString().trim()
            if (cmd.isEmpty()) {
                return "Refused empty shell command."
            }
            for (pattern in DANGEROUS_SHELL_PATTERNS) {
                if (pattern.containsMatchIn(cmd)) {
                    return "Refused shell command '$cmd': matches safety blocklist policy."
                }
            }
            for (pkg in BLOCKED_STOP_PACKAGES) {
                if (cmd.lowercase().contains(pkg)) {
                    return "Refused shell command targeting protected system package '$pkg'."
                }
            }
        }

        return null
    }

    fun requiresConfirmation(
        action: String,
        confirmationGateEnabled: Boolean = true,
        confirmLockScreen: Boolean = false
    ): Boolean {
        if (!confirmationGateEnabled) return false
        if (action == SophiaActions.LOCK_SCREEN && confirmLockScreen) return true
        return action in SophiaActions.DESTRUCTIVE
    }

    fun validateBeforeExecution(
        action: String,
        args: Map<String, Any?>,
        confirmed: Boolean,
        dryRun: Boolean = false,
        confirmationGateEnabled: Boolean = true,
        confirmLockScreen: Boolean = false
    ): String? {
        val blockReason = checkBlocklist(action, args)
        if (blockReason != null) {
            writeAuditLog(action, args, success = false, confirmed = confirmed, message = blockReason)
            return blockReason
        }

        if (!dryRun && !confirmed && requiresConfirmation(action, confirmationGateEnabled, confirmLockScreen)) {
            val refusal = "Refused '$action' without explicit user confirmation."
            writeAuditLog(action, args, success = false, confirmed = false, message = refusal)
            return refusal
        }

        return null
    }

    fun writeAuditLog(
        action: String,
        args: Map<String, Any?>,
        success: Boolean,
        confirmed: Boolean,
        message: String
    ) {
        val file = logFile ?: return
        try {
            file.parentFile?.mkdirs()
            val entry = JSONObject().apply {
                put("timestamp", Instant.now().toString())
                put("action", action)
                put("args", JSONObject(args))
                put("success", success)
                put("confirmed", confirmed)
                put("message", message)
            }
            file.appendText(entry.toString() + "\n", Charsets.UTF_8)
        } catch (_: Throwable) {
            // Never crash assistant execution on audit logging failure
        }
    }
}
