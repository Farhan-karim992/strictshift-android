package com.farhan.scheduler.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

data class TinyStep(
    val id: Long,
    val text: String,
    val done: Boolean
)

data class WeeklyScheduleItem(
    val id: Long,
    val dayOfWeek: Int,
    val title: String,
    val estMinutes: Int = 25,
    val preferredStartMin: Int? = null
)

data class RoadmapBlock(
    val id: Long,
    val title: String,
    val estMinutes: Int = 60,
    val preferredStartMin: Int? = null,
    val tinySteps: List<String> = emptyList()
)

data class RoadmapDay(
    val dayNumber: Int,
    val weekNumber: Int,
    val title: String,
    val dayOfWeek: Int,
    val isHalfDay: Boolean = false,
    val dontRule: String = "",
    val blocks: List<RoadmapBlock> = emptyList()
)

data class RoadmapPlan(
    val title: String,
    val currentDayNumber: Int = 1,
    val globalRules: List<String> = emptyList(),
    val days: List<RoadmapDay> = emptyList()
)

enum class TaskOutcomeType {
    COMPLETED_ON_TIME,
    COMPLETED_LATE,
    FAILED;

    companion object {
        fun fromName(raw: String): TaskOutcomeType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: FAILED
    }
}

data class TaskOutcomeEvent(
    val id: Long,
    val taskTitle: String,
    val outcome: TaskOutcomeType,
    val timestampMs: Long
)

data class TaskMissStat(
    val taskTitle: String,
    val completedCount: Int,
    val onTimeCount: Int,
    val failedCount: Int
)

data class ChartBucket(
    val label: String,
    val completedCount: Int,
    val failedCount: Int,
    val isCurrent: Boolean = false
)

data class PeriodReport(
    val daysWindow: Int,
    val completedCount: Int,
    val onTimeCount: Int,
    val lateCount: Int,
    val failedCount: Int,
    val completionRatePct: Int,
    val activeDaysCount: Int,
    val currentWinStreak: Int,
    val mostMissed: TaskMissStat?,
    val leastMissed: TaskMissStat?,
    val chartBuckets: List<ChartBucket>,
    val heatmapDays: List<ChartBucket>,
    val taskStats: List<TaskMissStat>,
    val bossVerdict: String
)

fun computePeriodReport(
    events: List<TaskOutcomeEvent>,
    daysWindow: Int,
    nowMs: Long = System.currentTimeMillis()
): PeriodReport {
    val todayMidnightCal = Calendar.getInstance().apply {
        timeInMillis = nowMs
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val calCutoff = (todayMidnightCal.clone() as Calendar).apply {
        add(Calendar.DAY_OF_YEAR, -(daysWindow - 1).coerceAtLeast(0))
    }
    val cutoffMs = calCutoff.timeInMillis
    val windowEvents = events.filter { it.timestampMs in cutoffMs..nowMs }

    val onTimeCount = windowEvents.count { it.outcome == TaskOutcomeType.COMPLETED_ON_TIME }
    val lateCount = windowEvents.count { it.outcome == TaskOutcomeType.COMPLETED_LATE }
    val completedCount = onTimeCount + lateCount
    val failedCount = windowEvents.count { it.outcome == TaskOutcomeType.FAILED }
    val total = completedCount + failedCount
    val rate = if (total > 0) ((completedCount * 100f) / total).roundToInt() else 0

    // Per-day buckets for bar charts & heatmap
    val dayMs = 24L * 3_600_000L
    val todayStartMs = todayMidnightCal.timeInMillis

    fun sliceBucket(startMs: Long, endMs: Long, label: String, isCurrent: Boolean): ChartBucket {
        val slice = events.filter { it.timestampMs in startMs until endMs }
        val comp = slice.count { it.outcome != TaskOutcomeType.FAILED }
        val fail = slice.count { it.outcome == TaskOutcomeType.FAILED }
        return ChartBucket(label = label, completedCount = comp, failedCount = fail, isCurrent = isCurrent)
    }

    val dailyShortFmt = SimpleDateFormat("EEE", Locale.getDefault())
    val dayNumFmt = SimpleDateFormat("d", Locale.getDefault())

    val chartBuckets = if (daysWindow <= 7) {
        (6 downTo 0).map { daysAgo ->
            val s = todayStartMs - daysAgo * dayMs
            val e = if (daysAgo == 0) nowMs + 1L else s + dayMs
            val label = if (daysAgo == 0) "Today" else dailyShortFmt.format(Date(s)).take(3)
            sliceBucket(s, e, label, daysAgo == 0)
        }
    } else {
        // 5 buckets of 6 days covering the trailing 30 days
        val dateRangeFmt = SimpleDateFormat("M/d", Locale.getDefault())
        (4 downTo 0).map { idx ->
            val endAgo = idx * 6
            val startAgo = endAgo + 5
            val s = todayStartMs - startAgo * dayMs
            val e = if (endAgo == 0) nowMs + 1L else todayStartMs - (endAgo - 1) * dayMs
            val label = if (idx == 0) "Now" else dateRangeFmt.format(Date(s))
            sliceBucket(s, e, label, idx == 0)
        }
    }

    // 28-day (4 weeks x 7 days) consistency grid
    val heatmapDays = (27 downTo 0).map { daysAgo ->
        val s = todayStartMs - daysAgo * dayMs
        val e = if (daysAgo == 0) nowMs + 1L else s + dayMs
        sliceBucket(s, e, dayNumFmt.format(Date(s)), daysAgo == 0)
    }

    val activeDaysCount = heatmapDays.takeLast(daysWindow.coerceAtMost(28)).count {
        it.completedCount + it.failedCount > 0
    }
    var streak = 0
    for (cell in heatmapDays.asReversed()) {
        if (cell.completedCount > 0 && cell.completedCount >= cell.failedCount) {
            streak++
        } else if (cell.isCurrent && cell.completedCount == 0 && cell.failedCount == 0) {
            continue
        } else {
            break
        }
    }

    val grouped = windowEvents
        .filter { it.taskTitle.isNotBlank() }
        .groupBy { it.taskTitle.trim().lowercase(Locale.getDefault()) }

    val stats = grouped.values.map { list ->
        val displayTitle = list.last().taskTitle.trim()
        val doneOnTime = list.count { it.outcome == TaskOutcomeType.COMPLETED_ON_TIME }
        val doneLate = list.count { it.outcome == TaskOutcomeType.COMPLETED_LATE }
        val failed = list.count { it.outcome == TaskOutcomeType.FAILED }
        TaskMissStat(
            taskTitle = displayTitle,
            completedCount = doneOnTime + doneLate,
            onTimeCount = doneOnTime,
            failedCount = failed
        )
    }.sortedWith(
        compareByDescending<TaskMissStat> { it.failedCount }
            .thenByDescending { it.completedCount }
            .thenBy { it.taskTitle.lowercase(Locale.getDefault()) }
    )

    val mostMissed = stats
        .filter { it.failedCount > 0 }
        .maxWithOrNull(
            compareBy<TaskMissStat> { it.failedCount }
                .thenBy { -it.completedCount }
        )

    val leastMissed = stats.minWithOrNull(
        compareBy<TaskMissStat> { it.failedCount }
            .thenByDescending { it.completedCount }
    )

    val verdict = when {
        total == 0 -> "No completed or failed tasks recorded in the last $daysWindow days yet. Finish or skip a task to start tracking!"
        rate >= 85 && failedCount == 0 -> "Locked in! $completedCount completed with 0 failures over ${daysWindow}d. Keep that streak untouchable."
        rate >= 70 -> "Solid ${daysWindow}d consistency ($rate% completion). Tighten focus on \"${mostMissed?.taskTitle?.take(36) ?: "slipped slots"}\"."
        rate >= 40 -> "Too many excuses in the last ${daysWindow}d — $failedCount failed vs $completedCount done. Stop dodging \"${mostMissed?.taskTitle?.take(36) ?: "hard tasks"}\"!"
        else -> "Boss alert: $failedCount failed vs $completedCount completed in ${daysWindow}d ($rate%). Reset and finish what you start!"
    }

    return PeriodReport(
        daysWindow = daysWindow,
        completedCount = completedCount,
        onTimeCount = onTimeCount,
        lateCount = lateCount,
        failedCount = failedCount,
        completionRatePct = rate,
        activeDaysCount = activeDaysCount,
        currentWinStreak = streak,
        mostMissed = mostMissed,
        leastMissed = leastMissed,
        chartBuckets = chartBuckets,
        heatmapDays = heatmapDays,
        taskStats = stats,
        bossVerdict = verdict
    )
}

val ORDERED_WEEK_DAYS = listOf(
    Calendar.MONDAY,
    Calendar.TUESDAY,
    Calendar.WEDNESDAY,
    Calendar.THURSDAY,
    Calendar.FRIDAY,
    Calendar.SATURDAY,
    Calendar.SUNDAY
)

fun dayShortLabel(dayOfWeek: Int): String = when (dayOfWeek) {
    Calendar.MONDAY -> "Mon"
    Calendar.TUESDAY -> "Tue"
    Calendar.WEDNESDAY -> "Wed"
    Calendar.THURSDAY -> "Thu"
    Calendar.FRIDAY -> "Fri"
    Calendar.SATURDAY -> "Sat"
    Calendar.SUNDAY -> "Sun"
    else -> "Day"
}

fun dayFullLabel(dayOfWeek: Int): String = when (dayOfWeek) {
    Calendar.MONDAY -> "Monday"
    Calendar.TUESDAY -> "Tuesday"
    Calendar.WEDNESDAY -> "Wednesday"
    Calendar.THURSDAY -> "Thursday"
    Calendar.FRIDAY -> "Friday"
    Calendar.SATURDAY -> "Saturday"
    Calendar.SUNDAY -> "Sunday"
    else -> "Today"
}

enum class BossUrgency {
    ON_TRACK,
    TIGHT,
    CRITICAL,
    OVERDUE
}

data class BossStatus(
    val urgency: BossUrgency,
    val secondsLeft: Long,
    val dueClockText: String,
    val badgeText: String,
    val bossOrder: String
)

data class BossRoast(
    val headline: String,
    val body: String
)

data class MissedRescheduleResult(
    val tasks: List<TaskItem>,
    val missedTask: TaskItem?,
    val nextActiveTask: TaskItem?,
    val roastHeadline: String,
    val roastBody: String
)

data class TaskItem(
    val id: Long,
    val title: String,
    val bucket: String = "TODAY",
    val estMinutes: Int = 15,
    val elapsedSeconds: Int = 0,
    val slotStartAtMs: Long = 0L,
    val deadlineAtMs: Long = 0L,
    val breakBeforeMin: Int = 0,
    val breakReason: String = "",
    val extensionsUsed: Int = 0,
    val skippedCount: Int = 0,
    val isActive: Boolean = false,
    val isDone: Boolean = false,
    val dateKey: String = "",
    val tinySteps: List<TinyStep> = emptyList()
)

enum class Climate(val key: String, val label: String, val extraMl: Int) {
    MILD("MILD", "Mild", 0),
    WARM("WARM", "Warm", 350),
    HOT("HOT", "Hot", 650);

    companion object {
        fun fromKey(k: String): Climate = entries.firstOrNull { it.key.equals(k, ignoreCase = true) } ?: WARM
    }
}

data class HydrationPlan(
    val weightKg: Int,
    val activityMin: Int,
    val climate: Climate,
    val totalMl: Int,
    val litersText: String,
    val glasses: Int,
    val intervalMin: Int,
    val baseMl: Int,
    val activityMl: Int,
    val climateMl: Int
)

data class SchedulerSettings(
    val wakeMinutes: Int = 8 * 60,
    val sleepMinutes: Int = 23 * 60,
    val shiftModeEnabled: Boolean = true,
    val shiftStartMinutes: Int = 8 * 60,
    val shiftDurationHours: Int = 8,
    val harshBossMode: Boolean = true,
    val waterGoalGlasses: Int = 8,
    val waterIntervalMin: Int = 45,
    val weightKg: Int = 70,
    val activityMin: Int = 30,
    val climate: Climate = Climate.WARM
)

fun computeHydrationPlan(settings: SchedulerSettings): HydrationPlan {
    val weight = settings.weightKg.coerceIn(40, 180)
    val activity = settings.activityMin.coerceIn(0, 240)
    val baseMl = weight * 32
    val activityMl = ((activity / 30.0) * 350.0).roundToInt()
    val climateMl = settings.climate.extraMl
    val totalMl = (baseMl + activityMl + climateMl).coerceIn(1500, 4000)
    val glasses = max(6, (totalMl / 250.0).roundToInt())

    val awakeSpan = if (settings.sleepMinutes > settings.wakeMinutes) {
        settings.sleepMinutes - settings.wakeMinutes
    } else {
        1440 - settings.wakeMinutes + settings.sleepMinutes
    }
    val usableWindow = max(240, awakeSpan - 60)
    val intervalMin = min(75, max(35, (usableWindow.toDouble() / glasses).roundToInt()))
    val litersText = String.format(java.util.Locale.US, "%.2f", totalMl / 1000.0)

    return HydrationPlan(
        weightKg = weight,
        activityMin = activity,
        climate = settings.climate,
        totalMl = totalMl,
        litersText = litersText,
        glasses = glasses,
        intervalMin = intervalMin,
        baseMl = baseMl,
        activityMl = activityMl,
        climateMl = climateMl
    )
}

fun defaultTinySteps(title: String): List<TinyStep> {
    val short = title.take(28)
    return listOf(
        TinyStep(1L, "Open what you need for \"$short\"", false),
        TinyStep(2L, "Work for 5 tiny minutes (just start)", false),
        TinyStep(3L, "Wrap up & tap Done", false)
    )
}

fun buildRoadmapTinySteps(blockTitle: String, stepHints: List<String>): List<TinyStep> {
    if (stepHints.isNotEmpty()) {
        return stepHints.take(4).mapIndexed { idx, txt -> TinyStep(idx + 1L, txt, false) }
    }
    return defaultTinySteps(blockTitle)
}

fun dateKeyForMs(epochMs: Long = System.currentTimeMillis()): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(epochMs))

fun dateKeyOffsetDays(daysOffset: Int, nowMs: Long = System.currentTimeMillis()): String {
    val cal = Calendar.getInstance().apply {
        timeInMillis = nowMs
        add(Calendar.DAY_OF_YEAR, daysOffset)
    }
    return dateKeyForMs(cal.timeInMillis)
}

fun dayAnchorMsForDateKey(dateKey: String, nowMs: Long = System.currentTimeMillis()): Long {
    val parts = dateKey.split("-")
    if (parts.size != 3) return nowMs
    val cal = Calendar.getInstance().apply {
        set(Calendar.YEAR, parts[0].toIntOrNull() ?: return nowMs)
        set(Calendar.MONTH, (parts[1].toIntOrNull() ?: return nowMs) - 1)
        set(Calendar.DAY_OF_MONTH, parts[2].toIntOrNull() ?: return nowMs)
        set(Calendar.HOUR_OF_DAY, 8)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
}

fun dayOfWeekForDateKey(dateKey: String, nowMs: Long = System.currentTimeMillis()): Int {
    val cal = Calendar.getInstance().apply { timeInMillis = dayAnchorMsForDateKey(dateKey, nowMs) }
    return cal.get(Calendar.DAY_OF_WEEK)
}

fun formatShortDateLabel(dateKey: String, nowMs: Long = System.currentTimeMillis()): String {
    val todayKey = dateKeyForMs(nowMs)
    val tomorrowKey = dateKeyOffsetDays(1, nowMs)
    val yesterdayKey = dateKeyOffsetDays(-1, nowMs)
    val anchorMs = dayAnchorMsForDateKey(dateKey, nowMs)
    val ddd = SimpleDateFormat("EEE d", Locale.getDefault()).format(Date(anchorMs))
    return when (dateKey) {
        todayKey -> "Today · $ddd"
        tomorrowKey -> "Tmrw · $ddd"
        yesterdayKey -> "Yest · $ddd"
        else -> ddd
    }
}

fun formatClock(epochMs: Long, use24Hour: Boolean = false): String {
    val pattern = if (use24Hour) "HH:mm" else "h:mm a"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(epochMs))
}

fun isSameDay(aMs: Long, bMs: Long): Boolean {
    val c1 = Calendar.getInstance().apply { timeInMillis = aMs }
    val c2 = Calendar.getInstance().apply { timeInMillis = bMs }
    return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
        c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
}

fun formatSlotWindow(
    startMs: Long,
    endMs: Long,
    use24Hour: Boolean = false,
    refNowMs: Long = System.currentTimeMillis()
): String {
    if (startMs <= 0L || endMs <= 0L) return "Due ${formatClock(endMs, use24Hour)}"
    val prefix = if (!isSameDay(startMs, refNowMs)) {
        val dayStr = SimpleDateFormat("EEE", Locale.getDefault()).format(Date(startMs))
        "$dayStr · "
    } else ""
    return "$prefix${formatClock(startMs, use24Hour)} – ${formatClock(endMs, use24Hour)}"
}

fun parseBatchTaskLines(rawInput: String): List<String> =
    rawInput
        .split('\n', ';')
        .map { it.trim().removePrefix("-").removePrefix("•").trim() }
        .filter { it.isNotEmpty() }

private fun buildConsiderateOrder(
    openToday: List<TaskItem>,
    shuffleOrder: Boolean,
    preserveActiveId: Long?,
    random: Random
): List<TaskItem> {
    val pinned = preserveActiveId?.let { id -> openToday.firstOrNull { it.id == id } }
    val rest = if (pinned != null) openToday.filterNot { it.id == pinned.id } else openToday

    val orderedRest = if (shuffleOrder) {
        val light = rest.filter { it.estMinutes <= 20 }.shuffled(random).toMutableList()
        val heavy = rest.filter { it.estMinutes > 20 }.shuffled(random).toMutableList()
        val mixed = mutableListOf<TaskItem>()
        while (light.isNotEmpty() || heavy.isNotEmpty()) {
            if (light.isNotEmpty()) mixed.add(light.removeAt(0))
            if (heavy.isNotEmpty()) mixed.add(heavy.removeAt(0))
        }
        mixed
    } else {
        rest.sortedWith(
            compareBy<TaskItem>(
                { !it.isActive },
                { if (it.slotStartAtMs > 0L) it.slotStartAtMs else Long.MAX_VALUE },
                { it.id }
            )
        )
    }

    return if (pinned != null) listOf(pinned) + orderedRest else orderedRest
}

private fun mealWindowEndIfOverlaps(
    startMs: Long,
    endMs: Long,
    includeAfternoonTea: Boolean
): Pair<Long, String>? {
    val windows = buildList {
        add(Triple(13, 0, 13 * 60 + 45) to "🍽️ Lunch Break — eat & step away (45m)")
        if (includeAfternoonTea) {
            add(Triple(16, 0, 16 * 60 + 20) to "☕ Afternoon Tea & Stretch Break")
        }
        add(Triple(20, 0, 20 * 60 + 35) to "🍽️ Dinner Break — eat properly, tasks wait")
    }
    val base = Calendar.getInstance().apply {
        timeInMillis = startMs
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    for ((win, label) in windows) {
        val (sH, sM, eTotalMin) = win
        val wStart = (base.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, sH)
            set(Calendar.MINUTE, sM)
        }.timeInMillis
        val wEnd = (base.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, eTotalMin / 60)
            set(Calendar.MINUTE, eTotalMin % 60)
        }.timeInMillis
        if (startMs < wEnd && endMs > wStart) {
            return wEnd to label
        }
    }
    return null
}

fun formatShiftHeader(settings: SchedulerSettings, nowMs: Long = System.currentTimeMillis(), use24Hour: Boolean = false): String {
    if (!settings.shiftModeEnabled) return "Flexible mode: assigns slots after 5m prep"
    val cal = Calendar.getInstance().apply {
        timeInMillis = nowMs
        set(Calendar.HOUR_OF_DAY, (settings.shiftStartMinutes / 60).coerceIn(0, 23))
        set(Calendar.MINUTE, settings.shiftStartMinutes % 60)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val todayStart = cal.timeInMillis
    val todayEnd = todayStart + settings.shiftDurationHours * 60L * 60_000L
    val isTomorrow = nowMs >= todayEnd - 25L * 60_000L
    val startMs = if (isTomorrow) todayStart + 24L * 3_600_000L else todayStart
    val endMs = startMs + settings.shiftDurationHours * 60L * 60_000L
    val dayLabel = if (isTomorrow) "Tomorrow" else "Today"
    return "$dayLabel ${settings.shiftDurationHours}h shift: ${formatClock(startMs, use24Hour)} – ${formatClock(endMs, use24Hour)}"
}

fun assignBossTimeSlots(
    tasks: List<TaskItem>,
    settings: SchedulerSettings,
    nowMs: Long = System.currentTimeMillis(),
    shuffleOrder: Boolean = false,
    preserveActiveId: Long? = null,
    considerateBreaks: Boolean = true,
    keepSameDay: Boolean = false,
    prepLeadMinutes: Int = 5,
    targetDateKey: String = "",
    random: Random = Random.Default
): List<TaskItem> {
    val todayKey = dateKeyForMs(nowMs)
    val resolvedTargetKey = targetDateKey.ifBlank { todayKey }
    val isFutureTargetDay = resolvedTargetKey > todayKey
    val effectiveNowMs = if (isFutureTargetDay) {
        maxOf(nowMs, dayAnchorMsForDateKey(resolvedTargetKey, nowMs))
    } else {
        nowMs
    }

    val openToday = tasks.filter {
        !it.isDone && it.bucket == "TODAY" && it.dateKey.ifBlank { resolvedTargetKey } == resolvedTargetKey
    }
    val others = tasks.filterNot {
        !it.isDone && it.bucket == "TODAY" && it.dateKey.ifBlank { resolvedTargetKey } == resolvedTargetKey
    }
    if (openToday.isEmpty()) return tasks

    val orderedToday = buildConsiderateOrder(openToday, shuffleOrder, preserveActiveId, random)

    if (!considerateBreaks) {
        var cursorMs = effectiveNowMs
        val scheduled = orderedToday.mapIndexed { idx, t ->
            val durMs = t.estMinutes.coerceIn(5, 180) * 60_000L
            val startMs = cursorMs
            val endMs = startMs + durMs
            cursorMs = endMs + 5L * 60_000L
            t.copy(
                slotStartAtMs = startMs,
                deadlineAtMs = endMs,
                breakBeforeMin = if (idx > 0) 5 else 0,
                breakReason = if (idx > 0) "🌿 5m Transition" else "",
                isActive = (!isFutureTargetDay && idx == 0),
                dateKey = resolvedTargetKey
            )
        }
        return scheduled + others
    }

    val dayBase = Calendar.getInstance().apply {
        timeInMillis = effectiveNowMs
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }

    val useJobShift = settings.shiftModeEnabled
    val shiftStartMin = settings.shiftStartMinutes.coerceIn(4 * 60, 14 * 60)
    val shiftSpanMs = settings.shiftDurationHours.coerceIn(4, 14) * 60L * 60_000L

    val todayShiftStartMs = (dayBase.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, shiftStartMin / 60)
        set(Calendar.MINUTE, shiftStartMin % 60)
    }.timeInMillis
    val todayShiftEndMs = todayShiftStartMs + shiftSpanMs

    val shiftMovedToTomorrow = !isFutureTargetDay && !keepSameDay && useJobShift && (effectiveNowMs >= todayShiftEndMs - 25L * 60_000L)
    var activeShiftStartMs = if (shiftMovedToTomorrow) todayShiftStartMs + 24L * 3_600_000L else todayShiftStartMs
    var activeShiftEndMs = activeShiftStartMs + shiftSpanMs

    val morningWarmupMin = if (useJobShift && (!keepSameDay || isFutureTargetDay)) random.nextInt(5, 16) else 0
    val nextCleanMinMs = if (effectiveNowMs > dayBase.timeInMillis) dayBase.timeInMillis + 60_000L else dayBase.timeInMillis
    val leadMin = if (keepSameDay || isFutureTargetDay || preserveActiveId != null) 0 else prepLeadMinutes.coerceAtLeast(0)
    val earliestStartMs = if (leadMin > 0) {
        maxOf(effectiveNowMs, nextCleanMinMs + leadMin * 60_000L)
    } else {
        effectiveNowMs
    }
    val pinnedFirst = preserveActiveId?.let { id -> orderedToday.firstOrNull { it.id == id } }
    var cursorMs = when {
        pinnedFirst != null && pinnedFirst.slotStartAtMs in 1L..effectiveNowMs && pinnedFirst.deadlineAtMs > effectiveNowMs -> {
            pinnedFirst.slotStartAtMs
        }
        useJobShift -> maxOf(earliestStartMs, activeShiftStartMs + morningWarmupMin * 60_000L)
        !useJobShift && isFutureTargetDay -> activeShiftStartMs + random.nextInt(5, 16) * 60_000L
        else -> earliestStartMs
    }

    val endOfSameDayMs = (dayBase.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 23)
        set(Calendar.MINUTE, 55)
    }.timeInMillis

    val windDownStartMs = when {
        keepSameDay || isFutureTargetDay -> endOfSameDayMs
        useJobShift -> activeShiftEndMs
        else -> {
            val calSleep = (dayBase.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, (settings.sleepMinutes / 60).coerceIn(0, 23))
                set(Calendar.MINUTE, settings.sleepMinutes % 60)
            }
            var sleepMs = calSleep.timeInMillis
            if (sleepMs <= effectiveNowMs) sleepMs += 24L * 3_600_000L
            sleepMs - 30L * 60_000L
        }
    }

    val nextMorningStartMs = if (useJobShift) {
        activeShiftEndMs + (24L * 3_600_000L - shiftSpanMs) + random.nextInt(5, 16) * 60_000L
    } else {
        (dayBase.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, (settings.wakeMinutes / 60).coerceIn(0, 23))
            set(Calendar.MINUTE, settings.wakeMinutes % 60)
        }.timeInMillis + random.nextInt(5, 18) * 60_000L
    }

    val totalWorkMin = orderedToday.sumOf { it.estMinutes.coerceIn(5, 180) }
    val tightSameDay = keepSameDay && (((endOfSameDayMs - cursorMs) / 60_000L).toInt() < totalWorkMin + orderedToday.size * 18)
    val remainingWindowMin = ((activeShiftEndMs - cursorMs) / 60_000L).toInt().coerceAtLeast(60)
    val pacingCapMin = if (useJobShift && orderedToday.size > 1) {
        val availableSlack = (remainingWindowMin - totalWorkMin - 65).coerceAtLeast(15)
        (availableSlack / orderedToday.size).coerceIn(8, 42)
    } else {
        15
    }

    var cumulativeWorkMin = 0
    val scheduledToday = mutableListOf<TaskItem>()

    orderedToday.forEachIndexed { idx, t ->
        val durMin = t.estMinutes.coerceIn(5, 180)
        val durMs = durMin * 60_000L
        var breakMin = 0
        var breakReason = ""

        if (idx > 0) {
            val prev = scheduledToday.last()
            val (baseMin, baseReason) = when {
                tightSameDay -> 5 to "🌿 5m Quick Reset — sip water"
                cumulativeWorkMin >= 45 || prev.estMinutes >= 35 -> {
                    cumulativeWorkMin = 0
                    val lo = maxOf(14, pacingCapMin / 2)
                    val hi = maxOf(lo + 6, minOf(32, pacingCapMin + 8))
                    random.nextInt(lo, hi + 1) to "☕ Recharge Break — hydrate & rest eyes"
                }
                prev.estMinutes >= 20 -> {
                    val lo = maxOf(8, pacingCapMin / 3)
                    val hi = maxOf(lo + 5, minOf(24, pacingCapMin + 4))
                    random.nextInt(lo, hi + 1) to "💧 Water & Stretch Break"
                }
                else -> {
                    val lo = if (useJobShift && pacingCapMin >= 16) random.nextInt(10, 18) else random.nextInt(5, 9)
                    val reason = if (lo >= 12) "🌿 Shift Pacing Break — grab water & reset" else "🌿 Quick Breather — sip water"
                    lo to reason
                }
            }
            breakMin = baseMin
            breakReason = baseReason
            var candidateStart = cursorMs + breakMin * 60_000L

            if (!tightSameDay) {
                val mealShift = mealWindowEndIfOverlaps(candidateStart, candidateStart + durMs, includeAfternoonTea = useJobShift)
                if (mealShift != null) {
                    val (afterMealMs, mealLabel) = mealShift
                    breakMin = ((afterMealMs - cursorMs) / 60_000L).toInt().coerceAtLeast(breakMin)
                    candidateStart = afterMealMs
                    breakReason = mealLabel
                }
            }

            if (!keepSameDay && candidateStart + durMs > windDownStartMs && candidateStart < nextMorningStartMs) {
                candidateStart = nextMorningStartMs
                breakMin = ((nextMorningStartMs - cursorMs) / 60_000L).toInt().coerceAtLeast(30)
                breakReason = if (useJobShift) {
                    "🏁 Shift Clock-Out — next morning ${formatClock(nextMorningStartMs)}"
                } else {
                    "🌙 Evening Wind-Down — sleep & fresh morning start"
                }
                cumulativeWorkMin = 0
                activeShiftStartMs = nextMorningStartMs
                activeShiftEndMs = activeShiftStartMs + shiftSpanMs
            } else if (keepSameDay && candidateStart > endOfSameDayMs) {
                candidateStart = maxOf(cursorMs, endOfSameDayMs - 5 * 60_000L)
                breakMin = ((candidateStart - cursorMs) / 60_000L).toInt().coerceAtLeast(0)
            }
            cursorMs = candidateStart
        } else if (useJobShift && !keepSameDay) {
            val mealShift = mealWindowEndIfOverlaps(cursorMs, cursorMs + durMs, includeAfternoonTea = true)
            if (mealShift != null) {
                cursorMs = mealShift.first
            }
            if (cursorMs + durMs > activeShiftEndMs && cursorMs < nextMorningStartMs) {
                cursorMs = nextMorningStartMs
                activeShiftStartMs = nextMorningStartMs
                activeShiftEndMs = activeShiftStartMs + shiftSpanMs
            }
        } else if (keepSameDay && cursorMs > endOfSameDayMs) {
            cursorMs = endOfSameDayMs - 5 * 60_000L
        }

        val startMs = cursorMs
        val endMs = startMs + durMs
        cumulativeWorkMin += durMin
        cursorMs = endMs

        scheduledToday.add(
            t.copy(
                slotStartAtMs = startMs,
                deadlineAtMs = endMs,
                breakBeforeMin = breakMin,
                breakReason = breakReason,
                isActive = (!isFutureTargetDay && idx == 0),
                dateKey = resolvedTargetKey
            )
        )
    }

    return scheduledToday + others
}

fun formatCountdown(absSec: Long): String {
    val s = absSec.coerceAtLeast(0L)
    val hrs = s / 3600L
    val mins = (s % 3600L) / 60L
    val secs = s % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%dh %02dm", hrs, mins)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}

fun computeDeadlineMs(presetMinutes: Int, sleepMinutes: Int, nowMs: Long = System.currentTimeMillis()): Long {
    if (presetMinutes > 0) {
        return nowMs + presetMinutes * 60_000L
    }
    val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
    val targetMin = (sleepMinutes - 30).coerceIn(60, 23 * 60 + 45)
    cal.set(Calendar.HOUR_OF_DAY, targetMin / 60)
    cal.set(Calendar.MINUTE, targetMin % 60)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    val eodMs = cal.timeInMillis
    return max(nowMs + 45 * 60_000L, eodMs)
}

fun pickBossRoast(
    taskTitle: String,
    overdueMin: Int,
    dueClock: String,
    strikeCount: Int,
    useHarsh: Boolean = true,
    activeDontRule: String = "",
    globalRules: List<String> = emptyList()
): BossRoast {
    val cleanTitle = taskTitle.ifBlank { "your task" }
    val ruleHook = when {
        activeDontRule.isNotBlank() && (strikeCount % 2 == 1) ->
            " Rule check: ${activeDontRule.trim().trimEnd('.')}."
        globalRules.isNotEmpty() -> {
            val g = globalRules[(strikeCount + overdueMin).coerceAtLeast(0) % globalRules.size]
            " PDF rule: ${g.trim().trimEnd('.')}."
        }
        else -> ""
    }
    if (!useHarsh) {
        return BossRoast(
            headline = if (overdueMin > 0) "⏰ Deadline Passed ($dueClock)" else "⏰ Task Waiting ($dueClock)",
            body = if (overdueMin > 0) "\"$cleanTitle\" is ${overdueMin}m past due.$ruleHook Jump back in now." else "Time to start \"$cleanTitle\".$ruleHook"
        )
    }

    if (overdueMin <= 0) {
        val idleHeadlines = listOf(
            "👀 STILL HAVEN'T STARTED \"$cleanTitle\"?!",
            "🤡 5 MINS GONE — ZERO PROGRESS ON \"$cleanTitle\"",
            "🤬 STOP DODGING \"$cleanTitle\" RIGHT NOW",
            "💀 YOUR BOSS IS WAITING ON \"$cleanTitle\""
        )
        val idleBodies = listOf(
            "Another 5 minutes wasted staring at your phone. Tap Start on \"$cleanTitle\" right now.$ruleHook",
            "Do you think \"$cleanTitle\" is going to magically finish itself? Quit stalling and tap Start.$ruleHook",
            "My patience is thinner than your progress. Put the phone down & start \"$cleanTitle\"!$ruleHook",
            "Are we landing a job or just growing roots on the couch? Start \"$cleanTitle\" NOW.$ruleHook",
            "Every 5 minutes you ignore me, I get louder. Tap Start on \"$cleanTitle\" before $dueClock!$ruleHook"
        )
        val hIdx = strikeCount.coerceAtLeast(0) % idleHeadlines.size
        val bIdx = (strikeCount * 2).coerceAtLeast(0) % idleBodies.size
        return BossRoast(idleHeadlines[hIdx], idleBodies[bIdx])
    }

    val tier = when {
        strikeCount >= 3 || overdueMin >= 15 -> 3
        strikeCount >= 2 || overdueMin >= 6 -> 2
        else -> 1
    }

    val headlines = when (tier) {
        3 -> listOf(
            "💀 FIRED ENERGY: ${overdueMin}m LATE",
            "🤬 ARE YOU KIDDING ME?! (${overdueMin}m LATE)",
            "🚨 TOTAL EMBARRASSMENT: \"$cleanTitle\""
        )
        2 -> listOf(
            "🔥 STILL DODGING \"$cleanTitle\"?!",
            "🤡 EXCUSE COLLECTOR (${overdueMin}m OVERDUE)",
            "👀 STOP SCROLLING & DO \"$cleanTitle\""
        )
        else -> listOf(
            "💢 MISSED $dueClock: \"$cleanTitle\"",
            "🙄 LATE AGAIN?! DUE WAS $dueClock",
            "⚡ DROP EVERYTHING — \"$cleanTitle\" IS LATE"
        )
    }

    val bodies = listOf(
        "A goldfish with Wi-Fi has better focus than you right now. Finish \"$cleanTitle\" NOW.$ruleHook",
        "You literally agreed to $dueClock and STILL dodged it. Embarrassing. Start \"$cleanTitle\".$ruleHook",
        "Did your brain evaporate or are you scrolling? Knock out \"$cleanTitle\"!$ruleHook",
        "Zero work done, 100% vibes. Put the excuses down and finish \"$cleanTitle\" before I fire you.$ruleHook",
        "My disappointment is measurable and it's called your Today tab. Do \"$cleanTitle\" right now.$ruleHook",
        "Even a sloth on sedatives would've cleared \"$cleanTitle\" by $dueClock. MOVE!$ruleHook",
        "Oh cool, another missed deadline ($dueClock). Are we working today or pretending to be busy?$ruleHook",
        "Staring at notifications won't finish \"$cleanTitle\". Tap Start and earn your offer.$ruleHook"
    )

    val hIdx = (strikeCount + overdueMin) % headlines.size
    val bIdx = (strikeCount * 3 + overdueMin) % bodies.size
    return BossRoast(
        headline = headlines[hIdx.coerceAtLeast(0)],
        body = bodies[bIdx.coerceAtLeast(0)]
    )
}

fun rescheduleMissedTaskIntoAvailableSlot(
    tasks: List<TaskItem>,
    missedTaskId: Long,
    settings: SchedulerSettings,
    strikeCount: Int,
    nowMs: Long = System.currentTimeMillis(),
    use24Hour: Boolean = false,
    activeDontRule: String = "",
    globalRules: List<String> = emptyList(),
    random: Random = Random.Default
): MissedRescheduleResult {
    val missed = tasks.firstOrNull { it.id == missedTaskId && !it.isDone }
        ?: return MissedRescheduleResult(tasks, null, tasks.firstOrNull { it.isActive && !it.isDone }, "", "")

    val oldWindow = if (missed.slotStartAtMs > 0L && missed.deadlineAtMs > 0L) {
        formatSlotWindow(missed.slotStartAtMs, missed.deadlineAtMs, use24Hour, nowMs)
    } else {
        "assigned slot"
    }

    val targetKey = missed.dateKey.ifBlank { dateKeyForMs(nowMs) }
    val openToday = tasks.filter { !it.isDone && it.bucket == "TODAY" && it.dateKey.ifBlank { targetKey } == targetKey }
    val othersOpen = openToday.filterNot { it.id == missed.id }.map {
        it.copy(isActive = false, slotStartAtMs = 0L, deadlineAtMs = 0L)
    }
    val updatedMissed = missed.copy(
        bucket = "TODAY",
        skippedCount = missed.skippedCount + 1,
        isActive = false,
        slotStartAtMs = 0L,
        deadlineAtMs = 0L,
        dateKey = targetKey
    )
    val reorderedOpen = othersOpen + updatedMissed
    val nonOpen = tasks.filterNot { !it.isDone && it.bucket == "TODAY" && it.dateKey.ifBlank { targetKey } == targetKey }

    val startAnchor = if (othersOpen.isNotEmpty()) nowMs else nowMs + 5L * 60_000L
    val slotted = assignBossTimeSlots(
        tasks = reorderedOpen + nonOpen,
        settings = settings,
        nowMs = startAnchor,
        shuffleOrder = false,
        preserveActiveId = othersOpen.firstOrNull()?.id,
        considerateBreaks = true,
        keepSameDay = true,
        targetDateKey = targetKey,
        random = random
    )

    val rescheduledMissed = slotted.firstOrNull { it.id == missed.id }
    val nextActive = slotted.firstOrNull { it.isActive && !it.isDone }
    val newWindow = if (rescheduledMissed != null && rescheduledMissed.slotStartAtMs > 0L) {
        formatSlotWindow(rescheduledMissed.slotStartAtMs, rescheduledMissed.deadlineAtMs, use24Hour, nowMs)
    } else {
        "next open slot"
    }

    val overdueMin = if (missed.deadlineAtMs in 1..nowMs) {
        ((nowMs - missed.deadlineAtMs) / 60_000L).toInt().coerceAtLeast(1)
    } else 1
    val dueClock = if (missed.deadlineAtMs > 0L) formatClock(missed.deadlineAtMs, use24Hour) else "now"
    val roast = pickBossRoast(
        taskTitle = missed.title,
        overdueMin = overdueMin,
        dueClock = dueClock,
        strikeCount = strikeCount + updatedMissed.skippedCount,
        useHarsh = settings.harshBossMode,
        activeDontRule = activeDontRule,
        globalRules = globalRules
    )

    val headline = if (settings.harshBossMode) {
        "🤬 YOU SKIPPED \"${missed.title}\" ($oldWindow)!"
    } else {
        "📅 Rescheduled \"${missed.title}\" to $newWindow"
    }
    val body = if (settings.harshBossMode) {
        "${roast.body} Moved to $newWindow (${updatedMissed.skippedCount}x skipped). Don't blow THIS slot!"
    } else {
        "Missed $oldWindow. Boss moved \"${missed.title}\" to $newWindow."
    }

    return MissedRescheduleResult(
        tasks = slotted,
        missedTask = rescheduledMissed,
        nextActiveTask = nextActive,
        roastHeadline = headline,
        roastBody = body
    )
}

fun computeBossStatus(
    task: TaskItem,
    nowMs: Long = System.currentTimeMillis(),
    use24Hour: Boolean = false,
    useHarsh: Boolean = true
): BossStatus {
    val target = if (task.deadlineAtMs > 0L) {
        task.deadlineAtMs
    } else {
        nowMs + max(task.estMinutes * 2, 30) * 60_000L
    }
    val dueClock = formatClock(target, use24Hour)

    if (task.slotStartAtMs > nowMs) {
        val waitSec = (task.slotStartAtMs - nowMs) / 1000L
        val slotWindow = formatSlotWindow(task.slotStartAtMs, target, use24Hour, nowMs)
        return BossStatus(
            urgency = BossUrgency.ON_TRACK,
            secondsLeft = waitSec,
            dueClockText = dueClock,
            badgeText = "$slotWindow · in ${formatCountdown(waitSec)}",
            bossOrder = "Boss assigned $slotWindow. Get ready — starts in ${formatCountdown(waitSec)}."
        )
    }

    val diffSec = (target - nowMs) / 1000L
    val slotWindow = if (task.slotStartAtMs > 0L) {
        formatSlotWindow(task.slotStartAtMs, target, use24Hour, nowMs)
    } else {
        "Due $dueClock"
    }

    return when {
        diffSec <= 0L -> {
            val overdueMin = ((-diffSec) / 60L).toInt().coerceAtLeast(1)
            val roast = pickBossRoast(
                taskTitle = task.title,
                overdueMin = overdueMin,
                dueClock = dueClock,
                strikeCount = task.extensionsUsed + (overdueMin / 3) + 1,
                useHarsh = useHarsh
            )
            BossStatus(
                urgency = BossUrgency.OVERDUE,
                secondsLeft = diffSec,
                dueClockText = dueClock,
                badgeText = "OVERDUE +${formatCountdown(-diffSec)}",
                bossOrder = roast.body
            )
        }
        diffSec <= 5L * 60L -> {
            val minsLeft = ((diffSec + 59L) / 60L).coerceAtLeast(1L)
            BossStatus(
                urgency = BossUrgency.CRITICAL,
                secondsLeft = diffSec,
                dueClockText = dueClock,
                badgeText = "FINAL ${formatCountdown(diffSec)} · ends $dueClock",
                bossOrder = if (useHarsh) {
                    "FINAL ${minsLeft}m! Don't make me embarrass you at $dueClock — finish \"${task.title}\"!"
                } else {
                    "FINAL ${minsLeft}m in your slot! Finish \"${task.title}\" before $dueClock."
                }
            )
        }
        diffSec <= 45L * 60L -> BossStatus(
            urgency = BossUrgency.TIGHT,
            secondsLeft = diffSec,
            dueClockText = dueClock,
            badgeText = "$slotWindow · ${formatCountdown(diffSec)} left",
            bossOrder = "Your current Boss slot ($slotWindow). Stay locked in until $dueClock."
        )
        else -> BossStatus(
            urgency = BossUrgency.ON_TRACK,
            secondsLeft = diffSec,
            dueClockText = dueClock,
            badgeText = "$slotWindow · ${formatCountdown(diffSec)} left",
            bossOrder = "Assigned Boss slot $slotWindow. Keep moving toward $dueClock."
        )
    }
}

fun sortTasksByUrgency(tasks: List<TaskItem>): List<TaskItem> =
    tasks.sortedWith(
        compareBy<TaskItem>(
            { it.isDone },
            { it.bucket != "TODAY" },
            { !it.isActive },
            { if (it.slotStartAtMs > 0L) it.slotStartAtMs else Long.MAX_VALUE },
            { if (it.deadlineAtMs > 0L) it.deadlineAtMs else Long.MAX_VALUE },
            { it.id }
        )
    )
