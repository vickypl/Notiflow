package com.notiflow.app.poc.data

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import com.notiflow.app.poc.model.GroupHandlingStrategy
import com.notiflow.app.poc.model.InstalledAppInfo
import com.notiflow.app.poc.model.InterceptionLogEntry
import com.notiflow.app.poc.model.InterceptionOutcome
import com.notiflow.app.poc.model.PocConfig
import com.notiflow.app.poc.model.SuppressionMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * In-memory reactive state store backed by lightweight SharedPreferences for Stage 0 PoC.
 * Keeps active configuration in a hot StateFlow so NotificationListenerService never touches disk.
 */
object PocStateRepository {

    private const val PREFS_NAME = "notiflow_stage0_poc_prefs"
    private const val KEY_MODE = "mode"
    private const val KEY_SNOOZE_MS = "snooze_ms"
    private const val KEY_GROUP_STRATEGY = "group_strategy"
    private const val KEY_INTERCEPT_SELF = "intercept_self"
    private const val KEY_EXPERIMENTAL_ONGOING = "experimental_ongoing"
    private const val KEY_MUTED_PACKAGES = "muted_packages"
    private const val MAX_LOG_ENTRIES = 150

    @Volatile
    private var prefs: SharedPreferences? = null

    private val idCounter = AtomicLong(1L)
    private val appLabelCache = ConcurrentHashMap<String, String>()

    private val _configFlow = MutableStateFlow(PocConfig())
    val configFlow: StateFlow<PocConfig> = _configFlow.asStateFlow()

    private val _listenerConnectedFlow = MutableStateFlow(false)
    val listenerConnectedFlow: StateFlow<Boolean> = _listenerConnectedFlow.asStateFlow()

    private val _dndStatusMessageFlow = MutableStateFlow("DND Companion Inactive")
    val dndStatusMessageFlow: StateFlow<String> = _dndStatusMessageFlow.asStateFlow()

    private val _logsFlow = MutableStateFlow<List<InterceptionLogEntry>>(emptyList())
    val logsFlow: StateFlow<List<InterceptionLogEntry>> = _logsFlow.asStateFlow()

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (prefs != null) return
        val appContext = context.applicationContext
        val sharedPrefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sharedPrefs

        val savedMode = runCatching {
            SuppressionMode.valueOf(
                sharedPrefs.getString(KEY_MODE, SuppressionMode.MODE_A1_CANCEL.name)
                    ?: SuppressionMode.MODE_A1_CANCEL.name
            )
        }.getOrDefault(SuppressionMode.MODE_A1_CANCEL)

        val savedGroupStrategy = runCatching {
            GroupHandlingStrategy.valueOf(
                sharedPrefs.getString(
                    KEY_GROUP_STRATEGY,
                    GroupHandlingStrategy.SMART_PRUNE_ORPHAN_SUMMARY.name
                ) ?: GroupHandlingStrategy.SMART_PRUNE_ORPHAN_SUMMARY.name
            )
        }.getOrDefault(GroupHandlingStrategy.SMART_PRUNE_ORPHAN_SUMMARY)

        val savedMuted = sharedPrefs.getStringSet(KEY_MUTED_PACKAGES, emptySet())?.toSet().orEmpty()

        _configFlow.value = PocConfig(
            mode = savedMode,
            snoozeDurationMs = sharedPrefs.getLong(KEY_SNOOZE_MS, 30_000L),
            groupStrategy = savedGroupStrategy,
            interceptOwnSyntheticNotifications = sharedPrefs.getBoolean(KEY_INTERCEPT_SELF, true),
            attemptCancelOngoingExperimental = sharedPrefs.getBoolean(KEY_EXPERIMENTAL_ONGOING, false),
            mutedPackages = savedMuted
        )
    }

    fun updateConfig(transform: (PocConfig) -> PocConfig) {
        val updated = transform(_configFlow.value)
        _configFlow.value = updated
        prefs?.edit()?.apply {
            putString(KEY_MODE, updated.mode.name)
            putLong(KEY_SNOOZE_MS, updated.snoozeDurationMs)
            putString(KEY_GROUP_STRATEGY, updated.groupStrategy.name)
            putBoolean(KEY_INTERCEPT_SELF, updated.interceptOwnSyntheticNotifications)
            putBoolean(KEY_EXPERIMENTAL_ONGOING, updated.attemptCancelOngoingExperimental)
            putStringSet(KEY_MUTED_PACKAGES, updated.mutedPackages)
            apply()
        }
    }

    fun setListenerConnected(connected: Boolean) {
        _listenerConnectedFlow.value = connected
    }

    fun setDndStatusMessage(message: String) {
        _dndStatusMessageFlow.value = message
    }

    fun nextLogId(): Long = idCounter.getAndIncrement()

    fun appendLog(entry: InterceptionLogEntry) {
        _logsFlow.update { existing ->
            (listOf(entry) + existing).take(MAX_LOG_ENTRIES)
        }
    }

    fun recordRemovalConfirmation(
        notificationKey: String,
        removedAtMs: Long,
        osReasonLabel: String
    ) {
        _logsFlow.update { entries ->
            var matched = false
            entries.map { entry ->
                if (!matched && entry.notificationKey == notificationKey && entry.removalConfirmedAtMs == null) {
                    matched = true
                    entry.copy(
                        removalConfirmedAtMs = removedAtMs,
                        totalPostToRemovedMs = (removedAtMs - entry.postTimeMs).coerceAtLeast(0L),
                        osRemovalReason = osReasonLabel
                    )
                } else {
                    entry
                }
            }
        }
    }

    fun clearLogs() {
        _logsFlow.value = emptyList()
    }

    fun resolveAppLabel(context: Context, packageName: String): String {
        return appLabelCache.getOrPut(packageName) {
            runCatching {
                val pm = context.packageManager
                val appInfo = pm.getApplicationInfo(packageName, 0)
                pm.getApplicationLabel(appInfo).toString()
            }.getOrDefault(packageName)
        }
    }

    fun queryInstalledLauncherApps(context: Context): List<InstalledAppInfo> {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = pm.queryIntentActivities(launcherIntent, 0)

        return resolveInfos
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                val label = runCatching {
                    info.loadLabel(pm).toString().ifBlank { pkg }
                }.getOrDefault(pkg)
                appLabelCache[pkg] = label
                InstalledAppInfo(
                    packageName = pkg,
                    appName = label,
                    isSelf = pkg == selfPkg
                )
            }
            .distinctBy { it.packageName }
            .filterNot { it.isSelf }
            .sortedBy { it.appName.lowercase(Locale.ROOT) }
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        return NotificationManagerCompat.getEnabledListenerPackages(context)
            .contains(context.packageName)
    }

    fun isDndPolicyAccessGranted(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        return nm?.isNotificationPolicyAccessGranted == true
    }

    fun buildMarkdownReport(context: Context): String {
        val config = _configFlow.value
        val logs = _logsFlow.value
        val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

        val actioned = logs.filter {
            it.outcome == InterceptionOutcome.CANCEL_REQUESTED ||
                it.outcome == InterceptionOutcome.SNOOZE_REQUESTED
        }
        val interceptLatencies = actioned.map { it.postToInterceptMs }.sorted()
        val removalLatencies = actioned.mapNotNull { it.totalPostToRemovedMs }.sorted()

        fun median(sorted: List<Long>): String =
            if (sorted.isEmpty()) "n/a" else "${sorted[sorted.size / 2]} ms"

        fun maxVal(sorted: List<Long>): String =
            if (sorted.isEmpty()) "n/a" else "${sorted.last()} ms"

        return buildString {
            appendLine("# Notiflow Stage 0 — Diagnostic Report")
            appendLine("- **Device:** ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("- **Android Version:** ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("- **Listener Permission Granted:** ${isNotificationListenerEnabled(context)}")
            appendLine("- **Listener Currently Bound:** ${_listenerConnectedFlow.value}")
            appendLine("- **DND Policy Access Granted:** ${isDndPolicyAccessGranted(context)}")
            appendLine("- **DND Status:** ${_dndStatusMessageFlow.value}")
            appendLine("- **Active Mode:** ${config.mode.name} (snooze=${config.snoozeDurationMs}ms)")
            appendLine("- **Group Strategy:** ${config.groupStrategy.name}")
            appendLine("- **Experimental Ongoing Cancel:** ${config.attemptCancelOngoingExperimental}")
            appendLine("- **Muted Apps Count:** ${config.mutedPackages.size} (selfTest=${config.interceptOwnSyntheticNotifications})")
            appendLine()
            appendLine("## Latency Summary (${actioned.size} suppressed events)")
            appendLine("- **Post -> Intercept (median / max):** ${median(interceptLatencies)} / ${maxVal(interceptLatencies)}")
            appendLine("- **Post -> OS Removal Confirmed (median / max):** ${median(removalLatencies)} / ${maxVal(removalLatencies)}")
            appendLine()
            appendLine("## Recent Events (${logs.size})")
            logs.take(40).forEach { e ->
                val ts = timeFmt.format(Date(e.interceptTimeMs))
                val removedStr = if (e.totalPostToRemovedMs != null) {
                    "removedIn=${e.totalPostToRemovedMs}ms (${e.osRemovalReason})"
                } else {
                    "removalPendingOrIgnored"
                }
                appendLine(
                    "- `[$ts]` **${e.appLabel}** (`${e.packageName}`) | `${e.outcome.shortLabel}` | " +
                        "intercept=${e.postToInterceptMs}ms | api=${e.apiCallMicros}us | $removedStr | " +
                        "imp=${e.importanceLabel} | soundVib=${e.hasSoundOrVibration} | flags=${e.flagsSummary} | " +
                        "prunedSummaries=${e.prunedOrphanSummaryCount} | ${e.reasonNote}"
                )
            }
        }
    }
}
