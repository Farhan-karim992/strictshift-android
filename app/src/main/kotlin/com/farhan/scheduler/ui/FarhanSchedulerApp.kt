package com.farhan.scheduler.ui

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.farhan.scheduler.data.BossStatus
import com.farhan.scheduler.data.BossUrgency
import com.farhan.scheduler.data.ChartBucket
import com.farhan.scheduler.data.Climate
import com.farhan.scheduler.data.ORDERED_WEEK_DAYS
import com.farhan.scheduler.data.TaskItem
import com.farhan.scheduler.data.computeBossStatus
import com.farhan.scheduler.data.computePeriodReport
import com.farhan.scheduler.data.dateKeyForMs
import com.farhan.scheduler.data.dateKeyOffsetDays
import com.farhan.scheduler.data.dayFullLabel
import com.farhan.scheduler.data.dayShortLabel
import com.farhan.scheduler.data.formatClock
import com.farhan.scheduler.data.formatShiftHeader
import com.farhan.scheduler.data.formatShortDateLabel
import com.farhan.scheduler.data.formatSlotWindow
import java.util.Calendar
import kotlin.math.abs

private val BgPhone = Color(0xFF0F172A)
private val CardBg = Color(0xFF1A2438)
private val SoftBg = Color(0xFF243047)
private val TextMain = Color(0xFFF3F4F6)
private val TextMuted = Color(0xFF9CA3AF)
private val TealAccent = Color(0xFF2DD4BF)
private val SkyAccent = Color(0xFF38BDF8)
private val GreenAccent = Color(0xFF4ADE80)
private val AmberAccent = Color(0xFFFBBF24)
private val OrangeUrgent = Color(0xFFF97316)
private val RedUrgent = Color(0xFFEF4444)

private fun urgencyColor(u: BossUrgency): Color = when (u) {
    BossUrgency.OVERDUE -> RedUrgent
    BossUrgency.CRITICAL -> OrangeUrgent
    BossUrgency.TIGHT -> AmberAccent
    BossUrgency.ON_TRACK -> TealAccent
}

@Composable
fun FarhanSchedulerApp(vm: SchedulerViewModel = viewModel()) {
    val state by vm.ui.collectAsStateWithLifecycle()
    val snackHost = remember { SnackbarHostState() }

    LaunchedEffect(state.toastMessage) {
        val msg = state.toastMessage
        if (msg != null) {
            snackHost.showSnackbar(msg)
            vm.clearToast()
        }
    }

    Scaffold(
        containerColor = BgPhone,
        snackbarHost = { SnackbarHost(snackHost) },
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BgPhone)
                    .padding(top = 42.dp, start = 20.dp, end = 20.dp, bottom = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = state.clockText,
                            fontSize = 23.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextMain
                        )
                        Text(
                            text = state.dayLeftText,
                            fontSize = 12.sp,
                            color = TextMuted
                        )
                    }

                    val isDue = state.waterDueMinutesLeft <= 0
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (isDue) AmberAccent.copy(alpha = 0.25f) else SkyAccent.copy(alpha = 0.16f),
                        modifier = Modifier.clickable { vm.logWater() }
                    ) {
                        Text(
                            text = if (isDue) "💧 Sip now (${state.waterGlassesToday}/${state.settings.waterGoalGlasses})"
                            else "💧 ${state.waterGlassesToday}/${state.settings.waterGoalGlasses}",
                            color = TextMain,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        },
        bottomBar = {
            val todayKey = dateKeyForMs(state.nowMs)
            val todayOpenCount = state.tasks.count {
                it.bucket == "TODAY" && (it.dateKey.ifBlank { todayKey }) == todayKey && !it.isDone
            }
            NavigationBar(containerColor = Color(0xFF0B1120)) {
                val itemColors = NavigationBarItemDefaults.colors(
                    selectedIconColor = TealAccent,
                    selectedTextColor = TealAccent,
                    unselectedIconColor = TextMuted,
                    unselectedTextColor = TextMuted,
                    indicatorColor = TealAccent.copy(alpha = 0.15f)
                )
                NavigationBarItem(
                    selected = state.currentTab == AppTab.NOW,
                    onClick = { vm.selectTab(AppTab.NOW) },
                    icon = { Text("🎯", fontSize = 18.sp) },
                    label = { Text("Now") },
                    colors = itemColors
                )
                NavigationBarItem(
                    selected = state.currentTab == AppTab.PLAN,
                    onClick = { vm.selectTab(AppTab.PLAN) },
                    icon = { Text("📝", fontSize = 18.sp) },
                    label = { Text("Plan ($todayOpenCount)") },
                    colors = itemColors
                )
                NavigationBarItem(
                    selected = state.currentTab == AppTab.REPORT,
                    onClick = { vm.selectTab(AppTab.REPORT) },
                    icon = { Text("📊", fontSize = 18.sp) },
                    label = { Text("Report") },
                    colors = itemColors
                )
                NavigationBarItem(
                    selected = state.currentTab == AppTab.WATER,
                    onClick = { vm.selectTab(AppTab.WATER) },
                    icon = { Text("💧", fontSize = 18.sp) },
                    label = { Text("Water") },
                    colors = itemColors
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (state.waterDueMinutesLeft <= 0) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = SkyAccent.copy(alpha = 0.16f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Drink 2 sips of water", color = TextMain, fontWeight = FontWeight.Bold)
                            Text("Your body is due for a sip.", color = TextMuted, fontSize = 12.sp)
                        }
                        Button(
                            onClick = { vm.logWater() },
                            colors = ButtonDefaults.buttonColors(containerColor = TealAccent, contentColor = Color(0xFF042F2E))
                        ) {
                            Text("Done ✓", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            if (state.currentTab != AppTab.WATER && state.currentTab != AppTab.REPORT) {
                BossBriefingBanner(state = state, vm = vm)
            }

            when (state.currentTab) {
                AppTab.NOW -> NowScreen(state = state, vm = vm)
                AppTab.PLAN -> PlanScreen(state = state, vm = vm)
                AppTab.REPORT -> ReportScreen(state = state, vm = vm)
                AppTab.WATER -> WaterScreen(state = state, vm = vm)
            }
        }
    }
}

@Composable
private fun BossBriefingBanner(state: SchedulerUiState, vm: SchedulerViewModel) {
    val todayKey = dateKeyForMs(state.nowMs)
    val openToday = state.tasks.filter {
        it.bucket == "TODAY" && (it.dateKey.ifBlank { todayKey }) == todayKey && !it.isDone
    }
    val target = openToday.firstOrNull { it.isActive } ?: openToday.minByOrNull { it.deadlineAtMs }
    if (target == null) {
        if (state.onTimeDoneToday > 0 || state.lateDoneToday > 0) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = GreenAccent.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("👔 BOSS: Desk cleared for now", color = GreenAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("On time: ${state.onTimeDoneToday} · Late: ${state.lateDoneToday}", color = TextMuted, fontSize = 12.sp)
                }
            }
        }
        return
    }

    val boss = computeBossStatus(target, state.nowMs, state.use24Hour, state.settings.harshBossMode)
    val isAngryBanner = state.lastBossAngryNote != null || boss.urgency == BossUrgency.OVERDUE
    val accent = if (state.lastBossAngryNote != null) RedUrgent else urgencyColor(boss.urgency)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = accent.copy(alpha = if (isAngryBanner) 0.22f else 0.13f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = if (isAngryBanner) "🤬 BOSS FURIOUS · ${boss.badgeText}" else "👔 BOSS · ${boss.badgeText}",
                    color = accent,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.size(10.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "✓ ${state.onTimeDoneToday} · 🤬 Skip ${state.skippedToday}",
                        color = TextMuted,
                        fontSize = 12.sp,
                        softWrap = false
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (state.settings.harshBossMode) RedUrgent.copy(alpha = 0.22f) else SoftBg,
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .clickable { vm.toggleHarshBossMode() }
                    ) {
                        Text(
                            text = if (state.settings.harshBossMode) "🤬 Harsh ON" else "🙂 Gentle",
                            color = if (state.settings.harshBossMode) RedUrgent else TextMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
            Text(
                text = state.lastBossAngryNote ?: boss.bossOrder,
                color = if (state.lastBossAngryNote != null) Color(0xFFFECACA) else TextMain,
                fontSize = 13.sp,
                fontWeight = if (state.lastBossAngryNote != null) FontWeight.Bold else FontWeight.Medium
            )
            val activeRoadmap = state.roadmapPlan
            val activeRoadmapDay = activeRoadmap?.days?.firstOrNull { it.dayNumber == activeRoadmap.currentDayNumber }
            if (state.lastBossAngryNote == null && activeRoadmapDay != null) {
                val hint = if (activeRoadmapDay.dontRule.isNotBlank()) {
                    "📘 Day ${activeRoadmapDay.dayNumber}/${activeRoadmap.days.size} · 🚫 ${activeRoadmapDay.dontRule}"
                } else {
                    "📘 Day ${activeRoadmapDay.dayNumber}/${activeRoadmap.days.size}: ${activeRoadmapDay.title}"
                }
                Text(
                    text = hint,
                    color = SkyAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (state.lastBossAngryNote != null) {
                TextButton(onClick = { vm.dismissBossNote() }) {
                    Text("OK Boss, I'll do it now", color = TextMuted, fontSize = 12.sp)
                }
            } else if (boss.urgency == BossUrgency.OVERDUE) {
                TextButton(onClick = { vm.rescheduleBossDay() }) {
                    Text("🎲 Shuffle & Re-Slot Now", color = RedUrgent, fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    }
}

@Composable
private fun NowScreen(state: SchedulerUiState, vm: SchedulerViewModel) {
    val todayKey = dateKeyForMs(state.nowMs)
    val active = state.tasks.firstOrNull { it.isActive && !it.isDone }
    if (active == null) {
        val nextTask = state.tasks.firstOrNull {
            it.bucket == "TODAY" && (it.dateKey.ifBlank { todayKey }) == todayKey && !it.isDone
        }
        Surface(shape = RoundedCornerShape(20.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Right now", color = TextMuted, fontSize = 13.sp)
                Text("Pick ONE thing to do", color = TextMain, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                if (nextTask != null) {
                    Button(
                        onClick = { vm.focusTask(nextTask.id) },
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = TealAccent, contentColor = Color(0xFF042F2E))
                    ) {
                        Text("▶ ${nextTask.title} (${nextTask.estMinutes}m)", fontWeight = FontWeight.Bold)
                    }
                } else {
                    Text("Your list is empty. Add 1 small thing.", color = TextMuted, textAlign = TextAlign.Center)
                }
                OutlinedButton(
                    onClick = { vm.selectTab(AppTab.PLAN) },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("See all / Add task", color = TextMain)
                }
            }
        }
        return
    }

    val boss: BossStatus = computeBossStatus(active, state.nowMs, state.use24Hour, state.settings.harshBossMode)
    val bossAccent = urgencyColor(boss.urgency)

    Surface(shape = RoundedCornerShape(20.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = bossAccent.copy(alpha = 0.18f)
            ) {
                Text(
                    text = when {
                        boss.urgency == BossUrgency.OVERDUE -> "🚨 ${boss.badgeText}"
                        active.slotStartAtMs > state.nowMs -> "⏳ STARTS SOON · ${boss.badgeText}"
                        else -> "⏰ DEADLINE · ${boss.badgeText}"
                    },
                    color = bossAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            Text(
                text = active.title,
                color = TextMain,
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center
            )

            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(190.dp)) {
                val frac = (state.timerRemainingSec.toFloat() / state.timerTotalSec.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                val ringColor = when {
                    boss.urgency == BossUrgency.OVERDUE || state.timerRemainingSec <= 0 -> RedUrgent
                    boss.urgency == BossUrgency.CRITICAL || state.timerRemainingSec <= 180 -> OrangeUrgent
                    boss.urgency == BossUrgency.TIGHT -> AmberAccent
                    else -> TealAccent
                }
                Canvas(modifier = Modifier.size(180.dp)) {
                    drawArc(
                        color = Color(0x2894A3B8),
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = Stroke(width = 34f, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = 360f * frac,
                        useCenter = false,
                        style = Stroke(width = 34f, cap = StrokeCap.Round)
                    )
                }
                val absSec = abs(state.timerRemainingSec)
                val prefix = if (state.timerRemainingSec < 0) "+" else ""
                val digits = String.format(java.util.Locale.US, "%s%02d:%02d", prefix, absSec / 60, absSec % 60)
                Text(digits, color = TextMain, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold)
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { vm.toggleTimer() },
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TealAccent, contentColor = Color(0xFF042F2E))
                ) {
                    Text(if (state.timerRunning) "⏸ Pause" else "▶ Start", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Button(
                    onClick = { vm.completeActiveTask() },
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GreenAccent, contentColor = Color(0xFF052E16))
                ) {
                    Text("✓ Done", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { vm.startFiveMinSprint() }) {
                    Text("⚡ 5m", color = TextMuted)
                }
                TextButton(onClick = { vm.toggleBrownNoise() }) {
                    Text(if (state.brownNoiseOn) "🎧 On" else "🎧 Noise", color = if (state.brownNoiseOn) TealAccent else TextMuted)
                }
                if (active.tinySteps.isNotEmpty()) {
                    val doneSteps = active.tinySteps.count { it.done }
                    TextButton(onClick = { vm.toggleSteps() }) {
                        Text(if (state.showSteps) "Hide" else "Steps ($doneSteps/${active.tinySteps.size})", color = TextMuted)
                    }
                }
                TextButton(onClick = { vm.skipTask(active.id) }) {
                    Text("⏭ Skip", color = RedUrgent, fontWeight = FontWeight.Bold)
                }
            }

            if (boss.urgency == BossUrgency.OVERDUE || boss.urgency == BossUrgency.CRITICAL) {
                TextButton(onClick = { vm.extendTaskDeadline(active.id, 15) }) {
                    Text(
                        text = if (active.extensionsUsed > 0) "Ask Boss +15m (extended ${active.extensionsUsed}x)" else "Ask Boss +15m Limit",
                        color = bossAccent,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    if (state.showSteps && active.tinySteps.isNotEmpty()) {
        Surface(shape = RoundedCornerShape(20.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                active.tinySteps.forEach { step ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SoftBg,
                        modifier = Modifier.fillMaxWidth().clickable { vm.toggleStep(active.id, step.id) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = step.done,
                                onCheckedChange = { vm.toggleStep(active.id, step.id) },
                                colors = CheckboxDefaults.colors(checkedColor = TealAccent)
                            )
                            Text(
                                text = step.text,
                                color = if (step.done) TextMuted else TextMain,
                                textDecoration = if (step.done) TextDecoration.LineThrough else TextDecoration.None,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanScreen(state: SchedulerUiState, vm: SchedulerViewModel) {
    val context = LocalContext.current
    var draftTitle by remember { mutableStateOf("") }
    var draftMins by remember { mutableIntStateOf(15) }
    var showPasteWeekly by remember { mutableStateOf(false) }
    var pasteWeeklyDraft by remember { mutableStateOf("") }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            var displayName: String? = null
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) displayName = c.getString(0)
            }
            vm.importWeeklyFile(uri, displayName)
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = TextMain,
        unfocusedTextColor = TextMain,
        focusedBorderColor = TealAccent,
        unfocusedBorderColor = Color(0x3394A3B8)
    )

    val todayKey = dateKeyForMs(state.nowMs)
    val selectedKey = state.selectedPlanDateKey.ifBlank { todayKey }
    val selectedDayLabel = formatShortDateLabel(selectedKey, state.nowMs)
    val yesterdayKey = dateKeyOffsetDays(-1, state.nowMs)
    val startOffset = if (state.tasks.any { it.bucket == "TODAY" && it.dateKey == yesterdayKey }) -1 else 0
    val dayKeys = (startOffset..6).map { dateKeyOffsetDays(it, state.nowMs) }

    Surface(shape = RoundedCornerShape(18.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "📅 Day-Wise Calendar",
                    color = TextMain,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
                Text(
                    text = if (selectedKey == todayKey) "Viewing Today" else "Viewing $selectedDayLabel",
                    color = SkyAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                dayKeys.forEach { dayKey ->
                    val isSelected = dayKey == selectedKey
                    val openCount = state.tasks.count {
                        it.bucket == "TODAY" && (it.dateKey.ifBlank { todayKey }) == dayKey && !it.isDone
                    }
                    val doneCount = state.tasks.count {
                        it.bucket == "TODAY" && (it.dateKey.ifBlank { todayKey }) == dayKey && it.isDone
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) TealAccent.copy(alpha = 0.24f) else SoftBg,
                        modifier = Modifier
                            .then(
                                if (isSelected) {
                                    Modifier.border(1.dp, TealAccent, RoundedCornerShape(12.dp))
                                } else {
                                    Modifier
                                }
                            )
                            .clickable { vm.selectPlanDate(dayKey) }
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = formatShortDateLabel(dayKey, state.nowMs),
                                color = if (isSelected) TealAccent else if (openCount > 0) TextMain else TextMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = when {
                                    openCount > 0 -> "$openCount open"
                                    doneCount > 0 -> "$doneCount done"
                                    else -> "Free"
                                },
                                color = if (openCount > 0) AmberAccent else if (doneCount > 0) GreenAccent else TextMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }

    Surface(shape = RoundedCornerShape(20.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Give tasks to your Boss",
                    color = TextMain,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
                Text(
                    text = "For $selectedDayLabel",
                    color = TealAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            OutlinedTextField(
                value = draftTitle,
                onValueChange = { draftTitle = it },
                placeholder = { Text("Type 1 task or multiple lines (new line / ;)...", color = TextMuted) },
                minLines = 2,
                maxLines = 4,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Slot size:", color = TextMuted, fontSize = 12.sp)
                listOf(5, 15, 25, 45).forEach { m ->
                    val selected = draftMins == m
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) TealAccent.copy(alpha = 0.25f) else SoftBg,
                        modifier = Modifier.clickable { draftMins = m }
                    ) {
                        Text(
                            "${m}m",
                            color = if (selected) TealAccent else TextMuted,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Job shift:", color = SkyAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                val s = state.settings
                listOf(
                    Triple(true, 8 * 60, "8 AM 8h"),
                    Triple(true, 9 * 60, "9 AM 8h"),
                    Triple(true, 10 * 60, "10 AM 8h"),
                    Triple(false, s.shiftStartMinutes, "Now")
                ).forEach { (enabled, startMin, label) ->
                    val selected = if (enabled) s.shiftModeEnabled && s.shiftStartMinutes == startMin else !s.shiftModeEnabled
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) SkyAccent.copy(alpha = 0.24f) else SoftBg,
                        modifier = Modifier.clickable { vm.selectWorkShift(enabled, startMin, 8) }
                    ) {
                        Text(
                            text = label,
                            color = if (selected) SkyAccent else TextMuted,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp)
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        if (draftTitle.isNotBlank()) {
                            vm.assignTasksToBoss(draftTitle, draftMins)
                            draftTitle = ""
                        }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = TealAccent, contentColor = Color(0xFF042F2E))
                ) {
                    Text("👔 Assign to $selectedDayLabel", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = {
                        if (draftTitle.isNotBlank()) {
                            vm.addTask(draftTitle, draftMins, "LATER")
                            draftTitle = ""
                        }
                    }
                ) {
                    Text("Later", color = TextMain)
                }
            }
        }
    }

    val selectedDayOpen = state.tasks.filter {
        it.bucket == "TODAY" && (it.dateKey.ifBlank { todayKey }) == selectedKey && !it.isDone
    }
    val selectedDayDone = state.tasks.count {
        it.bucket == "TODAY" && (it.dateKey.ifBlank { todayKey }) == selectedKey && it.isDone
    }
    if (selectedDayOpen.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$selectedDayLabel Boss Slots (${selectedDayOpen.size})",
                    color = TextMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (selectedKey == todayKey) {
                        formatShiftHeader(state.settings, state.nowMs, state.use24Hour)
                    } else {
                        "Remembered for $selectedDayLabel ($selectedKey)"
                    },
                    color = SkyAccent,
                    fontSize = 11.sp
                )
            }
            TextButton(onClick = { vm.rescheduleBossDay() }) {
                Text("🎲 Shuffle Slots", color = AmberAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
        }
    } else {
        Surface(shape = RoundedCornerShape(16.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "No tasks scheduled for $selectedDayLabel",
                    color = TextMain,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
                Text(
                    text = if (selectedDayDone > 0) {
                        "✅ $selectedDayDone completed on $selectedDayLabel. Add more above or import a weekly schedule below."
                    } else {
                        "Add tasks above to save them for $selectedDayLabel, or import a weekly schedule below to remember every day."
                    },
                    color = TextMuted,
                    fontSize = 12.sp
                )
            }
        }
    }

    selectedDayOpen.forEachIndexed { idx, t ->
        if (idx > 0 && t.breakBeforeMin > 0 && t.breakReason.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = SkyAccent.copy(alpha = 0.10f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = t.breakReason,
                        color = SkyAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (t.breakBeforeMin >= 60) "${t.breakBeforeMin / 60}h rest" else "${t.breakBeforeMin}m break",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        TaskCardRow(
            slotNumber = idx + 1,
            task = t,
            nowMs = state.nowMs,
            use24Hour = state.use24Hour,
            useHarsh = state.settings.harshBossMode,
            onFocus = { vm.focusTask(t.id) },
            onDone = { vm.completeTask(t.id) },
            onSkip = { vm.skipTask(t.id) },
            onExtend = { vm.extendTaskDeadline(t.id, 15) }
        )
    }

    if (selectedDayOpen.size > 2) {
        TextButton(onClick = { vm.moveExtraTasksToLater() }, modifier = Modifier.fillMaxWidth()) {
            Text("Feeling overwhelmed? Move extra tasks to Later", color = TextMuted)
        }
    }

    val later = state.tasks.filter { it.bucket != "TODAY" && !it.isDone }
    if (later.isNotEmpty()) {
        Text("Saved for Later (${later.size})", color = TextMuted, fontSize = 13.sp)
        later.forEach { t ->
            Surface(shape = RoundedCornerShape(16.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(t.title, color = TextMain, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.moveTaskToToday(t.id) }) {
                            Text("Move to $selectedDayLabel", color = TextMain)
                        }
                        TextButton(onClick = { vm.deleteTask(t.id) }) {
                            Text("Remove", color = TextMuted)
                        }
                    }
                }
            }
        }
    }

    WeeklyUploadCard(
        state = state,
        vm = vm,
        showPaste = showPasteWeekly,
        pasteDraft = pasteWeeklyDraft,
        onTogglePaste = { showPasteWeekly = !showPasteWeekly },
        onPasteChange = { pasteWeeklyDraft = it },
        onPickFile = { filePicker.launch(arrayOf("*/*")) },
        onApplyPaste = {
            if (pasteWeeklyDraft.isNotBlank()) {
                vm.importWeeklyText(pasteWeeklyDraft)
                showPasteWeekly = false
            }
        }
    )
}

@Composable
private fun WeeklyUploadCard(
    state: SchedulerUiState,
    vm: SchedulerViewModel,
    showPaste: Boolean,
    pasteDraft: String,
    onTogglePaste: () -> Unit,
    onPasteChange: (String) -> Unit,
    onPickFile: () -> Unit,
    onApplyPaste: () -> Unit
) {
    Surface(shape = RoundedCornerShape(20.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("📄 Smart PDF & Schedule Importer", color = TextMain, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    val roadmap = state.roadmapPlan
                    Text(
                        text = when {
                            roadmap != null -> "📘 ${roadmap.title} · Day ${roadmap.currentDayNumber}/${roadmap.days.size}"
                            state.weeklySchedule.isEmpty() -> "Upload .pdf, .txt, .csv, .ics, .docx or paste your plan"
                            else -> "${state.weeklySchedule.size} weekly tasks loaded (auto-syncs daily)"
                        },
                        color = if (roadmap != null) SkyAccent else TextMuted,
                        fontSize = 11.sp
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onPickFile,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = SkyAccent, contentColor = Color(0xFF082F49))
                ) {
                    Text("📁 Upload PDF / File", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(onClick = onTogglePaste) {
                    Text(if (showPaste) "Close" else "📋 Paste Text", color = TextMain)
                }
            }

            OutlinedButton(
                onClick = { vm.loadBuiltinPythonAiPlan() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (state.roadmapPlan == null) {
                        "🚀 Load 8-Week Python + Applied AI PDF Plan (48 Days)"
                    } else {
                        "↻ Reset to 8-Week Python + AI Plan (Day 1)"
                    },
                    color = TealAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            val roadmap = state.roadmapPlan
            if (roadmap != null) {
                val curDay = roadmap.days.firstOrNull { it.dayNumber == roadmap.currentDayNumber }
                    ?: roadmap.days.firstOrNull()
                if (curDay != null) {
                    Surface(shape = RoundedCornerShape(14.dp), color = SoftBg, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Week ${curDay.weekNumber} · ${curDay.title}",
                                    color = TextMain,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (curDay.dontRule.isNotBlank()) {
                                Text(
                                    text = "🚫 Boss Rule: ${curDay.dontRule}",
                                    color = AmberAccent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { vm.selectRoadmapDay(curDay.dayNumber - 1) },
                                    enabled = curDay.dayNumber > 1,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("◀ Prev Day", color = if (curDay.dayNumber > 1) TextMain else TextMuted, fontSize = 11.sp)
                                }
                                Button(
                                    onClick = { vm.selectRoadmapDay(curDay.dayNumber + 1) },
                                    enabled = curDay.dayNumber < roadmap.days.size,
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = TealAccent, contentColor = Color(0xFF042F2E))
                                ) {
                                    Text(
                                        text = if (curDay.dayNumber < roadmap.days.size) "Next Day (${curDay.dayNumber + 1}) ▶" else "Day 48!",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = { vm.toggleRoadmapClockMode() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (state.roadmapRollFromNow) {
                                        "⚡ Mode: Running All Blocks From Now (tap for 9–6 Clock)"
                                    } else {
                                        "🕘 Mode: 9–6 Timetable Clock (tap to Roll From Now)"
                                    },
                                    color = SkyAccent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            if (showPaste) {
                OutlinedTextField(
                    value = pasteDraft,
                    onValueChange = onPasteChange,
                    placeholder = {
                        Text(
                            "Monday: 9:00 AM Standup 30m\nTuesday: Deep work 45m\nDaily: Review inbox 15m",
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    },
                    minLines = 4,
                    maxLines = 8,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextMain,
                        unfocusedTextColor = TextMain,
                        focusedBorderColor = SkyAccent,
                        unfocusedBorderColor = Color(0x3394A3B8)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = onApplyPaste,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = TealAccent, contentColor = Color(0xFF042F2E))
                ) {
                    Text("Read Schedule & Update App", fontWeight = FontWeight.Bold)
                }
            }

            if (roadmap == null && state.weeklySchedule.isNotEmpty()) {
                val todayDow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ORDERED_WEEK_DAYS.forEach { dow ->
                        val count = state.weeklySchedule.count { it.dayOfWeek == dow }
                        val sel = state.selectedWeekDay == dow
                        val isToday = dow == todayDow
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (sel) TealAccent.copy(alpha = 0.25f) else SoftBg,
                            modifier = Modifier.clickable { vm.selectWeekDay(dow) }
                        ) {
                            Text(
                                text = "${dayShortLabel(dow)}${if (isToday) "*" else ""} ($count)",
                                color = if (sel) TealAccent else if (count > 0) TextMain else TextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                val dayItems = state.weeklySchedule.filter { it.dayOfWeek == state.selectedWeekDay }
                if (dayItems.isEmpty()) {
                    Text(
                        text = "No tasks scheduled for ${dayFullLabel(state.selectedWeekDay)}.",
                        color = TextMuted,
                        fontSize = 12.sp
                    )
                } else {
                    dayItems.forEach { item ->
                        val timeText = item.preferredStartMin?.let { min ->
                            val cal = Calendar.getInstance().apply {
                                set(Calendar.HOUR_OF_DAY, min / 60)
                                set(Calendar.MINUTE, min % 60)
                            }
                            "${formatClock(cal.timeInMillis, state.use24Hour)} · "
                        } ?: ""
                        Text(
                            text = "• $timeText${item.title} (${item.estMinutes}m)",
                            color = TextMain,
                            fontSize = 12.sp
                        )
                    }
                    OutlinedButton(
                        onClick = { vm.applyWeeklyDayToBoss(state.selectedWeekDay) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "▶ Load ${dayFullLabel(state.selectedWeekDay)} into Boss Schedule",
                            color = TealAccent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskCardRow(
    slotNumber: Int,
    task: TaskItem,
    nowMs: Long,
    use24Hour: Boolean,
    useHarsh: Boolean,
    onFocus: () -> Unit,
    onDone: () -> Unit,
    onSkip: () -> Unit,
    onExtend: () -> Unit
) {
    val boss = computeBossStatus(task, nowMs, use24Hour, useHarsh)
    val accent = urgencyColor(boss.urgency)
    val slotLabel = if (task.slotStartAtMs > 0L) {
        "🗓 #${slotNumber} · ${formatSlotWindow(task.slotStartAtMs, task.deadlineAtMs, use24Hour, nowMs)}"
    } else {
        "⏰ ${boss.badgeText}"
    }

    Surface(shape = RoundedCornerShape(16.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.weight(1f)) {
                    Surface(shape = RoundedCornerShape(999.dp), color = accent.copy(alpha = 0.18f)) {
                        Text(
                            text = if (boss.urgency == BossUrgency.OVERDUE) "🚨 #${slotNumber} OVERDUE" else slotLabel,
                            color = accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(Modifier.size(8.dp))
                Text(
                    text = buildString {
                        append("${task.estMinutes}m")
                        if (task.skippedCount > 0) append(" · 🤬 ${task.skippedCount}x skip")
                        if (task.extensionsUsed > 0) append(" · +${task.extensionsUsed}x")
                    },
                    color = if (task.skippedCount > 0) RedUrgent else TextMuted,
                    fontSize = 12.sp,
                    softWrap = false
                )
            }
            Text(task.title, color = TextMain, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!task.isActive) {
                    Button(
                        onClick = onFocus,
                        colors = ButtonDefaults.buttonColors(containerColor = TealAccent, contentColor = Color(0xFF042F2E))
                    ) {
                        Text("▶ Do Now", fontWeight = FontWeight.Bold)
                    }
                } else {
                    Text("Active on Now", color = TealAccent, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(onClick = onDone) {
                    Text("✓ Done", color = TextMain)
                }
                TextButton(onClick = onSkip) {
                    Text("⏭ Skip", color = RedUrgent, fontWeight = FontWeight.Bold)
                }
                if (boss.urgency == BossUrgency.OVERDUE || boss.urgency == BossUrgency.CRITICAL) {
                    TextButton(onClick = onExtend) {
                        Text("+15m", color = accent, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun WaterScreen(state: SchedulerUiState, vm: SchedulerViewModel) {
    val hp = state.hydrationPlan
    var showScience by remember { mutableStateOf(false) }
    var weightInput by remember(hp.weightKg) { mutableStateOf(hp.weightKg.toString()) }
    var actMin by remember(hp.activityMin) { mutableIntStateOf(hp.activityMin) }
    var climate by remember(hp.climate) { mutableStateOf(hp.climate) }

    Surface(shape = RoundedCornerShape(20.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = if (state.waterDueMinutesLeft <= 0) "Time for a quick sip" else "Next alarm in ${state.waterDueMinutesLeft} mins",
                color = TextMuted,
                fontSize = 13.sp
            )
            Text(
                text = "${state.waterGlassesToday} / ${state.settings.waterGoalGlasses}",
                color = SkyAccent,
                fontSize = 42.sp,
                fontWeight = FontWeight.Black
            )
            Text("glasses today (250 mL each)", color = TextMuted, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { vm.logWater() },
                    modifier = Modifier.weight(1f).height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TealAccent, contentColor = Color(0xFF042F2E))
                ) {
                    Text("💧 I Drank 1 Glass", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(onClick = { vm.undoWater() }, modifier = Modifier.height(48.dp)) {
                    Text("Undo", color = TextMain)
                }
            }
        }
    }

    Surface(shape = RoundedCornerShape(20.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Quick Care Check-In", color = TextMain, fontWeight = FontWeight.Bold)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.logMeds() }, modifier = Modifier.weight(1f)) {
                    Text("💊 Meds (${state.medsToday})", color = TextMain)
                }
                OutlinedButton(onClick = { vm.logMeal() }, modifier = Modifier.weight(1f)) {
                    Text("🍽️ Food (${state.mealsToday})", color = TextMain)
                }
            }
            OutlinedButton(onClick = { vm.sendTestLockScreenAlert() }, modifier = Modifier.fillMaxWidth()) {
                Text("🔔 Send Test Water Lock-Screen Alarm", color = SkyAccent)
            }
            OutlinedButton(onClick = { vm.sendTestBossAlert() }, modifier = Modifier.fillMaxWidth()) {
                Text("🤬 Test Boss Roast & Harass Alarm", color = RedUrgent, fontWeight = FontWeight.Bold)
            }
        }
    }

    Surface(shape = RoundedCornerShape(20.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Science Guide: Daily Need", color = TextMain, fontWeight = FontWeight.Bold)
                TextButton(onClick = { showScience = !showScience }) {
                    Text(if (showScience) "Hide" else "Edit", color = TealAccent)
                }
            }
            Text(
                text = "For ${hp.weightKg} kg, ${hp.activityMin}m exercise & ${hp.climate.label.lowercase()} weather: drink ${hp.litersText} L (${hp.glasses} glasses), spaced every ${hp.intervalMin} mins.",
                color = TextMuted,
                fontSize = 13.sp
            )
            Text(
                text = "Why? Kidneys absorb ~800 mL/hr max. Small spaced glasses hydrate your brain; chugging wastes it. Taper 1h before sleep.",
                color = TextMuted,
                fontSize = 12.sp
            )

            if (showScience) {
                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = weightInput,
                    onValueChange = { weightInput = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Body Weight (kg)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = TextMain, unfocusedTextColor = TextMain),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 30, 60, 90).forEach { m ->
                        val sel = actMin == m
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (sel) TealAccent.copy(alpha = 0.25f) else SoftBg,
                            modifier = Modifier.clickable { actMin = m }
                        ) {
                            Text("${m}m", color = if (sel) TealAccent else TextMuted, modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Climate.entries.forEach { cl ->
                        val sel = climate == cl
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (sel) SkyAccent.copy(alpha = 0.25f) else SoftBg,
                            modifier = Modifier.clickable { climate = cl }
                        ) {
                            Text(cl.label, color = if (sel) SkyAccent else TextMuted, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                        }
                    }
                }
                Button(
                    onClick = {
                        vm.applyScienceHydration(weightInput.toIntOrNull() ?: 70, actMin, climate)
                        showScience = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = TealAccent, contentColor = Color(0xFF042F2E))
                ) {
                    Text("Apply & Schedule Alarms", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun ReportScreen(state: SchedulerUiState, vm: SchedulerViewModel) {
    val report = computePeriodReport(state.taskHistory, state.reportDaysWindow, state.nowMs)
    val weeklyQuick = computePeriodReport(state.taskHistory, 7, state.nowMs)
    val monthlyQuick = computePeriodReport(state.taskHistory, 30, state.nowMs)
    val isWeek = state.reportDaysWindow < 30
    val periodLabel = if (isWeek) "Weekly Analytics · Last 7 Days" else "Monthly Analytics · Last 30 Days"
    val totalLogged = report.completedCount + report.failedCount

    // 1. Hero Card: Segmented Switcher + Win-Rate Donut Ring + KPI Stack
    Surface(shape = RoundedCornerShape(22.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("📊 Boss Performance", color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                    Text(periodLabel, color = SkyAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = AmberAccent.copy(alpha = 0.18f)
                ) {
                    Text(
                        text = "🔥 ${report.currentWinStreak}d streak",
                        color = AmberAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            // Segmented Pill Switcher
            Surface(shape = RoundedCornerShape(14.dp), color = SoftBg, modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isWeek) TealAccent else Color.Transparent,
                        modifier = Modifier.weight(1f).clickable { vm.selectReportPeriod(7) }
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Weekly (7D)",
                                color = if (isWeek) Color(0xFF042F2E) else TextMain,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "${weeklyQuick.completedCount}✓ · ${weeklyQuick.failedCount}✕",
                                color = if (isWeek) Color(0xFF064E3B) else TextMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (!isWeek) SkyAccent else Color.Transparent,
                        modifier = Modifier.weight(1f).clickable { vm.selectReportPeriod(30) }
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Monthly (30D)",
                                color = if (!isWeek) Color(0xFF082F49) else TextMain,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "${monthlyQuick.completedCount}✓ · ${monthlyQuick.failedCount}✕",
                                color = if (!isWeek) Color(0xFF0C4A6E) else TextMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Donut Ring + KPI Stack
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(126.dp)) {
                    val compSweep = if (totalLogged > 0) (360f * report.completedCount / totalLogged.toFloat()) else 0f
                    val failSweep = if (totalLogged > 0) (360f - compSweep) else 0f
                    Canvas(modifier = Modifier.size(114.dp)) {
                        drawArc(
                            color = Color(0x2894A3B8),
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            style = Stroke(width = 24f, cap = StrokeCap.Round)
                        )
                        if (failSweep > 0f) {
                            drawArc(
                                color = RedUrgent,
                                startAngle = -90f + compSweep,
                                sweepAngle = failSweep,
                                useCenter = false,
                                style = Stroke(width = 24f, cap = StrokeCap.Butt)
                            )
                        }
                        if (compSweep > 0f) {
                            drawArc(
                                color = GreenAccent,
                                startAngle = -90f,
                                sweepAngle = compSweep,
                                useCenter = false,
                                style = Stroke(width = 24f, cap = StrokeCap.Round)
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (totalLogged > 0) "${report.completionRatePct}%" else "--",
                            color = TextMain,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Black
                        )
                        Text("WIN RATE", color = TextMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    KpiMiniPill(
                        dotColor = GreenAccent,
                        label = "Completed",
                        value = "${report.completedCount}",
                        sub = "${report.onTimeCount} on time · ${report.lateCount} late"
                    )
                    KpiMiniPill(
                        dotColor = RedUrgent,
                        label = "Failed / Missed",
                        value = "${report.failedCount}",
                        sub = "skipped or overdue"
                    )
                    KpiMiniPill(
                        dotColor = SkyAccent,
                        label = "Active Days",
                        value = "${report.activeDaysCount}",
                        sub = "out of last ${report.daysWindow}d"
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (report.failedCount > report.completedCount) RedUrgent.copy(alpha = 0.16f) else SoftBg,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "🤬 Boss Verdict: ${report.bossVerdict}",
                    color = if (report.failedCount > report.completedCount) Color(0xFFFECACA) else TextMain,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }

    // 2. Grouped Bar Chart Card
    Surface(shape = RoundedCornerShape(22.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = if (isWeek) "📈 Daily Output (7 Days)" else "📈 Period Trend (30 Days)",
                        color = TextMain,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text("Completed vs Failed per period", color = TextMuted, fontSize = 11.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    LegendDot(color = GreenAccent, label = "Done")
                    LegendDot(color = RedUrgent, label = "Failed")
                }
            }

            GroupedReportBarChart(buckets = report.chartBuckets)
        }
    }

    // 3. 28-Day Consistency Heatmap Calendar
    Surface(shape = RoundedCornerShape(22.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("🟩 28-Day Focus Grid", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text("${report.currentWinStreak}d streak", color = TealAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }

            val rows = report.heatmapDays.chunked(7)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                rows.forEach { weekRow ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        weekRow.forEach { cell ->
                            val cellTotal = cell.completedCount + cell.failedCount
                            val cellColor = when {
                                cellTotal == 0 -> SoftBg
                                cell.failedCount == 0 -> GreenAccent.copy(alpha = 0.85f)
                                cell.completedCount >= cell.failedCount -> TealAccent.copy(alpha = 0.72f)
                                cell.completedCount > 0 -> AmberAccent.copy(alpha = 0.78f)
                                else -> RedUrgent.copy(alpha = 0.82f)
                            }
                            val txtColor = if (cellTotal == 0) TextMuted else Color(0xFF06121E)
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(cellColor)
                                    .then(
                                        if (cell.isCurrent) {
                                            Modifier.border(1.5.dp, SkyAccent, RoundedCornerShape(8.dp))
                                        } else {
                                            Modifier
                                        }
                                    )
                            ) {
                                Text(
                                    text = cell.label,
                                    color = txtColor,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                LegendDot(color = SoftBg, label = "None")
                LegendDot(color = RedUrgent.copy(alpha = 0.82f), label = "Missed")
                LegendDot(color = AmberAccent.copy(alpha = 0.78f), label = "Mixed")
                LegendDot(color = GreenAccent.copy(alpha = 0.85f), label = "Crushed")
            }
        }
    }

    // 4. Miss Spotlight (Most vs Least Missed)
    Surface(shape = RoundedCornerShape(22.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("🎯 Miss Spotlight", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold)

            Surface(shape = RoundedCornerShape(14.dp), color = RedUrgent.copy(alpha = 0.14f), modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("🔥 Task Missed the Most", color = RedUrgent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                        val most = report.mostMissed
                        if (most == null) {
                            Text("Zero failed tasks in this period!", color = GreenAccent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        } else {
                            Text(most.taskTitle, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("${most.failedCount} failed · ${most.completedCount} done", color = Color(0xFFFECACA), fontSize = 11.sp)
                        }
                    }
                    report.mostMissed?.let { most ->
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(40.dp).clip(CircleShape).background(RedUrgent.copy(alpha = 0.25f))
                        ) {
                            Text("${most.failedCount}✕", color = RedUrgent, fontSize = 12.sp, fontWeight = FontWeight.Black)
                        }
                    }
                }
            }

            Surface(shape = RoundedCornerShape(14.dp), color = TealAccent.copy(alpha = 0.13f), modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("🏆 Task Missed the Least", color = TealAccent, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                        val least = report.leastMissed
                        if (least == null) {
                            Text("No tasks tracked yet in this period.", color = TextMuted, fontSize = 13.sp)
                        } else {
                            Text(least.taskTitle, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            val singleNote = if (report.taskStats.size == 1) " · 1 task tracked" else ""
                            Text("${least.failedCount} failed · ${least.completedCount} done$singleNote", color = TextMuted, fontSize = 11.sp)
                        }
                    }
                    report.leastMissed?.let { least ->
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(40.dp).clip(CircleShape).background(TealAccent.copy(alpha = 0.22f))
                        ) {
                            Text("${least.completedCount}✓", color = TealAccent, fontSize = 12.sp, fontWeight = FontWeight.Black)
                        }
                    }
                }
            }
        }
    }

    // 5. Per-Task Breakdown with Proportional Win/Fail Progress Bars
    Surface(shape = RoundedCornerShape(22.dp), color = CardBg, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("📋 Per-Task Breakdown (${report.taskStats.size})", color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            if (report.taskStats.isEmpty()) {
                Text(
                    text = "Complete or skip tasks on Now / Plan to see graphs and task win rates.",
                    color = TextMuted,
                    fontSize = 12.sp
                )
            } else {
                report.taskStats.take(20).forEachIndexed { idx, stat ->
                    val sum = (stat.completedCount + stat.failedCount).coerceAtLeast(1)
                    val compFrac = stat.completedCount.toFloat() / sum.toFloat()
                    val pct = (compFrac * 100f).toInt()
                    Surface(shape = RoundedCornerShape(14.dp), color = SoftBg, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "#${idx + 1} · ${stat.taskTitle}",
                                    color = TextMain,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                )
                                Text(
                                    text = "$pct% (${stat.completedCount}✓ / ${stat.failedCount}✕)",
                                    color = if (stat.failedCount > stat.completedCount) RedUrgent else GreenAccent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    softWrap = false
                                )
                            }
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(999.dp))
                            ) {
                                drawRect(color = RedUrgent.copy(alpha = 0.85f), size = size)
                                if (compFrac > 0f) {
                                    drawRect(
                                        color = GreenAccent,
                                        size = Size(width = size.width * compFrac, height = size.height)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KpiMiniPill(dotColor: Color, label: String, value: String, sub: String) {
    Surface(shape = RoundedCornerShape(12.dp), color = SoftBg, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.weight(1f)) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                Column {
                    Text(label, color = TextMain, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(sub, color = TextMuted, fontSize = 10.sp)
                }
            }
            Text(value, color = dotColor, fontSize = 16.sp, fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(label, color = TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun GroupedReportBarChart(buckets: List<ChartBucket>) {
    if (buckets.isEmpty()) return
    val maxVal = buckets.maxOf { maxOf(it.completedCount, it.failedCount) }.coerceAtLeast(2)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            buckets.forEach { b ->
                val txt = when {
                    b.completedCount == 0 && b.failedCount == 0 -> ""
                    else -> "${b.completedCount}/${b.failedCount}"
                }
                Text(
                    text = txt,
                    color = if (b.failedCount > b.completedCount) RedUrgent else TealAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Canvas(modifier = Modifier.fillMaxWidth().height(132.dp)) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
            listOf(0.25f, 0.55f, 0.95f).forEach { yFrac ->
                val y = size.height * yFrac
                drawLine(
                    color = Color(0x2894A3B8),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 2f,
                    pathEffect = dash
                )
            }

            val groupW = size.width / buckets.size.toFloat()
            val barW = (groupW * 0.24f).coerceIn(10f, 26f)
            val gap = (barW * 0.28f).coerceAtLeast(4f)
            val baseLineY = size.height * 0.95f
            val chartH = size.height * 0.85f

            buckets.forEachIndexed { idx, b ->
                val centerX = groupW * idx + groupW / 2f
                val doneH = (b.completedCount.toFloat() / maxVal.toFloat()) * chartH
                val failH = (b.failedCount.toFloat() / maxVal.toFloat()) * chartH

                // Subtle stub when 0 so baseline looks crisp
                val doneBarH = if (b.completedCount > 0) doneH.coerceAtLeast(10f) else 4f
                val failBarH = if (b.failedCount > 0) failH.coerceAtLeast(10f) else 4f

                drawRoundRect(
                    color = if (b.completedCount > 0) GreenAccent else Color(0x334ADE80),
                    topLeft = Offset(centerX - barW - gap / 2f, baseLineY - doneBarH),
                    size = Size(barW, doneBarH),
                    cornerRadius = CornerRadius(6f, 6f)
                )
                drawRoundRect(
                    color = if (b.failedCount > 0) RedUrgent else Color(0x33EF4444),
                    topLeft = Offset(centerX + gap / 2f, baseLineY - failBarH),
                    size = Size(barW, failBarH),
                    cornerRadius = CornerRadius(6f, 6f)
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            buckets.forEach { b ->
                Text(
                    text = b.label,
                    color = if (b.isCurrent) TealAccent else TextMuted,
                    fontSize = 10.sp,
                    fontWeight = if (b.isCurrent) FontWeight.ExtraBold else FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
