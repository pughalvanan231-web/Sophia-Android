package com.sophia.assistant.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sophia.assistant.model.LlmProvider
import com.sophia.assistant.model.TaskHistoryItem
import com.sophia.assistant.voice.AssistantState
import com.sophia.assistant.voice.ChatLogEntry

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SophiaTheme {
                SophiaAppScreen()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SophiaAppScreen(vm: SophiaViewModel = viewModel()) {
    val isServiceRunning by vm.isServiceRunning.collectAsState()
    val isMicActive by vm.isMicActive.collectAsState()
    val assistantState by vm.assistantState.collectAsState()
    val chatLog by vm.chatLog.collectAsState()
    val taskHistory by vm.taskHistory.collectAsState()
    val pendingConfirmation by vm.pendingConfirmation.collectAsState()
    val permissions by vm.permissions.collectAsState()
    val settings by vm.settings.collectAsState()
    val updateStatus by vm.updateStatus.collectAsState()
    val isUpdating by vm.isUpdating.collectAsState()
    val reportStatus by vm.reportStatus.collectAsState()
    val lastLlmStatus by vm.lastLlmStatus.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        vm.refreshPermissions()
    }

    LaunchedEffect(Unit) {
        val toRequest = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permissionLauncher.launch(toRequest)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    pendingConfirmation?.let { pending ->
        AlertDialog(
            onDismissRequest = { vm.resolveConfirmation(false) },
            title = { Text("Confirm Action") },
            text = {
                Text(
                    pending.intent.reply.ifBlank {
                        "Are you sure you want to execute '${pending.intent.action}'?"
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = { vm.resolveConfirmation(true) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.resolveConfirmation(false) }) {
                    Text("Cancel")
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Sophia Assistant", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (settings.dryRun) "DRY RUN MODE" else "Service: ${if (isServiceRunning) "Running" else "Stopped"}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (settings.dryRun) Color(0xFFFBBF24) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    TextButton(
                        onClick = { if (isServiceRunning) vm.stopService() else vm.startService() }
                    ) {
                        Text(if (isServiceRunning) "Stop" else "Start")
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Mic, contentDescription = "Assistant") },
                    label = { Text("Assistant") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Shield, contentDescription = "Setup") },
                    label = { Text("Setup") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.History, contentDescription = "History") },
                    label = { Text("History") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                    label = { Text("Settings") }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (selectedTab) {
                0 -> AssistantTab(
                    state = assistantState,
                    isMicActive = isMicActive,
                    chatLog = chatLog,
                    onToggleMic = { vm.toggleMic() },
                    onSendText = { vm.sendTextCommand(it) }
                )
                1 -> SetupTab(
                    permissions = permissions,
                    onRequestRuntimePerms = {
                        val perms = buildList {
                            add(Manifest.permission.RECORD_AUDIO)
                            add(Manifest.permission.READ_CONTACTS)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }.toTypedArray()
                        permissionLauncher.launch(perms)
                    },
                    onOpenAccessibility = { vm.openAccessibilitySettings() },
                    onOpenOverlay = { vm.openOverlaySettings() },
                    onOpenBattery = { vm.openBatterySettings() },
                    onRequestShizuku = { vm.requestShizukuPermission() },
                    onRefresh = { vm.refreshPermissions() }
                )
                2 -> HistoryTab(
                    history = taskHistory,
                    onRepeat = { vm.sendTextCommand(it.rawCommand) }
                )
                3 -> SettingsTab(
                    settings = settings,
                    updateStatus = updateStatus,
                    isUpdating = isUpdating,
                    reportStatus = reportStatus,
                    lastLlmStatus = lastLlmStatus,
                    onProviderChange = { vm.updateProvider(it) },
                    onGroqKeyChange = { vm.updateGroqKey(it) },
                    onOpenRouterKeyChange = { vm.updateOpenRouterKey(it) },
                    onModelChange = { vm.updateModelOverride(it) },
                    onWakeWordChange = { vm.updateWakeWord(it) },
                    onConfirmChange = { vm.updateConfirmationRequired(it) },
                    onDryRunChange = { vm.updateDryRun(it) },
                    onUpdateRepoChange = { vm.updateRepoSlug(it) },
                    onCheckUpdate = { vm.checkAndInstallUpdate() },
                    onDownloadReport = { vm.downloadReport() }
                )
            }
        }
    }
}

@Composable
private fun AssistantTab(
    state: AssistantState,
    isMicActive: Boolean,
    chatLog: List<ChatLogEntry>,
    onToggleMic: () -> Unit,
    onSendText: (String) -> Unit
) {
    var testInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SophiaOrb(state = state, isMicActive = isMicActive)
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = state.name,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.height(12.dp))

        FloatingActionButton(
            onClick = onToggleMic,
            containerColor = if (isMicActive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        ) {
            Icon(
                imageVector = if (isMicActive) Icons.Default.MicOff else Icons.Default.Mic,
                contentDescription = if (isMicActive) "Turn Mic Off" else "Turn Mic On"
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = testInput,
                onValueChange = { testInput = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Test command (e.g. open chrome)") }
            )
            Spacer(modifier = Modifier.width(8.dp))
            IconButton(
                onClick = {
                    val cmd = testInput.trim()
                    if (cmd.isNotEmpty()) {
                        onSendText(cmd)
                        testInput = ""
                    }
                }
            ) {
                Icon(Icons.Default.Send, contentDescription = "Send command")
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(chatLog, key = { it.id }) { entry ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (entry.isUser) {
                            MaterialTheme.colorScheme.surfaceVariant
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = if (entry.isUser) "You" else "Sophia",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (entry.isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(text = entry.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun SophiaOrb(state: AssistantState, isMicActive: Boolean) {
    val transition = rememberInfiniteTransition(label = "orb")
    val pulse by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = if (isMicActive || state != AssistantState.IDLE) 1.12f else 0.96f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orbScale"
    )

    val colors = when (state) {
        AssistantState.LISTENING, AssistantState.RECOGNIZING -> listOf(Color(0xFF4CC9F0), Color(0xFF4361EE))
        AssistantState.THINKING, AssistantState.EXECUTING -> listOf(Color(0xFF8B5CF6), Color(0xFFEC4899))
        AssistantState.SPEAKING -> listOf(Color(0xFF10B981), Color(0xFF3B82F6))
        AssistantState.IDLE -> listOf(Color(0xFF1F2937), Color(0xFF374151))
    }

    Box(
        modifier = Modifier
            .size(96.dp)
            .scale(pulse)
            .clip(CircleShape)
            .background(Brush.radialGradient(colors)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Mic,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(36.dp)
        )
    }
}

@Composable
private fun SetupTab(
    permissions: PermissionChecklistState,
    onRequestRuntimePerms: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenOverlay: () -> Unit,
    onOpenBattery: () -> Unit,
    onRequestShizuku: () -> Unit,
    onRefresh: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Permissions & Services", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onRefresh) { Text("Refresh") }
        }

        PermissionRow("Microphone", permissions.micGranted, "Grant", onRequestRuntimePerms)
        PermissionRow("Notifications", permissions.notificationsGranted, "Grant", onRequestRuntimePerms)
        PermissionRow("Contacts (Call by Name)", permissions.contactsGranted, "Grant", onRequestRuntimePerms)
        PermissionRow("Accessibility Service", permissions.accessibilityEnabled, "Settings", onOpenAccessibility)
        PermissionRow("Display Over Other Apps", permissions.overlayGranted, "Settings", onOpenOverlay)
        PermissionRow("Battery Optimization Ignored", permissions.batteryIgnored, "Allow", onOpenBattery)
        PermissionRow(
            title = "Shizuku (Optional Force-Stop/Shell)",
            granted = permissions.shizukuRunning && permissions.shizukuPermitted,
            buttonLabel = if (permissions.shizukuRunning) "Authorize" else "Not Running",
            onClick = onRequestShizuku
        )

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Redmi / MIUI / HyperOS Setup",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text("1. App Info -> Autostart: Enable ON", style = MaterialTheme.typography.bodyMedium)
                Text("2. App Info -> Battery Saver: No restrictions", style = MaterialTheme.typography.bodyMedium)
                Text("3. Recents -> Long-press Sophia -> Lock icon", style = MaterialTheme.typography.bodyMedium)
                Text("4. Settings -> Accessibility -> Downloaded apps -> Sophia Screen Automation: ON", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    buttonLabel: String,
    onClick: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (granted) Color(0xFF10B981) else Color(0xFFF59E0B)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.bodyMedium)
            }
            if (!granted) {
                OutlinedButton(onClick = onClick) {
                    Text(buttonLabel)
                }
            } else {
                Text("OK", color = Color(0xFF10B981), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun HistoryTab(
    history: List<TaskHistoryItem>,
    onRepeat: (TaskHistoryItem) -> Unit
) {
    if (history.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No tasks executed yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(history.reversed()) { item ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.rawCommand, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${item.intent.action} -> ${item.message}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (item.success) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                        )
                    }
                    TextButton(onClick = { onRepeat(item) }) {
                        Text("Repeat")
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(
    settings: SettingsUiState,
    updateStatus: String,
    isUpdating: Boolean,
    reportStatus: String,
    lastLlmStatus: String,
    onProviderChange: (LlmProvider) -> Unit,
    onGroqKeyChange: (String) -> Unit,
    onOpenRouterKeyChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onWakeWordChange: (Boolean) -> Unit,
    onConfirmChange: (Boolean) -> Unit,
    onDryRunChange: (Boolean) -> Unit,
    onUpdateRepoChange: (String) -> Unit,
    onCheckUpdate: () -> Unit,
    onDownloadReport: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("LLM Provider", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LlmProvider.entries.forEach { provider ->
                FilterChip(
                    selected = settings.provider == provider,
                    onClick = { onProviderChange(provider) },
                    label = { Text(provider.displayName) }
                )
            }
        }

        OutlinedTextField(
            value = settings.groqKey,
            onValueChange = onGroqKeyChange,
            label = { Text("Groq API Key") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = settings.openRouterKey,
            onValueChange = onOpenRouterKeyChange,
            label = { Text("OpenRouter API Key") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = settings.modelOverride,
            onValueChange = onModelChange,
            label = { Text("Model Override (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = "LLM Status: $lastLlmStatus",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        SettingSwitchRow(
            title = "Require Wake Word ('Sophia' / 'Sofia')",
            checked = settings.wakeWordEnabled,
            onCheckedChange = onWakeWordChange
        )
        SettingSwitchRow(
            title = "Confirm Destructive Actions",
            checked = settings.confirmationRequired,
            onCheckedChange = onConfirmChange
        )
        SettingSwitchRow(
            title = "Dry Run Mode (Log Only, No Execution)",
            checked = settings.dryRun,
            onCheckedChange = onDryRunChange
        )

        Spacer(modifier = Modifier.height(8.dp))
        Text("OTA App Updates (GitHub Releases)", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = settings.updateRepo,
            onValueChange = onUpdateRepoChange,
            label = { Text("GitHub Repo (owner/repo)") },
            placeholder = { Text("username/Sophia-Android") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = onCheckUpdate,
            enabled = !isUpdating,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (isUpdating) "Checking / Downloading..." else "Check & Install Update")
        }
        Text(
            text = updateStatus,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(8.dp))
        Text("Development & Diagnostics", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(
            onClick = onDownloadReport,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Download Report")
        }
        if (reportStatus.isNotBlank()) {
            Text(
                text = reportStatus,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
