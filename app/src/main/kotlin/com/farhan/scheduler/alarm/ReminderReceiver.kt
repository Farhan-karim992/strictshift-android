package com.farhan.scheduler.alarm

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import com.farhan.scheduler.alarm.ReminderScheduler.BossMood
import com.farhan.scheduler.data.SchedulerStore
import com.farhan.scheduler.data.dateKeyForMs
import com.farhan.scheduler.data.formatClock
import com.farhan.scheduler.data.formatSlotWindow
import com.farhan.scheduler.data.pickBossRoast

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = SchedulerStore(context)
        val snap = store.load()
        val taskId = intent.getLongExtra(ReminderScheduler.EXTRA_TASK_ID, -1L)
        val taskTitle = intent.getStringExtra(ReminderScheduler.EXTRA_TASK_TITLE) ?: "your current task"
        val deadlineMs = intent.getLongExtra(ReminderScheduler.EXTRA_DEADLINE_MS, 0L)
        val is24 = DateFormat.is24HourFormat(context)

        when (intent.action) {
            ReminderScheduler.ACTION_WATER_DUE -> {
                ReminderScheduler.showWaterNotification(
                    context,
                    snap.waterGlassesToday,
                    snap.settings.waterGoalGlasses
                )
                // Re-nudge in 15m automatically if user forgets to tap Done
                ReminderScheduler.scheduleWaterReminder(context, 15)
            }

            ReminderScheduler.ACTION_LOG_WATER -> {
                store.logWater()
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(ReminderScheduler.NOTIF_WATER)
                ReminderScheduler.scheduleWaterReminder(context, snap.settings.waterIntervalMin)
            }

            ReminderScheduler.ACTION_SNOOZE_WATER -> {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(ReminderScheduler.NOTIF_WATER)
                ReminderScheduler.scheduleWaterReminder(context, 15)
            }

            ReminderScheduler.ACTION_RUNWAY_2M -> {
                ReminderScheduler.showFocusNotification(
                    context,
                    ReminderScheduler.NOTIF_FOCUS,
                    "2 Mins Left — Wrap Up Now",
                    "Boss check-in: finish \"$taskTitle\" before the clock hits zero.",
                    mood = BossMood.BRIEFING
                )
            }

            ReminderScheduler.ACTION_TIMER_DONE -> {
                ReminderScheduler.showFocusNotification(
                    context,
                    ReminderScheduler.NOTIF_FOCUS,
                    "Time Block Up! Did you finish?",
                    "Mark \"$taskTitle\" Done now or hit +5m sprint.",
                    mood = BossMood.ANNOYED
                )
            }

            ReminderScheduler.ACTION_MISSED_TASK -> {
                val todayKey = dateKeyForMs()
                val open = snap.tasks.firstOrNull {
                    it.bucket == "TODAY" && !it.isDone && it.dateKey.ifBlank { todayKey } == todayKey
                }
                if (open != null) {
                    val now = System.currentTimeMillis()
                    val isOverdue = open.deadlineAtMs in 1..now
                    if (isOverdue || !store.isTimerRunning()) {
                        val strike = store.bumpHarassStrike()
                        val overdueMin = if (isOverdue) {
                            ((now - open.deadlineAtMs) / 60_000L).toInt().coerceAtLeast(1)
                        } else 0
                        val activeDay = snap.roadmapPlan?.let { p -> p.days.firstOrNull { it.dayNumber == p.currentDayNumber } }
                        val roast = pickBossRoast(
                            open.title,
                            overdueMin,
                            formatClock(open.deadlineAtMs, is24),
                            strike,
                            snap.settings.harshBossMode,
                            activeDontRule = activeDay?.dontRule.orEmpty(),
                            globalRules = snap.roadmapPlan?.globalRules.orEmpty()
                        )
                        val mood = when {
                            !snap.settings.harshBossMode -> BossMood.BRIEFING
                            strike >= 2 || overdueMin >= 6 -> BossMood.FURIOUS
                            else -> BossMood.ANNOYED
                        }
                        ReminderScheduler.showBossNotification(
                            context,
                            open.id,
                            roast.headline,
                            "${roast.body} (Roasting every 5m until you start/finish!)",
                            isHarassment = snap.settings.harshBossMode,
                            mood = mood
                        )
                    }
                    ReminderScheduler.scheduleMissedTaskNudge(context, open.title, 5)
                }
            }

            ReminderScheduler.ACTION_SLOT_START -> {
                val todayKey = dateKeyForMs()
                val open = snap.tasks.firstOrNull { it.id == taskId && !it.isDone }
                    ?: snap.tasks.firstOrNull {
                        it.bucket == "TODAY" && !it.isDone && it.dateKey.ifBlank { todayKey } == todayKey
                    }
                if (open != null) {
                    val slotWindow = formatSlotWindow(open.slotStartAtMs, open.deadlineAtMs, is24)
                    ReminderScheduler.showBossNotification(
                        context,
                        open.id,
                        "👔 NEW SLOT: \"${open.title}\"",
                        "Boss assigned $slotWindow. Switch focus and start now.",
                        mood = BossMood.BRIEFING
                    )
                    ReminderScheduler.scheduleBossDeadlineAlarms(context, snap.tasks)
                }
            }

            ReminderScheduler.ACTION_BOSS_WARNING -> {
                val todayKey = dateKeyForMs()
                val open = snap.tasks.firstOrNull { it.id == taskId && !it.isDone }
                    ?: snap.tasks.firstOrNull {
                        it.bucket == "TODAY" && !it.isDone && it.dateKey.ifBlank { todayKey } == todayKey
                    }
                if (open != null) {
                    val due = formatClock(if (deadlineMs > 0L) deadlineMs else open.deadlineAtMs, is24)
                    ReminderScheduler.showBossNotification(
                        context,
                        open.id,
                        "⚠ BOSS WARNING: Due at $due",
                        "Time limit almost up for \"${open.title}\". Finish it before $due!",
                        mood = BossMood.ANNOYED
                    )
                }
            }

            ReminderScheduler.ACTION_BOSS_OVERDUE -> {
                val todayKey = dateKeyForMs()
                val open = snap.tasks.firstOrNull { it.id == taskId && !it.isDone }
                    ?: snap.tasks.firstOrNull {
                        it.bucket == "TODAY" && !it.isDone && it.dateKey.ifBlank { todayKey } == todayKey
                    }
                if (open != null) {
                    val now = System.currentTimeMillis()
                    if (!store.isTimerRunning()) {
                        val res = store.rescheduleMissedTask(open.id, is24, now)
                        ReminderScheduler.showBossNotification(
                            context,
                            res.nextActiveTask?.id ?: open.id,
                            res.roastHeadline,
                            "${res.roastBody} (Harassing every 5m until you start!)",
                            isHarassment = snap.settings.harshBossMode,
                            mood = if (snap.settings.harshBossMode) BossMood.FURIOUS else BossMood.ANNOYED
                        )
                        ReminderScheduler.scheduleBossDeadlineAlarms(context, res.tasks)
                        res.nextActiveTask?.let { next ->
                            ReminderScheduler.scheduleMissedTaskNudge(context, next.title, 5)
                        }
                    } else {
                        val dlMs = if (deadlineMs > 0L) deadlineMs else open.deadlineAtMs
                        val due = formatClock(dlMs, is24)
                        val overdueMin = ((now - dlMs) / 60_000L).toInt().coerceAtLeast(1)
                        val strike = store.bumpHarassStrike()
                        val activeDay = snap.roadmapPlan?.let { p -> p.days.firstOrNull { it.dayNumber == p.currentDayNumber } }
                        val roast = pickBossRoast(
                            taskTitle = open.title,
                            overdueMin = overdueMin,
                            dueClock = due,
                            strikeCount = strike,
                            useHarsh = snap.settings.harshBossMode,
                            activeDontRule = activeDay?.dontRule.orEmpty(),
                            globalRules = snap.roadmapPlan?.globalRules.orEmpty()
                        )
                        ReminderScheduler.showBossNotification(
                            context,
                            open.id,
                            roast.headline,
                            "${roast.body} (Finish or tap Done!)",
                            isHarassment = snap.settings.harshBossMode,
                            mood = if (snap.settings.harshBossMode) BossMood.FURIOUS else BossMood.ANNOYED
                        )
                        ReminderScheduler.scheduleNextHarassAlarm(context, open, 5)
                    }
                }
            }

            ReminderScheduler.ACTION_SKIP_TASK -> {
                val todayKey = dateKeyForMs()
                val targetId = if (taskId > 0L) taskId else snap.tasks.firstOrNull {
                    it.bucket == "TODAY" && !it.isDone && it.dateKey.ifBlank { todayKey } == todayKey
                }?.id ?: -1L
                if (targetId > 0L) {
                    val res = store.rescheduleMissedTask(targetId, is24)
                    ReminderScheduler.scheduleBossDeadlineAlarms(context, res.tasks)
                    res.nextActiveTask?.let { next ->
                        ReminderScheduler.scheduleMissedTaskNudge(context, next.title, 5)
                    }
                    ReminderScheduler.showBossNotification(
                        context,
                        res.nextActiveTask?.id ?: targetId,
                        res.roastHeadline,
                        res.roastBody,
                        isHarassment = snap.settings.harshBossMode,
                        mood = if (snap.settings.harshBossMode) BossMood.FURIOUS else BossMood.ANNOYED
                    )
                }
            }

            ReminderScheduler.ACTION_COMPLETE_TASK -> {
                val todayKey = dateKeyForMs()
                val targetId = if (taskId > 0L) taskId else snap.tasks.firstOrNull {
                    it.bucket == "TODAY" && !it.isDone && it.dateKey.ifBlank { todayKey } == todayKey
                }?.id ?: -1L
                if (targetId > 0L) {
                    val (updated, _) = store.completeTaskById(targetId)
                    ReminderScheduler.scheduleBossDeadlineAlarms(context, updated)
                }
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(ReminderScheduler.NOTIF_BOSS)
            }

            ReminderScheduler.ACTION_EXTEND_TASK -> {
                val todayKey = dateKeyForMs()
                val targetId = if (taskId > 0L) taskId else snap.tasks.firstOrNull {
                    it.bucket == "TODAY" && !it.isDone && it.dateKey.ifBlank { todayKey } == todayKey
                }?.id ?: -1L
                if (targetId > 0L) {
                    val updated = store.extendTaskDeadline(targetId, 15)
                    ReminderScheduler.scheduleBossDeadlineAlarms(context, updated)
                }
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(ReminderScheduler.NOTIF_BOSS)
            }
        }
    }
}
