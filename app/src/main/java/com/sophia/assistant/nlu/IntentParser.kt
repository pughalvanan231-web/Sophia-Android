package com.sophia.assistant.nlu

import com.sophia.assistant.automation.AppAliasRegistry
import com.sophia.assistant.model.IntentContext
import com.sophia.assistant.model.IntentStep
import com.sophia.assistant.model.ParsedIntent
import com.sophia.assistant.model.SophiaActions
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

class IntentParser(
    private val llmClient: LlmClient? = null,
    private val logger: (String) -> Unit = {}
) {
    companion object {
        const val DEFAULT_UNKNOWN_REPLY =
            "Sorry, I didn't understand that command. Could you please rephrase it?"

        private val STOP_TARGETS = setOf(
            "", "a", "an", "the", "my", "please", "can", "you", "could", "would", "it", "this", "that"
        )

        private val INVALID_APP_SUFFIXES = listOf(
            "in the", "to my", "about my", "for my", "with my",
            "a", "an", "the", "my", "in", "to", "for", "with", "on", "about"
        )

        private val POLITE_PREFIX_REGEX = Regex("^(?:can you|could you|would you|please)\\s+")
        private val WAKE_WORD_REGEX = Regex("\\b(?:sofia|sophia)\\b")
        private val PUNCT_REGEX = Regex("[^\\w\\s./:~+-]")
        private val MULTI_SPACE_REGEX = Regex("\\s+")
        private val ARTICLE_AFTER_VERB_REGEX =
            Regex("\\b(open|close|launch|start|kill|exit|focus|tap|click)\\s+(?:a|an|the|my)\\b")

        private val STT_RIGHT_REGEX = Regex("\\bright\\b(?!\\s+click\\b)(?=\\s+\\S)")
        private val STT_RAT_REGEX = Regex("\\brat\\b(?=\\s+\\S)")
        private val STT_TIP_REGEX = Regex("\\btip\\b(?=\\s+\\S)")
        private val GREETING_TYPING_FILLER_REGEX =
            Regex("^a\\s+(hello|hi|hey|good morning|good afternoon|good evening|good night|thanks|thank you|ok|okay|yes|no|bye)$")

        val SYSTEM_PROMPT = """
            You are Sophia's Android voice-control intent parser.
            Convert the user's voice command (with optional Active Screen and Recent Tasks context) into a single strict JSON object.

            Option A (single action):
            {
              "action": "<action_name>",
              "args": { ... },
              "needs_confirmation": true/false,
              "reply": "natural language response to speak to the user"
            }

            Option B (multi-step composite command):
            {
              "steps": [
                {"action": "<action_name>", "args": { ... }},
                {"action": "<action_name>", "args": { ... }}
              ],
              "needs_confirmation": true/false,
              "reply": "natural language response to speak to the user"
            }

            Supported actions & arguments:
            - open_app(target)
            - open_url(url)
            - search_web(query)
            - tap_text(text)
            - open_chat(contact) [opens a chat/conversation by name, using search/scroll if not visible]
            - type_text(text)
            - press_key(key)
            - swipe(direction, duration_ms)
            - scroll(direction)
            - global_action(type: BACK|HOME|RECENTS|NOTIFICATIONS)
            - wait_and_tap(text, timeout_ms)
            - screenshot()
            - open_notifications()
            - lock_screen()
            - set_alarm(hour, minute, label)
            - set_timer(seconds, label)
            - dial(number)
            - send_sms(number, text)
            - flashlight(state: on|off)
            - volume(mode: up|down|mute|set, percent)
            - media_control(command: play|pause|next|previous|stop|toggle)
            - open_settings(panel: wifi|bluetooth|display|sound|battery|location|apps|general)
            - answer_question(question) [put concise spoken answer in "reply"]
            - generate_and_type(prompt) [for creative/letter/email/message writing]
            - force_stop_app(target)
            - shell_command(command)
            - ask_clarification(question)
            - unknown()

            Few-shot examples:
            User: "open whatsapp"
            Output: {"action": "open_app", "args": {"target": "com.whatsapp"}, "needs_confirmation": false, "reply": "Opening WhatsApp."}

            User: "whatsapp"
            Output: {"action": "open_app", "args": {"target": "whatsapp"}, "needs_confirmation": false, "reply": "Opening WhatsApp."}

            User: "create a new note"
            Output: {"action": "tap_text", "args": {"text": "New note"}, "needs_confirmation": false, "reply": "Creating a new note."}

            User: "go to pugal vaanam chat"
            Output: {"action": "open_chat", "args": {"contact": "pugal vaanam"}, "needs_confirmation": false, "reply": "Opening pugal vaanam chat."}

            User: "hello"
            Output: {"action": "answer_question", "args": {"question": "hello"}, "needs_confirmation": false, "reply": "Hello! How can I help you?"}

            User: "write a hello"
            Output: {"action": "type_text", "args": {"text": "hello"}, "needs_confirmation": false, "reply": "Typing hello."}

            User: "open chrome"
            Output: {"action": "open_app", "args": {"target": "com.android.chrome"}, "needs_confirmation": false, "reply": "Opening Chrome."}

            User: "google varanasi"
            Output: {"action": "open_url", "args": {"url": "https://www.google.com/search?q=varanasi"}, "needs_confirmation": false, "reply": "Searching Google for varanasi."}

            User: "tap on send"
            Output: {"action": "tap_text", "args": {"text": "Send"}, "needs_confirmation": false, "reply": "Tapping Send."}

            User: "type hello"
            Output: {"action": "type_text", "args": {"text": "hello"}, "needs_confirmation": false, "reply": "Typing hello."}

            User: "go back"
            Output: {"action": "global_action", "args": {"type": "BACK"}, "needs_confirmation": false, "reply": "Going back."}

            User: "open notifications"
            Output: {"action": "open_notifications", "args": {}, "needs_confirmation": false, "reply": "Opening notifications."}

            User: "lock the phone"
            Output: {"action": "lock_screen", "args": {}, "needs_confirmation": false, "reply": "Locking the phone."}

            User: "set alarm for 7 am"
            Output: {"action": "set_alarm", "args": {"hour": 7, "minute": 0, "label": "Sophia Alarm"}, "needs_confirmation": false, "reply": "Setting alarm for 7:00 AM."}

            User: "force stop chrome"
            Output: {"action": "force_stop_app", "args": {"target": "com.android.chrome"}, "needs_confirmation": true, "reply": "Are you sure you want to force stop Chrome?"}

            User: "call chandra mohan"
            Output: {"action": "dial", "args": {"number": "chandra mohan"}, "needs_confirmation": true, "reply": "Do you want me to call Chandra Mohan?"}

            User: "open reels in instagram"
            Output: {"steps": [{"action": "open_app", "args": {"target": "com.instagram.android"}}, {"action": "wait_and_tap", "args": {"text": "Reels", "timeout_ms": 5000}}], "needs_confirmation": false, "reply": "Opening Reels in Instagram."}

            User: "close chrome"
            Output: {"action": "force_stop_app", "args": {"target": "com.android.chrome"}, "needs_confirmation": true, "reply": "Are you sure you want to close Chrome?"}

            User: "what is java"
            Output: {"action": "answer_question", "args": {"question": "what is java"}, "needs_confirmation": false, "reply": "Java is a high-level, object-oriented programming language designed to run across platforms using the Java Virtual Machine."}

            User: "write a letter to maheshwari about my leave"
            Output: {"action": "generate_and_type", "args": {"prompt": "write a letter to maheshwari about my leave"}, "needs_confirmation": false, "reply": "Writing the letter for you now."}

            User: "open chrome and search google for java"
            Output: {"steps": [{"action": "open_app", "args": {"target": "com.android.chrome"}}, {"action": "open_url", "args": {"url": "https://www.google.com/search?q=java"}}], "needs_confirmation": false, "reply": "Opening Chrome and searching Google for java."}

            Rules:
            - Destructive actions (force_stop_app, shell_command, send_sms, dial) MUST have "needs_confirmation": true.
            - Read-only actions (screenshot, open_notifications, answer_question, ask_clarification) MUST have "needs_confirmation": false.
            - Output ONLY valid JSON. Do not include markdown fences or extra commentary.
        """.trimIndent()
    }

    fun correctSttErrors(text: String): String {
        var corrected = STT_RIGHT_REGEX.replace(text, "write")
        corrected = STT_RAT_REGEX.replace(corrected, "write")
        corrected = STT_TIP_REGEX.replace(corrected, "type")
        return corrected
    }

    fun normalizeCommand(rawText: String?): String {
        if (rawText.isNullOrBlank()) return ""
        var text = rawText.lowercase()
        text = PUNCT_REGEX.replace(text, " ")
        text = WAKE_WORD_REGEX.replace(text, " ")
        text = MULTI_SPACE_REGEX.replace(text, " ").trim()
        text = POLITE_PREFIX_REGEX.replace(text, "")
        text = correctSttErrors(text)
        text = ARTICLE_AFTER_VERB_REGEX.replace(text, "$1")
        return MULTI_SPACE_REGEX.replace(text, " ").trim()
    }

    fun splitCompoundCommands(rawText: String): List<String> {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return emptyList()
        val normalizedHead = normalizeCommand(cleaned)
        if (normalizedHead.startsWith("type ") || normalizedHead.startsWith("write ")) {
            return listOf(cleaned)
        }
        return cleaned
            .split(Regex("\\s*(?:,|\\bthen\\b|\\band\\b)\\s*", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    fun isValidAppTarget(target: String): Boolean {
        val cleaned = target.trim().lowercase()
        if (cleaned in STOP_TARGETS) return false
        val words = cleaned.split(MULTI_SPACE_REGEX)
        if (words.size > 4) return false
        for (suffix in INVALID_APP_SUFFIXES) {
            if (cleaned == suffix || cleaned.endsWith(" $suffix")) return false
        }
        if (" about " in cleaned || " please " in cleaned || " want to " in cleaned) {
            return false
        }
        return true
    }

    fun fallbackUnknown(reply: String = DEFAULT_UNKNOWN_REPLY): ParsedIntent =
        ParsedIntent(
            action = SophiaActions.UNKNOWN,
            args = emptyMap(),
            steps = null,
            needsConfirmation = false,
            reply = reply
        )

    private fun extractJsonString(rawText: String): String {
        val cleaned = rawText.trim()
        val fenceRegex = Regex("```(?:json)?\\s*(\\{.*?\\})\\s*```", RegexOption.DOT_MATCHES_ALL)
        fenceRegex.find(cleaned)?.let { return it.groupValues[1] }
        val braceRegex = Regex("\\{.*\\}", RegexOption.DOT_MATCHES_ALL)
        braceRegex.find(cleaned)?.let { return it.groupValues[0] }
        return cleaned
    }

    private fun jsonObjectToMap(obj: JSONObject): Map<String, Any?> {
        val map = linkedMapOf<String, Any?>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.get(key)
            map[key] = when (value) {
                JSONObject.NULL -> null
                is JSONObject -> jsonObjectToMap(value)
                is JSONArray -> (0 until value.length()).map { idx ->
                    val item = value.get(idx)
                    if (item is JSONObject) jsonObjectToMap(item) else item
                }
                else -> value
            }
        }
        return map
    }

    fun validateIntentJson(rawJson: String): ParsedIntent {
        val payload = try {
            JSONObject(extractJsonString(rawJson))
        } catch (_: Throwable) {
            return fallbackUnknown()
        }
        return validateIntent(payload)
    }

    fun validateIntent(payload: JSONObject): ParsedIntent {
        val rawReply = (payload.opt("reply") as? String)?.trim().orEmpty()
        val needsConfirmRaw = payload.opt("needs_confirmation") as? Boolean

        if (payload.has("steps")) {
            val rawSteps = payload.optJSONArray("steps") ?: return fallbackUnknown()
            if (rawSteps.length() == 0) return fallbackUnknown()

            val validatedSteps = mutableListOf<IntentStep>()
            var hasDestructive = false
            for (i in 0 until rawSteps.length()) {
                val stepObj = rawSteps.optJSONObject(i) ?: return fallbackUnknown()
                val sAction = stepObj.opt("action") as? String ?: return fallbackUnknown()
                if (sAction !in SophiaActions.ALLOWED || sAction == SophiaActions.UNKNOWN) {
                    return fallbackUnknown()
                }
                val sArgsObj = stepObj.opt("args")
                val sArgs = when (sArgsObj) {
                    null, JSONObject.NULL -> emptyMap()
                    is JSONObject -> jsonObjectToMap(sArgsObj)
                    else -> return fallbackUnknown()
                }
                if (sAction == SophiaActions.OPEN_APP) {
                    val target = (sArgs["target"] ?: sArgs["path_or_name"]) as? String
                    if (target != null && !isValidAppTarget(target)) {
                        return fallbackUnknown("I'm not sure which application you meant. Could you clarify?")
                    }
                }
                if (sAction in SophiaActions.DESTRUCTIVE) {
                    hasDestructive = true
                }
                validatedSteps.add(IntentStep(action = sAction, args = sArgs))
            }

            return ParsedIntent(
                action = validatedSteps.first().action,
                args = validatedSteps.first().args,
                steps = validatedSteps,
                needsConfirmation = if (hasDestructive) true else (needsConfirmRaw ?: false),
                reply = rawReply.ifBlank { "Done." }
            )
        }

        val action = payload.opt("action") as? String ?: return fallbackUnknown()
        if (action !in SophiaActions.ALLOWED) return fallbackUnknown()
        val argsObj = payload.opt("args")
        val args = when (argsObj) {
            is JSONObject -> jsonObjectToMap(argsObj)
            null, JSONObject.NULL -> emptyMap()
            else -> return fallbackUnknown()
        }

        if (action == SophiaActions.OPEN_APP) {
            val target = (args["target"] ?: args["path_or_name"]) as? String
            if (target != null && !isValidAppTarget(target)) {
                return fallbackUnknown("I'm not sure which application you meant. Could you clarify?")
            }
        }

        val finalNeedsConfirm = when {
            action in SophiaActions.DESTRUCTIVE -> true
            action in SophiaActions.READ_ONLY -> false
            else -> (needsConfirmRaw ?: false)
        }

        return ParsedIntent(
            action = action,
            args = args,
            steps = null,
            needsConfirmation = finalNeedsConfirm,
            reply = if (action == SophiaActions.UNKNOWN) rawReply.ifBlank { DEFAULT_UNKNOWN_REPLY } else rawReply.ifBlank { "Done." }
        )
    }

    fun ruleParse(normalizedText: String): ParsedIntent {
        if (normalizedText.isBlank()) return fallbackUnknown()

        // 0. Greetings and conversational phrases
        when (normalizedText) {
            "hello", "hi", "hey", "hey sophia", "hi sophia" -> return ParsedIntent(
                action = SophiaActions.ANSWER_QUESTION,
                args = mapOf("question" to normalizedText),
                reply = "Hello! How can I help you?"
            )
            "good morning" -> return ParsedIntent(
                action = SophiaActions.ANSWER_QUESTION,
                args = mapOf("question" to normalizedText),
                reply = "Good morning! Ready when you are."
            )
            "good afternoon" -> return ParsedIntent(
                action = SophiaActions.ANSWER_QUESTION,
                args = mapOf("question" to normalizedText),
                reply = "Good afternoon! How can I help?"
            )
            "good evening" -> return ParsedIntent(
                action = SophiaActions.ANSWER_QUESTION,
                args = mapOf("question" to normalizedText),
                reply = "Good evening! How can I help?"
            )
            "good night" -> return ParsedIntent(
                action = SophiaActions.ANSWER_QUESTION,
                args = mapOf("question" to normalizedText),
                reply = "Good night!"
            )
            "how are you" -> return ParsedIntent(
                action = SophiaActions.ANSWER_QUESTION,
                args = mapOf("question" to normalizedText),
                reply = "I'm doing great and ready to help!"
            )
            "thanks", "thank you" -> return ParsedIntent(
                action = SophiaActions.ANSWER_QUESTION,
                args = mapOf("question" to normalizedText),
                reply = "You're welcome!"
            )
        }

        // 0b. Create a new note (e.g. inside Notes app)
        if (Regex("^(?:create|make|add|start|open)(?:\\s+a)?\\s+new\\s+note$|^new\\s+note$").matches(normalizedText)) {
            return ParsedIntent(
                action = SophiaActions.TAP_TEXT,
                args = mapOf("text" to "New note"),
                reply = "Creating a new note."
            )
        }

        val googleRegex = Regex("^(?:google|search(?:\\s+in\\s+google|\\s+on\\s+google|\\s+google)?)(?:\\s+(?:about|for))?\\s*(.*)$")
        val googleMatch = googleRegex.find(normalizedText)
        if (googleMatch != null && ("google" in normalizedText || normalizedText.startsWith("search"))) {
            val q = googleMatch.groupValues[1].trim()
            if (q.isEmpty() || q in STOP_TARGETS) {
                return fallbackUnknown("What do you want me to search for?")
            }
            val encoded = URLEncoder.encode(q, StandardCharsets.UTF_8.name())
            return ParsedIntent(
                action = SophiaActions.OPEN_URL,
                args = mapOf("url" to "https://www.google.com/search?q=$encoded"),
                reply = "Searching Google for $q."
            )
        }

        if (Regex("^(?:what is|what does|who is|explain|tell me about|define|how to|why is)\\b.+").matches(normalizedText)) {
            return ParsedIntent(
                action = SophiaActions.ANSWER_QUESTION,
                args = mapOf("question" to normalizedText),
                reply = ""
            )
        }

        if (Regex("^(?:write|compose|draft)\\s+(?:a\\s+|an\\s+)?(?:letter|email|essay|message|note|paragraph|poem|story|report|application)\\b.*").matches(normalizedText)) {
            return ParsedIntent(
                action = SophiaActions.GENERATE_AND_TYPE,
                args = mapOf("prompt" to normalizedText),
                reply = "Writing that for you now."
            )
        }

        Regex("^(?:tap|click|press|select|choose)(?:\\s+on)?\\s+(.+)$").find(normalizedText)?.let { m ->
            val target = m.groupValues[1].trim()
            return ParsedIntent(
                action = SophiaActions.TAP_TEXT,
                args = mapOf("text" to target),
                reply = "Tapping $target."
            )
        }

        Regex("^(?:type|write)\\s+(.+)$").find(normalizedText)?.let { m ->
            val rawTyped = m.groupValues[1].trim()
            val text = GREETING_TYPING_FILLER_REGEX.replace(rawTyped, "$1")
            return ParsedIntent(
                action = SophiaActions.TYPE_TEXT,
                args = mapOf("text" to text),
                reply = "Typing $text."
            )
        }

        if (Regex("^(?:go back|back)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.GLOBAL_ACTION, mapOf("type" to "BACK"), reply = "Going back.")
        }
        if (Regex("^(?:go home|home screen|home)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.GLOBAL_ACTION, mapOf("type" to "HOME"), reply = "Going home.")
        }
        if (Regex("^(?:recents|recent apps|switch app)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.GLOBAL_ACTION, mapOf("type" to "RECENTS"), reply = "Opening recent apps.")
        }
        if (Regex("^(?:open notifications|show notifications|notifications|notification shade)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.OPEN_NOTIFICATIONS, emptyMap(), reply = "Opening notifications.")
        }

        if (Regex("^scroll\\s+up$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.SCROLL, mapOf("direction" to "up"), reply = "Scrolling up.")
        }
        if (Regex("^scroll\\s+down$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.SCROLL, mapOf("direction" to "down"), reply = "Scrolling down.")
        }
        Regex("^swipe\\s+(left|right|up|down)$").find(normalizedText)?.let { m ->
            val dir = m.groupValues[1]
            return ParsedIntent(SophiaActions.SWIPE, mapOf("direction" to dir), reply = "Swiping $dir.")
        }

        if (Regex("^(?:take\\s+)?(?:a\\s+)?screenshot$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.SCREENSHOT, emptyMap(), reply = "Taking a screenshot.")
        }
        if (Regex("^(?:lock|lock screen|lock phone|lock the phone)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.LOCK_SCREEN, emptyMap(), reply = "Locking the phone.")
        }

        if (Regex("^(?:turn on|enable)\\s+(?:the\\s+)?(?:flashlight|torch)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.FLASHLIGHT, mapOf("state" to "on"), reply = "Turning on the flashlight.")
        }
        if (Regex("^(?:turn off|disable)\\s+(?:the\\s+)?(?:flashlight|torch)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.FLASHLIGHT, mapOf("state" to "off"), reply = "Turning off the flashlight.")
        }
        if (Regex("^(?:volume up|increase volume)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.VOLUME, mapOf("mode" to "up"), reply = "Increasing volume.")
        }
        if (Regex("^(?:volume down|decrease volume)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.VOLUME, mapOf("mode" to "down"), reply = "Decreasing volume.")
        }
        if (Regex("^(?:mute|mute volume)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.VOLUME, mapOf("mode" to "mute"), reply = "Muting volume.")
        }

        // Media controls & YouTube/Spotify playback
        if (Regex("^(?:pause|pause music|pause video|pause media)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.MEDIA_CONTROL, mapOf("command" to "pause"), reply = "Pausing media.")
        }
        if (Regex("^(?:play|resume|play music|resume music|resume playback)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.MEDIA_CONTROL, mapOf("command" to "play"), reply = "Playing media.")
        }
        if (Regex("^(?:next|next song|next track|skip|skip song|skip track)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.MEDIA_CONTROL, mapOf("command" to "next"), reply = "Skipping to next track.")
        }
        if (Regex("^(?:previous|previous song|previous track|prev song|prev track)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.MEDIA_CONTROL, mapOf("command" to "previous"), reply = "Going to previous track.")
        }
        if (Regex("^(?:stop music|stop media|stop playback)$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.MEDIA_CONTROL, mapOf("command" to "stop"), reply = "Stopping media.")
        }
        Regex("^play\\s+(.+?)\\s+(?:on|in)\\s+youtube$").find(normalizedText)?.let { m ->
            val q = m.groupValues[1].trim()
            val encoded = URLEncoder.encode(q, StandardCharsets.UTF_8.name())
            return ParsedIntent(
                action = SophiaActions.OPEN_URL,
                args = mapOf("url" to "https://www.youtube.com/results?search_query=$encoded"),
                reply = "Searching YouTube for $q."
            )
        }
        Regex("^play\\s+(.+?)\\s+(?:on|in)\\s+spotify$").find(normalizedText)?.let { m ->
            val q = m.groupValues[1].trim()
            val encoded = URLEncoder.encode(q, StandardCharsets.UTF_8.name())
            return ParsedIntent(
                action = SophiaActions.OPEN_URL,
                args = mapOf("url" to "https://open.spotify.com/search/$encoded"),
                reply = "Searching Spotify for $q."
            )
        }

        // Google Maps navigation
        Regex("^(?:navigate to|directions to|take me to|route to)\\s+(.+)$").find(normalizedText)?.let { m ->
            val place = m.groupValues[1].trim()
            val encoded = URLEncoder.encode(place, StandardCharsets.UTF_8.name())
            return ParsedIntent(
                action = SophiaActions.OPEN_URL,
                args = mapOf("url" to "https://www.google.com/maps/dir/?api=1&destination=$encoded"),
                reply = "Starting directions to $place."
            )
        }

        // System Settings panels
        Regex("^(?:open|show|go to)\\s+(wifi|wi-fi|bluetooth|display|brightness|sound|audio|battery|location|gps|apps|network)\\s+settings$").find(normalizedText)?.let { m ->
            val panel = m.groupValues[1].trim()
            return ParsedIntent(
                action = SophiaActions.OPEN_SETTINGS,
                args = mapOf("panel" to panel),
                reply = "Opening $panel settings."
            )
        }

        // SMS quick send
        Regex("^(?:send\\s+)?sms\\s+to\\s+(.+?)\\s+(?:saying|message|text)\\s+(.+)$").find(normalizedText)?.let { m ->
            val recipient = m.groupValues[1].trim()
            val body = m.groupValues[2].trim()
            return ParsedIntent(
                action = SophiaActions.SEND_SMS,
                args = mapOf("number" to recipient, "text" to body),
                needsConfirmation = true,
                reply = "Do you want me to send SMS to $recipient?"
            )
        }

        Regex("^set alarm(?:\\s+for)?\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?$").find(normalizedText)?.let { m ->
            var hour = m.groupValues[1].toIntOrNull() ?: 7
            val minute = m.groupValues[2].toIntOrNull() ?: 0
            val ampm = m.groupValues[3]
            if (ampm == "pm" && hour < 12) hour += 12
            if (ampm == "am" && hour == 12) hour = 0
            return ParsedIntent(
                action = SophiaActions.SET_ALARM,
                args = mapOf("hour" to hour, "minute" to minute, "label" to "Sophia Alarm"),
                reply = "Setting alarm for $hour:${minute.toString().padStart(2, '0')}."
            )
        }
        Regex("^set timer(?:\\s+for)?\\s+(\\d+)\\s*(seconds?|minutes?|mins?)$").find(normalizedText)?.let { m ->
            val count = m.groupValues[1].toIntOrNull() ?: 60
            val unit = m.groupValues[2]
            val seconds = if (unit.startsWith("min")) count * 60 else count
            return ParsedIntent(
                action = SophiaActions.SET_TIMER,
                args = mapOf("seconds" to seconds, "label" to "Sophia Timer"),
                reply = "Setting a timer for $count $unit."
            )
        }

        Regex("^(?:dial|call)(?:\\s+(?:the\\s+)?(?:name|contact|number))?\\s+(.+)$").find(normalizedText)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isEmpty() || target in STOP_TARGETS) {
                return fallbackUnknown("Who would you like me to call?")
            }
            return ParsedIntent(
                action = SophiaActions.DIAL,
                args = mapOf("number" to target),
                needsConfirmation = true,
                reply = "Do you want me to call $target?"
            )
        }

        if (Regex("^(?:close|exit)(?:\\s+this|\\s+current)?\\s+app$").matches(normalizedText)) {
            return ParsedIntent(SophiaActions.GLOBAL_ACTION, mapOf("type" to "HOME"), reply = "Closing current app.")
        }

        Regex("^(?:force stop|close|kill|exit)\\s+(.+)$").find(normalizedText)?.let { m ->
            val target = m.groupValues[1].trim()
            if (!isValidAppTarget(target)) {
                return fallbackUnknown("Which application should I close?")
            }
            return ParsedIntent(
                action = SophiaActions.FORCE_STOP_APP,
                args = mapOf("target" to target),
                needsConfirmation = true,
                reply = "Are you sure you want to close $target?"
            )
        }

        // 13. Open <tab/button> in <app> (e.g. "open reels in instagram")
        Regex("^(?:open|go to|show|tap|click)\\s+(.+?)\\s+in\\s+(.+)$").find(normalizedText)?.let { m ->
            val inAppTarget = m.groupValues[1].trim()
            val appName = m.groupValues[2].trim()
            if (isValidAppTarget(appName) && inAppTarget.isNotEmpty()) {
                return ParsedIntent(
                    action = SophiaActions.OPEN_APP,
                    args = mapOf("target" to appName),
                    steps = listOf(
                        IntentStep(SophiaActions.OPEN_APP, mapOf("target" to appName)),
                        IntentStep(SophiaActions.WAIT_AND_TAP, mapOf("text" to inAppTarget, "timeout_ms" to 5000))
                    ),
                    reply = "Opening $inAppTarget in $appName."
                )
            }
        }

        // 13b. Go to / open <contact> chat (uses open_chat with search + scroll) or screen element
        Regex("^(?:go to|open|select|switch to)\\s+(.+?)\\s+(?:chat|conversation|dm)$").find(normalizedText)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotEmpty()) {
                return ParsedIntent(
                    action = SophiaActions.OPEN_CHAT,
                    args = mapOf("contact" to target),
                    reply = "Opening $target chat."
                )
            }
        }
        Regex("^(?:open|go to)\\s+(?:chat|conversation|dm)\\s+(?:with\\s+)?(.+)$").find(normalizedText)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotEmpty()) {
                return ParsedIntent(
                    action = SophiaActions.OPEN_CHAT,
                    args = mapOf("contact" to target),
                    reply = "Opening $target chat."
                )
            }
        }
        Regex("^(?:go to|open|select|switch to)\\s+(.+?)\\s+(?:profile|tab|page)$").find(normalizedText)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotEmpty()) {
                return ParsedIntent(
                    action = SophiaActions.TAP_TEXT,
                    args = mapOf("text" to target),
                    reply = "Opening $target."
                )
            }
        }
        Regex("^go to\\s+(.+)$").find(normalizedText)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotEmpty()) {
                return ParsedIntent(
                    action = SophiaActions.TAP_TEXT,
                    args = mapOf("text" to target),
                    reply = "Going to $target."
                )
            }
        }

        // 14. Open URL or App
        Regex("^(?:open|launch|start)\\s+(.+)$").find(normalizedText)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.startsWith("http://") || target.startsWith("https://") || target.startsWith("www.") ||
                ("." in target && " " !in target)
            ) {
                return ParsedIntent(
                    action = SophiaActions.OPEN_URL,
                    args = mapOf("url" to target),
                    reply = "Opening $target."
                )
            }
            if (!isValidAppTarget(target)) {
                return fallbackUnknown("I'm not sure which application you meant. Could you clarify?")
            }
            return ParsedIntent(
                action = SophiaActions.OPEN_APP,
                args = mapOf("target" to target),
                reply = "Opening $target."
            )
        }

        // 15. Bare app name (e.g. "whatsapp", "notepad", "youtube")
        if (AppAliasRegistry.isKnownAlias(normalizedText)) {
            return ParsedIntent(
                action = SophiaActions.OPEN_APP,
                args = mapOf("target" to normalizedText),
                reply = "Opening $normalizedText."
            )
        }

        return fallbackUnknown()
    }

    fun formatContextPrompt(normalized: String, context: IntentContext?): String {
        if (context == null) return normalized
        val recentArray = JSONArray().apply {
            context.recentTasks.takeLast(3).forEach { item ->
                put(
                    JSONObject().apply {
                        put("action", item.intent.action)
                        put("args", JSONObject(item.intent.args))
                        put("success", item.success)
                    }
                )
            }
        }
        return buildString {
            appendLine("Context:")
            appendLine("- Active Package: ${context.activeScreen.packageName.ifBlank { "Unknown" }}")
            appendLine("- Active Window: ${context.activeScreen.windowTitle.ifBlank { "Unknown" }}")
            if (context.activeScreen.screenSummary.isNotBlank()) {
                appendLine("- Screen Summary: ${context.activeScreen.screenSummary.take(400)}")
            }
            appendLine("- Recent Tasks (last 3): $recentArray")
            appendLine()
            append("User Command: $normalized")
        }
    }

    suspend fun parseIntent(
        voiceText: String,
        llmConfig: LlmConfig? = null,
        context: IntentContext? = null
    ): ParsedIntent {
        val normalized = normalizeCommand(voiceText)
        if (normalized.isEmpty()) return fallbackUnknown()

        val client = llmClient
        if (client != null && llmConfig != null) {
            val promptText = formatContextPrompt(normalized, context)
            try {
                val response = client.chatCompletion(
                    systemPrompt = SYSTEM_PROMPT,
                    userPrompt = promptText,
                    config = llmConfig
                )
                val validated = validateIntentJson(response.content)
                logger("[IntentParser] LLM succeeded (${response.provider.displayName})")
                if (validated.steps != null || validated.action != SophiaActions.UNKNOWN) {
                    return validated
                }
            } catch (t: Throwable) {
                logger("[IntentParser] LLM failed, falling back to ruleParse: ${t.message}")
            }
        } else {
            logger("[IntentParser] No LLM client/config; using ruleParse")
        }

        return ruleParse(normalized)
    }
}
