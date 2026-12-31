package com.notiflow.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notiflow.app.engine.RuleEvaluationEngine
import com.notiflow.app.model.DayMask
import com.notiflow.app.model.SoundMode
import com.notiflow.app.model.SoundScheduleRule
import com.notiflow.app.model.SoundScheduleType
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoundScheduleEditorScreen(
    initialRule: SoundScheduleRule?,
    initialScheduleType: SoundScheduleType = SoundScheduleType.DAILY_RECURRING,
    onCancel: () -> Unit,
    onSave: (SoundScheduleRule) -> Unit,
    onDelete: ((Long) -> Unit)? = null
) {
    BackHandler(onBack = onCancel)

    val sanitizedInitial = remember(initialRule) { initialRule?.sanitized() }
    val isEditing = sanitizedInitial != null && sanitizedInitial.id > 0L

    var title by rememberSaveable {
        mutableStateOf(sanitizedInitial?.title ?: "")
    }
    var targetModeName by rememberSaveable {
        mutableStateOf((sanitizedInitial?.targetMode ?: SoundMode.SILENT).name)
    }
    val targetMode = runCatching { SoundMode.valueOf(targetModeName) }
        .getOrDefault(SoundMode.SILENT)

    var outsideModeName by rememberSaveable {
        mutableStateOf(
            (sanitizedInitial?.outsideMode
                ?: SoundMode.defaultDistinctOutsideModeFor(
                    sanitizedInitial?.targetMode ?: SoundMode.SILENT
                )).name
        )
    }
    val rawOutsideMode = runCatching { SoundMode.valueOf(outsideModeName) }
        .getOrDefault(SoundMode.defaultDistinctOutsideModeFor(targetMode))
    val outsideMode = SoundMode.ensureDistinctOutsideMode(targetMode, rawOutsideMode)

    var scheduleTypeName by rememberSaveable {
        mutableStateOf((sanitizedInitial?.scheduleType ?: initialScheduleType).name)
    }
    val scheduleType = runCatching { SoundScheduleType.valueOf(scheduleTypeName) }
        .getOrDefault(SoundScheduleType.DAILY_RECURRING)

    var startMinute by rememberSaveable {
        mutableIntStateOf(sanitizedInitial?.startMinuteOfDay ?: (22 * 60))
    }
    var endMinute by rememberSaveable {
        mutableIntStateOf(sanitizedInitial?.endMinuteOfDay ?: (7 * 60))
    }
    var daysMask by rememberSaveable {
        mutableIntStateOf(sanitizedInitial?.daysOfWeekMask ?: DayMask.EVERY_DAY)
    }

    val defaultStartMillis = remember {
        val base = sanitizedInitial?.startEpochMillis ?: 0L
        if (base > 0L) base else System.currentTimeMillis()
    }
    val defaultEndMillis = remember {
        val base = sanitizedInitial?.endEpochMillis ?: 0L
        if (base > System.currentTimeMillis() + 60_000L && base > defaultStartMillis) {
            base
        } else {
            defaultStartMillis + 2L * 60L * 60_000L
        }
    }

    var fixedStartMillis by rememberSaveable { mutableLongStateOf(defaultStartMillis) }
    var fixedEndMillis by rememberSaveable { mutableLongStateOf(defaultEndMillis) }

    var editingTimeTarget by remember { mutableStateOf<SoundTimeEditTarget?>(null) }
    var editingDateTarget by remember { mutableStateOf<SoundDateEditTarget?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val nowMillis = System.currentTimeMillis()
    val isValidModes = targetMode != outsideMode
    val isValidSchedule = when (scheduleType) {
        SoundScheduleType.DAILY_RECURRING -> (daysMask and DayMask.EVERY_DAY) != 0
        SoundScheduleType.FIXED_TIME_WINDOW ->
            fixedEndMillis > fixedStartMillis && fixedEndMillis > nowMillis + 15_000L
    }
    val canSave = isValidModes && isValidSchedule

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isEditing) "Edit Sound Profile" else "New Sound Profile",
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
                                contentDescription = "Delete sound profile",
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
                                buildDefaultSoundTitle(
                                    inMode = targetMode,
                                    outMode = outsideMode,
                                    type = scheduleType
                                )
                            }
                            val savedRule = SoundScheduleRule(
                                id = sanitizedInitial?.id ?: 0L,
                                title = resolvedTitle,
                                scheduleType = scheduleType,
                                targetMode = targetMode,
                                outsideMode = outsideMode,
                                startMinuteOfDay = startMinute,
                                endMinuteOfDay = endMinute,
                                daysOfWeekMask = daysMask,
                                startEpochMillis = if (scheduleType == SoundScheduleType.FIXED_TIME_WINDOW) {
                                    fixedStartMillis
                                } else {
                                    0L
                                },
                                endEpochMillis = if (scheduleType == SoundScheduleType.FIXED_TIME_WINDOW) {
                                    fixedEndMillis
                                } else {
                                    0L
                                },
                                isEnabled = true,
                                createdAtMillis = sanitizedInitial?.createdAtMillis
                                    ?: System.currentTimeMillis()
                            ).sanitized()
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
                        Text(if (isEditing) "Save Changes" else "Save Profile")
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
            // SECTION 1: IN-WINDOW & OUTSIDE-WINDOW SOUND MODES (ALL 6 DISTINCT COMBINATIONS)
            SoundSectionCard(title = "1. In-Window & Outside-Window Modes") {
                // Live Transition Summary Bar with 1-tap Swap
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TransitionSummaryColumn(
                            heading = "IN WINDOW",
                            mode = targetMode,
                            badgeContainer = MaterialTheme.colorScheme.primaryContainer,
                            badgeContent = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )

                        OutlinedButton(
                            onClick = {
                                val prevIn = targetMode
                                val prevOut = outsideMode
                                targetModeName = prevOut.name
                                outsideModeName = prevIn.name
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.padding(horizontal = 6.dp)
                        ) {
                            Icon(
                                imageVector = NotiflowIcons.SwapHorizontal,
                                contentDescription = "Swap in-window and outside-window modes",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Swap",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }

                        TransitionSummaryColumn(
                            heading = "OUTSIDE",
                            mode = outsideMode,
                            badgeContainer = MaterialTheme.colorScheme.secondaryContainer,
                            badgeContent = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Picker A: IN-WINDOW MODE
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "During Schedule (In Window)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Phone switches to this mode when the schedule starts:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SoundMode.entries.forEach { option ->
                            val selected = targetMode == option
                            SoundModeTile(
                                mode = option,
                                selected = selected,
                                enabled = true,
                                disabledReason = null,
                                usePrimaryHighlight = true,
                                onClick = {
                                    if (option != targetMode) {
                                        val prevTarget = targetMode
                                        targetModeName = option.name
                                        // If new in-window collides with current outside mode,
                                        // flip outside mode cleanly so they never match!
                                        if (outsideMode == option) {
                                            outsideModeName = prevTarget.name
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                HorizontalDivider()

                // Picker B: OUTSIDE-WINDOW MODE (current in-window mode disabled!)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Outside Schedule (When Window Ends)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Phone automatically reverts to this mode outside the window (cannot match in-window mode):",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SoundMode.entries.forEach { option ->
                            val isSameAsInWindow = option == targetMode
                            val selected = !isSameAsInWindow && outsideMode == option
                            SoundModeTile(
                                mode = option,
                                selected = selected,
                                enabled = !isSameAsInWindow,
                                disabledReason = if (isSameAsInWindow) "In-window" else null,
                                usePrimaryHighlight = false,
                                onClick = {
                                    if (!isSameAsInWindow) {
                                        outsideModeName = option.name
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // SECTION 2: SCHEDULE TYPE & TIMING
            SoundSectionCard(title = "2. Schedule Window") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SoundSegmentButton(
                        title = "Daily Recurring",
                        selected = scheduleType == SoundScheduleType.DAILY_RECURRING,
                        onClick = { scheduleTypeName = SoundScheduleType.DAILY_RECURRING.name },
                        modifier = Modifier.weight(1f)
                    )
                    SoundSegmentButton(
                        title = "Fixed Window",
                        selected = scheduleType == SoundScheduleType.FIXED_TIME_WINDOW,
                        onClick = { scheduleTypeName = SoundScheduleType.FIXED_TIME_WINDOW.name },
                        modifier = Modifier.weight(1f)
                    )
                }

                if (scheduleType == SoundScheduleType.DAILY_RECURRING) {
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
                            selected = startMinute == 22 * 60 && endMinute == 7 * 60 && daysMask == DayMask.EVERY_DAY,
                            onClick = {
                                startMinute = 22 * 60
                                endMinute = 7 * 60
                                daysMask = DayMask.EVERY_DAY
                            },
                            label = { Text("Sleep 10–7") }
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
                            selected = startMinute == 14 * 60 && endMinute == 16 * 60 && daysMask == DayMask.EVERY_DAY,
                            onClick = {
                                startMinute = 14 * 60
                                endMinute = 16 * 60
                                daysMask = DayMask.EVERY_DAY
                            },
                            label = { Text("Focus 2–4") }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SoundTimeBoxCard(
                            label = "Starts at",
                            valueText = RuleEvaluationEngine.formatMinuteOfDay(startMinute),
                            onClick = { editingTimeTarget = SoundTimeEditTarget.RECURRING_START },
                            modifier = Modifier.weight(1f)
                        )
                        SoundTimeBoxCard(
                            label = if (startMinute > endMinute) "Ends next day" else "Ends at",
                            valueText = RuleEvaluationEngine.formatMinuteOfDay(endMinute),
                            onClick = { editingTimeTarget = SoundTimeEditTarget.RECURRING_END },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    val startFormatted = RuleEvaluationEngine.formatMinuteOfDay(startMinute)
                    val endFormatted = RuleEvaluationEngine.formatMinuteOfDay(endMinute)
                    Text(
                        text = when {
                            startMinute > endMinute ->
                                "Overnight: ${targetMode.title} from $startFormatted until $endFormatted next morning, then ${outsideMode.title} outside."
                            startMinute == endMinute ->
                                "24-hour ${targetMode.title} on selected days, reverting to ${outsideMode.title} on unselected days."
                            else ->
                                "In window ($startFormatted – $endFormatted): ${targetMode.title} • Outside window: ${outsideMode.title}."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )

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

                    SoundDayOfWeekRow(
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
                    val zone = ZoneId.systemDefault()
                    val startZdt = Instant.ofEpochMilli(fixedStartMillis).atZone(zone)
                    val endZdt = Instant.ofEpochMilli(fixedEndMillis).atZone(zone)
                    val dateFmt = remember { DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US) }
                    val timeFmt = remember { DateTimeFormatter.ofPattern("h:mm a", Locale.US) }

                    Text(
                        text = "Quick Fixed Windows (from Now)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val baseNow = System.currentTimeMillis()
                        listOf(
                            "1h" to (baseNow + 60L * 60_000L),
                            "2h" to (baseNow + 2L * 60L * 60_000L),
                            "4h" to (baseNow + 4L * 60L * 60_000L),
                            "8 AM" to computeNextMorningEightAmMillis(ZonedDateTime.now())
                        ).forEach { (chipLabel, targetEndMs) ->
                            OutlinedButton(
                                onClick = {
                                    val freshNow = System.currentTimeMillis()
                                    fixedStartMillis = freshNow
                                    fixedEndMillis = targetEndMs
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(chipLabel, maxLines = 1)
                            }
                        }
                    }

                    Text(
                        text = "Window Start (Switches to ${targetMode.title})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SoundTimeBoxCard(
                            label = "Start Date",
                            valueText = startZdt.format(dateFmt),
                            onClick = { editingDateTarget = SoundDateEditTarget.FIXED_START_DATE },
                            modifier = Modifier.weight(1.2f)
                        )
                        SoundTimeBoxCard(
                            label = "Start Time",
                            valueText = startZdt.format(timeFmt),
                            onClick = { editingTimeTarget = SoundTimeEditTarget.FIXED_START_TIME },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Text(
                        text = "Window End (Reverts to ${outsideMode.title})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SoundTimeBoxCard(
                            label = "End Date",
                            valueText = endZdt.format(dateFmt),
                            onClick = { editingDateTarget = SoundDateEditTarget.FIXED_END_DATE },
                            modifier = Modifier.weight(1.2f)
                        )
                        SoundTimeBoxCard(
                            label = "End Time",
                            valueText = endZdt.format(timeFmt),
                            onClick = { editingTimeTarget = SoundTimeEditTarget.FIXED_END_TIME },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (fixedEndMillis <= fixedStartMillis) {
                        Text(
                            text = "End date & time must be after the start date & time.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else if (fixedEndMillis <= nowMillis + 15_000L) {
                        Text(
                            text = "End date & time must be in the future.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            // SECTION 3: OPTIONAL LABEL
            SoundSectionCard(title = "3. Profile Name (Optional)") {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Profile Name (Optional)") },
                    placeholder = { Text("e.g., Sleep Silent, On-Call Sound, Office Vibrate") }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    // TIME PICKER DIALOG
    val activeTimeTarget = editingTimeTarget
    if (activeTimeTarget != null) {
        val zone = ZoneId.systemDefault()
        val initialHourMinute = when (activeTimeTarget) {
            SoundTimeEditTarget.RECURRING_START -> (startMinute / 60) to (startMinute % 60)
            SoundTimeEditTarget.RECURRING_END -> (endMinute / 60) to (endMinute % 60)
            SoundTimeEditTarget.FIXED_START_TIME -> {
                val zdt = Instant.ofEpochMilli(fixedStartMillis).atZone(zone)
                zdt.hour to zdt.minute
            }
            SoundTimeEditTarget.FIXED_END_TIME -> {
                val zdt = Instant.ofEpochMilli(fixedEndMillis).atZone(zone)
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
                        SoundTimeEditTarget.RECURRING_START,
                        SoundTimeEditTarget.FIXED_START_TIME -> "Select Start Time"
                        SoundTimeEditTarget.RECURRING_END,
                        SoundTimeEditTarget.FIXED_END_TIME -> "Select End Time"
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
                            SoundTimeEditTarget.RECURRING_START -> startMinute = pickedMinutes
                            SoundTimeEditTarget.RECURRING_END -> endMinute = pickedMinutes
                            SoundTimeEditTarget.FIXED_START_TIME -> {
                                val currentZdt = Instant.ofEpochMilli(fixedStartMillis).atZone(zone)
                                fixedStartMillis = currentZdt.toLocalDate()
                                    .atTime(timeState.hour, timeState.minute)
                                    .atZone(zone)
                                    .toInstant()
                                    .toEpochMilli()
                            }
                            SoundTimeEditTarget.FIXED_END_TIME -> {
                                val currentZdt = Instant.ofEpochMilli(fixedEndMillis).atZone(zone)
                                fixedEndMillis = currentZdt.toLocalDate()
                                    .atTime(timeState.hour, timeState.minute)
                                    .atZone(zone)
                                    .toInstant()
                                    .toEpochMilli()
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

    // UTC-SAFE DATE PICKER DIALOG FOR FIXED WINDOW START / END
    val activeDateTarget = editingDateTarget
    if (activeDateTarget != null) {
        val zone = ZoneId.systemDefault()
        val sourceMillis = when (activeDateTarget) {
            SoundDateEditTarget.FIXED_START_DATE -> fixedStartMillis
            SoundDateEditTarget.FIXED_END_DATE -> fixedEndMillis
        }
        val currentLocalDate: LocalDate = Instant.ofEpochMilli(sourceMillis)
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
            onDismissRequest = { editingDateTarget = null },
            confirmButton = {
                TextButton(
                    onClick = {
                        val selectedUtcMillis = datePickerState.selectedDateMillis
                        if (selectedUtcMillis != null) {
                            val pickedDate = Instant.ofEpochMilli(selectedUtcMillis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            val currentTime = Instant.ofEpochMilli(sourceMillis)
                                .atZone(zone)
                                .toLocalTime()
                            val updatedMillis = pickedDate
                                .atTime(currentTime)
                                .atZone(zone)
                                .toInstant()
                                .toEpochMilli()
                            when (activeDateTarget) {
                                SoundDateEditTarget.FIXED_START_DATE -> {
                                    fixedStartMillis = updatedMillis
                                    if (fixedEndMillis <= updatedMillis) {
                                        fixedEndMillis = updatedMillis + 60L * 60_000L
                                    }
                                }
                                SoundDateEditTarget.FIXED_END_DATE -> {
                                    fixedEndMillis = updatedMillis
                                }
                            }
                        }
                        editingDateTarget = null
                    }
                ) {
                    Text("OK")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingDateTarget = null }) {
                    Text("Cancel")
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showDeleteConfirm && sanitizedInitial != null && onDelete != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete sound profile?") },
            text = {
                Text("This will permanently remove \"${sanitizedInitial.title}\".")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(sanitizedInitial.id)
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

@Composable
private fun TransitionSummaryColumn(
    heading: String,
    mode: SoundMode,
    badgeContainer: androidx.compose.ui.graphics.Color,
    badgeContent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = heading,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Bold
        )
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = badgeContainer,
            contentColor = badgeContent
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = iconForSoundMode(mode),
                    contentDescription = null,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = mode.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SoundModeTile(
    mode: SoundMode,
    selected: Boolean,
    enabled: Boolean,
    disabledReason: String?,
    usePrimaryHighlight: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        selected && usePrimaryHighlight -> MaterialTheme.colorScheme.primaryContainer
        selected -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        selected && usePrimaryHighlight -> MaterialTheme.colorScheme.onPrimaryContainer
        selected -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = when {
        !enabled -> MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
        selected && usePrimaryHighlight -> MaterialTheme.colorScheme.primary
        selected -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(14.dp)
            )
            .let { base ->
                if (enabled) base.clickable(onClick = onClick) else base.alpha(0.55f)
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 11.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = iconForSoundMode(mode),
                contentDescription = mode.title,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = mode.title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
            Text(
                text = when {
                    disabledReason != null -> disabledReason
                    selected -> "Selected"
                    else -> "Tap"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) {
                    contentColor
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }
    }
}

fun iconForSoundMode(mode: SoundMode): ImageVector = when (mode) {
    SoundMode.SILENT -> NotiflowIcons.VolumeSilent
    SoundMode.VIBRATE -> NotiflowIcons.PhoneVibrate
    SoundMode.SOUND -> NotiflowIcons.VolumeSound
}

private fun buildDefaultSoundTitle(
    inMode: SoundMode,
    outMode: SoundMode,
    type: SoundScheduleType
): String {
    val suffix = when (type) {
        SoundScheduleType.DAILY_RECURRING -> "Schedule"
        SoundScheduleType.FIXED_TIME_WINDOW -> "Window"
    }
    return "${inMode.title} → ${outMode.title} • $suffix"
}

private enum class SoundTimeEditTarget {
    RECURRING_START,
    RECURRING_END,
    FIXED_START_TIME,
    FIXED_END_TIME
}

private enum class SoundDateEditTarget {
    FIXED_START_DATE,
    FIXED_END_DATE
}

@Composable
private fun SoundSectionCard(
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
private fun SoundSegmentButton(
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
private fun SoundTimeBoxCard(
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
private fun SoundDayOfWeekRow(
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
