package com.sophia.assistant.storage

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.sophia.assistant.BuildConfig
import com.sophia.assistant.model.LlmProvider
import com.sophia.assistant.nlu.LlmConfig

class SettingsRepository(context: Context) {

    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    companion object {
        private const val PREFS_NAME = "sophia_secure_prefs"
        private const val KEY_PROVIDER = "llm_provider"
        private const val KEY_GROQ = "groq_api_key"
        private const val KEY_OPENROUTER = "openrouter_api_key"
        private const val KEY_MODEL = "model_override"
        private const val KEY_WAKE_WORD = "wake_word_enabled"
        private const val KEY_CONFIRMATION = "confirmation_required"
        private const val KEY_DRY_RUN = "dry_run_enabled"
        private const val KEY_CONFIRM_LOCK = "confirm_lock_screen"
        private const val KEY_UPDATE_REPO = "github_update_repo"

        private fun createEncryptedPrefs(context: Context): SharedPreferences {
            return try {
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    context,
                    PREFS_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (_: Throwable) {
                context.getSharedPreferences(PREFS_NAME + "_fallback", Context.MODE_PRIVATE)
            }
        }
    }

    fun getProvider(): LlmProvider =
        LlmProvider.fromId(prefs.getString(KEY_PROVIDER, LlmProvider.GROQ.id))

    fun setProvider(provider: LlmProvider) {
        prefs.edit().putString(KEY_PROVIDER, provider.id).apply()
    }

    fun getGroqKey(): String =
        prefs.getString(KEY_GROQ, "").orEmpty().ifBlank { BuildConfig.GROQ_API_KEY }

    fun setGroqKey(key: String) {
        prefs.edit().putString(KEY_GROQ, key.trim()).apply()
    }

    fun getOpenRouterKey(): String =
        prefs.getString(KEY_OPENROUTER, "").orEmpty().ifBlank { BuildConfig.OPENROUTER_API_KEY }

    fun setOpenRouterKey(key: String) {
        prefs.edit().putString(KEY_OPENROUTER, key.trim()).apply()
    }

    fun getModelOverride(): String =
        prefs.getString(KEY_MODEL, "").orEmpty()

    fun setModelOverride(model: String) {
        prefs.edit().putString(KEY_MODEL, model.trim()).apply()
    }

    fun isWakeWordEnabled(): Boolean =
        prefs.getBoolean(KEY_WAKE_WORD, false)

    fun setWakeWordEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WAKE_WORD, enabled).apply()
    }

    fun isConfirmationRequired(): Boolean =
        prefs.getBoolean(KEY_CONFIRMATION, true)

    fun setConfirmationRequired(required: Boolean) {
        prefs.edit().putBoolean(KEY_CONFIRMATION, required).apply()
    }

    fun isDryRun(): Boolean =
        prefs.getBoolean(KEY_DRY_RUN, false)

    fun setDryRun(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DRY_RUN, enabled).apply()
    }

    fun isConfirmLockScreen(): Boolean =
        prefs.getBoolean(KEY_CONFIRM_LOCK, false)

    fun setConfirmLockScreen(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CONFIRM_LOCK, enabled).apply()
    }

    fun getUpdateRepo(): String =
        prefs.getString(KEY_UPDATE_REPO, "").orEmpty()

    fun setUpdateRepo(repo: String) {
        prefs.edit().putString(KEY_UPDATE_REPO, repo.trim()).apply()
    }

    fun getLlmConfig(): LlmConfig = LlmConfig(
        provider = getProvider(),
        groqApiKey = getGroqKey(),
        openRouterApiKey = getOpenRouterKey(),
        modelOverride = getModelOverride()
    )
}
