package com.farhan.scheduler.alarm

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.farhan.scheduler.MainActivity
import com.farhan.scheduler.R
import com.farhan.scheduler.data.TaskItem
import com.farhan.scheduler.data.dateKeyForMs

object ReminderScheduler {
    const val CHANNEL_HYDRATION = "hydration_channel"
    const val CHANNEL_FOCUS = "focus_channel"
    const val CHANNEL_BOSS = "boss_channel"
    const val CHANNEL_HARASS = "boss_harass_channel"

    const val ACTION_WATER_DUE = "com.farhan.scheduler.ACTION_WATER_DUE"
    const val ACTION_RUNWAY_2M = "com.farhan.scheduler.ACTION_RUNWAY_2M"
    const val ACTION_TIMER_DONE = "com.farhan.scheduler.ACTION_TIMER_DONE"
    const val ACTION_MISSED_TASK = "com.farhan.scheduler.ACTION_MISSED_TASK"
    const val ACTION_LOG_WATER = "com.farhan.scheduler.ACTION_LOG_WATER"
    const val ACTION_SNOOZE_WATER = "com.farhan.scheduler.ACTION_SNOOZE_WATER"
    const val ACTION_BOSS_WARNING = "com.farhan.scheduler.ACTION_BOSS_WARNING"
    const val ACTION_BOSS_OVERDUE = "com.farhan.scheduler.ACTION_BOSS_OVERDUE"
    const val ACTION_SLOT_START = "com.farhan.scheduler.ACTION_SLOT_START"
    const val ACTION_COMPLETE_TASK = "com.farhan.scheduler.ACTION_COMPLETE_TASK"
    const val ACTION_EXTEND_TASK = "com.farhan.scheduler.ACTION_EXTEND_TASK"
    const val ACTION_SKIP_TASK = "com.farhan.scheduler.ACTION_SKIP_TASK"

    const val EXTRA_TASK_TITLE = "task_title"
    const val EXTRA_TASK_ID = "task_id"
    const val EXTRA_DEADLINE_MS = "deadline_ms"
    const val EXTRA_SLOT_START_MS = "slot_start_ms"

    private const val REQ_WATER = 1001
    private const val REQ_RUNWAY = 1002
    private const val REQ_TIMER_DONE = 1003
    private const val REQ_MISSED = 1004
    private const val REQ_BOSS_WARN = 1005
    private const val REQ_BOSS_OVERDUE = 1006
    private const val REQ_SLOT_START = 1007
    private const val REQ_ACT_LOG_WATER = 2001
    private const val REQ_ACT_SNOOZE_WATER = 2002
    private const val REQ_ACT_DONE_TASK = 2003
    private const val REQ_ACT_EXTEND_TASK = 2004
    private const val REQ_ACT_SKIP_TASK = 2005

    const val NOTIF_WATER = 5001
    const val NOTIF_FOCUS = 5002
    const val NOTIF_MISSED = 5003
    const val NOTIF_BOSS = 5004

    enum class BossMood {
        BRIEFING,
        ANNOYED,
        FURIOUS,
        WATER
    }

    private val badgeCache = mutableMapOf<Int, Bitmap>()

    private fun loadBadgeBitmap(context: Context, resId: Int): Bitmap? {
        badgeCache[resId]?.let { return it }
        val bmp = BitmapFactory.decodeResource(context.resources, resId) ?: return null
        badgeCache[resId] = bmp
        return bmp
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .build()

        val water = NotificationChannel(
            CHANNEL_HYDRATION,
            "Water & Body Care Nudges",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Lock-screen hydration reminders & quick log buttons"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 220, 120, 220)
            setSound(soundUri, attrs)
        }

        val focus = NotificationChannel(
            CHANNEL_FOCUS,
            "Focus Timer & Task Anchors",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "2-minute transition runway & missed-task nudges"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 180, 100, 180)
            setSound(soundUri, attrs)
        }

        val boss = NotificationChannel(
            CHANNEL_BOSS,
            "Boss Deadlines & Escalations",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Hard deadline warnings and shift slot start alerts"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 320, 120, 320, 120, 420)
            setSound(soundUri, attrs)
        }

        val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: soundUri
        val alarmAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .build()
        val harass = NotificationChannel(
            CHANNEL_HARASS,
            "Ruthless Boss Roast & Harass Alarms",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Persistent insulting alarms every 5 minutes when you dodge or miss a task"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 450, 120, 450, 120, 450, 150, 600)
            setSound(alarmUri, alarmAttrs)
        }

        nm.createNotificationChannel(water)
        nm.createNotificationChannel(focus)
        nm.createNotificationChannel(boss)
        nm.createNotificationChannel(harass)
    }

    private fun scheduleAt(context: Context, reqCode: Int, triggerAtMs: Long, intent: Intent) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.canScheduleExactAlarms()
        } else {
            true
        }
        if (canExact) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        }
    }

    private fun cancelAlarm(context: Context, reqCode: Int, action: String) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            Intent(context, ReminderReceiver::class.java).setAction(action),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) am.cancel(pi)
    }

    fun scheduleWaterReminder(context: Context, delayMinutes: Int) {
        ensureChannels(context)
        val triggerAt = System.currentTimeMillis() + delayMinutes.coerceAtLeast(1) * 60_000L
        val intent = Intent(context, ReminderReceiver::class.java).setAction(ACTION_WATER_DUE)
        scheduleAt(context, REQ_WATER, triggerAt, intent)
    }

    fun scheduleFocusTimerAlarms(context: Context, taskTitle: String, remainingSeconds: Int) {
        ensureChannels(context)
        cancelFocusTimerAlarms(context)
        val now = System.currentTimeMillis()
        if (remainingSeconds > 150) {
            val runwayAt = now + (remainingSeconds - 120) * 1000L
            scheduleAt(
                context,
                REQ_RUNWAY,
                runwayAt,
                Intent(context, ReminderReceiver::class.java)
                    .setAction(ACTION_RUNWAY_2M)
                    .putExtra(EXTRA_TASK_TITLE, taskTitle)
            )
        }
        if (remainingSeconds > 5) {
            val doneAt = now + remainingSeconds * 1000L
            scheduleAt(
                context,
                REQ_TIMER_DONE,
                doneAt,
                Intent(context, ReminderReceiver::class.java)
                    .setAction(ACTION_TIMER_DONE)
                    .putExtra(EXTRA_TASK_TITLE, taskTitle)
            )
        }
    }

    fun cancelFocusTimerAlarms(context: Context) {
        cancelAlarm(context, REQ_RUNWAY, ACTION_RUNWAY_2M)
        cancelAlarm(context, REQ_TIMER_DONE, ACTION_TIMER_DONE)
    }

    fun scheduleMissedTaskNudge(context: Context, taskTitle: String, delayMinutes: Int = 5) {
        ensureChannels(context)
        val triggerAt = System.currentTimeMillis() + delayMinutes.coerceAtLeast(1) * 60_000L
        scheduleAt(
            context,
            REQ_MISSED,
            triggerAt,
            Intent(context, ReminderReceiver::class.java)
                .setAction(ACTION_MISSED_TASK)
                .putExtra(EXTRA_TASK_TITLE, taskTitle)
        )
    }

    fun cancelMissedTaskNudge(context: Context) {
        cancelAlarm(context, REQ_MISSED, ACTION_MISSED_TASK)
    }

    fun scheduleBossDeadlineAlarms(context: Context, tasks: List<TaskItem>) {
        ensureChannels(context)
        cancelAlarm(context, REQ_BOSS_WARN, ACTION_BOSS_WARNING)
        cancelAlarm(context, REQ_BOSS_OVERDUE, ACTION_BOSS_OVERDUE)
        cancelAlarm(context, REQ_SLOT_START, ACTION_SLOT_START)

        val now = System.currentTimeMillis()
        val todayKey = dateKeyForMs(now)
        val nextUpcoming = tasks
            .filter {
                it.bucket == "TODAY" && !it.isDone && it.dateKey.ifBlank { todayKey } == todayKey &&
                    it.slotStartAtMs > now + 30_000L
            }
            .minByOrNull { it.slotStartAtMs }
        if (nextUpcoming != null) {
            scheduleAt(
                context,
                REQ_SLOT_START,
                nextUpcoming.slotStartAtMs,
                Intent(context, ReminderReceiver::class.java)
                    .setAction(ACTION_SLOT_START)
                    .putExtra(EXTRA_TASK_ID, nextUpcoming.id)
                    .putExtra(EXTRA_TASK_TITLE, nextUpcoming.title)
                    .putExtra(EXTRA_SLOT_START_MS, nextUpcoming.slotStartAtMs)
                    .putExtra(EXTRA_DEADLINE_MS, nextUpcoming.deadlineAtMs)
            )
        }

        val urgent = tasks
            .filter {
                it.bucket == "TODAY" && !it.isDone && it.dateKey.ifBlank { todayKey } == todayKey &&
                    it.deadlineAtMs > 0L
            }
            .minByOrNull { it.deadlineAtMs } ?: return

        val msLeft = urgent.deadlineAtMs - now
        if (msLeft > 12L * 60_000L) {
            scheduleAt(
                context,
                REQ_BOSS_WARN,
                urgent.deadlineAtMs - 10L * 60_000L,
                Intent(context, ReminderReceiver::class.java)
                    .setAction(ACTION_BOSS_WARNING)
                    .putExtra(EXTRA_TASK_ID, urgent.id)
                    .putExtra(EXTRA_TASK_TITLE, urgent.title)
                    .putExtra(EXTRA_DEADLINE_MS, urgent.deadlineAtMs)
            )
        } else if (msLeft > 4L * 60_000L) {
            scheduleAt(
                context,
                REQ_BOSS_WARN,
                urgent.deadlineAtMs - 3L * 60_000L,
                Intent(context, ReminderReceiver::class.java)
                    .setAction(ACTION_BOSS_WARNING)
                    .putExtra(EXTRA_TASK_ID, urgent.id)
                    .putExtra(EXTRA_TASK_TITLE, urgent.title)
                    .putExtra(EXTRA_DEADLINE_MS, urgent.deadlineAtMs)
            )
        }

        val overdueAt = if (msLeft > 0L) urgent.deadlineAtMs else now + 5L * 60_000L
        scheduleAt(
            context,
            REQ_BOSS_OVERDUE,
            overdueAt,
            Intent(context, ReminderReceiver::class.java)
                .setAction(ACTION_BOSS_OVERDUE)
                .putExtra(EXTRA_TASK_ID, urgent.id)
                .putExtra(EXTRA_TASK_TITLE, urgent.title)
                .putExtra(EXTRA_DEADLINE_MS, urgent.deadlineAtMs)
        )
    }

    fun scheduleNextHarassAlarm(context: Context, urgent: TaskItem, delayMinutes: Int = 5) {
        ensureChannels(context)
        val triggerAt = System.currentTimeMillis() + delayMinutes.coerceAtLeast(1) * 60_000L
        scheduleAt(
            context,
            REQ_BOSS_OVERDUE,
            triggerAt,
            Intent(context, ReminderReceiver::class.java)
                .setAction(ACTION_BOSS_OVERDUE)
                .putExtra(EXTRA_TASK_ID, urgent.id)
                .putExtra(EXTRA_TASK_TITLE, urgent.title)
                .putExtra(EXTRA_DEADLINE_MS, urgent.deadlineAtMs)
        )
    }

    fun showBossNotification(
        context: Context,
        taskId: Long,
        headline: String,
        body: String,
        isHarassment: Boolean = false,
        mood: BossMood = if (isHarassment) BossMood.FURIOUS else BossMood.ANNOYED
    ) {
        ensureChannels(context)
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val donePi = PendingIntent.getBroadcast(
            context,
            REQ_ACT_DONE_TASK,
            Intent(context, ReminderReceiver::class.java)
                .setAction(ACTION_COMPLETE_TASK)
                .putExtra(EXTRA_TASK_ID, taskId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val extendPi = PendingIntent.getBroadcast(
            context,
            REQ_ACT_EXTEND_TASK,
            Intent(context, ReminderReceiver::class.java)
                .setAction(ACTION_EXTEND_TASK)
                .putExtra(EXTRA_TASK_ID, taskId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val channel = if (isHarassment) CHANNEL_HARASS else CHANNEL_BOSS
        val doneLabel = if (isHarassment) "✓ Finished!" else "✓ Mark Done"
        val extendLabel = if (isHarassment) "Beg +15m" else "+15m Limit"
        val skipPi = PendingIntent.getBroadcast(
            context,
            REQ_ACT_SKIP_TASK,
            Intent(context, ReminderReceiver::class.java)
                .setAction(ACTION_SKIP_TASK)
                .putExtra(EXTRA_TASK_ID, taskId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val smallIconRes = when (mood) {
            BossMood.FURIOUS -> R.drawable.ic_stat_boss_angry
            BossMood.ANNOYED -> R.drawable.ic_stat_boss_warn
            BossMood.BRIEFING -> R.drawable.ic_stat_focus
            BossMood.WATER -> R.drawable.ic_stat_water
        }
        val largeBadgeRes = when (mood) {
            BossMood.FURIOUS -> R.drawable.notif_boss_furious
            BossMood.ANNOYED -> R.drawable.notif_boss_annoyed
            BossMood.BRIEFING -> R.drawable.notif_boss_briefing
            BossMood.WATER -> R.drawable.notif_water_boss
        }
        val accentColor = when (mood) {
            BossMood.FURIOUS -> 0xFFEF4444.toInt()
            BossMood.ANNOYED -> 0xFFF59E0B.toInt()
            BossMood.BRIEFING -> 0xFF6366F1.toInt()
            BossMood.WATER -> 0xFF0EA5E9.toInt()
        }

        val notif = NotificationCompat.Builder(context, channel)
            .setSmallIcon(smallIconRes)
            .setLargeIcon(loadBadgeBitmap(context, largeBadgeRes))
            .setColor(accentColor)
            .setContentTitle(headline)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(isHarassment)
            .setAutoCancel(!isHarassment)
            .setContentIntent(openApp)
            .addAction(0, doneLabel, donePi)
            .addAction(0, extendLabel, extendPi)
            .addAction(0, "⏭ Re-Slot", skipPi)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_BOSS, notif)
    }

    fun showWaterNotification(context: Context, glassesToday: Int, goal: Int) {
        ensureChannels(context)
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val drankPi = PendingIntent.getBroadcast(
            context,
            REQ_ACT_LOG_WATER,
            Intent(context, ReminderReceiver::class.java).setAction(ACTION_LOG_WATER),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val snoozePi = PendingIntent.getBroadcast(
            context,
            REQ_ACT_SNOOZE_WATER,
            Intent(context, ReminderReceiver::class.java).setAction(ACTION_SNOOZE_WATER),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_HYDRATION)
            .setSmallIcon(R.drawable.ic_stat_water)
            .setLargeIcon(loadBadgeBitmap(context, R.drawable.notif_water_boss))
            .setColor(0xFF0EA5E9.toInt())
            .setContentTitle("DRINK WATER NOW ($glassesToday/$goal today)")
            .setContentText("Put down your phone for 5 seconds and take 2 sips.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(openApp)
            .addAction(0, "I Drank 1 Glass ✓", drankPi)
            .addAction(0, "Snooze 15m", snoozePi)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_WATER, notif)
    }

    fun showFocusNotification(
        context: Context,
        notifId: Int,
        title: String,
        body: String,
        mood: BossMood = BossMood.ANNOYED
    ) {
        ensureChannels(context)
        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val smallIconRes = if (mood == BossMood.ANNOYED) {
            R.drawable.ic_stat_boss_warn
        } else {
            R.drawable.ic_stat_focus
        }
        val largeBadgeRes = if (mood == BossMood.ANNOYED) {
            R.drawable.notif_boss_annoyed
        } else {
            R.drawable.notif_boss_briefing
        }
        val accentColor = if (mood == BossMood.ANNOYED) 0xFFF59E0B.toInt() else 0xFF6366F1.toInt()
        val notif = NotificationCompat.Builder(context, CHANNEL_FOCUS)
            .setSmallIcon(smallIconRes)
            .setLargeIcon(loadBadgeBitmap(context, largeBadgeRes))
            .setColor(accentColor)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(openApp)
            .build()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(notifId, notif)
    }
}
