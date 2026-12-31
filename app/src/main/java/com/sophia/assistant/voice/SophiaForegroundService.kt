package com.sophia.assistant.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.sophia.assistant.automation.ActionExecutor
import com.sophia.assistant.automation.ShizukuExecutor
import com.sophia.assistant.automation.SophiaAccessibilityService
import com.sophia.assistant.model.ActiveScreenContext
import com.sophia.assistant.model.IntentContext
import com.sophia.assistant.model.ParsedIntent
import com.sophia.assistant.model.SophiaActions
import com.sophia.assistant.model.TaskHistoryItem
import com.sophia.assistant.nlu.IntentParser
import com.sophia.assistant.nlu.LlmClient
import com.sophia.assistant.safety.SafetyManager
import com.sophia.assistant.storage.SettingsRepository
import com.sophia.assistant.ui.MainActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

data class ChatLogEntry(
    val id: Long = System.nanoTime(),
    val isUser: Boolean,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class PendingConfirmation(
    val rawCommand: String,
    val intent: ParsedIntent
)

object SophiaServiceBridge {
    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    private val _isMicActive = MutableStateFlow(false)
    val isMicActive: StateFlow<Boolean> = _isMicActive.asStateFlow()

    private val _assistantState = MutableStateFlow(AssistantState.IDLE)
    val assistantState: StateFlow<AssistantState> = _assistantState.asStateFlow()

    private val _chatLog = MutableStateFlow<List<ChatLogEntry>>(emptyList())
    val chatLog: StateFlow<List<ChatLogEntry>> = _chatLog.asStateFlow()

    private val _taskHistory = MutableStateFlow<List<TaskHistoryItem>>(emptyList())
    val taskHistory: StateFlow<List<TaskHistoryItem>> = _taskHistory.asStateFlow()

    private val _pendingConfirmation = MutableStateFlow<PendingConfirmation?>(null)
    val pendingConfirmation: StateFlow<PendingConfirmation?> = _pendingConfirmation.asStateFlow()

    private val _lastLlmStatus = MutableStateFlow("Not called yet")
    val lastLlmStatus: StateFlow<String> = _lastLlmStatus.asStateFlow()

    @Volatile
    internal var activeService: SophiaForegroundService? = null

    internal fun setRunning(running: Boolean) {
        _isServiceRunning.value = running
    }

    internal fun setMicActive(active: Boolean) {
        _isMicActive.value = active
    }

    internal fun setState(state: AssistantState) {
        _assistantState.value = state
    }

    internal fun appendLog(isUser: Boolean, text: String) {
        val updated = (_chatLog.value + ChatLogEntry(isUser = isUser, text = text)).takeLast(100)
        _chatLog.value = updated
    }

    internal fun appendTask(item: TaskHistoryItem) {
        _taskHistory.value = (_taskHistory.value + item).takeLast(50)
    }

    internal fun setPendingConfirmation(pending: PendingConfirmation?) {
        _pendingConfirmation.value = pending
    }

    internal fun setLlmStatus(status: String) {
        _lastLlmStatus.value = status
    }

    fun toggleMic() {
        activeService?.toggleMic()
    }

    fun submitTextCommand(command: String) {
        activeService?.processCommand(command, fromVoice = false)
    }

    fun resolveConfirmation(approved: Boolean) {
        activeService?.resolveConfirmation(approved)
    }
}

class SophiaForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "sophia_voice_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.sophia.assistant.action.START"
        const val ACTION_TOGGLE_MIC = "com.sophia.assistant.action.TOGGLE_MIC"
        const val ACTION_STOP = "com.sophia.assistant.action.STOP"

        private val EXIT_COMMANDS = setOf(
            "stop listening", "go to sleep", "exit sophia", "exit sofia", "goodbye"
        )
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var settingsRepo: SettingsRepository
    private lateinit var llmClient: LlmClient
    private lateinit var intentParser: IntentParser
    private lateinit var safetyManager: SafetyManager
    private lateinit var shizukuExecutor: ShizukuExecutor
    private lateinit var actionExecutor: ActionExecutor
    private lateinit var voicePipeline: VoicePipeline

    private var confirmationDeferred: CompletableDeferred<Boolean>? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        settingsRepo = SettingsRepository(this)
        llmClient = LlmClient(logger = { msg ->
            android.util.Log.d("SophiaLLM", msg)
            SophiaServiceBridge.setLlmStatus(msg)
        })
        intentParser = IntentParser(
            llmClient = llmClient,
            logger = { msg ->
                android.util.Log.d("SophiaNLU", msg)
                SophiaServiceBridge.setLlmStatus(msg)
            }
        )
        safetyManager = SafetyManager(File(filesDir, "logs/actions.log"))
        shizukuExecutor = ShizukuExecutor()
        actionExecutor = ActionExecutor(this, safetyManager, shizukuExecutor)

        voicePipeline = VoicePipeline(
            context = this,
            onStateChange = { state -> SophiaServiceBridge.setState(state) },
            onUtterance = { raw -> processCommand(raw, fromVoice = true) },
            onError = { err -> SophiaServiceBridge.appendLog(isUser = false, text = err) }
        )

        SophiaServiceBridge.activeService = this
        SophiaServiceBridge.setRunning(true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopMicAndService()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_MIC -> {
                toggleMic()
                return START_STICKY
            }
            else -> {
                startForegroundWithType(buildNotification(micOn = false))
                return START_STICKY
            }
        }
    }

    private fun startForegroundWithType(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    fun toggleMic() {
        val next = !SophiaServiceBridge.isMicActive.value
        SophiaServiceBridge.setMicActive(next)
        if (next) {
            voicePipeline.startContinuousListening()
        } else {
            voicePipeline.stopListening()
        }
        updateNotification(next)
    }

    private fun stopMicAndService() {
        SophiaServiceBridge.setMicActive(false)
        SophiaServiceBridge.setState(AssistantState.IDLE)
        voicePipeline.stopListening()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    fun resolveConfirmation(approved: Boolean) {
        confirmationDeferred?.complete(approved)
        confirmationDeferred = null
        SophiaServiceBridge.setPendingConfirmation(null)
    }

    fun processCommand(rawText: String, fromVoice: Boolean) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return

        // If waiting on a confirmation prompt and user speaks yes/no
        confirmationDeferred?.let { deferred ->
            val lower = trimmed.lowercase()
            if (lower in setOf("yes", "confirm", "yeah", "ok", "okay", "do it", "proceed")) {
                SophiaServiceBridge.appendLog(isUser = true, text = trimmed)
                deferred.complete(true)
                confirmationDeferred = null
                SophiaServiceBridge.setPendingConfirmation(null)
                return
            } else if (lower in setOf("no", "cancel", "stop", "abort", "nevermind")) {
                SophiaServiceBridge.appendLog(isUser = true, text = trimmed)
                deferred.complete(false)
                confirmationDeferred = null
                SophiaServiceBridge.setPendingConfirmation(null)
                return
            }
        }

        if (fromVoice && settingsRepo.isWakeWordEnabled() && !voicePipeline.containsWakeWord(trimmed)) {
            if (SophiaServiceBridge.isMicActive.value) {
                voicePipeline.startContinuousListening()
            }
            return
        }

        SophiaServiceBridge.appendLog(isUser = true, text = trimmed)

        serviceScope.launch {
            val normalizedFull = intentParser.normalizeCommand(trimmed)
            if (fromVoice && normalizedFull in EXIT_COMMANDS) {
                SophiaServiceBridge.setMicActive(false)
                updateNotification(false)
                speakAndLog("Okay, going back to sleep.")
                return@launch
            }

            if (normalizedFull in setOf("what did you do", "task history")) {
                val history = SophiaServiceBridge.taskHistory.value
                val reply = if (history.isEmpty()) {
                    "I haven't executed any tasks yet."
                } else {
                    "Recently I ran: " + history.takeLast(5).joinToString(", ") { it.intent.action } + "."
                }
                speakAndLog(reply)
                return@launch
            }

            if (normalizedFull in setOf("repeat that", "do that again")) {
                val last = SophiaServiceBridge.taskHistory.value.lastOrNull()
                if (last == null) {
                    speakAndLog("There is no previous task to repeat.")
                } else {
                    val reply = executeSingleIntent(last.rawCommand, last.intent)
                    speakAndLog(reply)
                }
                return@launch
            }

            val subCommands = intentParser.splitCompoundCommands(trimmed)
            val replies = mutableListOf<String>()
            val llmConfig = settingsRepo.getLlmConfig()

            for ((idx, subRaw) in subCommands.withIndex()) {
                if (idx > 0) delay(700L)

                SophiaServiceBridge.setState(AssistantState.THINKING)
                val activeScreen = SophiaAccessibilityService.instance?.getActiveAppInfo()
                    ?: ActiveScreenContext()
                val context = IntentContext(
                    activeScreen = activeScreen,
                    recentTasks = SophiaServiceBridge.taskHistory.value.takeLast(3)
                )

                val intent = intentParser.parseIntent(
                    voiceText = subRaw,
                    llmConfig = llmConfig,
                    context = context
                )

                when (intent.action) {
                    SophiaActions.ANSWER_QUESTION -> {
                        var answer = intent.reply.trim()
                        if (answer.isEmpty()) {
                            val q = (intent.args["question"] ?: subRaw).toString()
                            answer = try {
                                llmClient.generateText(
                                    prompt = q,
                                    config = llmConfig,
                                    systemPrompt = "You are Sophia, a helpful and concise Android voice assistant. Answer in 1 to 3 clear sentences."
                                )
                            } catch (_: Throwable) {
                                "Sorry, I could not find an answer right now."
                            }
                        }
                        SophiaServiceBridge.appendTask(
                            TaskHistoryItem(subRaw, intent, success = true, message = answer)
                        )
                        replies.add(answer)
                    }

                    SophiaActions.ASK_CLARIFICATION,
                    SophiaActions.UNKNOWN -> {
                        replies.add(intent.reply.ifBlank { IntentParser.DEFAULT_UNKNOWN_REPLY })
                    }

                    SophiaActions.GENERATE_AND_TYPE -> {
                        val prompt = (intent.args["prompt"] ?: subRaw).toString()
                        val generated = try {
                            llmClient.generateText(prompt = prompt, config = llmConfig)
                        } catch (t: Throwable) {
                            replies.add("Could not generate text: ${t.message}")
                            continue
                        }
                        val typeIntent = ParsedIntent(
                            action = SophiaActions.TYPE_TEXT,
                            args = mapOf("text" to generated),
                            needsConfirmation = false,
                            reply = "I've written and typed that for you."
                        )
                        replies.add(executeSingleIntent(subRaw, typeIntent))
                    }

                    else -> {
                        replies.add(executeSingleIntent(subRaw, intent))
                    }
                }
            }

            val combined = replies.filter { it.isNotBlank() }.joinToString(" ")
            if (combined.isNotBlank()) {
                speakAndLog(combined)
            } else if (SophiaServiceBridge.isMicActive.value) {
                voicePipeline.startContinuousListening()
            }
        }
    }

    private suspend fun executeSingleIntent(rawCommand: String, intent: ParsedIntent): String {
        val confirmRequired = intent.needsConfirmation && settingsRepo.isConfirmationRequired()
        var confirmed = false

        if (confirmRequired) {
            val prompt = intent.reply.ifBlank { "Are you sure you want to run ${intent.action}?" }
            val deferred = CompletableDeferred<Boolean>()
            confirmationDeferred = deferred
            SophiaServiceBridge.setPendingConfirmation(PendingConfirmation(rawCommand, intent))
            voicePipeline.speak(prompt) {
                if (SophiaServiceBridge.isMicActive.value) {
                    voicePipeline.startContinuousListening()
                }
            }
            confirmed = deferred.await()
            if (!confirmed) {
                SophiaServiceBridge.appendTask(
                    TaskHistoryItem(rawCommand, intent, success = false, message = "Action cancelled.")
                )
                return "Action cancelled."
            }
        }

        SophiaServiceBridge.setState(AssistantState.EXECUTING)
        val result = actionExecutor.executeIntent(
            intent = intent,
            confirmed = confirmed,
            dryRun = settingsRepo.isDryRun(),
            confirmationGateEnabled = settingsRepo.isConfirmationRequired(),
            confirmLockScreen = settingsRepo.isConfirmLockScreen()
        )

        SophiaServiceBridge.appendTask(
            TaskHistoryItem(
                rawCommand = rawCommand,
                intent = intent,
                success = result.success,
                message = result.message
            )
        )

        return if (result.success) {
            if (settingsRepo.isDryRun()) result.message else intent.reply.ifBlank { result.message }
        } else {
            result.message
        }
    }

    private fun speakAndLog(text: String) {
        SophiaServiceBridge.appendLog(isUser = false, text = text)
        voicePipeline.speak(text)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Sophia Voice Assistant",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps Sophia listening in the background"
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(micOn: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(micOn))
    }

    private fun buildNotification(micOn: Boolean): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val toggleMicIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SophiaForegroundService::class.java).setAction(ACTION_TOGGLE_MIC),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, SophiaForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Sophia Assistant")
            .setContentText(if (micOn) "Microphone is ON — Listening" else "Standby — Tap Mic ON to listen")
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(
                0,
                if (micOn) "Mic OFF" else "Mic ON",
                toggleMicIntent
            )
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        updateNotification(SophiaServiceBridge.isMicActive.value)
    }

    override fun onDestroy() {
        super.onDestroy()
        confirmationDeferred?.cancel()
        voicePipeline.destroy()
        serviceScope.cancel()
        SophiaServiceBridge.activeService = null
        SophiaServiceBridge.setRunning(false)
        SophiaServiceBridge.setMicActive(false)
        SophiaServiceBridge.setState(AssistantState.IDLE)
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
