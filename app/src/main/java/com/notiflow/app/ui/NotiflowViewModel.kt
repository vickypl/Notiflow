package com.notiflow.app.ui

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.notiflow.app.data.NotiflowRepository
import com.notiflow.app.engine.RuleEvaluationEngine
import com.notiflow.app.engine.SoundRuleEvaluationEngine
import com.notiflow.app.model.ActiveRuleMatch
import com.notiflow.app.model.ActiveSoundRuleMatch
import com.notiflow.app.model.InstalledApp
import com.notiflow.app.model.ScheduleRule
import com.notiflow.app.model.SoundMode
import com.notiflow.app.model.SoundScheduleRule
import com.notiflow.app.model.SuppressionLogItem
import com.notiflow.app.service.SoundModeController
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
    val soundRules: List<SoundScheduleRule> = emptyList(),
    val activeSoundMatch: ActiveSoundRuleMatch? = null,
    val nextSoundTransitionMillis: Long? = null,
    val soundSchedulesPaused: Boolean = false,
    val defaultOutsideSoundMode: SoundMode = SoundMode.SOUND,
    val currentDeviceSoundMode: SoundMode = SoundMode.SOUND,
    val dndPolicyAccessGranted: Boolean = false,
    val exactAlarmAllowed: Boolean = true,
    val now: ZonedDateTime = ZonedDateTime.now()
)

class NotiflowViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val clockFlow = MutableStateFlow(ZonedDateTime.now())
    private val permissionGrantedFlow = MutableStateFlow(
        NotiflowRepository.isNotificationAccessGranted(appContext)
    )
    private val soundSystemStatusFlow = MutableStateFlow(readSoundSystemSnapshot())

    private val ringerChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            soundSystemStatusFlow.value = readSoundSystemSnapshot()
        }
    }

    init {
        NotiflowRepository.ensureInitialized(appContext)
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                ringerChangedReceiver,
                IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION),
                ContextCompat.RECEIVER_EXPORTED
            )
        }

        // Refresh clock tick every 20 seconds so live countdowns & window rollovers stay accurate
        viewModelScope.launch {
            while (isActive) {
                delay(20_000L)
                clockFlow.value = ZonedDateTime.now()
                soundSystemStatusFlow.value = readSoundSystemSnapshot()
                NotiflowRepository.sweepExpiredRulesAsync()
            }
        }
    }

    override fun onCleared() {
        runCatching { appContext.unregisterReceiver(ringerChangedReceiver) }
        super.onCleared()
    }

    private fun readSoundSystemSnapshot(): SoundSystemSnapshot = SoundSystemSnapshot(
        currentDeviceMode = SoundModeController.readCurrentDeviceSoundMode(appContext),
        dndPolicyGranted = SoundModeController.isDndPolicyAccessGranted(appContext),
        exactAlarmAllowed = SoundModeController.canScheduleExactAlarms(appContext)
    )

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

    private val soundDataFlow = combine(
        NotiflowRepository.soundRulesFlow,
        NotiflowRepository.soundSchedulesPausedFlow,
        NotiflowRepository.defaultOutsideSoundModeFlow,
        soundSystemStatusFlow
    ) { rules, paused, defaultMode, sys ->
        SoundDataSnapshot(rules, paused, defaultMode, sys)
    }

    val uiState: StateFlow<NotiflowUiState> = combine(
        coreDataFlow,
        settingsAndHealthFlow,
        soundDataFlow
    ) { core, health, sound ->
        val activeAppsMap = RuleEvaluationEngine.computeCurrentlyMutedApps(
            rules = core.rules,
            globalPaused = health.globalPaused,
            now = health.now
        )
        val activeSound = SoundRuleEvaluationEngine.findWinningActiveMatch(
            rules = sound.rules,
            soundPaused = sound.paused,
            now = health.now
        )
        val nextSoundBoundary = SoundRuleEvaluationEngine.computeNextTransitionEpochMillis(
            rules = sound.rules,
            soundPaused = sound.paused,
            now = health.now
        )

        NotiflowUiState(
            rules = core.rules,
            currentlyMutedApps = activeAppsMap,
            installedApps = core.installedApps,
            recentLogs = core.recentLogs,
            todaySuppressedCount = core.todaySuppressedCount,
            globalPaused = health.globalPaused,
            onboardingDismissed = health.onboardingDismissed,
            listenerAccessGranted = health.listenerAccessGranted,
            listenerServiceBound = health.listenerServiceBound,
            soundRules = sound.rules,
            activeSoundMatch = activeSound,
            nextSoundTransitionMillis = nextSoundBoundary,
            soundSchedulesPaused = sound.paused,
            defaultOutsideSoundMode = sound.defaultOutsideMode,
            currentDeviceSoundMode = sound.system.currentDeviceMode,
            dndPolicyAccessGranted = sound.system.dndPolicyGranted,
            exactAlarmAllowed = sound.system.exactAlarmAllowed,
            now = health.now
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = NotiflowUiState(
            listenerAccessGranted = permissionGrantedFlow.value,
            currentDeviceSoundMode = soundSystemStatusFlow.value.currentDeviceMode,
            dndPolicyAccessGranted = soundSystemStatusFlow.value.dndPolicyGranted,
            exactAlarmAllowed = soundSystemStatusFlow.value.exactAlarmAllowed
        )
    )

    fun refreshSystemStatus() {
        val granted = NotiflowRepository.isNotificationAccessGranted(appContext)
        permissionGrantedFlow.value = granted
        soundSystemStatusFlow.value = readSoundSystemSnapshot()
        clockFlow.value = ZonedDateTime.now()
        if (granted && !NotiflowRepository.listenerConnectedFlow.value) {
            NotiflowRepository.requestListenerRebindIfPermitted(appContext)
        }
        viewModelScope.launch {
            NotiflowRepository.refreshInstalledApps(appContext)
            NotiflowRepository.reconcileSoundSchedulesSuspend(appContext)
            soundSystemStatusFlow.value = readSoundSystemSnapshot()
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

    // -------------------------------------------------------------------------
    // Sound Mode Profiles Actions
    // -------------------------------------------------------------------------

    fun saveSoundRule(rule: SoundScheduleRule, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            NotiflowRepository.saveSoundRule(appContext, rule)
            clockFlow.value = ZonedDateTime.now()
            soundSystemStatusFlow.value = readSoundSystemSnapshot()
            onSaved()
        }
    }

    fun setSoundRuleEnabled(ruleId: Long, enabled: Boolean) {
        viewModelScope.launch {
            NotiflowRepository.setSoundRuleEnabled(appContext, ruleId, enabled)
            clockFlow.value = ZonedDateTime.now()
            soundSystemStatusFlow.value = readSoundSystemSnapshot()
        }
    }

    fun deleteSoundRule(ruleId: Long) {
        viewModelScope.launch {
            NotiflowRepository.deleteSoundRule(appContext, ruleId)
            clockFlow.value = ZonedDateTime.now()
            soundSystemStatusFlow.value = readSoundSystemSnapshot()
        }
    }

    fun setSoundSchedulesPaused(paused: Boolean) {
        NotiflowRepository.setSoundSchedulesPaused(appContext, paused)
        clockFlow.value = ZonedDateTime.now()
        viewModelScope.launch {
            delay(150L)
            soundSystemStatusFlow.value = readSoundSystemSnapshot()
        }
    }

    fun setDefaultOutsideSoundMode(mode: SoundMode) {
        NotiflowRepository.setDefaultOutsideSoundMode(appContext, mode)
        viewModelScope.launch {
            delay(150L)
            soundSystemStatusFlow.value = readSoundSystemSnapshot()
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

    private data class SoundSystemSnapshot(
        val currentDeviceMode: SoundMode,
        val dndPolicyGranted: Boolean,
        val exactAlarmAllowed: Boolean
    )

    private data class SoundDataSnapshot(
        val rules: List<SoundScheduleRule>,
        val paused: Boolean,
        val defaultOutsideMode: SoundMode,
        val system: SoundSystemSnapshot
    )
}
