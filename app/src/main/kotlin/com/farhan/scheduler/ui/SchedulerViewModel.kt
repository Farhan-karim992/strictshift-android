package com.farhan.scheduler.ui

import android.app.Application
import android.net.Uri
import android.text.format.DateFormat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.farhan.scheduler.alarm.ReminderScheduler
import com.farhan.scheduler.alarm.ReminderScheduler.BossMood
import com.farhan.scheduler.audio.BrownNoisePlayer
import com.farhan.scheduler.data.Climate
import com.farhan.scheduler.data.HydrationPlan
import com.farhan.scheduler.data.ORDERED_WEEK_DAYS
import com.farhan.scheduler.data.ParsedScheduleDocument
import com.farhan.scheduler.data.RoadmapDay
import com.farhan.scheduler.data.RoadmapPlan
import com.farhan.scheduler.data.SchedulerSettings
import com.farhan.scheduler.data.SchedulerStore
import com.farhan.scheduler.data.TaskItem
import com.farhan.scheduler.data.TaskOutcomeEvent
import com.farhan.scheduler.data.WeeklyScheduleItem
import com.farhan.scheduler.data.WeeklyScheduleParser
import com.farhan.scheduler.data.assignBossTimeSlots
import com.farhan.scheduler.data.buildRoadmapTinySteps
import com.farhan.scheduler.data.computeDeadlineMs
import com.farhan.scheduler.data.computeHydrationPlan
import com.farhan.scheduler.data.dayFullLabel
import com.farhan.scheduler.data.defaultTinySteps
import com.farhan.scheduler.data.formatClock
import com.farhan.scheduler.data.parseBatchTaskLines
import com.farhan.scheduler.data.pickBossRoast
import com.farhan.scheduler.data.sortTasksByUrgency
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale

enum class AppTab { NOW, PLAN, REPORT, WATER }

data class SchedulerUiState(
    val currentTab: AppTab = AppTab.NOW,
    val settings: SchedulerSettings = SchedulerSettings(),
    val hydrationPlan: HydrationPlan = computeHydrationPlan(SchedulerSettings()),
    val tasks: List<TaskItem> = emptyList(),
    val waterGlassesToday: Int = 0,
    val medsToday: Int = 0,
    val mealsToday: Int = 0,
    val onTimeDoneToday: Int = 0,
    val lateDoneToday: Int = 0,
    val skippedToday: Int = 0,
    val lastBossAngryNote: String? = null,
    val weeklySchedule: List<WeeklyScheduleItem> = emptyList(),
    val selectedWeekDay: Int = Calendar.getInstance().get(Calendar.DAY_OF_WEEK),
    val roadmapPlan: RoadmapPlan? = null,
    val roadmapRollFromNow: Boolean = true,
    val taskHistory: List<TaskOutcomeEvent> = emptyList(),
    val reportDaysWindow: Int = 7,
    val lastWaterAtMs: Long = System.currentTimeMillis(),
    val nowMs: Long = System.currentTimeMillis(),
    val use24Hour: Boolean = false,
    val clockText: String = "--:--",
    val dayLeftText: String = "",
    val waterDueMinutesLeft: Int = 45,
    val timerRunning: Boolean = false,
    val timerTaskId: Long? = null,
    val timerTotalSec: Int = 900,
    val timerRemainingSec: Int = 900,
    val timerElapsedSessionSec: Int = 0,
    val brownNoiseOn: Boolean = false,
    val showSteps: Boolean = false,
    val toastMessage: String? = null
)

class SchedulerViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SchedulerStore(app)
    private val noise = BrownNoisePlayer()

    private val _ui = MutableStateFlow(SchedulerUiState())
    val ui: StateFlow<SchedulerUiState> = _ui.asStateFlow()

    init {
        refreshFromDisk(scheduleInitialAlarms = true)
        viewModelScope.launch {
            while (true) {
                delay(1000L)
                onSecondTick()
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        noise.stop()
    }

    fun refreshFromDisk(scheduleInitialAlarms: Boolean = false) {
        var snap = store.load()
        val now = System.currentTimeMillis()
        val is24 = DateFormat.is24HourFormat(getApplication())
        var angryNote = _ui.value.lastBossAngryNote

        val expired = if (!_ui.value.timerRunning) {
            snap.tasks.firstOrNull { it.bucket == "TODAY" && !it.isDone && it.deadlineAtMs in 1L..now }
        } else null
        if (expired != null) {
            val res = store.rescheduleMissedTask(expired.id, is24, now)
            snap = store.load()
            angryNote = "${res.roastHeadline}\n${res.roastBody}"
            ReminderScheduler.scheduleBossDeadlineAlarms(getApplication(), snap.tasks)
        }

        val todayDow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        if (snap.weeklySchedule.isNotEmpty() && !store.wasWeeklyAppliedToday()) {
            val todayItems = snap.weeklySchedule.filter { it.dayOfWeek == todayDow }
            if (todayItems.isNotEmpty()) {
                val merged = applyWeeklyItemsInternal(snap.tasks, todayItems, snap.settings, now)
                store.saveTasks(merged)
                store.markWeeklyAppliedToday()
                snap = store.load()
            } else {
                store.markWeeklyAppliedToday()
            }
        }

        val plan = computeHydrationPlan(snap.settings)
        val active = snap.tasks.firstOrNull { it.isActive && !it.isDone }

        _ui.update { cur ->
            val keepRunning = cur.timerRunning && cur.timerTaskId == active?.id
            val totalSec = if (active != null) (active.estMinutes * 60).coerceAtLeast(60) else 900
            val remaining = if (keepRunning) cur.timerRemainingSec
            else if (active != null) (totalSec - active.elapsedSeconds).coerceAtLeast(60)
            else 900

            cur.copy(
                settings = snap.settings,
                hydrationPlan = plan,
                tasks = snap.tasks,
                waterGlassesToday = snap.waterGlassesToday,
                medsToday = snap.medsToday,
                mealsToday = snap.mealsToday,
                onTimeDoneToday = snap.onTimeDoneToday,
                lateDoneToday = snap.lateDoneToday,
                skippedToday = snap.skippedToday,
                lastBossAngryNote = angryNote,
                weeklySchedule = snap.weeklySchedule,
                roadmapPlan = snap.roadmapPlan,
                taskHistory = snap.taskHistory,
                lastWaterAtMs = snap.lastWaterAtMs,
                nowMs = now,
                timerTaskId = active?.id,
                timerRunning = keepRunning,
                timerTotalSec = totalSec,
                timerRemainingSec = remaining
            )
        }
        updateClockMetrics()

        if (scheduleInitialAlarms) {
            store.setTimerRunning(false)
            val ctx = getApplication<Application>()
            val elapsedMin = ((System.currentTimeMillis() - snap.lastWaterAtMs) / 60_000L).toInt()
            val remainingWaterMin = (snap.settings.waterIntervalMin - elapsedMin).coerceAtLeast(1)
            ReminderScheduler.scheduleWaterReminder(ctx, remainingWaterMin)
            ReminderScheduler.scheduleBossDeadlineAlarms(ctx, snap.tasks)
            val openTask = snap.tasks.firstOrNull { it.bucket == "TODAY" && !it.isDone }
            if (openTask != null) {
                ReminderScheduler.scheduleMissedTaskNudge(ctx, openTask.title, 5)
            }
        }
    }

    private fun onSecondTick() {
        updateClockMetrics()
        val cur = _ui.value
        if (cur.timerRunning) {
            val nextRem = cur.timerRemainingSec - 1
            _ui.update {
                it.copy(
                    timerRemainingSec = nextRem,
                    timerElapsedSessionSec = it.timerElapsedSessionSec + 1
                )
            }
        } else {
            val now = System.currentTimeMillis()
            val expired = cur.tasks.firstOrNull { it.bucket == "TODAY" && !it.isDone && it.deadlineAtMs in 1L..now }
            if (expired != null) {
                skipTask(expired.id, fromTimeout = true)
            }
        }
    }

    private fun updateClockMetrics() {
        val cal = Calendar.getInstance()
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val m = cal.get(Calendar.MINUTE)
        val nowMin = h * 60 + m
        val s = _ui.value.settings
        val leftMin = (s.sleepMinutes - nowMin).coerceAtLeast(0)
        val dayLeft = if (leftMin > 0) "${leftMin / 60}h ${leftMin % 60}m left today" else "Rest time"

        val now = System.currentTimeMillis()
        val is24 = DateFormat.is24HourFormat(getApplication())
        val intervalMs = s.waterIntervalMin * 60_000L
        val diffMs = (_ui.value.lastWaterAtMs + intervalMs) - now
        val waterMinLeft = if (diffMs <= 0L) 0 else ((diffMs + 59_999L) / 60_000L).toInt()

        _ui.update {
            it.copy(
                nowMs = now,
                use24Hour = is24,
                clockText = formatClock(now, is24),
                dayLeftText = dayLeft,
                waterDueMinutesLeft = waterMinLeft
            )
        }
    }

    fun selectTab(tab: AppTab) {
        _ui.update { it.copy(currentTab = tab) }
    }

    fun selectReportPeriod(daysWindow: Int) {
        _ui.update { it.copy(reportDaysWindow = if (daysWindow >= 30) 30 else 7) }
    }

    fun toggleSteps() {
        _ui.update { it.copy(showSteps = !it.showSteps) }
    }

    fun toggleBrownNoise() {
        val on = noise.toggle()
        _ui.update { it.copy(brownNoiseOn = on, toastMessage = if (on) "Brown noise on" else "Brown noise off") }
    }

    private fun activateSlotNowIfUpcoming(
        tasks: List<TaskItem>,
        task: TaskItem,
        now: Long,
        minWindowMinutes: Int = 5
    ): List<TaskItem> {
        if (task.slotStartAtMs <= now) return tasks
        val ctx = getApplication<Application>()
        val durMs = maxOf(task.estMinutes.coerceIn(5, 180), minWindowMinutes) * 60_000L
        val updated = tasks.map {
            if (it.id == task.id) it.copy(slotStartAtMs = now, deadlineAtMs = now + durMs) else it
        }
        store.saveTasks(updated)
        ReminderScheduler.scheduleBossDeadlineAlarms(ctx, updated)
        return updated
    }

    fun toggleTimer() {
        val cur = _ui.value
        val act = cur.tasks.firstOrNull { it.isActive && !it.isDone } ?: return
        val ctx = getApplication<Application>()
        val nextRun = !cur.timerRunning
        store.setTimerRunning(nextRun)
        val latestTasks = if (nextRun) {
            val synced = activateSlotNowIfUpcoming(cur.tasks, act, System.currentTimeMillis())
            ReminderScheduler.scheduleFocusTimerAlarms(ctx, act.title, cur.timerRemainingSec.coerceAtLeast(10))
            ReminderScheduler.cancelMissedTaskNudge(ctx)
            synced
        } else {
            ReminderScheduler.cancelFocusTimerAlarms(ctx)
            ReminderScheduler.scheduleMissedTaskNudge(ctx, act.title, 5)
            cur.tasks
        }
        _ui.update { it.copy(tasks = latestTasks, timerRunning = nextRun, lastBossAngryNote = if (nextRun) null else it.lastBossAngryNote) }
    }

    fun startFiveMinSprint() {
        val cur = _ui.value
        val act = cur.tasks.firstOrNull { it.isActive && !it.isDone } ?: return
        val ctx = getApplication<Application>()
        store.setTimerRunning(true)
        val latestTasks = activateSlotNowIfUpcoming(cur.tasks, act, System.currentTimeMillis(), minWindowMinutes = 5)
        ReminderScheduler.scheduleFocusTimerAlarms(ctx, act.title, 300)
        ReminderScheduler.cancelMissedTaskNudge(ctx)
        _ui.update {
            it.copy(
                tasks = latestTasks,
                timerTotalSec = 300,
                timerRemainingSec = 300,
                timerRunning = true,
                lastBossAngryNote = null,
                toastMessage = "Just 5 minutes — start tiny"
            )
        }
    }

    fun skipTask(taskId: Long, fromTimeout: Boolean = false) {
        val ctx = getApplication<Application>()
        ReminderScheduler.cancelFocusTimerAlarms(ctx)
        val res = store.rescheduleMissedTask(taskId, _ui.value.use24Hour)
        if (res.missedTask == null) return
        val snap = store.load()
        ReminderScheduler.scheduleBossDeadlineAlarms(ctx, res.tasks)
        res.nextActiveTask?.let { next ->
            ReminderScheduler.scheduleMissedTaskNudge(ctx, next.title, 5)
        }
        ReminderScheduler.showBossNotification(
            ctx,
            res.nextActiveTask?.id ?: taskId,
            res.roastHeadline,
            res.roastBody,
            isHarassment = snap.settings.harshBossMode,
            mood = if (snap.settings.harshBossMode) BossMood.FURIOUS else BossMood.ANNOYED
        )
        val nextActive = res.nextActiveTask
        val total = ((nextActive?.estMinutes ?: 15) * 60).coerceAtLeast(60)
        val rem = (total - (nextActive?.elapsedSeconds ?: 0)).coerceAtLeast(60)
        _ui.update {
            it.copy(
                tasks = res.tasks,
                skippedToday = snap.skippedToday,
                taskHistory = snap.taskHistory,
                lastBossAngryNote = "${res.roastHeadline}\n${res.roastBody}",
                timerRunning = false,
                timerTaskId = nextActive?.id,
                timerTotalSec = total,
                timerRemainingSec = rem,
                timerElapsedSessionSec = 0,
                toastMessage = if (fromTimeout) "🤬 Time up! Boss angrily rescheduled your slot" else "🤬 Skipped! Boss reassigned to open slot"
            )
        }
    }

    fun dismissBossNote() {
        _ui.update { it.copy(lastBossAngryNote = null) }
    }

    fun completeActiveTask() {
        val act = _ui.value.tasks.firstOrNull { it.isActive && !it.isDone } ?: return
        completeTask(act.id)
    }

    fun completeTask(taskId: Long) {
        val ctx = getApplication<Application>()
        ReminderScheduler.cancelFocusTimerAlarms(ctx)
        val cur = _ui.value
        val extraSec = if (taskId == cur.timerTaskId) cur.timerElapsedSessionSec else 0
        val (updated, onTime) = store.completeTaskById(taskId, extraSec)
        val snap = store.load()
        val nextOpen = updated.firstOrNull { it.bucket == "TODAY" && !it.isDone }
        val promoted = if (nextOpen != null && updated.none { it.isActive && !it.isDone }) {
            val withNext = updated.map { if (it.id == nextOpen.id) it.copy(isActive = true) else it }
            store.saveTasks(withNext)
            withNext
        } else updated
        ReminderScheduler.scheduleBossDeadlineAlarms(ctx, promoted)
        if (nextOpen != null) {
            ReminderScheduler.scheduleMissedTaskNudge(ctx, nextOpen.title, 5)
        } else {
            ReminderScheduler.cancelMissedTaskNudge(ctx)
        }
        val activeNext = promoted.firstOrNull { it.isActive && !it.isDone }
        val nextTotal = if (activeNext != null) (activeNext.estMinutes * 60).coerceAtLeast(60) else 900
        val nextRem = if (activeNext != null) (nextTotal - activeNext.elapsedSeconds).coerceAtLeast(60) else 900
        val finishedRoadmapDay = nextOpen == null && cur.roadmapPlan != null
        _ui.update {
            it.copy(
                tasks = promoted,
                onTimeDoneToday = snap.onTimeDoneToday,
                lateDoneToday = snap.lateDoneToday,
                skippedToday = snap.skippedToday,
                taskHistory = snap.taskHistory,
                lastBossAngryNote = null,
                timerRunning = false,
                timerTaskId = activeNext?.id,
                timerTotalSec = nextTotal,
                timerRemainingSec = nextRem,
                timerElapsedSessionSec = 0,
                toastMessage = when {
                    finishedRoadmapDay -> "🎉 Day ${cur.roadmapPlan?.currentDayNumber} cleared! Advance in Plan."
                    onTime -> "On-time delivery ✓ Next Boss slot ready"
                    else -> "Done (past slot) ✓ Onto next slot"
                }
            )
        }
    }

    fun extendTaskDeadline(taskId: Long, extraMinutes: Int = 15) {
        val ctx = getApplication<Application>()
        val updated = store.extendTaskDeadline(taskId, extraMinutes)
        ReminderScheduler.scheduleBossDeadlineAlarms(ctx, updated)
        val target = updated.firstOrNull { it.id == taskId }
        val dueText = target?.let { formatClock(it.deadlineAtMs, _ui.value.use24Hour) } ?: ""
        _ui.update {
            it.copy(
                tasks = updated,
                toastMessage = "Boss extended limit +${extraMinutes}m (due $dueText)"
            )
        }
    }

    fun focusTask(taskId: Long) {
        val updated = _ui.value.tasks.map {
            it.copy(isActive = (it.id == taskId && !it.isDone), bucket = if (it.id == taskId) "TODAY" else it.bucket)
        }
        store.saveTasks(updated)
        val chosen = updated.firstOrNull { it.id == taskId }
        val total = ((chosen?.estMinutes ?: 15) * 60).coerceAtLeast(60)
        val rem = (total - (chosen?.elapsedSeconds ?: 0)).coerceAtLeast(60)
        _ui.update {
            it.copy(
                tasks = updated,
                currentTab = AppTab.NOW,
                timerTaskId = chosen?.id,
                timerTotalSec = total,
                timerRemainingSec = rem,
                timerRunning = false,
                timerElapsedSessionSec = 0
            )
        }
    }

    fun toggleStep(taskId: Long, stepId: Long) {
        val updated = _ui.value.tasks.map { t ->
            if (t.id == taskId) {
                t.copy(tinySteps = t.tinySteps.map { s -> if (s.id == stepId) s.copy(done = !s.done) else s })
            } else t
        }
        store.saveTasks(updated)
        _ui.update { it.copy(tasks = updated) }
    }

    fun assignTasksToBoss(rawInput: String, minutes: Int) {
        val titles = parseBatchTaskLines(rawInput)
        if (titles.isEmpty()) return
        val baseId = System.currentTimeMillis()
        val added = titles.mapIndexed { idx, title ->
            TaskItem(
                id = baseId + idx,
                title = title,
                bucket = "TODAY",
                estMinutes = minutes.coerceIn(5, 180),
                isActive = false,
                isDone = false,
                tinySteps = defaultTinySteps(title)
            )
        }
        val combined = _ui.value.tasks + added
        val now = System.currentTimeMillis()
        val runningId = if (_ui.value.timerRunning) _ui.value.timerTaskId else null
        val startedOpenId = _ui.value.tasks.firstOrNull {
            it.bucket == "TODAY" && !it.isDone && it.isActive && it.slotStartAtMs in 1L..now && it.deadlineAtMs > now
        }?.id
        val slotted = assignBossTimeSlots(
            combined,
            _ui.value.settings,
            nowMs = now,
            shuffleOrder = titles.size > 1,
            preserveActiveId = runningId ?: startedOpenId
        )
        store.saveTasks(slotted)
        val ctx = getApplication<Application>()
        ReminderScheduler.scheduleBossDeadlineAlarms(ctx, slotted)
        slotted.firstOrNull { it.bucket == "TODAY" && !it.isDone }?.let { first ->
            val waitMin = ((first.slotStartAtMs - now).coerceAtLeast(0L) / 60_000L).toInt()
            ReminderScheduler.scheduleMissedTaskNudge(ctx, first.title, waitMin + 5)
        }
        val active = slotted.firstOrNull { it.isActive && !it.isDone }
        val activeTotal = ((active?.estMinutes ?: 15) * 60).coerceAtLeast(60)
        val activeRem = (activeTotal - (active?.elapsedSeconds ?: 0)).coerceAtLeast(60)
        val startClock = active?.takeIf { it.slotStartAtMs > now }?.let {
            formatClock(it.slotStartAtMs, _ui.value.use24Hour)
        }
        _ui.update { cur ->
            val keepRunning = cur.timerRunning && cur.timerTaskId == active?.id
            cur.copy(
                tasks = slotted,
                timerTaskId = active?.id,
                timerTotalSec = if (keepRunning) cur.timerTotalSec else activeTotal,
                timerRemainingSec = if (keepRunning) cur.timerRemainingSec else activeRem,
                toastMessage = when {
                    titles.size == 1 && startClock != null -> "Boss scheduled it for $startClock (5m prep)!"
                    titles.size == 1 -> "Boss assigned time slot!"
                    startClock != null -> "Boss assigned ${titles.size} slots starting at $startClock!"
                    else -> "Boss assigned ${titles.size} sequential slots!"
                }
            )
        }
    }

    fun rescheduleBossDay() {
        val runningId = if (_ui.value.timerRunning) _ui.value.timerTaskId else null
        val slotted = assignBossTimeSlots(
            _ui.value.tasks,
            _ui.value.settings,
            shuffleOrder = true,
            preserveActiveId = runningId
        )
        store.saveTasks(slotted)
        val ctx = getApplication<Application>()
        ReminderScheduler.scheduleBossDeadlineAlarms(ctx, slotted)
        val active = slotted.firstOrNull { it.isActive && !it.isDone }
        val total = ((active?.estMinutes ?: 15) * 60).coerceAtLeast(60)
        val rem = (total - (active?.elapsedSeconds ?: 0)).coerceAtLeast(60)
        _ui.update {
            it.copy(
                tasks = slotted,
                timerTaskId = active?.id,
                timerTotalSec = total,
                timerRemainingSec = rem,
                timerRunning = false,
                toastMessage = "Boss shuffled slots with healthy breaks!"
            )
        }
    }

    fun selectWorkShift(enabled: Boolean, shiftStartMin: Int = 8 * 60, durationHours: Int = 8) {
        val updatedSettings = _ui.value.settings.copy(
            shiftModeEnabled = enabled,
            shiftStartMinutes = shiftStartMin,
            shiftDurationHours = durationHours
        )
        store.saveSettings(updatedSettings)
        val runningId = if (_ui.value.timerRunning) _ui.value.timerTaskId else null
        val slotted = assignBossTimeSlots(
            _ui.value.tasks,
            updatedSettings,
            shuffleOrder = false,
            preserveActiveId = runningId
        )
        store.saveTasks(slotted)
        ReminderScheduler.scheduleBossDeadlineAlarms(getApplication(), slotted)
        val active = slotted.firstOrNull { it.isActive && !it.isDone }
        val total = ((active?.estMinutes ?: 15) * 60).coerceAtLeast(60)
        val rem = (total - (active?.elapsedSeconds ?: 0)).coerceAtLeast(60)
        _ui.update {
            it.copy(
                settings = updatedSettings,
                tasks = slotted,
                timerTaskId = active?.id,
                timerTotalSec = total,
                timerRemainingSec = rem,
                toastMessage = if (enabled) {
                    "Set ${durationHours}h morning shift (${shiftStartMin / 60}:00 AM)"
                } else {
                    "Switched to flexible From-Now slots"
                }
            )
        }
    }

    fun addTask(title: String, minutes: Int, bucket: String, deadlinePresetMinutes: Int = 60) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        if (bucket == "TODAY") {
            assignTasksToBoss(clean, minutes)
            return
        }
        val deadlineMs = computeDeadlineMs(deadlinePresetMinutes, _ui.value.settings.sleepMinutes)
        val newItem = TaskItem(
            id = System.currentTimeMillis(),
            title = clean,
            bucket = bucket,
            estMinutes = minutes.coerceIn(5, 180),
            deadlineAtMs = deadlineMs,
            isActive = false,
            isDone = false,
            tinySteps = defaultTinySteps(clean)
        )
        val updated = sortTasksByUrgency(_ui.value.tasks + newItem)
        store.saveTasks(updated)
        _ui.update {
            it.copy(
                tasks = updated,
                toastMessage = "Saved for Later"
            )
        }
    }

    fun moveTaskToToday(taskId: Long) {
        val moved = _ui.value.tasks.map {
            if (it.id == taskId) it.copy(bucket = "TODAY", slotStartAtMs = 0L, deadlineAtMs = 0L) else it
        }
        val slotted = assignBossTimeSlots(moved, _ui.value.settings)
        store.saveTasks(slotted)
        ReminderScheduler.scheduleBossDeadlineAlarms(getApplication(), slotted)
        _ui.update { it.copy(tasks = slotted, toastMessage = "Boss slotted task into Today!") }
    }

    fun deleteTask(taskId: Long) {
        val updated = _ui.value.tasks.filterNot { it.id == taskId }
        store.saveTasks(updated)
        _ui.update { it.copy(tasks = updated) }
    }

    fun moveExtraTasksToLater() {
        val cur = _ui.value.tasks
        val active = cur.firstOrNull { it.bucket == "TODAY" && !it.isDone && it.isActive }
            ?: cur.filter { it.bucket == "TODAY" && !it.isDone }.minByOrNull { it.estMinutes }
        val updated = cur.map { t ->
            if (t.bucket == "TODAY" && !t.isDone) {
                if (active != null && t.id == active.id) t.copy(isActive = true)
                else t.copy(bucket = "LATER", isActive = false)
            } else t
        }
        store.saveTasks(updated)
        refreshFromDisk()
        _ui.update { it.copy(currentTab = AppTab.NOW, toastMessage = "Cleared Today down to 1 task") }
    }

    fun logWater() {
        val count = store.logWater()
        val s = _ui.value.settings
        ReminderScheduler.scheduleWaterReminder(getApplication(), s.waterIntervalMin)
        _ui.update {
            it.copy(
                waterGlassesToday = count,
                lastWaterAtMs = System.currentTimeMillis(),
                waterDueMinutesLeft = s.waterIntervalMin,
                toastMessage = "Water logged: $count/${s.waterGoalGlasses}"
            )
        }
    }

    fun undoWater() {
        val count = store.undoWater()
        _ui.update { it.copy(waterGlassesToday = count) }
    }

    fun logMeds() {
        val c = store.logMeds()
        _ui.update { it.copy(medsToday = c, toastMessage = "Meds logged ✓") }
    }

    fun logMeal() {
        val c = store.logMeal()
        _ui.update { it.copy(mealsToday = c, toastMessage = "Food logged ✓") }
    }

    fun applyScienceHydration(weightKg: Int, activityMin: Int, climate: Climate) {
        val base = _ui.value.settings.copy(
            weightKg = weightKg.coerceIn(40, 180),
            activityMin = activityMin.coerceIn(0, 240),
            climate = climate
        )
        val plan = computeHydrationPlan(base)
        val updated = base.copy(waterGoalGlasses = plan.glasses, waterIntervalMin = plan.intervalMin)
        store.saveSettings(updated)
        ReminderScheduler.scheduleWaterReminder(getApplication(), updated.waterIntervalMin)
        _ui.update {
            it.copy(
                settings = updated,
                hydrationPlan = plan,
                waterDueMinutesLeft = updated.waterIntervalMin,
                toastMessage = "Set ${plan.glasses} glasses · alarm every ${plan.intervalMin}m"
            )
        }
    }

    fun sendTestLockScreenAlert() {
        val cur = _ui.value
        ReminderScheduler.showWaterNotification(
            getApplication(),
            cur.waterGlassesToday,
            cur.settings.waterGoalGlasses
        )
        _ui.update { it.copy(toastMessage = "Sent lock-screen notification!") }
    }

    fun selectWeekDay(dayOfWeek: Int) {
        _ui.update { it.copy(selectedWeekDay = dayOfWeek) }
    }

    fun importWeeklyFile(uri: Uri, displayName: String?) {
        _ui.update { it.copy(toastMessage = "Reading PDF / schedule file...") }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                WeeklyScheduleParser.parseDocumentFromUri(getApplication(), uri, displayName)
            }
            result.onSuccess { doc ->
                applyImportedDocument(doc)
            }.onFailure { err ->
                _ui.update { it.copy(toastMessage = err.message ?: "Could not read file") }
            }
        }
    }

    fun loadBuiltinPythonAiPlan() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                WeeklyScheduleParser.parseBuiltinPythonAiPlan(getApplication())
            }
            result.onSuccess { doc ->
                applyImportedDocument(doc)
            }.onFailure { err ->
                _ui.update { it.copy(toastMessage = err.message ?: "Could not load built-in plan") }
            }
        }
    }

    fun importWeeklyText(rawText: String) {
        val doc = WeeklyScheduleParser.parseDocument(rawText)
        if (doc.roadmap == null && doc.weeklyItems.isEmpty()) {
            _ui.update { it.copy(toastMessage = "Couldn't find tasks. Upload a PDF or paste schedule text.") }
            return
        }
        applyImportedDocument(doc)
    }

    private fun applyImportedDocument(doc: ParsedScheduleDocument) {
        if (doc.roadmap != null) {
            val plan = doc.roadmap
            store.saveRoadmapPlan(plan)
            store.saveWeeklySchedule(doc.weeklyItems)
            loadRoadmapDayInternal(plan, plan.currentDayNumber, rollFromNow = shouldDefaultRollFromNow(plan, 1))
            return
        }
        store.saveRoadmapPlan(null)
        _ui.update { it.copy(roadmapPlan = null) }
        applyImportedWeeklySchedule(doc.weeklyItems)
    }

    private fun shouldDefaultRollFromNow(plan: RoadmapPlan, dayNum: Int): Boolean {
        val day = plan.days.firstOrNull { it.dayNumber == dayNum } ?: return true
        val firstMin = day.blocks.firstOrNull()?.preferredStartMin ?: return true
        val cal = Calendar.getInstance()
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return nowMin > firstMin + 30
    }

    fun selectRoadmapDay(dayNumber: Int) {
        val plan = _ui.value.roadmapPlan ?: return
        val clamped = dayNumber.coerceIn(1, plan.days.maxOfOrNull { it.dayNumber } ?: 1)
        val updatedPlan = plan.copy(currentDayNumber = clamped)
        store.saveRoadmapPlan(updatedPlan)
        loadRoadmapDayInternal(updatedPlan, clamped, rollFromNow = _ui.value.roadmapRollFromNow)
    }

    fun toggleRoadmapClockMode() {
        val plan = _ui.value.roadmapPlan ?: return
        val nextRoll = !_ui.value.roadmapRollFromNow
        loadRoadmapDayInternal(plan, plan.currentDayNumber, rollFromNow = nextRoll)
    }

    private fun loadRoadmapDayInternal(plan: RoadmapPlan, dayNumber: Int, rollFromNow: Boolean) {
        val day = plan.days.firstOrNull { it.dayNumber == dayNumber }
            ?: plan.days.firstOrNull()
            ?: return
        val nowMs = System.currentTimeMillis()
        val existing = _ui.value.tasks
        val keptDoneAndLater = existing.filter { it.isDone || it.bucket != "TODAY" }
        val baseId = System.currentTimeMillis()
        val calBase = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val scheduledDayTasks = if (!rollFromNow && day.blocks.any { it.preferredStartMin != null }) {
            val timed = mutableListOf<TaskItem>()
            val flex = mutableListOf<TaskItem>()
            day.blocks.forEachIndexed { idx, blk ->
                val pMin = blk.preferredStartMin
                val steps = buildRoadmapTinySteps(blk.title, blk.tinySteps)
                if (pMin != null) {
                    val startMs = (calBase.clone() as Calendar).apply {
                        set(Calendar.HOUR_OF_DAY, pMin / 60)
                        set(Calendar.MINUTE, pMin % 60)
                    }.timeInMillis
                    val endMs = startMs + blk.estMinutes * 60_000L
                    if (endMs > nowMs + 5 * 60_000L) {
                        timed.add(
                            TaskItem(
                                id = baseId + idx,
                                title = blk.title,
                                bucket = "TODAY",
                                estMinutes = blk.estMinutes,
                                slotStartAtMs = maxOf(nowMs, startMs),
                                deadlineAtMs = endMs,
                                tinySteps = steps
                            )
                        )
                    } else {
                        flex.add(
                            TaskItem(
                                id = baseId + idx,
                                title = blk.title,
                                bucket = "TODAY",
                                estMinutes = blk.estMinutes,
                                tinySteps = steps
                            )
                        )
                    }
                } else {
                    flex.add(
                        TaskItem(
                            id = baseId + idx,
                            title = blk.title,
                            bucket = "TODAY",
                            estMinutes = blk.estMinutes,
                            tinySteps = steps
                        )
                    )
                }
            }
            val flexStartAnchor = (timed.maxOfOrNull { it.deadlineAtMs } ?: nowMs) + 5 * 60_000L
            val scheduledFlex = if (flex.isNotEmpty()) {
                assignBossTimeSlots(
                    tasks = flex,
                    settings = _ui.value.settings,
                    nowMs = flexStartAnchor,
                    shuffleOrder = false,
                    considerateBreaks = true,
                    keepSameDay = true,
                    prepLeadMinutes = 0
                )
            } else emptyList()
            (timed + scheduledFlex).sortedBy { it.slotStartAtMs }
                .mapIndexed { idx, t -> t.copy(isActive = (idx == 0)) }
        } else {
            val raw = day.blocks.mapIndexed { idx, blk ->
                TaskItem(
                    id = baseId + idx,
                    title = blk.title,
                    bucket = "TODAY",
                    estMinutes = blk.estMinutes,
                    tinySteps = buildRoadmapTinySteps(blk.title, blk.tinySteps)
                )
            }
            assignBossTimeSlots(
                tasks = raw,
                settings = _ui.value.settings,
                nowMs = nowMs + 5 * 60_000L,
                shuffleOrder = false,
                considerateBreaks = true,
                keepSameDay = true,
                prepLeadMinutes = 0
            )
        }

        val updatedTasks = scheduledDayTasks + keptDoneAndLater
        store.saveTasks(updatedTasks)
        store.markWeeklyAppliedToday()
        val ctx = getApplication<Application>()
        ReminderScheduler.scheduleBossDeadlineAlarms(ctx, updatedTasks)
        val firstOpen = updatedTasks.firstOrNull { it.bucket == "TODAY" && !it.isDone }
        if (firstOpen != null) {
            val waitMin = ((firstOpen.slotStartAtMs - nowMs).coerceAtLeast(0L) / 60_000L).toInt()
            ReminderScheduler.scheduleMissedTaskNudge(ctx, firstOpen.title, waitMin + 5)
        }
        val active = updatedTasks.firstOrNull { it.isActive && !it.isDone }
        val total = ((active?.estMinutes ?: 15) * 60).coerceAtLeast(60)
        val dontBanner = day.dontRule.takeIf { it.isNotBlank() }?.let {
            "📋 ${day.title}\n🚫 Boss Rule: $it"
        }

        _ui.update {
            it.copy(
                roadmapPlan = plan.copy(currentDayNumber = day.dayNumber),
                roadmapRollFromNow = rollFromNow,
                tasks = updatedTasks,
                timerRunning = false,
                timerTaskId = active?.id,
                timerTotalSec = total,
                timerRemainingSec = total,
                lastBossAngryNote = dontBanner,
                toastMessage = "Loaded ${day.title} (${scheduledDayTasks.size} blocks, 5m prep)!"
            )
        }
    }

    private fun applyImportedWeeklySchedule(items: List<WeeklyScheduleItem>) {
        store.saveWeeklySchedule(items)
        val todayDow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        val todayItems = items.filter { it.dayOfWeek == todayDow }
        val daysCount = items.map { it.dayOfWeek }.distinct().size
        val displayDay = if (todayItems.isNotEmpty()) todayDow else {
            ORDERED_WEEK_DAYS.firstOrNull { d -> items.any { it.dayOfWeek == d } } ?: todayDow
        }

        if (todayItems.isNotEmpty()) {
            val updatedTasks = applyWeeklyItemsInternal(
                existing = _ui.value.tasks,
                dayItems = todayItems,
                settings = _ui.value.settings,
                nowMs = System.currentTimeMillis()
            )
            store.saveTasks(updatedTasks)
            store.markWeeklyAppliedToday()
            val ctx = getApplication<Application>()
            ReminderScheduler.scheduleBossDeadlineAlarms(ctx, updatedTasks)
            updatedTasks.firstOrNull { it.bucket == "TODAY" && !it.isDone }?.let { first ->
                ReminderScheduler.scheduleMissedTaskNudge(ctx, first.title, 5)
            }
            val active = updatedTasks.firstOrNull { it.isActive && !it.isDone }
            val total = ((active?.estMinutes ?: 15) * 60).coerceAtLeast(60)
            _ui.update {
                it.copy(
                    weeklySchedule = items,
                    selectedWeekDay = displayDay,
                    tasks = updatedTasks,
                    timerRunning = false,
                    timerTaskId = active?.id,
                    timerTotalSec = total,
                    timerRemainingSec = total,
                    lastBossAngryNote = null,
                    toastMessage = "Loaded ${items.size} tasks ($daysCount days) & updated Today!"
                )
            }
        } else {
            _ui.update {
                it.copy(
                    weeklySchedule = items,
                    selectedWeekDay = displayDay,
                    toastMessage = "Saved ${items.size} weekly tasks ($daysCount days). Tap Load to run ${dayFullLabel(displayDay)}!"
                )
            }
        }
    }

    fun applyWeeklyDayToBoss(dayOfWeek: Int) {
        val dayItems = _ui.value.weeklySchedule.filter { it.dayOfWeek == dayOfWeek }
        if (dayItems.isEmpty()) {
            _ui.update { it.copy(toastMessage = "No tasks found for ${dayFullLabel(dayOfWeek)}") }
            return
        }
        val updatedTasks = applyWeeklyItemsInternal(
            existing = _ui.value.tasks,
            dayItems = dayItems,
            settings = _ui.value.settings,
            nowMs = System.currentTimeMillis()
        )
        store.saveTasks(updatedTasks)
        store.markWeeklyAppliedToday()
        val ctx = getApplication<Application>()
        ReminderScheduler.scheduleBossDeadlineAlarms(ctx, updatedTasks)
        updatedTasks.firstOrNull { it.bucket == "TODAY" && !it.isDone }?.let { first ->
            ReminderScheduler.scheduleMissedTaskNudge(ctx, first.title, 5)
        }
        val active = updatedTasks.firstOrNull { it.isActive && !it.isDone }
        val total = ((active?.estMinutes ?: 15) * 60).coerceAtLeast(60)
        _ui.update {
            it.copy(
                tasks = updatedTasks,
                timerRunning = false,
                timerTaskId = active?.id,
                timerTotalSec = total,
                timerRemainingSec = total,
                lastBossAngryNote = null,
                toastMessage = "Updated Boss slots from ${dayFullLabel(dayOfWeek)} (${dayItems.size} tasks)!"
            )
        }
    }

    private fun applyWeeklyItemsInternal(
        existing: List<TaskItem>,
        dayItems: List<WeeklyScheduleItem>,
        settings: SchedulerSettings,
        nowMs: Long
    ): List<TaskItem> {
        val baseId = System.currentTimeMillis()
        val keptDoneAndLater = existing.filter { it.isDone || it.bucket != "TODAY" }
        val calBase = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val timedItems = mutableListOf<TaskItem>()
        val flexItems = mutableListOf<TaskItem>()

        dayItems.forEachIndexed { idx, w ->
            val prefMin = w.preferredStartMin
            if (prefMin != null) {
                val startCal = (calBase.clone() as Calendar).apply {
                    set(Calendar.HOUR_OF_DAY, prefMin / 60)
                    set(Calendar.MINUTE, prefMin % 60)
                }
                val startMs = startCal.timeInMillis
                val endMs = startMs + w.estMinutes * 60_000L
                if (endMs > nowMs + 5 * 60_000L) {
                    timedItems.add(
                        TaskItem(
                            id = baseId + idx,
                            title = w.title,
                            bucket = "TODAY",
                            estMinutes = w.estMinutes,
                            slotStartAtMs = maxOf(nowMs, startMs),
                            deadlineAtMs = endMs,
                            tinySteps = defaultTinySteps(w.title)
                        )
                    )
                } else {
                    flexItems.add(
                        TaskItem(
                            id = baseId + idx,
                            title = w.title,
                            bucket = "TODAY",
                            estMinutes = w.estMinutes,
                            tinySteps = defaultTinySteps(w.title)
                        )
                    )
                }
            } else {
                flexItems.add(
                    TaskItem(
                        id = baseId + idx,
                        title = w.title,
                        bucket = "TODAY",
                        estMinutes = w.estMinutes,
                        tinySteps = defaultTinySteps(w.title)
                    )
                )
            }
        }

        val scheduledFlex = if (flexItems.isNotEmpty()) {
            assignBossTimeSlots(
                tasks = flexItems,
                settings = settings,
                nowMs = nowMs,
                shuffleOrder = false,
                considerateBreaks = true,
                keepSameDay = true
            )
        } else emptyList()

        val allToday = (timedItems + scheduledFlex).sortedBy { it.slotStartAtMs }
            .mapIndexed { idx, t -> t.copy(isActive = (idx == 0)) }
        return allToday + keptDoneAndLater
    }

    fun toggleHarshBossMode() {
        val next = !_ui.value.settings.harshBossMode
        val updated = _ui.value.settings.copy(harshBossMode = next)
        store.saveSettings(updated)
        _ui.update {
            it.copy(
                settings = updated,
                toastMessage = if (next) "🤬 Ruthless Boss Harassment ON" else "Gentle Boss mode ON"
            )
        }
    }

    fun sendTestBossAlert() {
        val cur = _ui.value
        val target = cur.tasks.firstOrNull { it.bucket == "TODAY" && !it.isDone }
        val due = target?.let { formatClock(it.deadlineAtMs, cur.use24Hour) } ?: "NOW"
        val strike = store.bumpHarassStrike().coerceAtLeast(2)
        val activeDay = cur.roadmapPlan?.let { p -> p.days.firstOrNull { it.dayNumber == p.currentDayNumber } }
        val roast = pickBossRoast(
            taskTitle = target?.title ?: "your task",
            overdueMin = 12,
            dueClock = due,
            strikeCount = strike,
            useHarsh = cur.settings.harshBossMode,
            activeDontRule = activeDay?.dontRule.orEmpty(),
            globalRules = cur.roadmapPlan?.globalRules.orEmpty()
        )
        ReminderScheduler.showBossNotification(
            getApplication(),
            target?.id ?: -1L,
            roast.headline,
            roast.body,
            isHarassment = cur.settings.harshBossMode,
            mood = if (cur.settings.harshBossMode) BossMood.FURIOUS else BossMood.ANNOYED
        )
        _ui.update { it.copy(toastMessage = "Sent Boss Roast & Harass alarm!") }
    }

    fun clearToast() {
        _ui.update { it.copy(toastMessage = null) }
    }
}
