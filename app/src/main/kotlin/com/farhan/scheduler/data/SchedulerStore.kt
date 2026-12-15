package com.farhan.scheduler.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PersistedSnapshot(
    val settings: SchedulerSettings,
    val tasks: List<TaskItem>,
    val waterGlassesToday: Int,
    val medsToday: Int,
    val mealsToday: Int,
    val onTimeDoneToday: Int,
    val lateDoneToday: Int,
    val skippedToday: Int,
    val lastWaterAtMs: Long,
    val weeklySchedule: List<WeeklyScheduleItem>,
    val roadmapPlan: RoadmapPlan? = null,
    val taskHistory: List<TaskOutcomeEvent> = emptyList()
)

class SchedulerStore(context: Context) {
    private val prefs = context.getSharedPreferences("farhan_scheduler_store", Context.MODE_PRIVATE)

    private fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun load(): PersistedSnapshot {
        val today = todayKey()
        val savedDate = prefs.getString("log_date", "")
        if (savedDate != today) {
            prefs.edit()
                .putString("log_date", today)
                .putInt("water_today", 0)
                .putInt("meds_today", 0)
                .putInt("meals_today", 0)
                .putInt("on_time_done_today", 0)
                .putInt("late_done_today", 0)
                .putInt("skipped_today", 0)
                .apply()
        }

        val settings = SchedulerSettings(
            wakeMinutes = prefs.getInt("wake_min", 8 * 60),
            sleepMinutes = prefs.getInt("sleep_min", 23 * 60),
            shiftModeEnabled = prefs.getBoolean("shift_mode", true),
            shiftStartMinutes = prefs.getInt("shift_start_min", 8 * 60),
            shiftDurationHours = prefs.getInt("shift_hours_8", 8),
            harshBossMode = prefs.getBoolean("harsh_boss_mode", true),
            waterGoalGlasses = prefs.getInt("water_goal", 12),
            waterIntervalMin = prefs.getInt("water_interval", 70),
            weightKg = prefs.getInt("weight_kg", 70),
            activityMin = prefs.getInt("activity_min", 30),
            climate = Climate.fromKey(prefs.getString("climate", "WARM") ?: "WARM")
        )

        val rawTasks = prefs.getString("tasks_json", null)
        val parsed = if (rawTasks == null) {
            val seeded = assignBossTimeSlots(seedTasks(), settings)
            saveTasks(seeded)
            seeded
        } else {
            parseTasks(rawTasks)
        }
        val tasks = ensureTaskDeadlines(parsed, settings)

        return PersistedSnapshot(
            settings = settings,
            tasks = tasks,
            waterGlassesToday = prefs.getInt("water_today", 0),
            medsToday = prefs.getInt("meds_today", 0),
            mealsToday = prefs.getInt("meals_today", 0),
            onTimeDoneToday = prefs.getInt("on_time_done_today", 0),
            lateDoneToday = prefs.getInt("late_done_today", 0),
            skippedToday = prefs.getInt("skipped_today", 0),
            lastWaterAtMs = prefs.getLong("last_water_ms", System.currentTimeMillis()),
            weeklySchedule = loadWeeklySchedule(),
            roadmapPlan = loadRoadmapPlan(),
            taskHistory = loadTaskHistory()
        )
    }

    fun saveSettings(s: SchedulerSettings) {
        prefs.edit()
            .putInt("wake_min", s.wakeMinutes)
            .putInt("sleep_min", s.sleepMinutes)
            .putBoolean("shift_mode", s.shiftModeEnabled)
            .putInt("shift_start_min", s.shiftStartMinutes)
            .putInt("shift_hours_8", s.shiftDurationHours)
            .putBoolean("harsh_boss_mode", s.harshBossMode)
            .putInt("water_goal", s.waterGoalGlasses)
            .putInt("water_interval", s.waterIntervalMin)
            .putInt("weight_kg", s.weightKg)
            .putInt("activity_min", s.activityMin)
            .putString("climate", s.climate.key)
            .apply()
    }

    fun saveTasks(tasks: List<TaskItem>) {
        val today = todayKey()
        val keepSince = dateKeyOffsetDays(-14)
        val filtered = tasks.filter { t ->
            t.bucket != "TODAY" || t.dateKey.ifBlank { today } >= keepSince
        }
        val arr = JSONArray()
        for (t in filtered) {
            val obj = JSONObject()
                .put("id", t.id)
                .put("title", t.title)
                .put("bucket", t.bucket)
                .put("estMinutes", t.estMinutes)
                .put("elapsedSeconds", t.elapsedSeconds)
                .put("slotStartAtMs", t.slotStartAtMs)
                .put("deadlineAtMs", t.deadlineAtMs)
                .put("breakBeforeMin", t.breakBeforeMin)
                .put("breakReason", t.breakReason)
                .put("extensionsUsed", t.extensionsUsed)
                .put("skippedCount", t.skippedCount)
                .put("isActive", t.isActive)
                .put("isDone", t.isDone)
                .put("dateKey", t.dateKey.ifBlank { today })
            val stepsArr = JSONArray()
            for (st in t.tinySteps) {
                stepsArr.put(
                    JSONObject()
                        .put("id", st.id)
                        .put("text", st.text)
                        .put("done", st.done)
                )
            }
            obj.put("tinySteps", stepsArr)
            arr.put(obj)
        }
        prefs.edit().putString("tasks_json", arr.toString()).apply()
    }

    fun logWater(): Int {
        load()
        val next = prefs.getInt("water_today", 0) + 1
        prefs.edit()
            .putInt("water_today", next)
            .putLong("last_water_ms", System.currentTimeMillis())
            .apply()
        return next
    }

    fun undoWater(): Int {
        load()
        val next = (prefs.getInt("water_today", 0) - 1).coerceAtLeast(0)
        prefs.edit().putInt("water_today", next).apply()
        return next
    }

    fun logMeds(): Int {
        load()
        val next = prefs.getInt("meds_today", 0) + 1
        prefs.edit().putInt("meds_today", next).apply()
        return next
    }

    fun logMeal(): Int {
        load()
        val next = prefs.getInt("meals_today", 0) + 1
        prefs.edit().putInt("meals_today", next).apply()
        return next
    }

    fun saveWeeklySchedule(items: List<WeeklyScheduleItem>) {
        val arr = JSONArray()
        for (w in items) {
            val obj = JSONObject()
                .put("id", w.id)
                .put("dayOfWeek", w.dayOfWeek)
                .put("title", w.title)
                .put("estMinutes", w.estMinutes)
            if (w.preferredStartMin != null) {
                obj.put("preferredStartMin", w.preferredStartMin)
            }
            arr.put(obj)
        }
        prefs.edit().putString("weekly_schedule_json", arr.toString()).apply()
    }

    fun loadWeeklySchedule(): List<WeeklyScheduleItem> {
        val raw = prefs.getString("weekly_schedule_json", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val startMin = if (o.has("preferredStartMin") && !o.isNull("preferredStartMin")) {
                        o.getInt("preferredStartMin")
                    } else null
                    add(
                        WeeklyScheduleItem(
                            id = o.getLong("id"),
                            dayOfWeek = o.getInt("dayOfWeek"),
                            title = o.getString("title"),
                            estMinutes = o.optInt("estMinutes", 25),
                            preferredStartMin = startMin
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun markWeeklyAppliedToday() {
        prefs.edit().putString("weekly_applied_date", todayKey()).apply()
    }

    fun wasWeeklyAppliedToday(): Boolean = prefs.getString("weekly_applied_date", "") == todayKey()

    fun saveRoadmapPlan(plan: RoadmapPlan?) {
        if (plan == null) {
            prefs.edit().remove("roadmap_plan_json").apply()
            return
        }
        val obj = JSONObject()
            .put("title", plan.title)
            .put("currentDayNumber", plan.currentDayNumber)
        val rulesArr = JSONArray()
        plan.globalRules.forEach { rulesArr.put(it) }
        obj.put("globalRules", rulesArr)

        val daysArr = JSONArray()
        for (d in plan.days) {
            val dObj = JSONObject()
                .put("dayNumber", d.dayNumber)
                .put("weekNumber", d.weekNumber)
                .put("title", d.title)
                .put("dayOfWeek", d.dayOfWeek)
                .put("isHalfDay", d.isHalfDay)
                .put("dontRule", d.dontRule)
            val bArr = JSONArray()
            for (b in d.blocks) {
                val bObj = JSONObject()
                    .put("id", b.id)
                    .put("title", b.title)
                    .put("estMinutes", b.estMinutes)
                if (b.preferredStartMin != null) bObj.put("preferredStartMin", b.preferredStartMin)
                val sArr = JSONArray()
                b.tinySteps.forEach { sArr.put(it) }
                bObj.put("tinySteps", sArr)
                bArr.put(bObj)
            }
            dObj.put("blocks", bArr)
            daysArr.put(dObj)
        }
        obj.put("days", daysArr)
        prefs.edit().putString("roadmap_plan_json", obj.toString()).apply()
    }

    fun loadRoadmapPlan(): RoadmapPlan? {
        val raw = prefs.getString("roadmap_plan_json", null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            val rulesArr = obj.optJSONArray("globalRules") ?: JSONArray()
            val rules = buildList {
                for (i in 0 until rulesArr.length()) add(rulesArr.getString(i))
            }
            val daysArr = obj.optJSONArray("days") ?: JSONArray()
            val days = buildList {
                for (i in 0 until daysArr.length()) {
                    val dObj = daysArr.getJSONObject(i)
                    val bArr = dObj.optJSONArray("blocks") ?: JSONArray()
                    val blocks = buildList {
                        for (j in 0 until bArr.length()) {
                            val bObj = bArr.getJSONObject(j)
                            val sArr = bObj.optJSONArray("tinySteps") ?: JSONArray()
                            val steps = buildList {
                                for (k in 0 until sArr.length()) add(sArr.getString(k))
                            }
                            val startMin = if (bObj.has("preferredStartMin") && !bObj.isNull("preferredStartMin")) {
                                bObj.getInt("preferredStartMin")
                            } else null
                            add(
                                RoadmapBlock(
                                    id = bObj.getLong("id"),
                                    title = bObj.getString("title"),
                                    estMinutes = bObj.optInt("estMinutes", 60),
                                    preferredStartMin = startMin,
                                    tinySteps = steps
                                )
                            )
                        }
                    }
                    add(
                        RoadmapDay(
                            dayNumber = dObj.getInt("dayNumber"),
                            weekNumber = dObj.optInt("weekNumber", 1),
                            title = dObj.getString("title"),
                            dayOfWeek = dObj.optInt("dayOfWeek", 2),
                            isHalfDay = dObj.optBoolean("isHalfDay", false),
                            dontRule = dObj.optString("dontRule", ""),
                            blocks = blocks
                        )
                    )
                }
            }
            if (days.isEmpty()) null else RoadmapPlan(
                title = obj.optString("title", "Prep Roadmap"),
                currentDayNumber = obj.optInt("currentDayNumber", 1),
                globalRules = rules,
                days = days
            )
        }.getOrNull()
    }

    fun setTimerRunning(running: Boolean) {
        prefs.edit().putBoolean("timer_running", running).apply()
    }

    fun isTimerRunning(): Boolean = prefs.getBoolean("timer_running", false)

    fun bumpHarassStrike(): Int {
        val next = prefs.getInt("nag_strike_count", 0) + 1
        prefs.edit().putInt("nag_strike_count", next).apply()
        return next
    }

    fun resetHarassStrikes() {
        prefs.edit().putInt("nag_strike_count", 0).apply()
    }

    fun getHarassStrikes(): Int = prefs.getInt("nag_strike_count", 0)

    fun recordTaskCompletion(onTime: Boolean) {
        load()
        val key = if (onTime) "on_time_done_today" else "late_done_today"
        prefs.edit().putInt(key, prefs.getInt(key, 0) + 1).apply()
    }

    fun completeTaskById(taskId: Long, extraSessionSeconds: Int = 0): Pair<List<TaskItem>, Boolean> {
        val snap = load()
        val target = snap.tasks.firstOrNull { it.id == taskId && !it.isDone }
        val onTime = target == null || target.deadlineAtMs <= 0L || System.currentTimeMillis() <= target.deadlineAtMs
        val updated = snap.tasks.map {
            if (it.id == taskId) {
                it.copy(
                    isActive = false,
                    isDone = true,
                    elapsedSeconds = it.elapsedSeconds + extraSessionSeconds
                )
            } else it
        }
        saveTasks(updated)
        if (target != null) {
            recordTaskCompletion(onTime)
            recordTaskOutcome(
                title = target.title,
                outcome = if (onTime) TaskOutcomeType.COMPLETED_ON_TIME else TaskOutcomeType.COMPLETED_LATE
            )
            resetHarassStrikes()
            setTimerRunning(false)
        }
        return sortTasksByUrgency(updated) to onTime
    }

    fun rescheduleMissedTask(
        taskId: Long,
        use24Hour: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): MissedRescheduleResult {
        val snap = load()
        val strike = bumpHarassStrike()
        val activeDay = snap.roadmapPlan?.let { p -> p.days.firstOrNull { it.dayNumber == p.currentDayNumber } }
        val result = rescheduleMissedTaskIntoAvailableSlot(
            tasks = snap.tasks,
            missedTaskId = taskId,
            settings = snap.settings,
            strikeCount = strike,
            nowMs = nowMs,
            use24Hour = use24Hour,
            activeDontRule = activeDay?.dontRule.orEmpty(),
            globalRules = snap.roadmapPlan?.globalRules.orEmpty()
        )
        if (result.missedTask != null) {
            saveTasks(result.tasks)
            prefs.edit().putInt("skipped_today", prefs.getInt("skipped_today", 0) + 1).apply()
            recordTaskOutcome(
                title = result.missedTask.title,
                outcome = TaskOutcomeType.FAILED,
                timestampMs = nowMs
            )
            setTimerRunning(false)
        }
        return result
    }

    fun recordTaskOutcome(
        title: String,
        outcome: TaskOutcomeType,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        val cutoff = timestampMs - 65L * 24L * 3_600_000L
        val existing = loadTaskHistory().filter { it.timestampMs >= cutoff }
        val next = (existing + TaskOutcomeEvent(
            id = timestampMs + existing.size,
            taskTitle = clean,
            outcome = outcome,
            timestampMs = timestampMs
        )).takeLast(1000)
        saveTaskHistory(next)
    }

    fun saveTaskHistory(events: List<TaskOutcomeEvent>) {
        val arr = JSONArray()
        for (e in events) {
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("taskTitle", e.taskTitle)
                    .put("outcome", e.outcome.name)
                    .put("timestampMs", e.timestampMs)
            )
        }
        prefs.edit().putString("task_history_json", arr.toString()).apply()
    }

    fun loadTaskHistory(): List<TaskOutcomeEvent> {
        val raw = prefs.getString("task_history_json", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        TaskOutcomeEvent(
                            id = o.optLong("id", i.toLong()),
                            taskTitle = o.optString("taskTitle", ""),
                            outcome = TaskOutcomeType.fromName(o.optString("outcome", "FAILED")),
                            timestampMs = o.optLong("timestampMs", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun extendTaskDeadline(taskId: Long, extraMinutes: Int = 15): List<TaskItem> {
        val snap = load()
        val now = System.currentTimeMillis()
        val updated = snap.tasks.map { t ->
            if (t.id == taskId && !t.isDone) {
                val base = maxOf(now, t.deadlineAtMs)
                t.copy(
                    deadlineAtMs = base + extraMinutes * 60_000L,
                    extensionsUsed = t.extensionsUsed + 1
                )
            } else t
        }
        saveTasks(updated)
        resetHarassStrikes()
        return sortTasksByUrgency(updated)
    }

    private fun ensureTaskDeadlines(tasks: List<TaskItem>, settings: SchedulerSettings): List<TaskItem> {
        val today = todayKey()
        val needsSlots = tasks.any {
            !it.isDone && it.bucket == "TODAY" && it.dateKey.ifBlank { today } == today &&
                (it.deadlineAtMs <= 0L || it.slotStartAtMs <= 0L)
        }
        var fixed = if (needsSlots) {
            assignBossTimeSlots(tasks, settings, targetDateKey = today)
        } else {
            tasks
        }
        val hasTodayOpen = fixed.any { !it.isDone && it.bucket == "TODAY" && it.dateKey == today }
        val hasTodayActive = fixed.any { !it.isDone && it.bucket == "TODAY" && it.dateKey == today && it.isActive }
        var changed = needsSlots
        if (hasTodayOpen && !hasTodayActive) {
            val firstTodayId = fixed
                .filter { !it.isDone && it.bucket == "TODAY" && it.dateKey == today }
                .minByOrNull { if (it.slotStartAtMs > 0L) it.slotStartAtMs else Long.MAX_VALUE }
                ?.id
            fixed = fixed.map {
                if (it.id == firstTodayId) it.copy(isActive = true)
                else if (it.dateKey != today && it.isActive) it.copy(isActive = false)
                else it
            }
            changed = true
        }
        val sorted = sortTasksByUrgency(fixed)
        if (changed) saveTasks(sorted)
        return sorted
    }

    private fun parseTasks(jsonStr: String): List<TaskItem> {
        val arr = JSONArray(jsonStr)
        val out = mutableListOf<TaskItem>()
        val today = todayKey()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val stepsArr = o.optJSONArray("tinySteps") ?: JSONArray()
            val steps = mutableListOf<TinyStep>()
            for (j in 0 until stepsArr.length()) {
                val s = stepsArr.getJSONObject(j)
                steps.add(TinyStep(s.getLong("id"), s.getString("text"), s.optBoolean("done", false)))
            }
            val startMs = o.optLong("slotStartAtMs", 0L)
            val dlMs = o.optLong("deadlineAtMs", 0L)
            val rawDateKey = o.optString("dateKey", "")
            val resolvedKey = when {
                rawDateKey.isNotBlank() -> rawDateKey
                startMs > 0L -> dateKeyForMs(startMs)
                dlMs > 0L -> dateKeyForMs(dlMs)
                else -> today
            }
            out.add(
                TaskItem(
                    id = o.getLong("id"),
                    title = o.getString("title"),
                    bucket = o.optString("bucket", "TODAY"),
                    estMinutes = o.optInt("estMinutes", 15),
                    elapsedSeconds = o.optInt("elapsedSeconds", 0),
                    slotStartAtMs = startMs,
                    deadlineAtMs = dlMs,
                    breakBeforeMin = o.optInt("breakBeforeMin", 0),
                    breakReason = o.optString("breakReason", ""),
                    extensionsUsed = o.optInt("extensionsUsed", 0),
                    skippedCount = o.optInt("skippedCount", 0),
                    isActive = o.optBoolean("isActive", false),
                    isDone = o.optBoolean("isDone", false),
                    dateKey = resolvedKey,
                    tinySteps = steps
                )
            )
        }
        return out
    }

    private fun seedTasks(): List<TaskItem> {
        val today = todayKey()
        return listOf(
            TaskItem(
                id = 1L,
                title = "Start 1 small priority task",
                bucket = "TODAY",
                estMinutes = 15,
                isActive = true,
                dateKey = today,
                tinySteps = defaultTinySteps("Start 1 small priority task")
            ),
            TaskItem(
                id = 2L,
                title = "Reply to top 2 urgent messages",
                bucket = "TODAY",
                estMinutes = 15,
                dateKey = today,
                tinySteps = defaultTinySteps("Reply to top 2 urgent messages")
            ),
            TaskItem(
                id = 3L,
                title = "20-min afternoon walk & sunlight",
                bucket = "TODAY",
                estMinutes = 20,
                dateKey = today,
                tinySteps = listOf(TinyStep(1L, "Put on shoes & take water bottle", false))
            )
        )
    }
}
