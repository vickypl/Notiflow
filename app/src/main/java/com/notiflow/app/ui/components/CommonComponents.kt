package com.notiflow.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.notiflow.app.data.AppIconCache
import com.notiflow.app.data.NotiflowRepository
import com.notiflow.app.engine.RuleEvaluationEngine
import com.notiflow.app.model.ActiveRuleMatch
import com.notiflow.app.model.InstalledApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime

@Composable
fun AppAvatar(
    packageName: String,
    appLabel: String,
    size: Dp = 42.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val iconBitmap by produceState<ImageBitmap?>(
        initialValue = AppIconCache.peek(packageName),
        key1 = packageName
    ) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                AppIconCache.loadOrNull(context, packageName)
            }
        }
    }

    val shape = RoundedCornerShape(size * 0.28f)
    val bitmap = iconBitmap
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = appLabel,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(shape)
        )
    } else {
        val initial = appLabel.trim().firstOrNull()?.uppercase() ?: "•"
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun AppAvatarStack(
    packages: Set<String>,
    iconSize: Dp = 34.dp,
    maxVisible: Int = 3
) {
    val context = LocalContext.current
    val ordered = packages.toList()
    val visible = ordered.take(maxVisible)
    val extra = (ordered.size - visible.size).coerceAtLeast(0)
    val overlapStep = iconSize * 0.72f

    Row(verticalAlignment = Alignment.CenterVertically) {
        val totalWidth = if (visible.isEmpty()) {
            0.dp
        } else {
            iconSize + overlapStep * (visible.size - 1)
        }
        Box(modifier = Modifier.width(totalWidth).height(iconSize)) {
            visible.forEachIndexed { index, pkg ->
                val label = NotiflowRepository.resolveAppLabel(context, pkg)
                Box(
                    modifier = Modifier
                        .offset(x = overlapStep * index)
                        .size(iconSize)
                        .clip(RoundedCornerShape(iconSize * 0.28f))
                        .border(
                            width = 1.5.dp,
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(iconSize * 0.28f)
                        )
                ) {
                    AppAvatar(packageName = pkg, appLabel = label, size = iconSize)
                }
            }
        }
        if (extra > 0) {
            Spacer(modifier = Modifier.width(6.dp))
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    text = "+$extra",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(50),
        modifier = modifier
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickMuteBottomSheet(
    app: InstalledApp,
    activeMatch: ActiveRuleMatch?,
    now: ZonedDateTime,
    onDismiss: () -> Unit,
    onSelectUntilMillis: (Long) -> Unit,
    onResumeNow: () -> Unit,
    onOpenCustomDateTime: () -> Unit,
    onOpenRecurringSchedule: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppAvatar(packageName = app.packageName, appLabel = app.label, size = 48.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = if (activeMatch != null) {
                        RuleEvaluationEngine.formatResumeBadge(activeMatch.endsAtMillis, now)
                    } else {
                        "Choose how long to silence notifications"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (activeMatch != null) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            if (activeMatch != null) {
                Button(
                    onClick = onResumeNow,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                ) {
                    Text("Resume Notifications Now")
                }
                HorizontalDivider()
            }

            Text(
                text = "Quick Temporary Mute",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val nowMillis = System.currentTimeMillis()
            val tomorrowMorningMillis = computeNextMorningEightAmMillis(now)

            val row1 = listOf(
                "30 min" to (nowMillis + 30L * 60_000L),
                "1 hour" to (nowMillis + 60L * 60_000L),
                "2 hours" to (nowMillis + 2L * 60L * 60_000L)
            )
            val row2 = listOf(
                "4 hours" to (nowMillis + 4L * 60L * 60_000L),
                "8 hours" to (nowMillis + 8L * 60L * 60_000L),
                "Until 8 AM" to tomorrowMorningMillis
            )

            listOf(row1, row2).forEach { presetRow ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    presetRow.forEach { (label, targetMillis) ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onSelectUntilMillis(targetMillis) }
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 14.dp, horizontal = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenCustomDateTime,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Until Date & Time")
                }
                Button(
                    onClick = onOpenRecurringSchedule,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Recurring Schedule")
                }
            }
        }
    }
}

fun computeNextMorningEightAmMillis(now: ZonedDateTime = ZonedDateTime.now()): Long {
    val todayEightAm = now.toLocalDate().atTime(8, 0).atZone(now.zone)
    val target = if (now.isBefore(todayEightAm)) {
        todayEightAm
    } else {
        todayEightAm.plusDays(1)
    }
    return target.toInstant().toEpochMilli()
}
