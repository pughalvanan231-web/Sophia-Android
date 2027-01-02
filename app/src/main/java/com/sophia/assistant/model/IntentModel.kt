package com.sophia.assistant.model

object SophiaActions {
    const val OPEN_APP = "open_app"
    const val OPEN_URL = "open_url"
    const val SEARCH_WEB = "search_web"
    const val TAP_TEXT = "tap_text"
    const val OPEN_CHAT = "open_chat"
    const val TYPE_TEXT = "type_text"
    const val PRESS_KEY = "press_key"
    const val SWIPE = "swipe"
    const val SCROLL = "scroll"
    const val GLOBAL_ACTION = "global_action"
    const val WAIT_AND_TAP = "wait_and_tap"
    const val SCREENSHOT = "screenshot"
    const val OPEN_NOTIFICATIONS = "open_notifications"
    const val LOCK_SCREEN = "lock_screen"
    const val SET_ALARM = "set_alarm"
    const val SET_TIMER = "set_timer"
    const val DIAL = "dial"
    const val SEND_SMS = "send_sms"
    const val FLASHLIGHT = "flashlight"
    const val VOLUME = "volume"
    const val MEDIA_CONTROL = "media_control"
    const val OPEN_SETTINGS = "open_settings"
    const val ANSWER_QUESTION = "answer_question"
    const val GENERATE_AND_TYPE = "generate_and_type"
    const val FORCE_STOP_APP = "force_stop_app"
    const val SHELL_COMMAND = "shell_command"
    const val ASK_CLARIFICATION = "ask_clarification"
    const val UNKNOWN = "unknown"

    val ALLOWED: Set<String> = setOf(
        OPEN_APP, OPEN_URL, SEARCH_WEB, TAP_TEXT, OPEN_CHAT, TYPE_TEXT, PRESS_KEY,
        SWIPE, SCROLL, GLOBAL_ACTION, WAIT_AND_TAP, SCREENSHOT,
        OPEN_NOTIFICATIONS, LOCK_SCREEN, SET_ALARM, SET_TIMER, DIAL,
        SEND_SMS, FLASHLIGHT, VOLUME, MEDIA_CONTROL, OPEN_SETTINGS, ANSWER_QUESTION, GENERATE_AND_TYPE,
        FORCE_STOP_APP, SHELL_COMMAND, ASK_CLARIFICATION, UNKNOWN
    )

    val DESTRUCTIVE: Set<String> = setOf(
        FORCE_STOP_APP, SHELL_COMMAND, SEND_SMS, DIAL
    )

    val READ_ONLY: Set<String> = setOf(
        SCREENSHOT, OPEN_NOTIFICATIONS, ANSWER_QUESTION, ASK_CLARIFICATION, UNKNOWN
    )
}

data class IntentStep(
    val action: String,
    val args: Map<String, Any?> = emptyMap()
)

data class ParsedIntent(
    val action: String,
    val args: Map<String, Any?> = emptyMap(),
    val steps: List<IntentStep>? = null,
    val needsConfirmation: Boolean = false,
    val reply: String = ""
)

data class ActiveScreenContext(
    val packageName: String = "",
    val windowTitle: String = "",
    val screenSummary: String = ""
)

data class TaskHistoryItem(
    val rawCommand: String,
    val intent: ParsedIntent,
    val success: Boolean,
    val message: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class IntentContext(
    val activeScreen: ActiveScreenContext = ActiveScreenContext(),
    val recentTasks: List<TaskHistoryItem> = emptyList()
)

data class ExecutionResult(
    val success: Boolean,
    val message: String,
    val blocked: Boolean = false,
    val data: Map<String, Any?> = emptyMap()
)

enum class LlmProvider(
    val id: String,
    val displayName: String,
    val endpoint: String,
    val defaultModel: String
) {
    GROQ(
        id = "groq",
        displayName = "Groq",
        endpoint = "https://api.groq.com/openai/v1/chat/completions",
        defaultModel = "llama-3.3-70b-versatile"
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter",
        endpoint = "https://openrouter.ai/api/v1/chat/completions",
        defaultModel = "meta-llama/llama-3.3-70b-instruct:free"
    );

    companion object {
        fun fromId(id: String?): LlmProvider =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: GROQ
    }
}
