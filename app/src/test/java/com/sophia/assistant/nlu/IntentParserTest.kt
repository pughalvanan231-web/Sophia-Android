package com.sophia.assistant.nlu

import com.sophia.assistant.model.ActiveScreenContext
import com.sophia.assistant.model.IntentContext
import com.sophia.assistant.model.SophiaActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentParserTest {

    private val parser = IntentParser()

    @Test
    fun `normalizeCommand strips wake word polite prefix punctuation and STT errors`() {
        assertEquals("open whatsapp", parser.normalizeCommand("Sophia, please open a WhatsApp!"))
        assertEquals("write hello world", parser.normalizeCommand("Sofia can you right hello world"))
        assertEquals("type test", parser.normalizeCommand("please tip test"))
        assertEquals("right click", parser.normalizeCommand("right click"))
    }

    @Test
    fun `ruleParse handles core Android commands`() {
        val openChrome = parser.ruleParse("open chrome")
        assertEquals(SophiaActions.OPEN_APP, openChrome.action)
        assertEquals("chrome", openChrome.args["target"])
        assertFalse(openChrome.needsConfirmation)

        val googleSearch = parser.ruleParse("google varanasi")
        assertEquals(SophiaActions.OPEN_URL, googleSearch.action)
        assertEquals("https://www.google.com/search?q=varanasi", googleSearch.args["url"])

        val tap = parser.ruleParse("tap on send")
        assertEquals(SophiaActions.TAP_TEXT, tap.action)
        assertEquals("send", tap.args["text"])

        val back = parser.ruleParse("go back")
        assertEquals(SophiaActions.GLOBAL_ACTION, back.action)
        assertEquals("BACK", back.args["type"])

        val forceStop = parser.ruleParse("force stop chrome")
        assertEquals(SophiaActions.FORCE_STOP_APP, forceStop.action)
        assertTrue(forceStop.needsConfirmation)

        val closeChrome = parser.ruleParse("close chrome")
        assertEquals(SophiaActions.FORCE_STOP_APP, closeChrome.action)
        assertEquals("chrome", closeChrome.args["target"])
        assertTrue(closeChrome.needsConfirmation)

        val callName = parser.ruleParse("call the name chandra mohan")
        assertEquals(SophiaActions.DIAL, callName.action)
        assertEquals("chandra mohan", callName.args["number"])
        assertTrue(callName.needsConfirmation)

        val openReelsInInsta = parser.ruleParse("open reels in instagram")
        assertNotNull(openReelsInInsta.steps)
        assertEquals(2, openReelsInInsta.steps?.size)
        assertEquals(SophiaActions.OPEN_APP, openReelsInInsta.steps?.get(0)?.action)
        assertEquals("instagram", openReelsInInsta.steps?.get(0)?.args?.get("target"))
        assertEquals(SophiaActions.WAIT_AND_TAP, openReelsInInsta.steps?.get(1)?.action)
        assertEquals("reels", openReelsInInsta.steps?.get(1)?.args?.get("text"))
    }

    @Test
    fun `validateIntentJson enforces schema and destructive confirmation`() {
        val validMultiStep = """
            ```json
            {
              "steps": [
                {"action": "open_app", "args": {"target": "com.android.chrome"}},
                {"action": "open_url", "args": {"url": "https://www.google.com/search?q=java"}}
              ],
              "needs_confirmation": false,
              "reply": "Opening Chrome and searching Google for java."
            }
            ```
        """.trimIndent()

        val parsed = parser.validateIntentJson(validMultiStep)
        assertNotNull(parsed.steps)
        assertEquals(2, parsed.steps?.size)
        assertFalse(parsed.needsConfirmation)

        val destructiveSpoofedFalse = """
            {"action": "force_stop_app", "args": {"target": "com.android.chrome"}, "needs_confirmation": false, "reply": "Stopping Chrome."}
        """.trimIndent()
        val parsedDestructive = parser.validateIntentJson(destructiveSpoofedFalse)
        assertTrue(parsedDestructive.needsConfirmation)

        val invalidAction = """
            {"action": "rm_rf_root", "args": {}, "needs_confirmation": false, "reply": "Ok"}
        """.trimIndent()
        assertEquals(SophiaActions.UNKNOWN, parser.validateIntentJson(invalidAction).action)
    }

    @Test
    fun `splitCompoundCommands splits multi-step utterances but preserves type literals`() {
        val parts = parser.splitCompoundCommands("open chrome and search google for java")
        assertEquals(listOf("open chrome", "search google for java"), parts)

        val literalType = parser.splitCompoundCommands("type bread and butter then milk")
        assertEquals(listOf("type bread and butter then milk"), literalType)
    }

    @Test
    fun `formatContextPrompt includes active screen and recent tasks`() {
        val ctx = IntentContext(
            activeScreen = ActiveScreenContext(
                packageName = "com.whatsapp",
                windowTitle = "WhatsApp"
            )
        )
        val formatted = parser.formatContextPrompt("tap send", ctx)
        assertTrue(formatted.contains("com.whatsapp"))
        assertTrue(formatted.contains("User Command: tap send"))
    }

    @Test
    fun `ruleParse handles bare app names, greetings, new note, chat navigation, and write a hello`() {
        val bareApp = parser.ruleParse(parser.normalizeCommand("WhatsApp"))
        assertEquals(SophiaActions.OPEN_APP, bareApp.action)
        assertEquals("whatsapp", bareApp.args["target"])

        val notepad = parser.ruleParse(parser.normalizeCommand("open Notepad"))
        assertEquals(SophiaActions.OPEN_APP, notepad.action)
        assertEquals("notepad", notepad.args["target"])

        val newNote = parser.ruleParse(parser.normalizeCommand("create a new note"))
        assertEquals(SophiaActions.TAP_TEXT, newNote.action)
        assertEquals("New note", newNote.args["text"])

        val writeHello = parser.ruleParse(parser.normalizeCommand("write a hello"))
        assertEquals(SophiaActions.TYPE_TEXT, writeHello.action)
        assertEquals("hello", writeHello.args["text"])

        val chatNav = parser.ruleParse(parser.normalizeCommand("go to pugal Vaanam chat"))
        assertEquals(SophiaActions.OPEN_CHAT, chatNav.action)
        assertEquals("pugal vaanam", chatNav.args["contact"])

        val greeting = parser.ruleParse(parser.normalizeCommand("good morning"))
        assertEquals(SophiaActions.ANSWER_QUESTION, greeting.action)
        assertTrue(greeting.reply.contains("Good morning"))

        val mediaPause = parser.ruleParse(parser.normalizeCommand("pause music"))
        assertEquals(SophiaActions.MEDIA_CONTROL, mediaPause.action)
        assertEquals("pause", mediaPause.args["command"])

        val wifi = parser.ruleParse(parser.normalizeCommand("open wifi settings"))
        assertEquals(SophiaActions.OPEN_SETTINGS, wifi.action)
        assertEquals("wifi", wifi.args["panel"])

        val maps = parser.ruleParse(parser.normalizeCommand("navigate to Chennai Central"))
        assertEquals(SophiaActions.OPEN_URL, maps.action)
        assertTrue(maps.args["url"].toString().contains("google.com/maps/dir"))
    }
}
