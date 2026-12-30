package com.notiflow.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notiflow.app.data.NotiflowRepository
import com.notiflow.app.engine.RuleEvaluationEngine
import com.notiflow.app.engine.SoundRuleEvaluationEngine
import com.notiflow.app.model.ActiveRuleMatch
import com.notiflow.app.model.ActiveSoundRuleMatch
import com.notiflow.app.model.InstalledApp
import com.notiflow.app.model.RuleType
import com.notiflow.app.model.ScheduleRule
import com.notiflow.app.model.SoundMode
import com.notiflow.app.model.SoundScheduleRule
import com.notiflow.app.model.SoundScheduleType
import com.notiflow.app.model.SuppressionLogItem
import com.notiflow.app.service.SelfTestNotifier
import com.notiflow.app.ui.NotiflowUiState
import com.notiflow.app.ui.NotiflowViewModel
import com.notiflow.app.ui.components.AppAvatar
import com.notiflow.app.ui.components.AppAvatarStack
import com.notiflow.app.ui.components.QuickMuteBottomSheet
import com.notiflow.app.ui.components.StatusPill
import com.notiflow.app.ui.icons.NotiflowIcons
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class MainTab(val label: String) {
    SCHEDULES("Schedules"),
    SOUND("Sound"),
    APPS("Apps"),
    ACTIVITY("Activity")
}

private enum class AppFilterChip(val label: String) {
    ALL("All Apps"),
    MUTED_NOW("Muted Now"),
    HAS_RULES("Scheduled")
}

private data class EditorLaunchRequest(
    val existingRule: ScheduleRule? = null,
    val preselectedPackages: Set<String> = emptySet(),
    val initialRuleType: RuleType = RuleType.RECURRING_TIME
)

private data class SoundEditorLaunchRequest(
    val existingRule: SoundScheduleRule? = null,
    val initialType: SoundScheduleType = SoundScheduleType.DAILY_RECURRING
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotiflowMainScreen(viewModel: NotiflowViewModel) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var activeTabName by rememberSaveable { mutableStateOf(MainTab.SCHEDULES.name) }
    val activeTab = runCatching { MainTab.valueOf(activeTabName) }.getOrDefault(MainTab.SCHEDULES)

    var editorRequest by remember { mutableStateOf<EditorLaunchRequest?>(null) }
    var soundEditorRequest by remember { mutableStateOf<SoundEditorLaunchRequest?>(null) }
    var quickMuteTargetApp by remember { mutableStateOf<InstalledApp?>(null) }

    // Full-screen onboarding gate on very first launch before permission is granted
    if (!uiState.listenerAccessGranted && !uiState.onboardingDismissed) {
        OnboardingWelcomeScreen(
            context = context,
            onExploreFirst = { viewModel.dismissOnboarding() }
        )
        return
    }

    // Full-screen Schedule Creator / Editor modal
    val currentEditor = editorRequest
    if (currentEditor != null) {
        ScheduleEditorScreen(
            initialRule = currentEditor.existingRule,
            preselectedPackages = currentEditor.preselectedPackages,
            initialRuleType = currentEditor.initialRuleType,
            installedApps = uiState.installedApps,
            onCancel = { editorRequest = null },
            onSave = { rule ->
                viewModel.saveRule(rule) {
                    editorRequest = null
                    scope.launch {
                        snackbarHostState.showSnackbar("Saved \"${rule.title}\"")
                    }
                }
            },
            onDelete = { ruleId ->
                viewModel.deleteRule(ruleId)
                editorRequest = null
                scope.launch {
                    snackbarHostState.showSnackbar("Schedule deleted")
                }
            }
        )
        return
    }

    // Full-screen Sound Mode Profile Creator / Editor modal
    val currentSoundEditor = soundEditorRequest
    if (currentSoundEditor != null) {
        SoundScheduleEditorScreen(
            initialRule = currentSoundEditor.existingRule,
            initialScheduleType = currentSoundEditor.initialType,
            defaultOutsideMode = uiState.defaultOutsideSoundMode,
            onCancel = { soundEditorRequest = null },
            onSave = { soundRule ->
                viewModel.saveSoundRule(soundRule) {
                    soundEditorRequest = null
                    scope.launch {
                        snackbarHostState.showSnackbar("Saved \"${soundRule.title}\"")
                    }
                }
            },
            onDelete = { ruleId ->
                viewModel.deleteSoundRule(ruleId)
                soundEditorRequest = null
                scope.launch {
                    snackbarHostState.showSnackbar("Sound profile deleted")
                }
            }
        )
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = NotiflowIcons.BellSlash,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "Notiflow",
                                style = MaterialTheme.typography.titleLarge
                            )
                            val topActiveSound = uiState.activeSoundMatch
                            Text(
                                text = when {
                                    activeTab == MainTab.SOUND && topActiveSound != null ->
                                        "Sound profile active • ${topActiveSound.rule.targetMode.title}"
                                    !uiState.listenerAccessGranted && activeTab != MainTab.SOUND ->
                                        "Notification access needed"
                                    uiState.globalPaused && activeTab == MainTab.SCHEDULES ->
                                        "All app schedules paused"
                                    uiState.currentlyMutedApps.isNotEmpty() && topActiveSound != null ->
                                        "${uiState.currentlyMutedApps.size} app(s) muted • ${topActiveSound.rule.targetMode.title}"
                                    uiState.currentlyMutedApps.isNotEmpty() ->
                                        "${uiState.currentlyMutedApps.size} app(s) muted right now"
                                    topActiveSound != null ->
                                        "${topActiveSound.rule.targetMode.title} profile active"
                                    else -> "Active & protecting your focus"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            when (activeTab) {
                MainTab.SCHEDULES -> {
                    ExtendedFloatingActionButton(
                        onClick = { editorRequest = EditorLaunchRequest() },
                        icon = { Icon(Icons.Default.Add, contentDescription = null) },
                        text = { Text("New Schedule") },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                }
                MainTab.SOUND -> {
                    ExtendedFloatingActionButton(
                        onClick = { soundEditorRequest = SoundEditorLaunchRequest() },
                        icon = { Icon(Icons.Default.Add, contentDescription = null) },
                        text = { Text("New Sound Profile") },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                }
                else -> Unit
            }
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = activeTab == MainTab.SCHEDULES,
                    onClick = { activeTabName = MainTab.SCHEDULES.name },
                    icon = { Icon(NotiflowIcons.ScheduleClock, contentDescription = null) },
                    label = { Text(MainTab.SCHEDULES.label) }
                )
                NavigationBarItem(
                    selected = activeTab == MainTab.SOUND,
                    onClick = { activeTabName = MainTab.SOUND.name },
                    icon = { Icon(NotiflowIcons.VolumeSound, contentDescription = null) },
                    label = { Text(MainTab.SOUND.label) }
                )
                NavigationBarItem(
                    selected = activeTab == MainTab.APPS,
                    onClick = { activeTabName = MainTab.APPS.name },
                    icon = { Icon(NotiflowIcons.AppsGrid, contentDescription = null) },
                    label = { Text(MainTab.APPS.label) }
                )
                NavigationBarItem(
                    selected = activeTab == MainTab.ACTIVITY,
                    onClick = { activeTabName = MainTab.ACTIVITY.name },
                    icon = { Icon(NotiflowIcons.ActivityPulse, contentDescription = null) },
                    label = { Text(MainTab.ACTIVITY.label) }
                )
            }
        }
    ) { innerPadding ->
        when (activeTab) {
            MainTab.SCHEDULES -> SchedulesDashboardTab(
                uiState = uiState,
                contentPadding = innerPadding,
                onToggleGlobalPause = { paused -> viewModel.setGlobalPaused(paused) },
                onResumeAppNow = { pkg, label ->
                    viewModel.resumeAppImmediately(pkg)
                    scope.launch {
                        snackbarHostState.showSnackbar("Resumed notifications for $label")
                    }
                },
                onToggleRule = { ruleId, enabled -> viewModel.setRuleEnabled(ruleId, enabled) },
                onEditRule = { rule ->
                    editorRequest = EditorLaunchRequest(existingRule = rule)
                },
                onOpenNewSchedule = { editorRequest = EditorLaunchRequest() },
                onJumpToAppsTab = { activeTabName = MainTab.APPS.name }
            )

            MainTab.SOUND -> SoundProfilesDashboardTab(
                uiState = uiState,
                contentPadding = innerPadding,
                onToggleSoundPaused = { paused -> viewModel.setSoundSchedulesPaused(paused) },
                onSelectDefaultOutsideMode = { mode ->
                    viewModel.setDefaultOutsideSoundMode(mode)
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            "Default outside mode set to ${mode.title}"
                        )
                    }
                },
                onToggleSoundRule = { ruleId, enabled ->
                    viewModel.setSoundRuleEnabled(ruleId, enabled)
                },
                onEditSoundRule = { rule ->
                    soundEditorRequest = SoundEditorLaunchRequest(existingRule = rule)
                },
                onOpenNewSoundProfile = {
                    soundEditorRequest = SoundEditorLaunchRequest(
                        initialType = SoundScheduleType.DAILY_RECURRING
                    )
                },
                onOpenNewFixedWindow = {
                    soundEditorRequest = SoundEditorLaunchRequest(
                        initialType = SoundScheduleType.FIXED_TIME_WINDOW
                    )
                }
            )

            MainTab.APPS -> AppsDirectoryTab(
                uiState = uiState,
                contentPadding = innerPadding,
                onOpenQuickMute = { app -> quickMuteTargetApp = app },
                onCreateScheduleForApp = { app ->
                    editorRequest = EditorLaunchRequest(
                        preselectedPackages = setOf(app.packageName),
                        initialRuleType = RuleType.RECURRING_TIME
                    )
                }
            )

            MainTab.ACTIVITY -> ActivityAndTestTab(
                uiState = uiState,
                contentPadding = innerPadding,
                onClearHistory = {
                    viewModel.clearHistory()
                    scope.launch { snackbarHostState.showSnackbar("Cleared activity log") }
                },
                onReconnectListener = {
                    NotiflowRepository.requestListenerRebindIfPermitted(context)
                    Toast.makeText(context, "Requested listener reconnection", Toast.LENGTH_SHORT)
                        .show()
                }
            )
        }
    }

    val targetQuickMuteApp = quickMuteTargetApp
    if (targetQuickMuteApp != null) {
        val activeMatch = uiState.currentlyMutedApps[targetQuickMuteApp.packageName]
        QuickMuteBottomSheet(
            app = targetQuickMuteApp,
            activeMatch = activeMatch,
            now = uiState.now,
            onDismiss = { quickMuteTargetApp = null },
            onSelectUntilMillis = { untilMs ->
                viewModel.applyQuickMute(targetQuickMuteApp, untilMs) {
                    val resumeBadge = RuleEvaluationEngine.formatResumeBadge(untilMs, uiState.now)
                    quickMuteTargetApp = null
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            "Muted ${targetQuickMuteApp.label} • $resumeBadge"
                        )
                    }
                }
            },
            onResumeNow = {
                viewModel.resumeAppImmediately(targetQuickMuteApp.packageName)
                quickMuteTargetApp = null
                scope.launch {
                    snackbarHostState.showSnackbar(
                        "Resumed notifications for ${targetQuickMuteApp.label}"
                    )
                }
            },
            onOpenCustomDateTime = {
                val pkg = targetQuickMuteApp.packageName
                quickMuteTargetApp = null
                editorRequest = EditorLaunchRequest(
                    preselectedPackages = setOf(pkg),
                    initialRuleType = RuleType.ONE_TIME_UNTIL
                )
            },
            onOpenRecurringSchedule = {
                val pkg = targetQuickMuteApp.packageName
                quickMuteTargetApp = null
                editorRequest = EditorLaunchRequest(
                    preselectedPackages = setOf(pkg),
                    initialRuleType = RuleType.RECURRING_TIME
                )
            }
        )
    }
}

@Composable
private fun OnboardingWelcomeScreen(
    context: Context,
    onExploreFirst: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = NotiflowIcons.ShieldCheck,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(34.dp)
                    )
                }

                Text(
                    text = "Take control of your app notifications",
                    style = MaterialTheme.typography.headlineSmall
                )

                Text(
                    text = "Schedule quiet hours for specific apps, mute distractions until a chosen date, and automatically resume notifications when your window ends.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OnboardingBullet(
                            title = "100% On-Device & Private",
                            body = "Notiflow requests zero internet access. Notification content is never collected or transmitted."
                        )
                        OnboardingBullet(
                            title = "Calls & Alarms Protected",
                            body = "Incoming voice calls, alarms, and active media/navigation services are never dismissed."
                        )
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            OnboardingBullet(
                                title = "Android 13+ Quick Tip",
                                body = "If Notification Access says 'Restricted setting', tap Step 1 below -> top-right menu (⋮) -> 'Allow restricted settings', then enable access in Step 2."
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    OutlinedButton(
                        onClick = { openAppInfoSettings(context) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Step 1: Open App Info (If Restricted)")
                    }
                }
                Button(
                    onClick = { openNotificationListenerSettings(context) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            "Step 2: Grant Notification Access"
                        } else {
                            "Grant Notification Access"
                        }
                    )
                }
                TextButton(
                    onClick = onExploreFirst,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Set Up Schedules First")
                }
            }
        }
    }
}

@Composable
private fun OnboardingBullet(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SchedulesDashboardTab(
    uiState: NotiflowUiState,
    contentPadding: PaddingValues,
    onToggleGlobalPause: (Boolean) -> Unit,
    onResumeAppNow: (String, String) -> Unit,
    onToggleRule: (Long, Boolean) -> Unit,
    onEditRule: (ScheduleRule) -> Unit,
    onOpenNewSchedule: () -> Unit,
    onJumpToAppsTab: () -> Unit
) {
    val context = LocalContext.current
    val activeEnabledRulesCount = uiState.rules.count { it.isEnabled }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Permission setup banner if Notification Access isn't active yet
        if (!uiState.listenerAccessGranted) {
            item {
                PermissionActionBanner(context = context)
            }
        }

        // Hero summary & Master Switch card
        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (uiState.globalPaused) {
                        MaterialTheme.colorScheme.surfaceVariant
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    }
                )
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (uiState.globalPaused) {
                                    "All Rules Paused"
                                } else {
                                    "Schedule Protection Active"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = if (uiState.globalPaused) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                }
                            )
                            Text(
                                text = if (uiState.globalPaused) {
                                    "Notifications are temporarily allowed for all apps"
                                } else {
                                    "Automatically muting & restoring apps on schedule"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (uiState.globalPaused) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                }
                            )
                        }
                        Switch(
                            checked = !uiState.globalPaused,
                            onCheckedChange = { active -> onToggleGlobalPause(!active) }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MetricTile(
                            value = uiState.currentlyMutedApps.size.toString(),
                            label = "Muted Now",
                            modifier = Modifier.weight(1f)
                        )
                        MetricTile(
                            value = activeEnabledRulesCount.toString(),
                            label = "Enabled Rules",
                            modifier = Modifier.weight(1f)
                        )
                        MetricTile(
                            value = uiState.todaySuppressedCount.toString(),
                            label = "Caught Today",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Currently Muted Right Now section
        if (uiState.currentlyMutedApps.isNotEmpty()) {
            item {
                Text(
                    text = "Currently Muted",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            val activeEntries = uiState.currentlyMutedApps.entries.toList()
            items(items = activeEntries, key = { "muted_${it.key}" }) { (pkg, match) ->
                val label = NotiflowRepository.resolveAppLabel(context, pkg)
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AppAvatar(packageName = pkg, appLabel = label, size = 40.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val resumeLabel = RuleEvaluationEngine.formatResumeBadge(
                                match.endsAtMillis,
                                uiState.now
                            )
                            val vipCount = match.rule.bypassKeywords.size
                            Text(
                                text = if (vipCount > 0) {
                                    "$resumeLabel • $vipCount VIP exception(s)"
                                } else {
                                    resumeLabel
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        OutlinedButton(onClick = { onResumeAppNow(pkg, label) }) {
                            Text("Resume")
                        }
                    }
                }
            }
        }

        // Saved Schedules Header
        item {
            Text(
                text = "Your Schedules (${uiState.rules.size})",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        if (uiState.rules.isEmpty()) {
            item {
                EmptySchedulesCard(
                    onCreateSchedule = onOpenNewSchedule,
                    onQuickMuteApp = onJumpToAppsTab
                )
            }
        } else {
            items(items = uiState.rules, key = { it.id }) { rule ->
                val activeMatch = if (!uiState.globalPaused) {
                    RuleEvaluationEngine.evaluateRuleAt(rule, uiState.now)
                } else {
                    null
                }
                ScheduleRuleCard(
                    rule = rule,
                    activeMatch = activeMatch,
                    nowMillis = uiState.now.toInstant().toEpochMilli(),
                    onToggleEnabled = { enabled -> onToggleRule(rule.id, enabled) },
                    onClickEdit = { onEditRule(rule) }
                )
            }
        }
    }
}

@Composable
private fun PermissionActionBanner(context: Context) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Enable Notification Access to Activate Schedules",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Text(
                text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    "On Android 13+, if the switch is restricted, open App Info -> top-right menu (⋮) -> 'Allow restricted settings', then enable Notiflow in Notification Access."
                } else {
                    "Grant Notification Access so Notiflow can silence notifications during your active schedules."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    OutlinedButton(onClick = { openAppInfoSettings(context) }) {
                        Text("1. App Info")
                    }
                }
                Button(onClick = { openNotificationListenerSettings(context) }) {
                    Text(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            "2. Grant Access"
                        } else {
                            "Grant Access"
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun EmptySchedulesCard(
    onCreateSchedule: () -> Unit,
    onQuickMuteApp: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = NotiflowIcons.ScheduleClock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = "No schedules yet",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "Set quiet hours like Twitter/X Night Mode (8 PM–8 AM) or Instagram Work Focus (9 AM–6 PM), or quick-mute any app in two taps.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onQuickMuteApp) {
                    Text("Quick Mute App")
                }
                Button(onClick = onCreateSchedule) {
                    Text("Create Schedule")
                }
            }
        }
    }
}

@Composable
private fun ScheduleRuleCard(
    rule: ScheduleRule,
    activeMatch: ActiveRuleMatch?,
    nowMillis: Long,
    onToggleEnabled: (Boolean) -> Unit,
    onClickEdit: () -> Unit
) {
    val isExpiredOneTime = rule.isExpiredOneTime(nowMillis)
    val (statusLabel, pillBg, pillFg) = when {
        activeMatch != null -> Triple(
            "MUTED NOW",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        isExpiredOneTime -> Triple(
            "COMPLETED",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
        !rule.isEnabled -> Triple(
            "PAUSED",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
        else -> Triple(
            "SCHEDULED",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.5.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClickEdit)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    AppAvatarStack(packages = rule.targetPackages)
                    StatusPill(
                        text = statusLabel,
                        containerColor = pillBg,
                        contentColor = pillFg
                    )
                }
                Switch(
                    checked = rule.isEnabled && !isExpiredOneTime,
                    onCheckedChange = { checked ->
                        if (isExpiredOneTime && checked) {
                            // Expired one-time mute needs a new future time via editor
                            onClickEdit()
                        } else {
                            onToggleEnabled(checked)
                        }
                    }
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = rule.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = RuleEvaluationEngine.formatRuleScheduleSummary(rule),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (rule.bypassKeywords.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        Icon(
                            imageVector = NotiflowIcons.ShieldCheck,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = RuleEvaluationEngine.formatVipSummary(rule.bypassKeywords),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${rule.behavior.title} • ${rule.suppressedCount} muted",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit",
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Edit",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun AppsDirectoryTab(
    uiState: NotiflowUiState,
    contentPadding: PaddingValues,
    onOpenQuickMute: (InstalledApp) -> Unit,
    onCreateScheduleForApp: (InstalledApp) -> Unit
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilterName by rememberSaveable { mutableStateOf(AppFilterChip.ALL.name) }
    val selectedFilter = runCatching { AppFilterChip.valueOf(selectedFilterName) }
        .getOrDefault(AppFilterChip.ALL)

    val ruleCountByPackage = remember(uiState.rules) {
        val counts = mutableMapOf<String, Int>()
        uiState.rules.forEach { rule ->
            rule.targetPackages.forEach { pkg ->
                counts[pkg] = (counts[pkg] ?: 0) + 1
            }
        }
        counts
    }

    val filteredApps = remember(
        uiState.installedApps,
        searchQuery,
        selectedFilter,
        uiState.currentlyMutedApps,
        ruleCountByPackage
    ) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        uiState.installedApps.filter { app ->
            val matchesQuery = q.isEmpty() ||
                app.label.lowercase(Locale.ROOT).contains(q) ||
                app.packageName.lowercase(Locale.ROOT).contains(q)
            val matchesFilter = when (selectedFilter) {
                AppFilterChip.ALL -> true
                AppFilterChip.MUTED_NOW -> uiState.currentlyMutedApps.containsKey(app.packageName)
                AppFilterChip.HAS_RULES -> (ruleCountByPackage[app.packageName] ?: 0) > 0
            }
            matchesQuery && matchesFilter
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .padding(horizontal = 16.dp)
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear search")
                    }
                }
            },
            placeholder = { Text("Search WhatsApp, Instagram, X, games...") }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AppFilterChip.entries.forEach { chip ->
                FilterChip(
                    selected = selectedFilter == chip,
                    onClick = { selectedFilterName = chip.name },
                    label = { Text(chip.label) }
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(items = filteredApps, key = { it.packageName }) { app ->
                val activeMatch = uiState.currentlyMutedApps[app.packageName]
                val totalRules = ruleCountByPackage[app.packageName] ?: 0

                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenQuickMute(app) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AppAvatar(
                            packageName = app.packageName,
                            appLabel = app.label,
                            size = 44.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val subText = when {
                                activeMatch != null -> RuleEvaluationEngine.formatResumeBadge(
                                    activeMatch.endsAtMillis,
                                    uiState.now
                                )
                                totalRules > 0 -> "$totalRules schedule(s) configured"
                                else -> "Notifications allowed"
                            }
                            Text(
                                text = subText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (activeMatch != null) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }

                        Button(
                            onClick = { onOpenQuickMute(app) },
                            colors = if (activeMatch != null) {
                                ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            } else {
                                ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (activeMatch != null) "Muted" else "Mute",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }

                        IconButton(onClick = { onCreateScheduleForApp(app) }) {
                            Icon(
                                imageVector = NotiflowIcons.ScheduleClock,
                                contentDescription = "Schedule ${app.label}",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

private enum class PendingSelfTestMode {
    IMMEDIATE_SUPPRESS,
    DELAYED_SUPPRESS,
    VIP_BYPASS
}

@Composable
private fun ActivityAndTestTab(
    uiState: NotiflowUiState,
    contentPadding: PaddingValues,
    onClearHistory: () -> Unit,
    onReconnectListener: () -> Unit
) {
    val context = LocalContext.current
    var postPermissionGranted by remember {
        mutableStateOf(SelfTestNotifier.hasPostNotificationPermission(context))
    }
    var pendingTestMode by remember { mutableStateOf(PendingSelfTestMode.IMMEDIATE_SUPPRESS) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        postPermissionGranted = granted
        if (granted) {
            when (pendingTestMode) {
                PendingSelfTestMode.IMMEDIATE_SUPPRESS ->
                    SelfTestNotifier.sendVerificationNotification(context, 0L)
                PendingSelfTestMode.DELAYED_SUPPRESS ->
                    SelfTestNotifier.sendVerificationNotification(context, 3_000L)
                PendingSelfTestMode.VIP_BYPASS ->
                    SelfTestNotifier.sendVipBypassVerificationNotification(context, 0L)
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Service health & instant self-test verification card
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.5.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Protection Health & Quick Test",
                            style = MaterialTheme.typography.titleMedium
                        )
                        val healthy = uiState.listenerAccessGranted && uiState.listenerServiceBound
                        StatusPill(
                            text = when {
                                healthy -> "CONNECTED"
                                uiState.listenerAccessGranted -> "RECONNECTING"
                                else -> "ACCESS OFF"
                            },
                            containerColor = if (healthy) {
                                Color(0xFFDCFCE7)
                            } else {
                                Color(0xFFFEE2E2)
                            },
                            contentColor = if (healthy) {
                                Color(0xFF166534)
                            } else {
                                Color(0xFF991B1B)
                            }
                        )
                    }

                    Text(
                        text = "Tap below to emit a test notification and confirm Notiflow intercepts and clears it on your device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            modifier = Modifier.weight(1f),
                            onClick = {
                                pendingTestMode = PendingSelfTestMode.IMMEDIATE_SUPPRESS
                                if (
                                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    !SelfTestNotifier.hasPostNotificationPermission(context)
                                ) {
                                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    SelfTestNotifier.sendVerificationNotification(context, 0L)
                                    Toast.makeText(
                                        context,
                                        "Sent test notification!",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Notifications,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Now")
                        }

                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            onClick = {
                                pendingTestMode = PendingSelfTestMode.DELAYED_SUPPRESS
                                if (
                                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    !SelfTestNotifier.hasPostNotificationPermission(context)
                                ) {
                                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    SelfTestNotifier.sendVerificationNotification(context, 3_000L)
                                    Toast.makeText(
                                        context,
                                        "Firing in 3s — lock screen or press Home!",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        ) {
                            Text("3s Lock Test")
                        }
                    }

                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            pendingTestMode = PendingSelfTestMode.VIP_BYPASS
                            if (
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !SelfTestNotifier.hasPostNotificationPermission(context)
                            ) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                SelfTestNotifier.sendVipBypassVerificationNotification(context, 0L)
                                Toast.makeText(
                                    context,
                                    "Sent VIP test alert — should appear in your notification shade!",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    ) {
                        Icon(
                            imageVector = NotiflowIcons.ShieldCheck,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Test VIP Bypass (OTP / Mom)")
                    }

                    if (uiState.listenerAccessGranted && !uiState.listenerServiceBound) {
                        OutlinedButton(
                            onClick = onReconnectListener,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Reconnect Notification Listener")
                        }
                    }

                    HorizontalDivider()

                    Text(
                        text = "Privacy guarantee: Notiflow operates 100% offline. Only app names and timestamps are counted below—message text is never read or saved.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Recent Activity header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Recent Suppressed Activity (${uiState.recentLogs.size})",
                    style = MaterialTheme.typography.titleMedium
                )
                if (uiState.recentLogs.isNotEmpty()) {
                    TextButton(onClick = onClearHistory) {
                        Text("Clear")
                    }
                }
            }
        }

        if (uiState.recentLogs.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Text(
                        text = "No suppressed notifications recorded yet. Tap 'Test Now' above or mute an app to see live activity here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }
        } else {
            items(items = uiState.recentLogs, key = { it.id }) { log ->
                SuppressionLogRow(item = log)
            }
        }
    }
}

@Composable
private fun SuppressionLogRow(item: SuppressionLogItem) {
    val formatter = remember { DateTimeFormatter.ofPattern("MMM d, h:mm:ss a", Locale.US) }
    val timeText = remember(item.timestampMillis) {
        Instant.ofEpochMilli(item.timestampMillis)
            .atZone(ZoneId.systemDefault())
            .format(formatter)
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AppAvatar(packageName = item.packageName, appLabel = item.appLabel, size = 38.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.appLabel,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${item.ruleTitle} • $timeText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            StatusPill(
                text = item.actionLabel.uppercase(Locale.US),
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

private fun openNotificationListenerSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.onFailure {
        Toast.makeText(
            context,
            "Open Settings -> Notifications -> Notification Access",
            Toast.LENGTH_LONG
        ).show()
    }
}

private fun openAppInfoSettings(context: Context) {
    runCatching {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

private fun openDndPolicyAccessSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.onFailure {
        Toast.makeText(
            context,
            "Open Settings -> Apps -> Special app access -> Do Not Disturb access",
            Toast.LENGTH_LONG
        ).show()
    }
}

private fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching {
            val intent = Intent(
                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                Uri.fromParts("package", context.packageName, null)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            openAppInfoSettings(context)
        }
    }
}

@Composable
private fun SoundProfilesDashboardTab(
    uiState: NotiflowUiState,
    contentPadding: PaddingValues,
    onToggleSoundPaused: (Boolean) -> Unit,
    onSelectDefaultOutsideMode: (SoundMode) -> Unit,
    onToggleSoundRule: (Long, Boolean) -> Unit,
    onEditSoundRule: (SoundScheduleRule) -> Unit,
    onOpenNewSoundProfile: () -> Unit,
    onOpenNewFixedWindow: () -> Unit
) {
    val context = LocalContext.current
    val enabledCount = uiState.soundRules.count { it.isEnabled }
    val activeSound = uiState.activeSoundMatch

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Do Not Disturb / Notification Policy Access setup card if missing
        if (!uiState.dndPolicyAccessGranted) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Grant Do Not Disturb Access for Silent Mode",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = "Android requires Do Not Disturb permission so Notiflow can switch your phone into Silent mode and restore Sound/Vibrate automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Button(onClick = { openDndPolicyAccessSettings(context) }) {
                            Text("Grant DND Access")
                        }
                    }
                }
            }
        }

        // 2. Exact Alarm permission banner on Android 12+ if not yet allowed
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !uiState.exactAlarmAllowed) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Enable Exact Alarm Timing (Recommended)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = "Allow 'Alarms & reminders' so sound schedules switch on the exact minute even while your phone is asleep.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        OutlinedButton(onClick = { openExactAlarmSettings(context) }) {
                            Text("Allow Exact Alarms")
                        }
                    }
                }
            }
        }

        // 3. Hero Sound Mode Status & Master Switch Card
        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (uiState.soundSchedulesPaused) {
                        MaterialTheme.colorScheme.surfaceVariant
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    }
                )
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (uiState.soundSchedulesPaused) {
                                    "Sound Schedules Paused"
                                } else {
                                    "Sound Automation Active"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = if (uiState.soundSchedulesPaused) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                }
                            )
                            val nextSwitchMillis = uiState.nextSoundTransitionMillis
                            val statusSubtitle = when {
                                uiState.soundSchedulesPaused ->
                                    "Automatic ringer mode switching is paused"
                                activeSound != null -> {
                                    val resumeBadge = RuleEvaluationEngine.formatResumeBadge(
                                        activeSound.endsAtMillis,
                                        uiState.now
                                    ).removePrefix("Resumes ")
                                    "${activeSound.rule.title} • Reverts to ${uiState.defaultOutsideSoundMode.title} $resumeBadge"
                                }
                                nextSwitchMillis != null ->
                                    SoundRuleEvaluationEngine.formatNextTransitionLabel(
                                        nextSwitchMillis,
                                        uiState.now
                                    )
                                else -> "Automatically switches Silent, Vibrate & Sound on schedule"
                            }
                            Text(
                                text = statusSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (uiState.soundSchedulesPaused) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                }
                            )
                        }
                        Switch(
                            checked = !uiState.soundSchedulesPaused,
                            onCheckedChange = { active -> onToggleSoundPaused(!active) }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MetricTile(
                            value = uiState.currentDeviceSoundMode.title,
                            label = "Phone Now",
                            modifier = Modifier.weight(1f)
                        )
                        MetricTile(
                            value = activeSound?.rule?.targetMode?.title
                                ?: uiState.defaultOutsideSoundMode.title,
                            label = if (activeSound != null) "Active Window" else "Default Mode",
                            modifier = Modifier.weight(1f)
                        )
                        MetricTile(
                            value = enabledCount.toString(),
                            label = "Enabled",
                            modifier = Modifier.weight(0.85f)
                        )
                    }
                }
            }
        }

        // 4. Default Mode Outside Schedules Selector Card
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Default Mode Outside Schedules",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = "When an active sound window finishes, Notiflow automatically reverts your phone to this mode.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SoundMode.DEFAULT_OUTSIDE_MODES.forEach { modeOption ->
                            val selected = uiState.defaultOutsideSoundMode == modeOption
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                contentColor = if (selected) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onSelectDefaultOutsideMode(modeOption) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(
                                        horizontal = 14.dp,
                                        vertical = 12.dp
                                    ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = iconForSoundMode(modeOption),
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = modeOption.title,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (selected) {
                                            FontWeight.Bold
                                        } else {
                                            FontWeight.Medium
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. Saved Sound Schedules Header & List
        item {
            Text(
                text = "Your Sound Profiles (${uiState.soundRules.size})",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        if (uiState.soundRules.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = NotiflowIcons.VolumeSilent,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = "No sound profiles yet",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Automatically put your phone on Silent at bedtime (10 PM–7 AM), Vibrate during office hours, or schedule a one-time exam/meeting window.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = onOpenNewFixedWindow) {
                                Text("Fixed Window")
                            }
                            Button(onClick = onOpenNewSoundProfile) {
                                Text("Daily Schedule")
                            }
                        }
                    }
                }
            }
        } else {
            val nowMillis = uiState.now.toInstant().toEpochMilli()
            items(items = uiState.soundRules, key = { "sound_${it.id}" }) { rule ->
                val ruleActiveMatch = if (!uiState.soundSchedulesPaused) {
                    SoundRuleEvaluationEngine.evaluateRuleAt(rule, uiState.now)
                } else {
                    null
                }
                SoundScheduleRuleCard(
                    rule = rule,
                    activeMatch = ruleActiveMatch,
                    defaultOutsideMode = uiState.defaultOutsideSoundMode,
                    nowMillis = nowMillis,
                    onToggleEnabled = { enabled -> onToggleSoundRule(rule.id, enabled) },
                    onClickEdit = { onEditSoundRule(rule) }
                )
            }
        }
    }
}

@Composable
private fun SoundScheduleRuleCard(
    rule: SoundScheduleRule,
    activeMatch: ActiveSoundRuleMatch?,
    defaultOutsideMode: SoundMode,
    nowMillis: Long,
    onToggleEnabled: (Boolean) -> Unit,
    onClickEdit: () -> Unit
) {
    val isExpiredFixed = rule.isExpiredFixedWindow(nowMillis)
    val isUpcomingFixed = rule.isUpcomingFixedWindow(nowMillis)
    val (statusLabel, pillBg, pillFg) = when {
        activeMatch != null -> Triple(
            "${rule.targetMode.title.uppercase(Locale.US)} NOW",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        isExpiredFixed -> Triple(
            "COMPLETED",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
        !rule.isEnabled -> Triple(
            "PAUSED",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
        isUpcomingFixed -> Triple(
            "UPCOMING",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        else -> Triple(
            "SCHEDULED",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.5.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClickEdit)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = iconForSoundMode(rule.targetMode),
                            contentDescription = rule.targetMode.title,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    StatusPill(
                        text = statusLabel,
                        containerColor = pillBg,
                        contentColor = pillFg
                    )
                }
                Switch(
                    checked = rule.isEnabled && !isExpiredFixed,
                    onCheckedChange = { checked ->
                        if (isExpiredFixed && checked) {
                            onClickEdit()
                        } else {
                            onToggleEnabled(checked)
                        }
                    }
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = rule.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = SoundRuleEvaluationEngine.formatScheduleSummary(rule),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Switches to ${rule.targetMode.title} • Reverts to ${defaultOutsideMode.title}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit",
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Edit",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}
