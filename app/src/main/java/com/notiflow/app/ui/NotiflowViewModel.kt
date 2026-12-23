package com.notiflow.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.notiflow.app.data.NotiflowRepository
import com.notiflow.app.engine.RuleEvaluationEngine
import com.notiflow.app.model.ActiveRuleMatch
import com.notiflow.app.model.InstalledApp
import com.notiflow.app.model.ScheduleRule
import com.notiflow.app.model.SuppressionLogItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

data class NotiflowUiState(
    val rules: List<ScheduleRule> = emptyList(),
    val currentlyMutedApps: Map<String, ActiveRuleMatch> = emptyMap(),
    val installedApps: List<InstalledApp> = emptyList(),
    val recentLogs: List<SuppressionLogItem> = emptyList(),
    val todaySuppressedCount: Int = 0,
    val globalPaused: Boolean = false,
    val onboardingDismissed: Boolean = false,
    val listenerAccessGranted: Boolean = false,
    val listenerServiceBound: Boolean = false,
    val now: ZonedDateTime = ZonedDateTime.now()
)

class NotiflowViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val clockFlow = MutableStateFlow(ZonedDateTime.now())
    private val permissionGrantedFlow = MutableStateFlow(
        NotiflowRepository.isNotificationAccessGranted(appContext)
    )

    init {
        NotiflowRepository.ensureInitialized(appContext)
        // Refresh clock tick every 20 seconds so live mute countdowns & window rollovers stay accurate
        viewModelScope.launch {
            while (isActive) {
                delay(20_000L)
                clockFlow.value = ZonedDateTime.now()
                NotiflowRepository.sweepExpiredRulesAsync()
            }
        }
    }

    private val coreDataFlow = combine(
        NotiflowRepository.rulesFlow,
        NotiflowRepository.installedAppsFlow,
        NotiflowRepository.recentLogsFlow,
        NotiflowRepository.todaySuppressedCountFlow
    ) { rules, apps, logs, todayCount ->
        CoreDataSnapshot(rules, apps, logs, todayCount)
    }

    private val settingsAndHealthFlow = combine(
        NotiflowRepository.globalPausedFlow,
        NotiflowRepository.onboardingDismissedFlow,
        permissionGrantedFlow,
        NotiflowRepository.listenerConnectedFlow,
        clockFlow
    ) { paused, onboardingDismissed, permGranted, bound, now ->
        HealthSnapshot(paused, onboardingDismissed, permGranted, bound, now)
    }

    val uiState: StateFlow<NotiflowUiState> = combine(
        coreDataFlow,
        settingsAndHealthFlow
    ) { core, health ->
        val activeMap = RuleEvaluationEngine.computeCurrentlyMutedApps(
            rules = core.rules,
            globalPaused = health.globalPaused,
            now = health.now
        )
        NotiflowUiState(
            rules = core.rules,
            currentlyMutedApps = activeMap,
            installedApps = core.installedApps,
            recentLogs = core.recentLogs,
            todaySuppressedCount = core.todaySuppressedCount,
            globalPaused = health.globalPaused,
            onboardingDismissed = health.onboardingDismissed,
            listenerAccessGranted = health.listenerAccessGranted,
            listenerServiceBound = health.listenerServiceBound,
            now = health.now
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = NotiflowUiState(
            listenerAccessGranted = permissionGrantedFlow.value
        )
    )

    fun refreshSystemStatus() {
        val granted = NotiflowRepository.isNotificationAccessGranted(appContext)
        permissionGrantedFlow.value = granted
        clockFlow.value = ZonedDateTime.now()
        if (granted && !NotiflowRepository.listenerConnectedFlow.value) {
            NotiflowRepository.requestListenerRebindIfPermitted(appContext)
        }
        viewModelScope.launch {
            NotiflowRepository.refreshInstalledApps(appContext)
        }
    }

    fun setGlobalPaused(paused: Boolean) {
        NotiflowRepository.setGlobalPaused(paused)
        clockFlow.value = ZonedDateTime.now()
    }

    fun dismissOnboarding() {
        NotiflowRepository.setOnboardingDismissed(true)
    }

    fun saveRule(rule: ScheduleRule, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            NotiflowRepository.saveRule(rule)
            clockFlow.value = ZonedDateTime.now()
            onSaved()
        }
    }

    fun setRuleEnabled(ruleId: Long, enabled: Boolean) {
        viewModelScope.launch {
            NotiflowRepository.setRuleEnabled(ruleId, enabled)
            clockFlow.value = ZonedDateTime.now()
        }
    }

    fun deleteRule(ruleId: Long) {
        viewModelScope.launch {
            NotiflowRepository.deleteRule(ruleId)
            clockFlow.value = ZonedDateTime.now()
        }
    }

    fun applyQuickMute(app: InstalledApp, untilMillis: Long, onApplied: () -> Unit = {}) {
        viewModelScope.launch {
            NotiflowRepository.applyQuickMute(
                packageName = app.packageName,
                appLabel = app.label,
                endEpochMillis = untilMillis
            )
            clockFlow.value = ZonedDateTime.now()
            onApplied()
        }
    }

    fun resumeAppImmediately(packageName: String) {
        viewModelScope.launch {
            NotiflowRepository.resumeAppImmediately(packageName, ZonedDateTime.now())
            clockFlow.value = ZonedDateTime.now()
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            NotiflowRepository.clearSuppressionHistory()
        }
    }

    private data class CoreDataSnapshot(
        val rules: List<ScheduleRule>,
        val installedApps: List<InstalledApp>,
        val recentLogs: List<SuppressionLogItem>,
        val todaySuppressedCount: Int
    )

    private data class HealthSnapshot(
        val globalPaused: Boolean,
        val onboardingDismissed: Boolean,
        val listenerAccessGranted: Boolean,
        val listenerServiceBound: Boolean,
        val now: ZonedDateTime
    )
}
