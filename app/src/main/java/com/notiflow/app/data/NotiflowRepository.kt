package com.notiflow.app.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import com.notiflow.app.data.local.NotiflowDatabase
import com.notiflow.app.data.local.ScheduleRuleEntity
import com.notiflow.app.data.local.SoundScheduleRuleEntity
import com.notiflow.app.data.local.SuppressionLogEntity
import com.notiflow.app.engine.RuleEvaluationEngine
import com.notiflow.app.engine.SoundRuleEvaluationEngine
import com.notiflow.app.model.InstalledApp
import com.notiflow.app.model.RuleType
import com.notiflow.app.model.ScheduleRule
import com.notiflow.app.model.SoundMode
import com.notiflow.app.model.SoundScheduleRule
import com.notiflow.app.model.SuppressionBehavior
import com.notiflow.app.model.SuppressionLogItem
import com.notiflow.app.service.NotiflowListenerService
import com.notiflow.app.service.SoundModeController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Central thread-safe repository keeping active Room schedules hot in memory for < 1 ms
 * evaluation inside NotificationListenerService while persisting all edits to SQLite.
 */
object NotiflowRepository {

    private const val PREFS_NAME = "notiflow_app_settings"
    private const val KEY_GLOBAL_PAUSED = "global_paused"
    private const val KEY_ONBOARDING_DISMISSED = "onboarding_dismissed"
    private const val KEY_SOUND_SCHEDULES_PAUSED = "sound_schedules_paused"
    private const val KEY_SOUND_WINDOW_CURRENTLY_APPLIED = "sound_window_currently_applied"
    private const val KEY_SOUND_LAST_APPLIED_MODE = "sound_last_applied_mode"
    private const val KEY_SOUND_LAST_ACTIVE_RULE_ID = "sound_last_active_rule_id"
    private const val KEY_SOUND_PENDING_REVERT_MODE = "sound_pending_revert_mode"

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val soundReconcileMutex = Mutex()

    @Volatile
    private var initialized = false

    @Volatile
    private var database: NotiflowDatabase? = null

    @Volatile
    private var prefs: SharedPreferences? = null

    private val labelCache = ConcurrentHashMap<String, String>()

    private val _rulesFlow = MutableStateFlow<List<ScheduleRule>>(emptyList())
    val rulesFlow: StateFlow<List<ScheduleRule>> = _rulesFlow.asStateFlow()

    private val _recentLogsFlow = MutableStateFlow<List<SuppressionLogItem>>(emptyList())
    val recentLogsFlow: StateFlow<List<SuppressionLogItem>> = _recentLogsFlow.asStateFlow()

    private val _todaySuppressedCountFlow = MutableStateFlow(0)
    val todaySuppressedCountFlow: StateFlow<Int> = _todaySuppressedCountFlow.asStateFlow()

    private val _installedAppsFlow = MutableStateFlow<List<InstalledApp>>(emptyList())
    val installedAppsFlow: StateFlow<List<InstalledApp>> = _installedAppsFlow.asStateFlow()

    private val _globalPausedFlow = MutableStateFlow(false)
    val globalPausedFlow: StateFlow<Boolean> = _globalPausedFlow.asStateFlow()

    private val _onboardingDismissedFlow = MutableStateFlow(false)
    val onboardingDismissedFlow: StateFlow<Boolean> = _onboardingDismissedFlow.asStateFlow()

    private val _listenerConnectedFlow = MutableStateFlow(false)
    val listenerConnectedFlow: StateFlow<Boolean> = _listenerConnectedFlow.asStateFlow()

    private val _soundRulesFlow = MutableStateFlow<List<SoundScheduleRule>>(emptyList())
    val soundRulesFlow: StateFlow<List<SoundScheduleRule>> = _soundRulesFlow.asStateFlow()

    private val _soundSchedulesPausedFlow = MutableStateFlow(false)
    val soundSchedulesPausedFlow: StateFlow<Boolean> = _soundSchedulesPausedFlow.asStateFlow()

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (initialized) return
        val appCtx = context.applicationContext
        val db = NotiflowDatabase.getInstance(appCtx)
        val sharedPrefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        database = db
        prefs = sharedPrefs
        _globalPausedFlow.value = sharedPrefs.getBoolean(KEY_GLOBAL_PAUSED, false)
        _onboardingDismissedFlow.value = sharedPrefs.getBoolean(KEY_ONBOARDING_DISMISSED, false)
        _soundSchedulesPausedFlow.value =
            sharedPrefs.getBoolean(KEY_SOUND_SCHEDULES_PAUSED, false)
        initialized = true

        // Warm up active rules immediately on IO dispatcher and subscribe to live Room flows.
        repoScope.launch {
            runCatching {
                val now = System.currentTimeMillis()
                db.scheduleRuleDao().disableExpiredOneTimeRules(now)
                _rulesFlow.value = db.scheduleRuleDao().getAllRulesOnce().map { it.toDomain() }
            }
            db.scheduleRuleDao().observeAllRules().collect { entities ->
                _rulesFlow.value = entities.map { it.toDomain() }
            }
        }

        repoScope.launch {
            db.suppressionLogDao().observeRecentLogs().collect { entities ->
                _recentLogsFlow.value = entities.map { it.toDomain() }
            }
        }

        repoScope.launch {
            val startOfTodayMillis = LocalDate.now()
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
            db.suppressionLogDao().observeCountSince(startOfTodayMillis).collect { count ->
                _todaySuppressedCountFlow.value = count
            }
        }

        repoScope.launch {
            refreshInstalledApps(appCtx)
        }

        // Warm up Sound Mode Profiles and subscribe to live Room changes
        repoScope.launch {
            runCatching {
                reconcileSoundSchedulesSuspend(appCtx)
            }
            db.soundScheduleRuleDao().observeAllSoundRules().collect { entities ->
                _soundRulesFlow.value = entities.map { it.toDomain() }
            }
        }
    }

    fun setListenerConnected(connected: Boolean) {
        _listenerConnectedFlow.value = connected
    }

    fun isNotificationAccessGranted(context: Context): Boolean {
        return runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(context)
                .contains(context.packageName)
        }.getOrDefault(false)
    }

    fun requestListenerRebindIfPermitted(context: Context) {
        if (!isNotificationAccessGranted(context)) return
        runCatching {
            NotificationListenerService.requestRebind(
                ComponentName(context.applicationContext, NotiflowListenerService::class.java)
            )
        }
    }

    fun setGlobalPaused(paused: Boolean) {
        _globalPausedFlow.value = paused
        prefs?.edit()?.putBoolean(KEY_GLOBAL_PAUSED, paused)?.apply()
    }

    fun setOnboardingDismissed(dismissed: Boolean) {
        _onboardingDismissedFlow.value = dismissed
        prefs?.edit()?.putBoolean(KEY_ONBOARDING_DISMISSED, dismissed)?.apply()
    }

    fun sweepExpiredRulesAsync() {
        val dao = database?.scheduleRuleDao() ?: return
        repoScope.launch {
            runCatching { dao.disableExpiredOneTimeRules(System.currentTimeMillis()) }
        }
    }

    suspend fun refreshInstalledApps(context: Context): List<InstalledApp> =
        withContext(Dispatchers.IO) {
            runCatching {
                val pm = context.packageManager
                val selfPkg = context.packageName
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val activities = pm.queryIntentActivities(intent, 0)

                val apps = activities
                    .mapNotNull { info ->
                        val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                        if (pkg == selfPkg) return@mapNotNull null
                        val label = runCatching {
                            info.loadLabel(pm).toString().trim().ifEmpty { pkg }
                        }.getOrDefault(pkg)
                        labelCache[pkg] = label
                        InstalledApp(packageName = pkg, label = label, isInstalled = true)
                    }
                    .distinctBy { it.packageName }
                    .sortedBy { it.label.lowercase(Locale.ROOT) }

                _installedAppsFlow.value = apps
                apps
            }.getOrDefault(_installedAppsFlow.value)
        }

    fun resolveAppLabel(context: Context, packageName: String): String {
        labelCache[packageName]?.let { return it }
        return runCatching {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString().trim().ifEmpty { packageName }.also {
                labelCache[packageName] = it
            }
        }.getOrElse {
            packageName.substringAfterLast('.').replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
            }
        }
    }

    suspend fun saveRule(rule: ScheduleRule): Long = withContext(Dispatchers.IO) {
        val dao = database?.scheduleRuleDao() ?: return@withContext 0L
        dao.upsertRule(ScheduleRuleEntity.fromDomain(rule))
    }

    suspend fun setRuleEnabled(ruleId: Long, enabled: Boolean) = withContext(Dispatchers.IO) {
        val dao = database?.scheduleRuleDao() ?: return@withContext
        dao.setRuleEnabled(ruleId, enabled)
    }

    suspend fun deleteRule(ruleId: Long) = withContext(Dispatchers.IO) {
        val dao = database?.scheduleRuleDao() ?: return@withContext
        dao.deleteRuleById(ruleId)
    }

    suspend fun applyQuickMute(
        packageName: String,
        appLabel: String,
        endEpochMillis: Long,
        behavior: SuppressionBehavior = SuppressionBehavior.DISMISS
    ): Long = withContext(Dispatchers.IO) {
        val dao = database?.scheduleRuleDao() ?: return@withContext 0L
        val now = System.currentTimeMillis()
        // Replace any existing single-app temporary mute for this package cleanly
        dao.deleteTemporaryRulesForSinglePackage(packageName)
        val rule = ScheduleRule(
            title = "$appLabel • Quick Mute",
            targetPackages = setOf(packageName),
            ruleType = RuleType.ONE_TIME_UNTIL,
            startEpochMillis = now,
            endEpochMillis = endEpochMillis,
            behavior = behavior,
            isEnabled = true,
            createdAtMillis = now
        )
        dao.upsertRule(ScheduleRuleEntity.fromDomain(rule))
    }

    /**
     * Immediately restores notifications for an app that is currently muted by either:
     * - deleting its active temporary one-time mute, and/or
     * - pausing any currently active recurring rule targeting that app.
     */
    suspend fun resumeAppImmediately(
        packageName: String,
        now: ZonedDateTime = ZonedDateTime.now()
    ): Int = withContext(Dispatchers.IO) {
        val dao = database?.scheduleRuleDao() ?: return@withContext 0
        var modifiedCount = 0
        val currentRules = _rulesFlow.value

        for (rule in currentRules) {
            if (!rule.isEnabled || !rule.targetPackages.contains(packageName)) continue
            val isActiveNow = RuleEvaluationEngine.evaluateRuleAt(rule, now) != null
            if (!isActiveNow) continue

            if (rule.ruleType == RuleType.ONE_TIME_UNTIL && rule.targetPackages.size == 1) {
                dao.deleteRuleById(rule.id)
                modifiedCount++
            } else if (rule.targetPackages.size == 1) {
                dao.setRuleEnabled(rule.id, false)
                modifiedCount++
            } else {
                // Multi-app schedule: remove just this app from the shared schedule so sibling apps stay protected
                val remaining = rule.targetPackages - packageName
                dao.upsertRule(
                    ScheduleRuleEntity.fromDomain(rule.copy(targetPackages = remaining))
                )
                modifiedCount++
            }
        }
        modifiedCount
    }

    fun recordSuppressionAsync(
        packageName: String,
        appLabel: String,
        ruleId: Long,
        ruleTitle: String,
        actionLabel: String
    ) {
        val db = database ?: return
        repoScope.launch {
            runCatching {
                if (ruleId > 0L) {
                    db.scheduleRuleDao().incrementSuppressedCount(ruleId)
                }
                db.suppressionLogDao().insertLog(
                    SuppressionLogEntity(
                        packageName = packageName,
                        appLabel = appLabel,
                        ruleId = ruleId,
                        ruleTitle = ruleTitle,
                        actionLabel = actionLabel,
                        timestampMillis = System.currentTimeMillis()
                    )
                )
                db.suppressionLogDao().trimOldLogs()
            }
        }
    }

    suspend fun clearSuppressionHistory() = withContext(Dispatchers.IO) {
        database?.suppressionLogDao()?.clearAllLogs()
    }

    // -------------------------------------------------------------------------
    // Scheduled Sound Mode Profiles (Silent / Vibrate / Sound)
    // -------------------------------------------------------------------------

    fun reconcileSoundSchedulesAsync(context: Context) {
        val appCtx = context.applicationContext
        repoScope.launch {
            runCatching { reconcileSoundSchedulesSuspend(appCtx) }
        }
    }

    suspend fun reconcileSoundSchedulesSuspend(
        context: Context,
        forceOutsideFallbackMode: SoundMode? = null
    ) = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        soundReconcileMutex.withLock {
            val dao = database?.soundScheduleRuleDao() ?: return@withLock
            val now = ZonedDateTime.now()
            val nowMillis = now.toInstant().toEpochMilli()

            runCatching { dao.disableExpiredFixedWindows(nowMillis) }
            val freshRules = runCatching {
                dao.getAllSoundRulesOnce().map { it.toDomain() }
            }.getOrDefault(_soundRulesFlow.value)
            _soundRulesFlow.value = freshRules

            val paused = _soundSchedulesPausedFlow.value
            val winningMatch = SoundRuleEvaluationEngine.findWinningActiveMatch(
                rules = freshRules,
                soundPaused = paused,
                now = now
            )

            val wasSilentLastApplied =
                prefs?.getString(KEY_SOUND_LAST_APPLIED_MODE, "") == SoundMode.SILENT.name

            if (winningMatch != null) {
                val activeRule = winningMatch.rule.sanitized()
                val inWindowMode = activeRule.targetMode
                val outsideMode = activeRule.outsideMode

                // Always keep pending revert metadata fresh in case the user edited outsideMode mid-window
                prefs?.edit()
                    ?.putLong(KEY_SOUND_LAST_ACTIVE_RULE_ID, activeRule.id)
                    ?.putString(KEY_SOUND_PENDING_REVERT_MODE, outsideMode.name)
                    ?.apply()

                val applied = SoundModeController.applySoundMode(
                    context = appCtx,
                    targetMode = inWindowMode,
                    clearDndIfExitingSilent = wasSilentLastApplied && inWindowMode != SoundMode.SILENT
                )
                if (applied) {
                    prefs?.edit()
                        ?.putBoolean(KEY_SOUND_WINDOW_CURRENTLY_APPLIED, true)
                        ?.putString(KEY_SOUND_LAST_APPLIED_MODE, inWindowMode.name)
                        ?.apply()
                }
            } else {
                val wasWindowApplied =
                    prefs?.getBoolean(KEY_SOUND_WINDOW_CURRENTLY_APPLIED, false) == true

                val revertTarget: SoundMode? = when {
                    wasWindowApplied -> {
                        val lastRuleId = prefs?.getLong(KEY_SOUND_LAST_ACTIVE_RULE_ID, 0L) ?: 0L
                        val liveRuleOutside = freshRules
                            .firstOrNull { it.id == lastRuleId }
                            ?.sanitized()
                            ?.outsideMode
                        if (liveRuleOutside != null) {
                            liveRuleOutside
                        } else {
                            val savedRevertName =
                                prefs?.getString(KEY_SOUND_PENDING_REVERT_MODE, null)
                            savedRevertName?.let { name ->
                                runCatching { SoundMode.valueOf(name) }.getOrNull()
                            } ?: forceOutsideFallbackMode ?: SoundMode.SOUND
                        }
                    }
                    forceOutsideFallbackMode != null && !paused -> forceOutsideFallbackMode
                    else -> null
                }

                if (revertTarget != null) {
                    val reverted = SoundModeController.applySoundMode(
                        context = appCtx,
                        targetMode = revertTarget,
                        clearDndIfExitingSilent = wasSilentLastApplied &&
                            revertTarget != SoundMode.SILENT
                    )
                    if (reverted) {
                        prefs?.edit()
                            ?.putBoolean(KEY_SOUND_WINDOW_CURRENTLY_APPLIED, false)
                            ?.putString(KEY_SOUND_LAST_APPLIED_MODE, revertTarget.name)
                            ?.apply()
                    }
                }
            }

            val nextTransitionMillis = SoundRuleEvaluationEngine.computeNextTransitionEpochMillis(
                rules = freshRules,
                soundPaused = paused,
                now = ZonedDateTime.now()
            )
            SoundModeController.scheduleNextBoundaryAlarm(appCtx, nextTransitionMillis)
        }
    }

    suspend fun saveSoundRule(context: Context, rule: SoundScheduleRule): Long =
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            ensureInitialized(appCtx)
            val dao = database?.soundScheduleRuleDao() ?: return@withContext 0L
            val cleanRule = rule.sanitized()
            val savedId = dao.upsertSoundRule(SoundScheduleRuleEntity.fromDomain(cleanRule))
            // If saved rule is currently in its outside period and no other rule is active,
            // immediately honor its configured outsideMode!
            reconcileSoundSchedulesSuspend(
                context = appCtx,
                forceOutsideFallbackMode = if (cleanRule.isEnabled) cleanRule.outsideMode else null
            )
            savedId
        }

    suspend fun setSoundRuleEnabled(context: Context, ruleId: Long, enabled: Boolean) =
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            ensureInitialized(appCtx)
            val dao = database?.soundScheduleRuleDao() ?: return@withContext
            dao.setSoundRuleEnabled(ruleId, enabled)
            val toggledRuleOutside = if (enabled) {
                _soundRulesFlow.value.firstOrNull { it.id == ruleId }?.sanitized()?.outsideMode
            } else {
                null
            }
            reconcileSoundSchedulesSuspend(
                context = appCtx,
                forceOutsideFallbackMode = toggledRuleOutside
            )
        }

    suspend fun deleteSoundRule(context: Context, ruleId: Long) =
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            ensureInitialized(appCtx)
            val dao = database?.soundScheduleRuleDao() ?: return@withContext
            dao.deleteSoundRuleById(ruleId)
            reconcileSoundSchedulesSuspend(appCtx)
        }

    fun setSoundSchedulesPaused(context: Context, paused: Boolean) {
        _soundSchedulesPausedFlow.value = paused
        prefs?.edit()?.putBoolean(KEY_SOUND_SCHEDULES_PAUSED, paused)?.apply()
        reconcileSoundSchedulesAsync(context)
    }
}
