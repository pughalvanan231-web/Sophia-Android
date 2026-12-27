package com.sophia.assistant.automation

import android.content.pm.PackageManager
import com.sophia.assistant.model.ExecutionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess

class ShizukuExecutor {

    companion object {
        const val SHIZUKU_REQUEST_CODE = 10042
    }

    fun isRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    fun hasPermission(): Boolean {
        if (!isRunning()) return false
        return try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun requestPermissionIfAvailable() {
        if (isRunning() && !hasPermission()) {
            try {
                Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
            } catch (_: Throwable) {
            }
        }
    }

    suspend fun forceStopApp(packageName: String): ExecutionResult =
        shellCommand("am force-stop $packageName")

    suspend fun inputTap(x: Int, y: Int): ExecutionResult =
        shellCommand("input tap $x $y")

    suspend fun inputText(text: String): ExecutionResult {
        val escaped = text.replace(" ", "%s").replace("\"", "\\\"")
        return shellCommand("input text \"$escaped\"")
    }

    suspend fun shellCommand(command: String): ExecutionResult = withContext(Dispatchers.IO) {
        if (!isRunning()) {
            return@withContext ExecutionResult(
                success = false,
                message = "Shizuku is not running. Start Shizuku via Wireless Debugging or ADB to run '$command'."
            )
        }
        if (!hasPermission()) {
            requestPermissionIfAvailable()
            return@withContext ExecutionResult(
                success = false,
                message = "Shizuku permission not granted. Please allow Sophia in Shizuku."
            )
        }

        try {
            val newProcessMethod = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            ).apply { isAccessible = true }

            val process = newProcessMethod.invoke(
                null,
                arrayOf("sh", "-c", command),
                null,
                null
            ) as ShizukuRemoteProcess

            val stdout = process.inputStream.bufferedReader().readText().trim()
            val stderr = process.errorStream.bufferedReader().readText().trim()
            val exitCode = process.waitFor()

            if (exitCode == 0) {
                ExecutionResult(
                    success = true,
                    message = stdout.ifBlank { "Executed: $command" },
                    data = mapOf("stdout" to stdout, "exitCode" to exitCode)
                )
            } else {
                ExecutionResult(
                    success = false,
                    message = stderr.ifBlank { "Command failed with exit code $exitCode" },
                    data = mapOf("stderr" to stderr, "exitCode" to exitCode)
                )
            }
        } catch (t: Throwable) {
            ExecutionResult(
                success = false,
                message = "Shizuku execution error: ${t.message}"
            )
        }
    }
}
