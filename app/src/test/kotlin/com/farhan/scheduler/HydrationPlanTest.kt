package com.farhan.scheduler

import com.farhan.scheduler.data.BossUrgency
import com.farhan.scheduler.data.Climate
import com.farhan.scheduler.data.SchedulerSettings
import com.farhan.scheduler.data.TaskItem
import com.farhan.scheduler.data.TaskOutcomeEvent
import com.farhan.scheduler.data.TaskOutcomeType
import com.farhan.scheduler.data.WeeklyScheduleParser
import com.farhan.scheduler.data.assignBossTimeSlots
import com.farhan.scheduler.data.computeBossStatus
import com.farhan.scheduler.data.computeDeadlineMs
import com.farhan.scheduler.data.computeHydrationPlan
import com.farhan.scheduler.data.computePeriodReport
import com.farhan.scheduler.data.dateKeyForMs
import com.farhan.scheduler.data.dateKeyOffsetDays
import com.farhan.scheduler.data.defaultTinySteps
import com.farhan.scheduler.data.formatClock
import com.farhan.scheduler.data.isSameDay
import com.farhan.scheduler.data.parseBatchTaskLines
import com.farhan.scheduler.data.pickBossRoast
import com.farhan.scheduler.data.rescheduleMissedTaskIntoAvailableSlot
import com.farhan.scheduler.data.sortTasksByUrgency
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HydrationPlanTest {
    @Test
    fun scienceHydrationPlanCalculatesMlGlassesAndSafeInterval() {
        val plan = computeHydrationPlan(
            SchedulerSettings(
                wakeMinutes = 8 * 60,
                sleepMinutes = 23 * 60,
                weightKg = 75,
                activityMin = 60,
                climate = Climate.HOT
            )
        )
        assertEquals(2400, plan.baseMl)
        assertEquals(700, plan.activityMl)
        assertEquals(650, plan.climateMl)
        assertEquals(3750, plan.totalMl)
        assertEquals(15, plan.glasses)
        assertTrue(plan.intervalMin in 35..75)
    }

    @Test
    fun tinyStepsBreaksTaskIntoThreeStarterMicroSteps() {
        val steps = defaultTinySteps("Pay internet bill")
        assertEquals(3, steps.size)
        assertTrue(steps.all { !it.done })
    }

    @Test
    fun bossUrgencyEscalatesAcrossCriticalAndOverdueDeadlines() {
        val now = 1_700_000_000_000L
        val criticalTask = TaskItem(
            id = 1L,
            title = "Send client quote",
            deadlineAtMs = now + 4L * 60_000L
        )
        val overdueTask = TaskItem(
            id = 2L,
            title = "Pay electric bill",
            deadlineAtMs = now - 5L * 60_000L
        )

        val critStatus = computeBossStatus(criticalTask, now)
        val overStatus = computeBossStatus(overdueTask, now)

        assertEquals(BossUrgency.CRITICAL, critStatus.urgency)
        assertTrue(critStatus.badgeText.startsWith("FINAL"))
        assertEquals(BossUrgency.OVERDUE, overStatus.urgency)
        assertTrue(overStatus.badgeText.startsWith("OVERDUE"))
    }

    @Test
    fun sortTasksByUrgencyPlacesSoonestDeadlineFirstAfterActive() {
        val now = 1_700_000_000_000L
        val late = TaskItem(id = 1L, title = "Later task", bucket = "TODAY", deadlineAtMs = now + 90L * 60_000L)
        val urgent = TaskItem(id = 2L, title = "Urgent task", bucket = "TODAY", deadlineAtMs = now + 15L * 60_000L)
        val dlMs = computeDeadlineMs(30, 23 * 60, now)
        assertEquals(now + 30L * 60_000L, dlMs)

        val sorted = sortTasksByUrgency(listOf(late, urgent))
        assertEquals(2L, sorted.first().id)
    }

    @Test
    fun formatClockFollows12HourAnd24HourPreference() {
        val sample = 1_700_000_000_000L
        val t12 = formatClock(sample, use24Hour = false)
        val t24 = formatClock(sample, use24Hour = true)
        assertTrue(t12.contains("AM", ignoreCase = true) || t12.contains("PM", ignoreCase = true))
        assertTrue(t24.length == 5 && t24[2] == ':')
    }

    @Test
    fun bossSchedulerAssignsNonOverlappingTimeSlotsWithBuffer() {
        val batch = parseBatchTaskLines("Pay bill\nReply client; Walk 15m")
        assertEquals(listOf("Pay bill", "Reply client", "Walk 15m"), batch)

        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 14)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val baseNow = cal.timeInMillis
        val settings = SchedulerSettings(wakeMinutes = 8 * 60, sleepMinutes = 23 * 60)
        val raw = listOf(
            TaskItem(id = 1L, title = "Task A", bucket = "TODAY", estMinutes = 15),
            TaskItem(id = 2L, title = "Task B", bucket = "TODAY", estMinutes = 25),
            TaskItem(id = 3L, title = "Task C", bucket = "TODAY", estMinutes = 15)
        )
        val slotted = assignBossTimeSlots(
            raw,
            settings,
            nowMs = baseNow,
            considerateBreaks = false
        )
        assertTrue(slotted[0].isActive)
        assertEquals(baseNow, slotted[0].slotStartAtMs)
        assertEquals(baseNow + 15 * 60_000L, slotted[0].deadlineAtMs)
        assertEquals(baseNow + 20 * 60_000L, slotted[1].slotStartAtMs)
        assertEquals(baseNow + 45 * 60_000L, slotted[1].deadlineAtMs)
        assertEquals(baseNow + 50 * 60_000L, slotted[2].slotStartAtMs)
        assertEquals(baseNow + 65 * 60_000L, slotted[2].deadlineAtMs)
    }

    @Test
    fun considerateBossAddsHealthyBreaksAndMixesTasksRandomly() {
        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 10)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val baseNow = cal.timeInMillis
        val settings = SchedulerSettings(
            wakeMinutes = 8 * 60,
            sleepMinutes = 23 * 60,
            shiftModeEnabled = false
        )
        val raw = listOf(
            TaskItem(id = 1L, title = "Deep Work A", bucket = "TODAY", estMinutes = 45),
            TaskItem(id = 2L, title = "Deep Work B", bucket = "TODAY", estMinutes = 45),
            TaskItem(id = 3L, title = "Quick Reply", bucket = "TODAY", estMinutes = 10)
        )
        val slotted = assignBossTimeSlots(
            raw,
            settings,
            nowMs = baseNow,
            shuffleOrder = true,
            considerateBreaks = true,
            random = kotlin.random.Random(42)
        )
        // Mixed order places light task first, then heavy
        assertEquals("Quick Reply", slotted[0].title)
        assertTrue(slotted[1].estMinutes == 45)
        // After 45m deep work, boss forces a 14-20m recharge break before the 3rd slot
        assertTrue(slotted[2].breakBeforeMin in 14..20)
        assertTrue(slotted[2].breakReason.contains("Recharge"))
    }

    @Test
    fun newlyAssignedTaskStartsAfterPrepBufferInsteadOfImmediately() {
        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 14)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 30)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val baseNow = cal.timeInMillis
        val settings = SchedulerSettings(
            shiftModeEnabled = true,
            shiftStartMinutes = 8 * 60,
            shiftDurationHours = 8
        )
        val raw = listOf(
            TaskItem(id = 1L, title = "Write report", bucket = "TODAY", estMinutes = 15)
        )
        val slotted = assignBossTimeSlots(
            raw,
            settings,
            nowMs = baseNow,
            considerateBreaks = true
        )
        val delayMs = slotted[0].slotStartAtMs - baseNow
        assertTrue("Expected >= 5m prep buffer, got ${delayMs}ms", delayMs >= 5 * 60_000L)
        assertEquals(slotted[0].slotStartAtMs + 15 * 60_000L, slotted[0].deadlineAtMs)
    }

    @Test
    fun eightHourMorningShiftSchedulesWithinEightToFourWindowAndNextDayAfterHours() {
        val calEvening = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 21)
            set(java.util.Calendar.MINUTE, 10)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val eveningMs = calEvening.timeInMillis
        val settings = SchedulerSettings(
            shiftModeEnabled = true,
            shiftStartMinutes = 8 * 60,
            shiftDurationHours = 8
        )
        val tasks = listOf(
            TaskItem(id = 1L, title = "Morning Standup", bucket = "TODAY", estMinutes = 15),
            TaskItem(id = 2L, title = "Client Proposal", bucket = "TODAY", estMinutes = 45)
        )
        val slotted = assignBossTimeSlots(
            tasks,
            settings,
            nowMs = eveningMs,
            considerateBreaks = true,
            random = kotlin.random.Random(7)
        )

        val slot1Cal = java.util.Calendar.getInstance().apply { timeInMillis = slotted[0].slotStartAtMs }
        val dayDiff = slot1Cal.get(java.util.Calendar.DAY_OF_YEAR) - calEvening.get(java.util.Calendar.DAY_OF_YEAR)
        assertTrue(dayDiff == 1 || dayDiff < 0)
        assertEquals(8, slot1Cal.get(java.util.Calendar.HOUR_OF_DAY))
        assertTrue(slot1Cal.get(java.util.Calendar.MINUTE) in 5..15)
        assertTrue(slotted[1].slotStartAtMs > slotted[0].deadlineAtMs)
        val header = com.farhan.scheduler.data.formatShiftHeader(settings, eveningMs, use24Hour = false)
        assertTrue(header.equals("Tomorrow 8h shift: 8:00 AM – 4:00 PM", ignoreCase = true))
    }

    @Test
    fun harshBossRoastsEscalateAndRotateInsultsAcrossStrikes() {
        val idle1 = pickBossRoast("Pay rent", overdueMin = 0, dueClock = "9:00 PM", strikeCount = 1, useHarsh = true)
        val idle2 = pickBossRoast("Pay rent", overdueMin = 0, dueClock = "9:00 PM", strikeCount = 2, useHarsh = true)
        assertTrue(idle1.headline != idle2.headline)
        assertTrue(idle1.body.contains("Pay rent"))

        val r1 = pickBossRoast("Pay rent", overdueMin = 2, dueClock = "9:00 PM", strikeCount = 1, useHarsh = true)
        val r2 = pickBossRoast("Pay rent", overdueMin = 8, dueClock = "9:00 PM", strikeCount = 2, useHarsh = true)
        val r3 = pickBossRoast("Pay rent", overdueMin = 18, dueClock = "9:00 PM", strikeCount = 3, useHarsh = true)
        assertTrue(r1.body.contains("Pay rent"))
        assertTrue(r2.headline != r1.headline || r2.body != r1.body)
        assertTrue(r3.headline.contains("18m") || r3.headline.contains("Pay rent"))
    }

    @Test
    fun missedMorningSlotMakesBossAngryAndReschedulesIntoNextOpenSlot() {
        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 8)
            set(java.util.Calendar.MINUTE, 35)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val at835Am = cal.timeInMillis
        val slot1Start = at835Am - 35 * 60_000L // 8:00 AM
        val slot1End = at835Am - 5 * 60_000L    // 8:30 AM (missed!)

        val settings = SchedulerSettings(
            shiftModeEnabled = true,
            shiftStartMinutes = 8 * 60,
            shiftDurationHours = 8,
            harshBossMode = true
        )
        val tasks = listOf(
            TaskItem(id = 1L, title = "Morning Audit", bucket = "TODAY", estMinutes = 30, slotStartAtMs = slot1Start, deadlineAtMs = slot1End, isActive = true),
            TaskItem(id = 2L, title = "Reply Client", bucket = "TODAY", estMinutes = 15, slotStartAtMs = slot1End + 10 * 60_000L, deadlineAtMs = slot1End + 25 * 60_000L)
        )

        val res = rescheduleMissedTaskIntoAvailableSlot(
            tasks = tasks,
            missedTaskId = 1L,
            settings = settings,
            strikeCount = 1,
            nowMs = at835Am,
            use24Hour = false,
            random = kotlin.random.Random(11)
        )

        assertTrue(res.roastHeadline.contains("SKIPPED", ignoreCase = true))
        assertEquals(2L, res.nextActiveTask?.id)
        val movedAudit = res.missedTask!!
        assertEquals(1, movedAudit.skippedCount)
        assertTrue(movedAudit.slotStartAtMs > res.nextActiveTask!!.deadlineAtMs)
        assertTrue(isSameDay(movedAudit.slotStartAtMs, at835Am))
        assertTrue(res.roastBody.contains("skipped", ignoreCase = true))

        // Even if skipped at 9:40 PM (after 8h shift), boss keeps it on the same day!
        val calLate = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 21)
            set(java.util.Calendar.MINUTE, 40)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val lateMs = calLate.timeInMillis
        val lateRes = rescheduleMissedTaskIntoAvailableSlot(
            tasks = listOf(TaskItem(id = 9L, title = "Late report", bucket = "TODAY", estMinutes = 30, slotStartAtMs = lateMs - 30 * 60_000L, deadlineAtMs = lateMs, isActive = true)),
            missedTaskId = 9L,
            settings = settings,
            strikeCount = 1,
            nowMs = lateMs,
            use24Hour = false,
            random = kotlin.random.Random(11)
        )
        assertTrue(isSameDay(lateRes.missedTask!!.slotStartAtMs, lateMs))
    }

    @Test
    fun weeklyScheduleParserReadsTextCsvAndIcsFormats() {
        val textInput = """
            Monday:
            - 9:00 AM - 9:45 AM Deep coding sprint
            - Team check-in 15m
            Tuesday: Client demo 2:00 PM (30m)
            Daily: Drink electrolytes 10m
        """.trimIndent()
        val parsedText = WeeklyScheduleParser.parseText(textInput)
        val monItems = parsedText.filter { it.dayOfWeek == java.util.Calendar.MONDAY }
        assertEquals(3, monItems.size)
        assertEquals(45, monItems[0].estMinutes)
        assertEquals(9 * 60, monItems[0].preferredStartMin)
        assertEquals("Deep coding sprint", monItems[0].title)
        assertTrue(parsedText.count { it.title == "Drink electrolytes" } == 7)

        val csvInput = """
            Day,Task,Start,Minutes
            Wednesday,Architecture review,10:30 AM,45
            Friday,Weekly wrap-up,4:00 PM,20
        """.trimIndent()
        val parsedCsv = WeeklyScheduleParser.parseText(csvInput, fileNameHint = "week.csv")
        assertEquals(2, parsedCsv.size)
        assertEquals(java.util.Calendar.WEDNESDAY, parsedCsv[0].dayOfWeek)
        assertEquals(10 * 60 + 30, parsedCsv[0].preferredStartMin)
        assertEquals(45, parsedCsv[0].estMinutes)

        val icsInput = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            SUMMARY:Morning Sync
            DTSTART:20261214T093000
            DTEND:20261214T100000
            RRULE:FREQ=WEEKLY;BYDAY=MO,TH
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val parsedIcs = WeeklyScheduleParser.parseText(icsInput, fileNameHint = "cal.ics")
        assertEquals(2, parsedIcs.size)
        assertEquals(30, parsedIcs[0].estMinutes)
        assertEquals(9 * 60 + 30, parsedIcs[0].preferredStartMin)
    }

    @Test
    fun smartPdfRoadmapParserExtracts48DaysTimetableAndBossRules() {
        val sampleFile = java.io.File("src/main/assets/python_ai_8week_plan.txt")
        val raw = if (sampleFile.exists()) sampleFile.readText() else java.io.File("app/src/main/assets/python_ai_8week_plan.txt").readText()
        val doc = WeeklyScheduleParser.parseDocument(raw, "prep_schedule.pdf")
        val roadmap = doc.roadmap!!
        assertEquals(48, roadmap.days.size)
        assertTrue(roadmap.globalRules.isNotEmpty())

        val day1 = roadmap.days.first()
        assertEquals(1, day1.dayNumber)
        assertEquals(1, day1.weekNumber)
        assertEquals(6, day1.blocks.size)
        assertEquals(9 * 60, day1.blocks[0].preferredStartMin)
        assertEquals(9 * 60 + 15, day1.blocks[1].preferredStartMin)
        assertEquals(120, day1.blocks[1].estMinutes)
        assertEquals(11 * 60 + 30, day1.blocks[2].preferredStartMin)
        assertEquals(105, day1.blocks[2].estMinutes)
        assertEquals(14 * 60 + 15, day1.blocks[3].preferredStartMin)
        assertEquals(135, day1.blocks[3].estMinutes)
        assertEquals(16 * 60 + 45, day1.blocks[4].preferredStartMin)
        assertEquals(17 * 60 + 45, day1.blocks[5].preferredStartMin)
        assertTrue(day1.dontRule.contains("theme", ignoreCase = true))

        val day11 = roadmap.days.first { it.dayNumber == 11 }
        assertTrue(day11.blocks.any { it.title.contains("CSV into Postgres", ignoreCase = true) })

        val day48 = roadmap.days.last()
        assertEquals(48, day48.dayNumber)
        assertTrue(day48.isHalfDay)
        assertEquals(3, day48.blocks.size)

        val roast = pickBossRoast(
            taskTitle = "DSA block",
            overdueMin = 10,
            dueClock = "1:15 PM",
            strikeCount = 3,
            useHarsh = true,
            activeDontRule = day1.dontRule,
            globalRules = roadmap.globalRules
        )
        assertTrue(roast.body.contains("Rule check", ignoreCase = true))
    }

    @Test
    fun weeklyAndMonthlyReportsTrackCompletedFailedAndMostLeastMissedTasks() {
        val now = 1_765_000_000_000L
        val dayMs = 24L * 3_600_000L
        val events = listOf(
            // Within 7 days: DSA failed 3x, completed 1x; Build failed 1x, completed 2x; Daily Log completed 3x (0 failed)
            TaskOutcomeEvent(1L, "DSA block", TaskOutcomeType.FAILED, now - 1 * dayMs),
            TaskOutcomeEvent(2L, "DSA block", TaskOutcomeType.FAILED, now - 2 * dayMs),
            TaskOutcomeEvent(3L, "DSA block", TaskOutcomeType.FAILED, now - 3 * dayMs),
            TaskOutcomeEvent(4L, "DSA block", TaskOutcomeType.COMPLETED_ON_TIME, now - 3 * dayMs),
            TaskOutcomeEvent(5L, "Build block", TaskOutcomeType.FAILED, now - 2 * dayMs),
            TaskOutcomeEvent(6L, "Build block", TaskOutcomeType.COMPLETED_ON_TIME, now - 2 * dayMs),
            TaskOutcomeEvent(7L, "Build block", TaskOutcomeType.COMPLETED_LATE, now - 1 * dayMs),
            TaskOutcomeEvent(8L, "Daily log", TaskOutcomeType.COMPLETED_ON_TIME, now - 1 * dayMs),
            TaskOutcomeEvent(9L, "Daily log", TaskOutcomeType.COMPLETED_ON_TIME, now - 2 * dayMs),
            TaskOutcomeEvent(10L, "Daily log", TaskOutcomeType.COMPLETED_ON_TIME, now - 4 * dayMs),
            // Older than 7 days, inside 30 days: Learn block failed 5x!
            TaskOutcomeEvent(11L, "Learn block", TaskOutcomeType.FAILED, now - 12 * dayMs),
            TaskOutcomeEvent(12L, "Learn block", TaskOutcomeType.FAILED, now - 13 * dayMs),
            TaskOutcomeEvent(13L, "Learn block", TaskOutcomeType.FAILED, now - 14 * dayMs),
            TaskOutcomeEvent(14L, "Learn block", TaskOutcomeType.FAILED, now - 15 * dayMs),
            TaskOutcomeEvent(15L, "Learn block", TaskOutcomeType.FAILED, now - 16 * dayMs),
            // Older than 30 days (excluded from Monthly too)
            TaskOutcomeEvent(16L, "Old task", TaskOutcomeType.FAILED, now - 40 * dayMs)
        )

        val weekly = computePeriodReport(events, daysWindow = 7, nowMs = now)
        assertEquals(6, weekly.completedCount)
        assertEquals(4, weekly.failedCount)
        assertEquals(5, weekly.onTimeCount)
        assertEquals(1, weekly.lateCount)
        assertEquals(7, weekly.chartBuckets.size)
        assertEquals(28, weekly.heatmapDays.size)
        assertEquals("DSA block", weekly.mostMissed?.taskTitle)
        assertEquals(3, weekly.mostMissed?.failedCount)
        assertEquals("Daily log", weekly.leastMissed?.taskTitle)
        assertEquals(0, weekly.leastMissed?.failedCount)

        val monthly = computePeriodReport(events, daysWindow = 30, nowMs = now)
        assertEquals(6, monthly.completedCount)
        assertEquals(9, monthly.failedCount)
        assertEquals(5, monthly.chartBuckets.size)
        assertEquals("Learn block", monthly.mostMissed?.taskTitle)
        assertEquals(5, monthly.mostMissed?.failedCount)
        assertEquals("Daily log", monthly.leastMissed?.taskTitle)
        assertEquals(0, monthly.leastMissed?.failedCount)
    }

    @Test
    fun dayWiseSchedulingPreservesOtherDaysAndMarksFutureInactive() {
        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 10)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val baseNow = cal.timeInMillis
        val todayKey = dateKeyForMs(baseNow)
        val tomorrowKey = dateKeyOffsetDays(1, baseNow)

        val settings = SchedulerSettings(
            shiftModeEnabled = true,
            shiftStartMinutes = 9 * 60,
            shiftDurationHours = 8
        )

        // Schedule 1 task for Today
        val initialToday = listOf(
            TaskItem(id = 101L, title = "Today audit", bucket = "TODAY", dateKey = todayKey, estMinutes = 30)
        )
        val scheduledToday = assignBossTimeSlots(
            tasks = initialToday,
            settings = settings,
            nowMs = baseNow,
            targetDateKey = todayKey,
            random = kotlin.random.Random(3)
        )
        assertEquals(1, scheduledToday.size)
        assertEquals(todayKey, scheduledToday[0].dateKey)
        assertTrue(scheduledToday[0].isActive)

        // Add and schedule a task specifically for Tomorrow: Today's task must remain intact
        val combined = scheduledToday + listOf(
            TaskItem(id = 102L, title = "Tomorrow architecture", bucket = "TODAY", dateKey = tomorrowKey, estMinutes = 45)
        )
        val afterTomorrowAdded = assignBossTimeSlots(
            tasks = combined,
            settings = settings,
            nowMs = baseNow,
            targetDateKey = tomorrowKey,
            random = kotlin.random.Random(5)
        )
        val preservedToday = afterTomorrowAdded.first { it.id == 101L }
        val scheduledTomorrow = afterTomorrowAdded.first { it.id == 102L }

        assertEquals(todayKey, preservedToday.dateKey)
        assertEquals(scheduledToday[0].slotStartAtMs, preservedToday.slotStartAtMs)
        assertTrue(preservedToday.isActive)

        assertEquals(tomorrowKey, scheduledTomorrow.dateKey)
        assertEquals(tomorrowKey, dateKeyForMs(scheduledTomorrow.slotStartAtMs))
        assertFalse("Future day task should not steal active Today focus", scheduledTomorrow.isActive)
    }
}
