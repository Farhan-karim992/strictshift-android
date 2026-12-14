package com.farhan.scheduler.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.farhan.scheduler.data.SchedulerStore

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val snap = SchedulerStore(context).load()
            ReminderScheduler.scheduleWaterReminder(context, snap.settings.waterIntervalMin)
            ReminderScheduler.scheduleBossDeadlineAlarms(context, snap.tasks)
            val openTask = snap.tasks.firstOrNull { it.bucket == "TODAY" && !it.isDone }
            if (openTask != null) {
                ReminderScheduler.scheduleMissedTaskNudge(context, openTask.title, 5)
            }
        }
    }
}
