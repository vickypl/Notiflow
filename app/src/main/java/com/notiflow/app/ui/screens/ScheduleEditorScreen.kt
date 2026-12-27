package com.notiflow.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notiflow.app.data.NotiflowRepository
import com.notiflow.app.engine.RuleEvaluationEngine
import com.notiflow.app.engine.VipBypassMatcher
import com.notiflow.app.model.DayMask
import com.notiflow.app.model.InstalledApp
import com.notiflow.app.model.RuleType
import com.notiflow.app.model.ScheduleRule
import com.notiflow.app.model.SuppressionBehavior
import com.notiflow.app.ui.components.AppAvatar
import com.notiflow.app.ui.components.computeNextMorningEightAmMillis
import com.notiflow.app.ui.icons.NotiflowIcons
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScheduleEditorScreen(
    initialRule: ScheduleRule?,
    preselectedPackages: Set<String>,
    initialRuleType: RuleType,
    installedApps: List<InstalledApp>,
    onCancel: () -> Unit,
    onSave: (ScheduleRule) -> Unit,
    onDelete: ((Long) -> Unit)? = null
) {
    BackHandler(onBack = onCancel)

    val context = LocalContext.current
    val isEditing = initialRule != null && initialRule.id > 0L

    var title by rememberSaveable {
        mutableStateOf(initialRule?.title ?: "")
    }
    var selectedPackages by remember {
        mutableStateOf(initialRule?.targetPackages ?: preselectedPackages)
    }
    var ruleTypeName by rememberSaveable {
        mutableStateOf((initialRule?.ruleType ?: initialRuleType).name)
    }
    val ruleType = runCatching { RuleType.valueOf(ruleTypeName) }
        .getOrDefault(RuleType.RECURRING_TIME)

    var startMinute by rememberSaveable {
        mutableIntStateOf(initialRule?.startMinuteOfDay ?: (22 * 60))
    }
    var endMinute by rememberSaveable {
        mutableIntStateOf(initialRule?.endMinuteOfDay ?: (7 * 60))
    }
    var daysMask by rememberSaveable {
        mutableIntStateOf(initialRule?.daysOfWeekMask ?: DayMask.EVERY_DAY)
    }

    val defaultUntilMillis = remember {
        val base = initialRule?.endEpochMillis ?: 0L
        if (base > System.currentTimeMillis() + 60_000L) {
            base
        } else {
            System.currentTimeMillis() + 2L * 60L * 60_000L
        }
    }
    var untilEpochMillis by rememberSaveable {
        mutableLongStateOf(defaultUntilMillis)
    }

    var behaviorName by rememberSaveable {
        mutableStateOf((initialRule?.behavior ?: SuppressionBehavior.DISMISS).name)
    }
    val behavior = runCatching { SuppressionBehavior.valueOf(behaviorName) }
        .getOrDefault(SuppressionBehavior.DISMISS)

    var bypassKeywordsSerialized by rememberSaveable {
        mutableStateOf(
            VipBypassMatcher.serializeForStorage(initialRule?.bypassKeywords.orEmpty())
        )
    }
    val bypassKeywords = remember(bypassKeywordsSerialized) {
        VipBypassMatcher.deserializeFromStorage(bypassKeywordsSerialized)
    }
    var keywordInputDraft by rememberSaveable { mutableStateOf("") }

    val commitDraftKeywords: () -> Unit = {
        val parsed = VipBypassMatcher.parseInputKeywords(keywordInputDraft)
        if (parsed.isNotEmpty()) {
            bypassKeywordsSerialized = VipBypassMatcher.serializeForStorage(
                bypassKeywords + parsed
            )
        }
        keywordInputDraft = ""
    }

    var showAppSelectorSheet by remember { mutableStateOf(false) }
    var editingTimeTarget by remember { mutableStateOf<TimeEditTarget?>(null) }
    var showUntilDatePicker by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val nowMillis = System.currentTimeMillis()
    val isValidApps = selectedPackages.isNotEmpty()
    val isValidSchedule = when (ruleType) {
        RuleType.RECURRING_TIME -> (daysMask and DayMask.EVERY_DAY) != 0
        RuleType.ONE_TIME_UNTIL -> untilEpochMillis > nowMillis + 30_000L
    }
    val canSave = isValidApps && isValidSchedule

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isEditing) "Edit Schedule" else "New Schedule",
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    if (isEditing && onDelete != null) {
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete schedule",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 3.dp,
                shadowElevation = 8.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        enabled = canSave,
                        onClick = {
                            val resolvedTitle = title.trim().ifEmpty {
                                buildSmartTitle(
                                    packages = selectedPackages,
                                    ruleType = ruleType,
                                    resolveLabel = { pkg ->
                                        NotiflowRepository.resolveAppLabel(context, pkg)
                                    }
                                )
                            }
                            val finalBypassKeywords = VipBypassMatcher.sanitizeKeywords(
                                bypassKeywords + VipBypassMatcher.parseInputKeywords(keywordInputDraft)
                            )
                            val savedRule = ScheduleRule(
                                id = initialRule?.id ?: 0L,
                                title = resolvedTitle,
                                targetPackages = selectedPackages,
                                ruleType = ruleType,
                                startMinuteOfDay = startMinute,
                                endMinuteOfDay = endMinute,
                                daysOfWeekMask = daysMask,
                                startEpochMillis = if (ruleType == RuleType.ONE_TIME_UNTIL) {
                                    System.currentTimeMillis()
                                } else {
                                    0L
                                },
                                endEpochMillis = if (ruleType == RuleType.ONE_TIME_UNTIL) {
                                    untilEpochMillis
                                } else {
                                    0L
                                },
                                behavior = behavior,
                                isEnabled = true,
                                createdAtMillis = initialRule?.createdAtMillis
                                    ?: System.currentTimeMillis(),
                                suppressedCount = initialRule?.suppressedCount ?: 0,
                                bypassKeywords = finalBypassKeywords
                            )
                            onSave(savedRule)
                        },
                        modifier = Modifier.weight(1.4f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isEditing) "Save Changes" else "Save Schedule")
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // SECTION 1: APPS SELECTION
            SectionCard(title = "1. Select Apps") {
                if (selectedPackages.isEmpty()) {
                    Text(
                        text = "Choose one or more apps whose notifications should be muted.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        selectedPackages.take(6).forEach { pkg ->
                            val label = NotiflowRepository.resolveAppLabel(context, pkg)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        AppAvatar(
                                            packageName = pkg,
                                            appLabel = label,
                                            size = 32.dp
                                        )
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { selectedPackages = selectedPackages - pkg },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remove $label",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                        if (selectedPackages.size > 6) {
                            Text(
                                text = "+ ${selectedPackages.size - 6} more apps selected",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = { showAppSelectorSheet = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        if (selectedPackages.isEmpty()) {
                            "Choose Apps"
                        } else {
                            "Add or Change Apps (${selectedPackages.size})"
                        }
                    )
                }
            }

            // SECTION 2: SCHEDULE TYPE & TIMING
            SectionCard(title = "2. When to Mute") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ModeSegmentButton(
                        title = "Recurring Window",
                        selected = ruleType == RuleType.RECURRING_TIME,
                        onClick = { ruleTypeName = RuleType.RECURRING_TIME.name },
                        modifier = Modifier.weight(1f)
                    )
                    ModeSegmentButton(
                        title = "Until Date & Time",
                        selected = ruleType == RuleType.ONE_TIME_UNTIL,
                        onClick = { ruleTypeName = RuleType.ONE_TIME_UNTIL.name },
                        modifier = Modifier.weight(1f)
                    )
                }

                if (ruleType == RuleType.RECURRING_TIME) {
                    Text(
                        text = "Quick Templates",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = startMinute == 20 * 60 && endMinute == 8 * 60 && daysMask == DayMask.EVERY_DAY,
                            onClick = {
                                startMinute = 20 * 60
                                endMinute = 8 * 60
                                daysMask = DayMask.EVERY_DAY
                            },
                            label = { Text("8 PM–8 AM") }
                        )
                        FilterChip(
                            selected = startMinute == 9 * 60 && endMinute == 18 * 60 && daysMask == DayMask.WEEKDAYS,
                            onClick = {
                                startMinute = 9 * 60
                                endMinute = 18 * 60
                                daysMask = DayMask.WEEKDAYS
                            },
                            label = { Text("Work 9–6") }
                        )
                        FilterChip(
                            selected = startMinute == 22 * 60 && endMinute == 7 * 60 && daysMask == DayMask.EVERY_DAY,
                            onClick = {
                                startMinute = 22 * 60
                                endMinute = 7 * 60
                                daysMask = DayMask.EVERY_DAY
                            },
                            label = { Text("Sleep 10–7") }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        TimeBoxCard(
                            label = "Starts at",
                            valueText = RuleEvaluationEngine.formatMinuteOfDay(startMinute),
                            onClick = { editingTimeTarget = TimeEditTarget.START },
                            modifier = Modifier.weight(1f)
                        )
                        TimeBoxCard(
                            label = if (startMinute > endMinute) "Ends next day" else "Ends at",
                            valueText = RuleEvaluationEngine.formatMinuteOfDay(endMinute),
                            onClick = { editingTimeTarget = TimeEditTarget.END },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (startMinute > endMinute) {
                        Text(
                            text = "Overnight schedule: mutes from ${RuleEvaluationEngine.formatMinuteOfDay(startMinute)} until ${RuleEvaluationEngine.formatMinuteOfDay(endMinute)} the next morning.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    } else if (startMinute == endMinute) {
                        Text(
                            text = "24-hour full-day silence on selected days.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = daysMask == DayMask.EVERY_DAY,
                            onClick = { daysMask = DayMask.EVERY_DAY },
                            label = { Text("Every day") }
                        )
                        FilterChip(
                            selected = daysMask == DayMask.WEEKDAYS,
                            onClick = { daysMask = DayMask.WEEKDAYS },
                            label = { Text("Weekdays") }
                        )
                        FilterChip(
                            selected = daysMask == DayMask.WEEKENDS,
                            onClick = { daysMask = DayMask.WEEKENDS },
                            label = { Text("Weekends") }
                        )
                    }

                    DayOfWeekSelectorRow(
                        mask = daysMask,
                        onToggleDay = { day -> daysMask = DayMask.toggle(daysMask, day) }
                    )

                    if ((daysMask and DayMask.EVERY_DAY) == 0) {
                        Text(
                            text = "Please select at least one day of the week.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    // ONE_TIME_UNTIL (Quick presets + Custom Date & Time Picker)
                    val zone = ZoneId.systemDefault()
                    val untilZdt = Instant.ofEpochMilli(untilEpochMillis).atZone(zone)
                    val dateFmt = remember { DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US) }
                    val timeFmt = remember { DateTimeFormatter.ofPattern("h:mm a", Locale.US) }

                    Text(
                        text = "Quick Durations",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "1h" to (System.currentTimeMillis() + 60L * 60_000L),
                            "3h" to (System.currentTimeMillis() + 3L * 60L * 60_000L),
                            "24h" to (System.currentTimeMillis() + 24L * 60L * 60_000L),
                            "8 AM" to computeNextMorningEightAmMillis(ZonedDateTime.now())
                        ).forEach { (chipLabel, targetMs) ->
                            OutlinedButton(
                                onClick = { untilEpochMillis = targetMs },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(chipLabel, maxLines = 1)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        TimeBoxCard(
                            label = "Resume Date",
                            valueText = untilZdt.format(dateFmt),
                            onClick = { showUntilDatePicker = true },
                            modifier = Modifier.weight(1.25f)
                        )
                        TimeBoxCard(
                            label = "Resume Time",
                            valueText = untilZdt.format(timeFmt),
                            onClick = { editingTimeTarget = TimeEditTarget.UNTIL_TIME },
                            modifier = Modifier.weight(0.95f)
                        )
                    }

                    if (untilEpochMillis <= nowMillis + 30_000L) {
                        Text(
                            text = "Please choose a future date and time.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            // SECTION 3: VIP KEYWORD & SENDER BYPASS (SMART EXCEPTIONS)
            SectionCard(title = "3. VIP Exceptions (Optional)") {
                Text(
                    text = "Allow important notifications containing specific keywords or contact names (like OTPs or family) to break through while muted. Checked purely in memory—message text is never saved.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = keywordInputDraft,
                        onValueChange = { keywordInputDraft = it },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Add keyword or sender (e.g., OTP, Mom)") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { commitDraftKeywords() }),
                        trailingIcon = {
                            if (keywordInputDraft.isNotEmpty()) {
                                IconButton(onClick = { keywordInputDraft = "" }) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Clear input"
                                    )
                                }
                            }
                        }
                    )
                    Button(
                        enabled = keywordInputDraft.isNotBlank(),
                        onClick = commitDraftKeywords
                    ) {
                        Text("Add")
                    }
                }

                Text(
                    text = "Quick Suggestions",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VipBypassMatcher.SUGGESTED_KEYWORDS.forEach { suggestion ->
                        val existingMatch = bypassKeywords.firstOrNull {
                            it.equals(suggestion, ignoreCase = true)
                        }
                        val isAdded = existingMatch != null
                        FilterChip(
                            selected = isAdded,
                            onClick = {
                                val updated = if (existingMatch != null) {
                                    bypassKeywords.filterNot {
                                        it.equals(suggestion, ignoreCase = true)
                                    }
                                } else {
                                    bypassKeywords + suggestion
                                }
                                bypassKeywordsSerialized =
                                    VipBypassMatcher.serializeForStorage(updated)
                            },
                            label = {
                                Text(if (isAdded) "✓ $suggestion" else "+ $suggestion")
                            }
                        )
                    }
                }

                if (bypassKeywords.isNotEmpty()) {
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Active VIP Exceptions (${bypassKeywords.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (bypassKeywords.size > 1) {
                            TextButton(
                                onClick = { bypassKeywordsSerialized = "" }
                            ) {
                                Text("Clear all")
                            }
                        }
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        bypassKeywords.forEach { kw ->
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            ) {
                                Row(
                                    modifier = Modifier.padding(
                                        start = 12.dp,
                                        end = 6.dp,
                                        top = 6.dp,
                                        bottom = 6.dp
                                    ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = NotiflowIcons.ShieldCheck,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = kw,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .clickable {
                                                val remaining = bypassKeywords.filterNot {
                                                    it.equals(kw, ignoreCase = true)
                                                }
                                                bypassKeywordsSerialized =
                                                    VipBypassMatcher.serializeForStorage(remaining)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Remove $kw",
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // SECTION 4: SUPPRESSION BEHAVIOR & OPTIONAL NAME
            SectionCard(title = "4. Behavior & Label") {
                SuppressionBehavior.entries.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { behaviorName = option.name }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        RadioButton(
                            selected = behavior == option,
                            onClick = { behaviorName = option.name }
                        )
                        Column(modifier = Modifier.padding(start = 6.dp, top = 2.dp)) {
                            Text(
                                text = option.title,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = option.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                HorizontalDivider()

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Schedule Name (Optional)") },
                    placeholder = { Text("e.g., Work Hours, Night Mode, Holiday Mute") }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    // APP MULTI-SELECT BOTTOM SHEET
    if (showAppSelectorSheet) {
        AppMultiSelectBottomSheet(
            installedApps = installedApps,
            selectedPackages = selectedPackages,
            onTogglePackage = { pkg ->
                selectedPackages = if (selectedPackages.contains(pkg)) {
                    selectedPackages - pkg
                } else {
                    selectedPackages + pkg
                }
            },
            onDismiss = { showAppSelectorSheet = false }
        )
    }

    // TIME PICKER DIALOG
    val activeTimeTarget = editingTimeTarget
    if (activeTimeTarget != null) {
        val zone = ZoneId.systemDefault()
        val initialHourMinute = when (activeTimeTarget) {
            TimeEditTarget.START -> (startMinute / 60) to (startMinute % 60)
            TimeEditTarget.END -> (endMinute / 60) to (endMinute % 60)
            TimeEditTarget.UNTIL_TIME -> {
                val zdt = Instant.ofEpochMilli(untilEpochMillis).atZone(zone)
                zdt.hour to zdt.minute
            }
        }
        val timeState = rememberTimePickerState(
            initialHour = initialHourMinute.first,
            initialMinute = initialHourMinute.second,
            is24Hour = false
        )
        AlertDialog(
            onDismissRequest = { editingTimeTarget = null },
            title = {
                Text(
                    when (activeTimeTarget) {
                        TimeEditTarget.START -> "Select Start Time"
                        TimeEditTarget.END -> "Select End Time"
                        TimeEditTarget.UNTIL_TIME -> "Select Resume Time"
                    }
                )
            },
            text = {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    TimePicker(state = timeState)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val pickedMinutes = timeState.hour * 60 + timeState.minute
                        when (activeTimeTarget) {
                            TimeEditTarget.START -> startMinute = pickedMinutes
                            TimeEditTarget.END -> endMinute = pickedMinutes
                            TimeEditTarget.UNTIL_TIME -> {
                                val currentZdt = Instant.ofEpochMilli(untilEpochMillis).atZone(zone)
                                val updatedZdt = currentZdt.toLocalDate()
                                    .atTime(timeState.hour, timeState.minute)
                                    .atZone(zone)
                                untilEpochMillis = updatedZdt.toInstant().toEpochMilli()
                            }
                        }
                        editingTimeTarget = null
                    }
                ) {
                    Text("OK")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingTimeTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // UTC-SAFE DATE PICKER DIALOG FOR "UNTIL DATE & TIME"
    if (showUntilDatePicker) {
        val zone = ZoneId.systemDefault()
        val currentLocalDate: LocalDate = Instant.ofEpochMilli(untilEpochMillis)
            .atZone(zone)
            .toLocalDate()
        val initialUtcMillis = currentLocalDate
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()

        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = initialUtcMillis
        )

        DatePickerDialog(
            onDismissRequest = { showUntilDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val selectedUtcMillis = datePickerState.selectedDateMillis
                        if (selectedUtcMillis != null) {
                            // Material3 DatePicker stores dates at 00:00 UTC — decode in UTC to preserve exact calendar day!
                            val pickedDate = Instant.ofEpochMilli(selectedUtcMillis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            val currentTime = Instant.ofEpochMilli(untilEpochMillis)
                                .atZone(zone)
                                .toLocalTime()
                            untilEpochMillis = pickedDate
                                .atTime(currentTime)
                                .atZone(zone)
                                .toInstant()
                                .toEpochMilli()
                        }
                        showUntilDatePicker = false
                    }
                ) {
                    Text("OK")
                }
            },
            dismissButton = {
                TextButton(onClick = { showUntilDatePicker = false }) {
                    Text("Cancel")
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showDeleteConfirm && initialRule != null && onDelete != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete schedule?") },
            text = {
                Text("This will permanently remove \"${initialRule.title}\" and restore notifications for its apps.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(initialRule.id)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Keep")
                }
            }
        )
    }
}

private enum class TimeEditTarget {
    START,
    END,
    UNTIL_TIME
}

private fun buildSmartTitle(
    packages: Set<String>,
    ruleType: RuleType,
    resolveLabel: (String) -> String
): String {
    val sortedLabels = packages.map(resolveLabel).sorted()
    val appPrefix = when (sortedLabels.size) {
        0 -> "Apps"
        1 -> sortedLabels.first()
        2 -> "${sortedLabels[0]} & ${sortedLabels[1]}"
        else -> "${sortedLabels[0]} + ${sortedLabels.size - 1} more"
    }
    return if (ruleType == RuleType.ONE_TIME_UNTIL) {
        "$appPrefix • Mute Until"
    } else {
        "$appPrefix • Schedule"
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.5.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            content()
        }
    }
}

@Composable
private fun ModeSegmentButton(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val container = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val content = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            )
        }
    }
}

@Composable
private fun TimeBoxCard(
    label: String,
    valueText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.DateRange,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = valueText,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun DayOfWeekSelectorRow(
    mask: Int,
    onToggleDay: (DayOfWeek) -> Unit
) {
    val days = listOf(
        DayOfWeek.MONDAY to "M",
        DayOfWeek.TUESDAY to "T",
        DayOfWeek.WEDNESDAY to "W",
        DayOfWeek.THURSDAY to "T",
        DayOfWeek.FRIDAY to "F",
        DayOfWeek.SATURDAY to "S",
        DayOfWeek.SUNDAY to "S"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        days.forEach { (day, letter) ->
            val selected = DayMask.contains(mask, day)
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    )
                    .clickable { onToggleDay(day) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = letter,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppMultiSelectBottomSheet(
    installedApps: List<InstalledApp>,
    selectedPackages: Set<String>,
    onTogglePackage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var search by remember { mutableStateOf("") }

    val filtered = remember(installedApps, search, selectedPackages) {
        val q = search.trim().lowercase(Locale.ROOT)
        val base = if (q.isEmpty()) {
            installedApps
        } else {
            installedApps.filter {
                it.label.lowercase(Locale.ROOT).contains(q) ||
                    it.packageName.lowercase(Locale.ROOT).contains(q)
            }
        }
        base.sortedWith(
            compareByDescending<InstalledApp> { selectedPackages.contains(it.packageName) }
                .thenBy { it.label.lowercase(Locale.ROOT) }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(540.dp)
                .padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Select Apps (${selectedPackages.size})",
                    style = MaterialTheme.typography.titleLarge
                )
                Button(onClick = onDismiss) {
                    Text("Done")
                }
            }

            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = {
                    Icon(imageVector = Icons.Default.Search, contentDescription = null)
                },
                trailingIcon = {
                    if (search.isNotEmpty()) {
                        IconButton(onClick = { search = "" }) {
                            Icon(imageVector = Icons.Default.Close, contentDescription = "Clear")
                        }
                    }
                },
                placeholder = { Text("Search installed apps...") }
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(items = filtered, key = { it.packageName }) { app ->
                    val checked = selectedPackages.contains(app.packageName)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onTogglePackage(app.packageName) }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AppAvatar(
                            packageName = app.packageName,
                            appLabel = app.label,
                            size = 40.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = app.packageName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { onTogglePackage(app.packageName) }
                        )
                    }
                }
            }
        }
    }
}
