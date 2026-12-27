# Sophia Android Assistant

Non-root Android port of Sophia AI Assistant built with Kotlin, Jetpack Compose, `SpeechRecognizer`, `TextToSpeech`, `AccessibilityService`, and optional `Shizuku` support.

---

## 1. Prerequisites

- **Android Studio** (Jellyfish / Koala or newer) with **Android SDK 34**
- **JDK 17**
- **AVD (Android Emulator)** running **API 34** (Google Play or Google APIs image)
  - In Emulator **Extended Controls -> Microphone**, enable **Virtual microphone uses host audio input**
- **Groq** and/or **OpenRouter** API key (optional; rule-based fallback works offline without a key)

---

## 2. Configure API Keys (`local.properties`)

1. Copy `local.properties.example` to `local.properties` in `SophiaAndroid/`:
   ```properties
   sdk.dir=C:\\Users\\<YOUR_USER>\\AppData\\Local\\Android\\Sdk
   GROQ_API_KEY=your_groq_key
   OPENROUTER_API_KEY=your_openrouter_key
   ```
2. You can also enter or override keys inside the app under the **Settings** tab (stored in `EncryptedSharedPreferences`).

---

## 3. Build & Unit Test on Windows Laptop

```powershell
cd "d:\andriod shopia\Sophia-AI-Assistant-master\android_port\SophiaAndroid"
.\gradlew testDebugUnitTest
.\gradlew assembleDebug
```

- `testDebugUnitTest` runs `IntentParserTest` and `SafetyManagerTest` on the JVM.
- `assembleDebug` outputs `app\build\outputs\apk\debug\app-debug.apk`.

---

## 4. Emulator Smoke Test (API 34)

1. Boot your API 34 emulator and install the APK:
   ```powershell
   .\gradlew installDebug
   ```
2. Optionally enable Accessibility Service via ADB:
   ```powershell
   adb shell settings put secure enabled_accessibility_services com.sophia.assistant/com.sophia.assistant.automation.SophiaAccessibilityService
   adb shell settings put secure accessibility_enabled 1
   ```
3. Open **Sophia Assistant**, grant **Microphone** and **Notifications**, and test via the **Test command** input field first:
   - `open settings` -> opens Android Settings
   - `search google for java` -> opens browser search
   - `go back` -> Accessibility global Back
   - `open notifications` -> opens notification shade
   - `what is java` -> speaks concise answer via TTS
   - `force stop chrome` -> shows confirmation dialog

---

## 5. Install on Redmi (MIUI / HyperOS) via USB ADB

1. On your Redmi phone:
   - **Settings -> About phone** -> tap **OS version / MIUI version** 7 times to enable Developer Options.
   - **Settings -> Additional settings -> Developer options**:
     - Enable **USB debugging**
     - Enable **USB debugging (Security settings)** (required for ADB input/accessibility toggles)
2. Connect via USB and verify:
   ```powershell
   adb devices
   .\gradlew installDebug
   ```

### Required MIUI / HyperOS Settings Checklist

To prevent MIUI from killing the background microphone service:
1. **App Info -> Autostart**: **ON**
2. **App Info -> Battery saver**: **No restrictions**
3. **Recents screen**: Long-press Sophia -> tap the **Lock** icon
4. **Settings -> Accessibility -> Downloaded apps -> Sophia Screen Automation**: **ON**

---

## 6. Optional: Shizuku Setup (Non-Root `force_stop_app` & `shell_command`)

1. Install the **Shizuku** app on your Redmi phone.
2. Enable **Wireless debugging** in Developer Options and pair/start Shizuku.
3. Open Sophia -> **Setup** tab -> tap **Authorize** next to **Shizuku**.
4. Note: Protected system packages (`com.android.systemui`, `android`, `com.android.phone`, `com.android.settings`) remain blocked by `SafetyManager`.

---

## 7. Sample Voice Commands

| Voice Command | Tier | Action |
|---|---|---|
| `"Sophia, open WhatsApp"` | Tier 1 | Launches `com.whatsapp` |
| `"Search Google for Varanasi"` | Tier 1 | Opens Google search URL |
| `"Set alarm for 7 AM"` | Tier 1 | Opens Clock alarm intent |
| `"Turn on flashlight"` | Tier 1 | Toggles camera torch |
| `"Tap on Send"` | Tier 2 | Accessibility click/gesture on node |
| `"Type hello world"` | Tier 2 | Accessibility `ACTION_SET_TEXT` / paste |
| `"Scroll down"` / `"Go back"` | Tier 2 | Accessibility gesture / global action |
| `"Take a screenshot"` | Tier 2 | Saves PNG to `Pictures/Sophia` |
| `"What is Java?"` | LLM / TTS | Speaks concise answer |
| `"Write a letter to Maheshwari about leave"` | LLM + Tier 2 | Generates text and types into focused field |
| `"Force stop Chrome"` | Tier 3 (Shizuku) | Confirms, then runs `am force-stop com.android.chrome` |

---

## 8. Troubleshooting

- **LLM 401 / 404**: Check your Groq/OpenRouter API key in `Settings` or `local.properties`, and ensure `Model Override` is blank or a valid model ID.
- **Emulator mic not picking up speech**: In Emulator Extended Controls -> Microphone, enable **Virtual microphone uses host audio input**, or use the in-app **Test command** text field.
- **Accessibility actions fail**: Verify **Sophia Screen Automation** is ON in Accessibility settings (MIUI sometimes toggles off accessibility services after force-close unless locked in Recents + Battery set to No restrictions).
- **MIUI kills background service**: Ensure Autostart is ON, Battery is set to No restrictions, and the persistent foreground notification is active.
