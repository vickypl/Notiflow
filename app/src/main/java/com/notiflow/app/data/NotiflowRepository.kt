package com.notiflow.app.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import com.notiflow.app.data.local.NotiflowDatabase
import com.notiflow.app.data.local.ScheduleRuleEntity
import com.notiflow.app.data.local.SuppressionLogEntity
import com.notiflow.app.engine.RuleEvaluationEngine
import com.notiflow.app.model.InstalledApp
import com.notiflow.app.model.RuleType
import com.notiflow.app.model.ScheduleRule
import com.notiflow.app.model.SuppressionBehavior
import com.notiflow.app.model.SuppressionLogItem
import com.notiflow.app.service.NotiflowListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
}
