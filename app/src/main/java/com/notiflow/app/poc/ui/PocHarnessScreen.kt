package com.notiflow.app.poc.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.notiflow.app.poc.data.PocStateRepository
import com.notiflow.app.poc.dnd.DndController
import com.notiflow.app.poc.model.GroupHandlingStrategy
import com.notiflow.app.poc.model.InstalledAppInfo
import com.notiflow.app.poc.model.InterceptionLogEntry
import com.notiflow.app.poc.model.InterceptionOutcome
import com.notiflow.app.poc.model.SuppressionMode
import com.notiflow.app.poc.service.NotiflowListenerService
import com.notiflow.app.poc.synthetic.SyntheticNotificationEmitter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PocHarnessScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val config by PocStateRepository.configFlow.collectAsState()
    val listenerBound by PocStateRepository.listenerConnectedFlow.collectAsState()
    val dndStatusMessage by PocStateRepository.dndStatusMessageFlow.collectAsState()
    val logs by PocStateRepository.logsFlow.collectAsState()

    var listenerGranted by remember {
        mutableStateOf(PocStateRepository.isNotificationListenerEnabled(context))
    }
    var dndGranted by remember {
        mutableStateOf(PocStateRepository.isDndPolicyAccessGranted(context))
    }
    var postNotifGranted by remember {
        mutableStateOf(SyntheticNotificationEmitter.hasPostPermission(context))
    }

    var useThreeSecondDelay by remember { mutableStateOf(false) }
    var showAppPicker by remember { mutableStateOf(false) }
    var appSearchQuery by remember { mutableStateOf("") }
    var installedApps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }

    val postNotifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        postNotifGranted = granted
    }

    // Refresh OS permission checks each time user returns from Android Settings.
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                listenerGranted = PocStateRepository.isNotificationListenerEnabled(context)
                dndGranted = PocStateRepository.isDndPolicyAccessGranted(context)
                postNotifGranted = SyntheticNotificationEmitter.hasPostPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(context) {
        SyntheticNotificationEmitter.ensureChannels(context)
        installedApps = withContext(Dispatchers.IO) {
            PocStateRepository.queryInstalledLauncherApps(context)
        }
    }

    val filteredApps = remember(installedApps, appSearchQuery, config.mutedPackages) {
        val query = appSearchQuery.trim().lowercase(Locale.ROOT)
        val matching = if (query.isEmpty()) {
            installedApps
        } else {
            installedApps.filter {
                it.appName.lowercase(Locale.ROOT).contains(query) ||
                    it.packageName.lowercase(Locale.ROOT).contains(query)
            }
        }
        matching.sortedWith(
            compareByDescending<InstalledAppInfo> { config.mutedPackages.contains(it.packageName) }
                .thenBy { it.appName.lowercase(Locale.ROOT) }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Notiflow — Stage 0 Risk PoC",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. PERMISSIONS & LISTENER HEALTH
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "1. Permissions & Service Binding",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )

                        StatusRow(
                            label = "Notification Listener",
                            statusText = when {
                                listenerGranted && listenerBound -> "GRANTED & BOUND"
                                listenerGranted && !listenerBound -> "GRANTED (UNBOUND)"
                                else -> "NOT GRANTED"
                            },
                            isHealthy = listenerGranted && listenerBound
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    context.startActivity(
                                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                    )
                                }
                            ) {
                                Text("Listener Settings")
                            }
                            if (listenerGranted && !listenerBound) {
                                OutlinedButton(
                                    onClick = {
                                        NotificationListenerService.requestRebind(
                                            ComponentName(context, NotiflowListenerService::class.java)
                                        )
                                        Toast.makeText(
                                            context,
                                            "Requested OS listener rebind",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                ) {
                                    Text("Force Rebind")
                                }
                            }
                        }

                        if (!listenerGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            Text(
                                text = "Android 13+ Sideload Tip: If Notification Access is greyed out ('Restricted setting'), tap App Info -> top-right menu -> 'Allow restricted settings'.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(
                                onClick = {
                                    val intent = Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null)
                                    )
                                    context.startActivity(intent)
                                }
                            ) {
                                Text("Open Notiflow App Info")
                            }
                        }

                        HorizontalDivider()

                        StatusRow(
                            label = "DND Policy Access (Mode C)",
                            statusText = if (dndGranted) "GRANTED" else "NOT GRANTED",
                            isHealthy = dndGranted
                        )
                        Text(
                            text = "DND State: $dndStatusMessage",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    context.startActivity(
                                        Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                                    )
                                }
                            ) {
                                Text("DND Settings")
                            }
                            if (dndGranted) {
                                OutlinedButton(
                                    onClick = {
                                        DndController.enableQuietMode(context)
                                            .onFailure { err ->
                                                Toast.makeText(
                                                    context,
                                                    "DND error: ${err.message}",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                    }
                                ) {
                                    Text("Enable DND")
                                }
                                TextButton(
                                    onClick = { DndController.disableQuietMode(context) }
                                ) {
                                    Text("Disable DND")
                                }
                            }
                        }

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !postNotifGranted) {
                            HorizontalDivider()
                            StatusRow(
                                label = "Self-Test Emitter Permission",
                                statusText = "NEEDED FOR SYNTHETIC TESTS",
                                isHealthy = false
                            )
                            OutlinedButton(
                                onClick = {
                                    postNotifPermissionLauncher.launch(
                                        Manifest.permission.POST_NOTIFICATIONS
                                    )
                                }
                            ) {
                                Text("Grant POST_NOTIFICATIONS")
                            }
                        }
                    }
                }
            }

            // 2. SUPPRESSION STRATEGY & GROUP / ONGOING CONTROLS
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "2. Interception & Suppression Mode",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )

                        SuppressionMode.entries.forEach { mode ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectSuppressionMode(context, mode)
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = config.mode == mode,
                                    onClick = { selectSuppressionMode(context, mode) }
                                )
                                Column(modifier = Modifier.padding(start = 6.dp)) {
                                    Text(
                                        text = mode.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = mode.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        if (config.mode == SuppressionMode.MODE_A2_SNOOZE) {
                            Text(
                                text = "OS Snooze Duration (Auto-Resume Test):",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            val presets = listOf(
                                15_000L to "15s",
                                30_000L to "30s",
                                60_000L to "60s",
                                300_000L to "5m"
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                presets.forEach { (ms, label) ->
                                    FilterChip(
                                        selected = config.snoozeDurationMs == ms,
                                        onClick = {
                                            PocStateRepository.updateConfig {
                                                it.copy(snoozeDurationMs = ms)
                                            }
                                        },
                                        label = { Text(label) }
                                    )
                                }
                            }
                        }

                        HorizontalDivider()

                        Text(
                            text = "Grouped Notification Strategy:",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        GroupHandlingStrategy.entries.forEach { strategy ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        PocStateRepository.updateConfig {
                                            it.copy(groupStrategy = strategy)
                                        }
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = config.groupStrategy == strategy,
                                    onClick = {
                                        PocStateRepository.updateConfig {
                                            it.copy(groupStrategy = strategy)
                                        }
                                    }
                                )
                                Column(modifier = Modifier.padding(start = 6.dp)) {
                                    Text(
                                        text = strategy.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = strategy.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        HorizontalDivider()

                        ToggleSettingRow(
                            title = "Intercept Notiflow synthetic self-tests",
                            subtitle = "Applies active suppression mode to Section 3 test notifications.",
                            checked = config.interceptOwnSyntheticNotifications,
                            onCheckedChange = { checked ->
                                PocStateRepository.updateConfig {
                                    it.copy(interceptOwnSyntheticNotifications = checked)
                                }
                            }
                        )

                        ToggleSettingRow(
                            title = "Experimental: Attempt cancel on Ongoing / FGS",
                            subtitle = "Tests whether this Android build rejects cancelNotification on persistent flags.",
                            checked = config.attemptCancelOngoingExperimental,
                            onCheckedChange = { checked ->
                                PocStateRepository.updateConfig {
                                    it.copy(attemptCancelOngoingExperimental = checked)
                                }
                            }
                        )
                    }
                }
            }

            // 3. SYNTHETIC SELF-TEST NOTIFICATION EMITTERS
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "3. Synthetic Self-Test Emitters",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )

                        ToggleSettingRow(
                            title = "3-second delay (Background / Lock-Screen test)",
                            subtitle = "Tap an emitter, then press Home or lock phone to check real heads-up & sound.",
                            checked = useThreeSecondDelay,
                            onCheckedChange = { useThreeSecondDelay = it }
                        )

                        val delayMs = if (useThreeSecondDelay) 3_000L else 0L

                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                notifyScheduledIfDelayed(context, useThreeSecondDelay)
                                SyntheticNotificationEmitter.emitHighPriorityAlert(context, delayMs)
                            }
                        ) {
                            Text("Test A: High-Priority Alert (Sound + Heads-Up)")
                        }

                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                notifyScheduledIfDelayed(context, useThreeSecondDelay)
                                SyntheticNotificationEmitter.emitGroupedChatBurst(context, delayMs)
                            }
                        ) {
                            Text("Test B: Grouped Burst (3 Msgs + Summary)")
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    notifyScheduledIfDelayed(context, useThreeSecondDelay)
                                    SyntheticNotificationEmitter.emitOngoingNotification(
                                        context,
                                        delayMs
                                    )
                                }
                            ) {
                                Text("Test C: Ongoing")
                            }
                            TextButton(
                                onClick = {
                                    SyntheticNotificationEmitter.clearOngoingNotification(context)
                                }
                            ) {
                                Text("Clear Ongoing")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    notifyScheduledIfDelayed(context, useThreeSecondDelay)
                                    SyntheticNotificationEmitter.startForegroundServiceTest(
                                        context,
                                        delayMs
                                    )
                                }
                            ) {
                                Text("Test D: 15s Foreground Svc")
                            }
                            TextButton(
                                onClick = {
                                    SyntheticNotificationEmitter.stopForegroundServiceTest(context)
                                }
                            ) {
                                Text("Stop FGS")
                            }
                        }
                    }
                }
            }

            // 4. TARGET INSTALLED APPS ("SUPPRESS NOW" TOGGLES)
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "4. Real App Suppression Toggles (${config.mutedPackages.size} muted)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Select WhatsApp, Instagram, X, Gmail, etc. to validate real third-party notifications.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(onClick = { showAppPicker = !showAppPicker }) {
                                Text(if (showAppPicker) "Hide Apps" else "Select Apps")
                            }
                        }

                        if (config.mutedPackages.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Active: " + config.mutedPackages.joinToString(", ") {
                                        PocStateRepository.resolveAppLabel(context, it)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = {
                                        PocStateRepository.updateConfig {
                                            it.copy(mutedPackages = emptySet())
                                        }
                                    }
                                ) {
                                    Text("Unmute All")
                                }
                            }
                        }

                        if (showAppPicker) {
                            OutlinedTextField(
                                value = appSearchQuery,
                                onValueChange = { appSearchQuery = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("Search installed apps (${installedApps.size})") }
                            )

                            filteredApps.take(40).forEach { app ->
                                val isMuted = config.mutedPackages.contains(app.packageName)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = app.appName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = app.packageName,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = isMuted,
                                        onCheckedChange = { checked ->
                                            PocStateRepository.updateConfig { current ->
                                                val updated = if (checked) {
                                                    current.mutedPackages + app.packageName
                                                } else {
                                                    current.mutedPackages - app.packageName
                                                }
                                                current.copy(mutedPackages = updated)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 5. LIVE DIAGNOSTIC TELEMETRY & EXPORT
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "5. Live Interception Log (${logs.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Row {
                                OutlinedButton(
                                    onClick = {
                                        val report = PocStateRepository.buildMarkdownReport(context)
                                        val clipboard = context.getSystemService(
                                            Context.CLIPBOARD_SERVICE
                                        ) as? ClipboardManager
                                        clipboard?.setPrimaryClip(
                                            ClipData.newPlainText(
                                                "Notiflow Stage 0 Report",
                                                report
                                            )
                                        )
                                        Toast.makeText(
                                            context,
                                            "Copied Stage 0 Markdown Report to clipboard!",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                ) {
                                    Text("Copy Report")
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                TextButton(onClick = { PocStateRepository.clearLogs() }) {
                                    Text("Clear")
                                }
                            }
                        }

                        if (logs.isEmpty()) {
                            Text(
                                text = "No intercepted events yet. Grant Notification Listener access above, then tap Test A or mute a real app.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            items(items = logs, key = { it.id }) { entry ->
                LogEntryCard(entry = entry)
            }

            item {
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

private fun selectSuppressionMode(context: Context, mode: SuppressionMode) {
    val previous = PocStateRepository.configFlow.value.mode
    PocStateRepository.updateConfig { it.copy(mode = mode) }
    if (mode == SuppressionMode.MODE_C_HYBRID_DND) {
        if (DndController.hasPolicyAccess(context)) {
            DndController.enableQuietMode(context)
        } else {
            Toast.makeText(
                context,
                "Grant DND Policy Access in Section 1 to activate Hybrid Quiet Mode",
                Toast.LENGTH_LONG
            ).show()
        }
    } else if (previous == SuppressionMode.MODE_C_HYBRID_DND) {
        DndController.disableQuietMode(context)
    }
}

private fun notifyScheduledIfDelayed(context: Context, delayed: Boolean) {
    if (delayed) {
        Toast.makeText(
            context,
            "Firing in 3s — lock screen or go Home now!",
            Toast.LENGTH_SHORT
        ).show()
    }
}

@Composable
private fun StatusRow(label: String, statusText: String, isHealthy: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        val badgeColor = if (isHealthy) Color(0xFF16A34A) else Color(0xFFDC2626)
        Text(
            text = statusText,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .background(badgeColor, RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun ToggleSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun LogEntryCard(entry: InterceptionLogEntry) {
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
    val timestamp = remember(entry.interceptTimeMs) {
        timeFormatter.format(Date(entry.interceptTimeMs))
    }

    val badgeColor = when (entry.outcome) {
        InterceptionOutcome.CANCEL_REQUESTED,
        InterceptionOutcome.SNOOZE_REQUESTED -> Color(0xFF0284C7)
        InterceptionOutcome.OBSERVED_ONLY,
        InterceptionOutcome.ALLOWED_NOT_MUTED -> Color(0xFF64748B)
        InterceptionOutcome.ERROR_EXCEPTION -> Color(0xFFDC2626)
        else -> Color(0xFFD97706)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$timestamp • ${entry.appLabel}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = entry.outcome.shortLabel,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .background(badgeColor, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }

            val removedText = if (entry.totalPostToRemovedMs != null) {
                "OS Removed: ${entry.totalPostToRemovedMs}ms (${entry.osRemovalReason})"
            } else {
                "OS Removed: pending / retained"
            }

            Text(
                text = "Post->Intercept: ${entry.postToInterceptMs}ms | API: ${entry.apiCallMicros}us | $removedText",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )

            Text(
                text = "Imp: ${entry.importanceLabel} | Sound/Vib: ${entry.hasSoundOrVibration} | Flags: ${entry.flagsSummary}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )

            val pruneSuffix = if (entry.prunedOrphanSummaryCount > 0) {
                " • Pruned ${entry.prunedOrphanSummaryCount} orphan summary"
            } else {
                ""
            }
            Text(
                text = "${entry.reasonNote}$pruneSuffix",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
