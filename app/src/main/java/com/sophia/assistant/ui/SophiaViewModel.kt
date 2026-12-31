package com.sophia.assistant.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sophia.assistant.BuildConfig
import com.sophia.assistant.automation.ShizukuExecutor
import com.sophia.assistant.automation.SophiaAccessibilityService
import com.sophia.assistant.model.LlmProvider
import com.sophia.assistant.storage.ReportExporter
import com.sophia.assistant.storage.SettingsRepository
import com.sophia.assistant.update.AppUpdater
import com.sophia.assistant.update.UpdateCheckResult
import com.sophia.assistant.voice.AssistantState
import com.sophia.assistant.voice.ChatLogEntry
import com.sophia.assistant.voice.PendingConfirmation
import com.sophia.assistant.voice.SophiaForegroundService
import com.sophia.assistant.voice.SophiaServiceBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PermissionChecklistState(
    val micGranted: Boolean = false,
    val notificationsGranted: Boolean = false,
    val contactsGranted: Boolean = false,
    val overlayGranted: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val batteryIgnored: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuPermitted: Boolean = false
)

data class SettingsUiState(
    val provider: LlmProvider = LlmProvider.GROQ,
    val groqKey: String = "",
    val openRouterKey: String = "",
    val modelOverride: String = "",
    val wakeWordEnabled: Boolean = false,
    val confirmationRequired: Boolean = true,
    val dryRun: Boolean = false,
    val updateRepo: String = ""
)

class SophiaViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val settingsRepo = SettingsRepository(appContext)
    private val shizukuExecutor = ShizukuExecutor()
    private val appUpdater = AppUpdater()

    private val _updateStatus = MutableStateFlow("Current version: v${BuildConfig.VERSION_NAME}")
    val updateStatus: StateFlow<String> = _updateStatus.asStateFlow()

    private val _isUpdating = MutableStateFlow(false)
    val isUpdating: StateFlow<Boolean> = _isUpdating.asStateFlow()

    private val _reportStatus = MutableStateFlow("")
    val reportStatus: StateFlow<String> = _reportStatus.asStateFlow()

    val isServiceRunning: StateFlow<Boolean> = SophiaServiceBridge.isServiceRunning
    val isMicActive: StateFlow<Boolean> = SophiaServiceBridge.isMicActive
    val assistantState: StateFlow<AssistantState> = SophiaServiceBridge.assistantState
    val chatLog: StateFlow<List<ChatLogEntry>> = SophiaServiceBridge.chatLog
    val taskHistory = SophiaServiceBridge.taskHistory
    val pendingConfirmation: StateFlow<PendingConfirmation?> = SophiaServiceBridge.pendingConfirmation
    val lastLlmStatus: StateFlow<String> = SophiaServiceBridge.lastLlmStatus

    private val _permissions = MutableStateFlow(PermissionChecklistState())
    val permissions: StateFlow<PermissionChecklistState> = _permissions.asStateFlow()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<SettingsUiState> = _settings.asStateFlow()

    init {
        refreshPermissions()
    }

    private fun loadSettings(): SettingsUiState = SettingsUiState(
        provider = settingsRepo.getProvider(),
        groqKey = settingsRepo.getGroqKey(),
        openRouterKey = settingsRepo.getOpenRouterKey(),
        modelOverride = settingsRepo.getModelOverride(),
        wakeWordEnabled = settingsRepo.isWakeWordEnabled(),
        confirmationRequired = settingsRepo.isConfirmationRequired(),
        dryRun = settingsRepo.isDryRun(),
        updateRepo = settingsRepo.getUpdateRepo()
    )

    fun refreshPermissions() {
        val mic = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val contacts = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED

        val overlay = Settings.canDrawOverlays(appContext)
        val accessibility = SophiaAccessibilityService.isConnected.value
        val pm = appContext.getSystemService(PowerManager::class.java)
        val battery = pm?.isIgnoringBatteryOptimizations(appContext.packageName) ?: false

        val shizukuRunning = shizukuExecutor.isRunning()
        val shizukuPermitted = shizukuExecutor.hasPermission()

        _permissions.value = PermissionChecklistState(
            micGranted = mic,
            notificationsGranted = notif,
            contactsGranted = contacts,
            overlayGranted = overlay,
            accessibilityEnabled = accessibility,
            batteryIgnored = battery,
            shizukuRunning = shizukuRunning,
            shizukuPermitted = shizukuPermitted
        )
    }

    fun startService() {
        val intent = Intent(appContext, SophiaForegroundService::class.java).apply {
            action = SophiaForegroundService.ACTION_START
        }
        ContextCompat.startForegroundService(appContext, intent)
    }

    fun stopService() {
        val intent = Intent(appContext, SophiaForegroundService::class.java).apply {
            action = SophiaForegroundService.ACTION_STOP
        }
        appContext.startService(intent)
    }

    fun toggleMic() {
        if (!isServiceRunning.value) {
            startService()
            val toggleIntent = Intent(appContext, SophiaForegroundService::class.java).apply {
                action = SophiaForegroundService.ACTION_TOGGLE_MIC
            }
            appContext.startService(toggleIntent)
        } else {
            SophiaServiceBridge.toggleMic()
        }
    }

    fun sendTextCommand(text: String) {
        if (!isServiceRunning.value) {
            startService()
        }
        SophiaServiceBridge.submitTextCommand(text)
    }

    fun resolveConfirmation(approved: Boolean) {
        SophiaServiceBridge.resolveConfirmation(approved)
    }

    fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        appContext.startActivity(intent)
    }

    fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${appContext.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        appContext.startActivity(intent)
    }

    fun openBatterySettings() {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${appContext.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        appContext.startActivity(intent)
    }

    fun requestShizukuPermission() {
        shizukuExecutor.requestPermissionIfAvailable()
        refreshPermissions()
    }

    fun updateProvider(provider: LlmProvider) {
        settingsRepo.setProvider(provider)
        _settings.value = _settings.value.copy(provider = provider)
    }

    fun updateGroqKey(key: String) {
        settingsRepo.setGroqKey(key)
        _settings.value = _settings.value.copy(groqKey = key)
    }

    fun updateOpenRouterKey(key: String) {
        settingsRepo.setOpenRouterKey(key)
        _settings.value = _settings.value.copy(openRouterKey = key)
    }

    fun updateModelOverride(model: String) {
        settingsRepo.setModelOverride(model)
        _settings.value = _settings.value.copy(modelOverride = model)
    }

    fun updateWakeWord(enabled: Boolean) {
        settingsRepo.setWakeWordEnabled(enabled)
        _settings.value = _settings.value.copy(wakeWordEnabled = enabled)
    }

    fun updateConfirmationRequired(required: Boolean) {
        settingsRepo.setConfirmationRequired(required)
        _settings.value = _settings.value.copy(confirmationRequired = required)
    }

    fun updateDryRun(enabled: Boolean) {
        settingsRepo.setDryRun(enabled)
        _settings.value = _settings.value.copy(dryRun = enabled)
    }

    fun updateRepoSlug(repo: String) {
        settingsRepo.setUpdateRepo(repo)
        _settings.value = _settings.value.copy(updateRepo = repo)
    }

    fun checkAndInstallUpdate() {
        if (_isUpdating.value) return
        viewModelScope.launch {
            _isUpdating.value = true
            _updateStatus.value = "Checking GitHub releases..."
            when (val res = appUpdater.checkForUpdate(_settings.value.updateRepo, BuildConfig.VERSION_NAME)) {
                is UpdateCheckResult.UpToDate -> {
                    _updateStatus.value = "Up to date (v${res.currentVersion})."
                }
                is UpdateCheckResult.Error -> {
                    _updateStatus.value = res.message
                }
                is UpdateCheckResult.UpdateAvailable -> {
                    _updateStatus.value = "Downloading v${res.latestVersion}..."
                    val installRes = appUpdater.downloadAndInstallApk(appContext, res.downloadUrl)
                    _updateStatus.value = installRes.getOrElse { "Install error: ${it.message}" }
                }
            }
            _isUpdating.value = false
        }
    }

    fun downloadReport() {
        viewModelScope.launch {
            _reportStatus.value = "Generating report..."
            refreshPermissions()
            val perms = _permissions.value
            val currentSettings = _settings.value
            val reportText = ReportExporter.buildReportText(
                appVersion = BuildConfig.VERSION_NAME,
                deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
                androidVersion = "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
                providerName = currentSettings.provider.displayName,
                modelOverride = currentSettings.modelOverride,
                llmKeyConfigured = currentSettings.groqKey.isNotBlank() || currentSettings.openRouterKey.isNotBlank(),
                lastLlmStatus = lastLlmStatus.value,
                dryRun = currentSettings.dryRun,
                permissionsSummary = mapOf(
                    "micGranted" to perms.micGranted,
                    "notificationsGranted" to perms.notificationsGranted,
                    "contactsGranted" to perms.contactsGranted,
                    "overlayGranted" to perms.overlayGranted,
                    "accessibilityEnabled" to perms.accessibilityEnabled,
                    "batteryIgnored" to perms.batteryIgnored,
                    "shizukuRunning" to perms.shizukuRunning,
                    "shizukuPermitted" to perms.shizukuPermitted
                ),
                chatLog = chatLog.value,
                taskHistory = taskHistory.value
            )
            val saveRes = withContext(Dispatchers.IO) {
                ReportExporter.saveReportToDownloads(appContext, reportText)
            }
            _reportStatus.value = saveRes.fold(
                onSuccess = { path -> "Saved report to $path" },
                onFailure = { err -> "Failed to save report: ${err.message}" }
            )
        }
    }
}
