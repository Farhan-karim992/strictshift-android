package com.farhan.scheduler.data

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.util.Calendar
import java.util.zip.ZipInputStream
import kotlin.math.abs

data class ParsedScheduleDocument(
    val roadmap: RoadmapPlan?,
    val weeklyItems: List<WeeklyScheduleItem>
)

private data class TimetableSlot(
    val startMin: Int,
    val estMinutes: Int,
    val label: String,
    val defaultDescription: String
)

object WeeklyScheduleParser {

    fun parseDocumentFromUri(
        context: Context,
        uri: Uri,
        displayName: String? = null
    ): Result<ParsedScheduleDocument> {
        return runCatching {
            val mime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
            val name = (displayName ?: uri.lastPathSegment.orEmpty()).lowercase()

            val rawText = context.contentResolver.openInputStream(uri)?.use { stream ->
                when {
                    name.endsWith(".pdf") || mime.contains("pdf") -> extractPdfText(context, stream)
                    name.endsWith(".docx") || mime.contains("wordprocessingml") -> extractDocxText(stream)
                    else -> {
                        val bytes = stream.readBytes()
                        if (looksBinaryBytes(bytes)) {
                            error("That file looks binary. Pick a .pdf, .txt, .csv, .ics, or .docx schedule file.")
                        }
                        bytes.toString(Charsets.UTF_8)
                    }
                }
            } ?: error("Could not read the selected file.")

            val doc = parseDocument(rawText, fileNameHint = name)
            if (doc.roadmap == null && doc.weeklyItems.isEmpty()) {
                error("No schedule blocks found in file. Include time slots or Day 1..Day N entries.")
            }
            doc
        }
    }

    private fun looksBinaryBytes(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        if (bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) return true
        val sampleLen = minOf(bytes.size, 2048)
        var weird = 0
        for (i in 0 until sampleLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0 || (b < 32 && b != 9 && b != 10 && b != 13)) weird++
        }
        return weird * 10 > sampleLen
    }

    fun parseFromUri(context: Context, uri: Uri, displayName: String? = null): Result<List<WeeklyScheduleItem>> {
        return parseDocumentFromUri(context, uri, displayName).map { it.weeklyItems }
    }

    fun parseBuiltinPythonAiPlan(context: Context): Result<ParsedScheduleDocument> {
        return runCatching {
            val rawText = context.assets.open("python_ai_8week_plan.txt")
                .bufferedReader(Charsets.UTF_8)
                .readText()
            parseDocument(rawText, fileNameHint = "python_ai_8week_plan.txt")
        }
    }

    private fun extractPdfText(context: Context, stream: InputStream): String {
        PDFBoxResourceLoader.init(context.applicationContext)
        return PDDocument.load(stream).use { doc ->
            PDFTextStripper().apply { sortByPosition = true }.getText(doc)
        }
    }

    private fun extractDocxText(stream: InputStream): String {
        ZipInputStream(stream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    val xml = zis.bufferedReader(Charsets.UTF_8).readText()
                    return xml
                        .replace(Regex("</w:p>"), "\n")
                        .replace(Regex("</w:tr>"), "\n")
                        .replace(Regex("<w:tab[^>]*/>"), " ")
                        .replace(Regex("<[^>]+>"), "")
                        .replace("&amp;", "&")
                        .replace("&lt;", "<")
                        .replace("&gt;", ">")
                }
                entry = zis.nextEntry
            }
        }
        error("Invalid .docx document (missing word/document.xml).")
    }

    fun parseDocument(
        rawInput: String,
        fileNameHint: String = "",
        baseId: Long = System.currentTimeMillis()
    ): ParsedScheduleDocument {
        val text = rawInput.trim()
        if (text.isEmpty()) return ParsedScheduleDocument(null, emptyList())

        val roadmap = if (!fileNameHint.endsWith(".ics") &&
            !fileNameHint.endsWith(".csv") &&
            !fileNameHint.endsWith(".json") &&
            looksLikeRoadmap(text)
        ) {
            parseRoadmapPlan(text, baseId)
        } else {
            null
        }

        val weekly = if (roadmap != null) {
            roadmapToFirstWeekItems(roadmap, baseId)
        } else {
            parseText(text, fileNameHint, baseId)
        }
        return ParsedScheduleDocument(roadmap, weekly)
    }

    fun parseText(
        rawInput: String,
        fileNameHint: String = "",
        baseId: Long = System.currentTimeMillis()
    ): List<WeeklyScheduleItem> {
        val text = rawInput.trim()
        if (text.isEmpty()) return emptyList()

        if (!fileNameHint.endsWith(".ics") &&
            !fileNameHint.endsWith(".csv") &&
            !fileNameHint.endsWith(".json") &&
            looksLikeRoadmap(text)
        ) {
            parseRoadmapPlan(text, baseId)?.let { roadmap ->
                return roadmapToFirstWeekItems(roadmap, baseId)
            }
        }

        return when {
            fileNameHint.endsWith(".ics") || text.contains("BEGIN:VEVENT") -> parseIcs(text, baseId)
            fileNameHint.endsWith(".json") || text.startsWith("[") || text.startsWith("{") -> parseJson(text, baseId)
            looksLikeCsv(text, fileNameHint) -> parseCsv(text, baseId)
            else -> parsePlainText(text, baseId)
        }
    }

    private fun looksLikeRoadmap(text: String): Boolean {
        val dayMatches = Regex("(?m)^\\s*(?:[•*-]\\s*)?Day\\s+\\d+\\b", RegexOption.IGNORE_CASE)
            .findAll(text)
            .take(3)
            .count()
        return dayMatches >= 2
    }

    private fun normalizePdfLines(text: String): List<String> {
        return text
            .replace("\u00AD", "")
            .replace("\uFFFD", "-")
            .lines()
            .map { it.trim() }
            .filter { line ->
                line.isNotEmpty() && !line.matches(Regex("^\\d+\\s*/\\s*\\d+$"))
            }
    }

    private fun parseRoadmapPlan(rawText: String, baseId: Long): RoadmapPlan? {
        val lines = normalizePdfLines(rawText)
        if (lines.isEmpty()) return null

        val firstStructureIdx = lines.indexOfFirst {
            it.startsWith("Fixed daily", ignoreCase = true) ||
                it.startsWith("How the ", ignoreCase = true) ||
                it.startsWith("Rules for", ignoreCase = true) ||
                it.matches(Regex("^WEEK\\s+\\d+.*", RegexOption.IGNORE_CASE)) ||
                it.matches(Regex("^Day\\s+\\d+.*", RegexOption.IGNORE_CASE))
        }.let { if (it > 0) it else minOf(2, lines.size) }

        val planTitle = lines.take(firstStructureIdx)
            .filter { !it.startsWith("Prepared ", ignoreCase = true) && !it.startsWith("Based on ", ignoreCase = true) }
            .joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { "Imported Prep Roadmap" }
            .take(72)

        val globalRules = extractGlobalRules(lines)
        val timetable = extractFixedTimetable(lines)

        val dayHeaderRx = Regex("^(?:[•*-]\\s*)?Day\\s+(\\d+)\\s*(?:\\(([^)]+)\\))?\\s*[:\\-–]\\s*(.+)$", RegexOption.IGNORE_CASE)
        val weekHeaderRx = Regex("^WEEK\\s+(\\d+)\\s*[:\\-–]\\s*(.+)$", RegexOption.IGNORE_CASE)

        val rawDayBlocks = mutableListOf<Triple<Int, Pair<Int, String>, MutableList<String>>>()
        var currentWeek = 1
        val weekFlexMap = mutableMapOf<Int, String>()
        var activeDayLines: MutableList<String>? = null

        for (line in lines) {
            val clean = line.removePrefix("•").removePrefix("-").removePrefix("*").trim()
            if (clean.isEmpty()) continue

            val wm = weekHeaderRx.find(clean)
            if (wm != null) {
                currentWeek = wm.groupValues[1].toIntOrNull() ?: currentWeek
                activeDayLines = null
                continue
            }

            if (clean.startsWith("Flex block this week", ignoreCase = true)) {
                weekFlexMap[currentWeek] = clean.substringAfter(':').trim()
                activeDayLines = null
                continue
            }

            if (clean.startsWith("After Day ", ignoreCase = true) ||
                clean.startsWith("Weekly self-check", ignoreCase = true)
            ) {
                activeDayLines = null
                continue
            }

            val dm = dayHeaderRx.find(clean)
            if (dm != null) {
                val dayNum = dm.groupValues[1].toIntOrNull() ?: continue
                val meta = dm.groupValues[2]
                val topic = dm.groupValues[3].trim()
                val headerLabel = if (meta.isNotBlank()) "Day $dayNum ($meta): $topic" else "Day $dayNum: $topic"
                val collected = mutableListOf<String>()
                rawDayBlocks.add(Triple(dayNum, currentWeek to headerLabel, collected))
                activeDayLines = collected
                continue
            }

            if (clean.equals("Sunday: full rest.", ignoreCase = true) ||
                clean.startsWith("Sunday:", ignoreCase = true)
            ) {
                activeDayLines = null
                continue
            }

            if (activeDayLines != null) {
                val isNewBullet = line.startsWith("•") ||
                    line.startsWith("-") ||
                    line.startsWith("*") ||
                    clean.matches(Regex("^(Learn|DSA|Build|Flex|Check|Don't)\\s*:.*", RegexOption.IGNORE_CASE))
                if (isNewBullet || activeDayLines.isEmpty()) {
                    activeDayLines.add(clean)
                } else {
                    val lastIdx = activeDayLines.lastIndex
                    activeDayLines[lastIdx] = "${activeDayLines[lastIdx]} $clean"
                }
            }
        }

        if (rawDayBlocks.isEmpty()) return null

        var seq = 0L
        val parsedDays = rawDayBlocks.map { (dayNum, weekAndHeader, dayLines) ->
            val (weekNum, headerLabel) = weekAndHeader
            val detectedDays = matchDaysInToken(headerLabel)
            val dow = detectedDays.firstOrNull() ?: weekdayForPlanDay(dayNum)
            val isHalfDay = dow == Calendar.SATURDAY || headerLabel.contains("half-day", ignoreCase = true)

            var learnText = ""
            var dsaText = ""
            var buildText = ""
            var flexText = ""
            var dontText = ""
            val looseLines = mutableListOf<String>()

            for (entry in dayLines) {
                when {
                    entry.startsWith("Learn:", ignoreCase = true) -> learnText = entry.substringAfter(':').trim()
                    entry.startsWith("DSA:", ignoreCase = true) -> dsaText = entry.substringAfter(':').trim()
                    entry.startsWith("Build:", ignoreCase = true) -> buildText = entry.substringAfter(':').trim()
                    entry.startsWith("Flex:", ignoreCase = true) -> flexText = entry.substringAfter(':').trim()
                    entry.startsWith("Check:", ignoreCase = true) -> learnText = entry.substringAfter(':').trim()
                    entry.startsWith("Don't:", ignoreCase = true) -> dontText = entry.substringAfter(':').trim()
                    else -> looseLines.add(entry)
                }
            }

            val dayFlex = flexText.ifBlank {
                weekFlexMap[weekNum].orEmpty().ifBlank { defaultFlexForWeek(weekNum) }
            }

            val blocks = if (isHalfDay) {
                buildSaturdayHalfDayBlocks(
                    dayNum = dayNum,
                    headerLabel = headerLabel,
                    looseText = (looseLines + listOfNotNull(learnText.takeIf { it.isNotBlank() })).joinToString(" "),
                    nextId = { baseId + seq++ }
                )
            } else {
                buildWeekdayRoadmapBlocks(
                    timetable = timetable,
                    headerLabel = headerLabel,
                    learnText = learnText.ifBlank { looseLines.firstOrNull().orEmpty() },
                    dsaText = dsaText,
                    buildText = buildText,
                    flexText = dayFlex,
                    nextId = { baseId + seq++ }
                )
            }

            RoadmapDay(
                dayNumber = dayNum,
                weekNumber = weekNum,
                title = headerLabel,
                dayOfWeek = dow,
                isHalfDay = isHalfDay,
                dontRule = dontText,
                blocks = blocks
            )
        }

        return RoadmapPlan(
            title = planTitle,
            currentDayNumber = 1,
            globalRules = globalRules,
            days = parsedDays
        )
    }

    private fun extractGlobalRules(lines: List<String>): List<String> {
        val rules = mutableListOf<String>()
        var inRulesSection = false
        for (line in lines) {
            val clean = line.removePrefix("•").removePrefix("-").removePrefix("*").trim()
            if (clean.matches(Regex("^WEEK\\s+1\\b.*", RegexOption.IGNORE_CASE))) break
            if (clean.startsWith("Rules for every day", ignoreCase = true)) {
                inRulesSection = true
                continue
            }
            if (!inRulesSection) continue
            if (clean.equals("Do:", true) || clean.equals("Don't:", true)) continue
            if (line.startsWith("•") || line.startsWith("-") || clean.startsWith("Don't", true) ||
                clean.startsWith("Commit ", true) || clean.startsWith("Solve ", true) ||
                clean.startsWith("Use ", true) || clean.startsWith("Write ", true)
            ) {
                val cleanedRule = clean.replace(Regex("\\s+"), " ").take(95)
                if (cleanedRule.length >= 12) rules.add(cleanedRule)
            } else if (rules.isNotEmpty()) {
                val last = rules.lastIndex
                rules[last] = "${rules[last]} $clean".take(110)
            }
        }
        return rules.distinct().take(8)
    }

    private fun extractFixedTimetable(lines: List<String>): List<TimetableSlot> {
        val found = mutableListOf<TimetableSlot>()
        var inTimetable = false
        var prevStartMin = 6 * 60
        val lineRx = Regex(
            "^(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?\\s*(?:to|-|–|—)\\s*(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?\\s*[:\\-–]\\s*(.+)$",
            RegexOption.IGNORE_CASE
        )

        for (raw in lines) {
            val clean = raw.removePrefix("•").removePrefix("-").removePrefix("*").trim()
            if (clean.startsWith("Fixed daily timetable", ignoreCase = true)) {
                inTimetable = true
                continue
            }
            if (inTimetable && (clean.startsWith("Saturday", true) || clean.startsWith("Rules for", true) || clean.startsWith("WEEK ", true))) {
                break
            }
            if (!inTimetable) continue

            val m = lineRx.find(clean) ?: continue
            val sH = m.groupValues[1].toInt()
            val sM = m.groupValues[2].toIntOrNull() ?: 0
            val sAp = m.groupValues[3]
            val eH = m.groupValues[4].toInt()
            val eM = m.groupValues[5].toIntOrNull() ?: 0
            val eAp = m.groupValues[6]
            val desc = m.groupValues[7].trim()

            var startMin = if (sAp.isNotBlank()) {
                toMinutesOfDay(sH, sM, sAp)
            } else {
                var cand = sH.coerceIn(0, 23) * 60 + sM.coerceIn(0, 59)
                if (cand < prevStartMin && sH in 1..11) cand += 12 * 60
                cand
            }
            var endMin = if (eAp.isNotBlank()) {
                toMinutesOfDay(eH, eM, eAp)
            } else {
                var cand = eH.coerceIn(0, 23) * 60 + eM.coerceIn(0, 59)
                if (cand <= startMin && eH in 1..12) cand += 12 * 60
                cand
            }
            prevStartMin = startMin

            val low = desc.lowercase()
            if (low.startsWith("break") || low.startsWith("lunch")) continue

            val dur = (endMin - startMin).coerceIn(5, 180)
            val label = desc.substringBefore(':').substringBefore('(').trim()
            found.add(TimetableSlot(startMin, dur, label, desc))
        }

        if (found.isNotEmpty()) return found

        return listOf(
            TimetableSlot(9 * 60, 15, "Plan the day", "Plan today's 3 goals & read yesterday's log"),
            TimetableSlot(9 * 60 + 15, 120, "Learn block", "Deep study block"),
            TimetableSlot(11 * 60 + 30, 105, "DSA block", "Solve 3–4 Python DSA problems + review"),
            TimetableSlot(14 * 60 + 15, 135, "Build block", "Hands-on project coding & GitHub commit"),
            TimetableSlot(16 * 60 + 45, 60, "Flex block", "SQL / applications / mock interviews"),
            TimetableSlot(17 * 60 + 45, 15, "Daily log", "Write daily log (done, pending, tomorrow's top 3)")
        )
    }

    private fun buildWeekdayRoadmapBlocks(
        timetable: List<TimetableSlot>,
        headerLabel: String,
        learnText: String,
        dsaText: String,
        buildText: String,
        flexText: String,
        nextId: () -> Long
    ): List<RoadmapBlock> {
        val dayTopic = headerLabel.substringAfter(':').trim()
        return timetable.map { slot ->
            val low = slot.label.lowercase()
            val (title, steps) = when {
                low.contains("plan") -> {
                    "Morning Plan ($dayTopic)" to listOf(
                        "Read yesterday's log & pending notes",
                        "Write today's 3 non-negotiable goals",
                        "Put phone away & open Learn workspace"
                    )
                }
                low.contains("learn") -> {
                    val body = learnText.ifBlank { dayTopic }
                    "Learn: $body" to splitIntoSteps(body, listOf("Take concise notes in your own words", "Code examples by hand (don't just watch)"))
                }
                low.contains("dsa") -> {
                    val body = dsaText.ifBlank { "Solve 3-4 Python DSA problems" }
                    "DSA: $body" to listOf(
                        "Try each problem solo for 20-25m before hints",
                        "Target: ${body.take(55)}",
                        "Write down mistakes & time/space complexity"
                    )
                }
                low.contains("build") -> {
                    val body = buildText.ifBlank { "Hands-on project work for $dayTopic" }
                    "Build: $body" to splitIntoSteps(body, listOf("Verify everything runs cleanly", "Commit progress to GitHub before stopping"))
                }
                low.contains("flex") -> {
                    val body = flexText.ifBlank { slot.defaultDescription }
                    "Flex: $body" to splitIntoSteps(body, listOf("Track progress in log / sheet"))
                }
                low.contains("log") -> {
                    "Write Daily Log & Check GitHub Commit" to listOf(
                        "Verify today's code is committed to GitHub",
                        "Write done + pending items in daily log",
                        "Pick tomorrow's top 3 tasks before closing"
                    )
                }
                else -> {
                    "${slot.label}: $dayTopic" to listOf("Complete ${slot.label} within the slot", "Stay off social media")
                }
            }
            RoadmapBlock(
                id = nextId(),
                title = title.take(140),
                estMinutes = slot.estMinutes,
                preferredStartMin = slot.startMin,
                tinySteps = steps
            )
        }
    }

    private fun buildSaturdayHalfDayBlocks(
        dayNum: Int,
        headerLabel: String,
        looseText: String,
        nextId: () -> Long
    ): List<RoadmapBlock> {
        val sentences = looseText
            .split(Regex("(?<=[.!?])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("Count ", true) && !it.startsWith("Target:", true) }
        val targetNote = Regex("Target:\\s*[^.]+", RegexOption.IGNORE_CASE).find(looseText)?.value.orEmpty()

        val firstTitle = sentences.getOrNull(0)?.let { "Saturday Drill: $it" }
            ?: "Redo every missed DSA problem this week"
        val secondTitle = sentences.getOrNull(1)?.let { "Weekly Review: $it" }
            ?: "Weekly review notes & GitHub audit ($targetNote)".trim()
        val thirdTitle = if (sentences.size >= 3) {
            "Catch-Up / Challenge: ${sentences.drop(2).joinToString(" ")}"
        } else {
            "Half-Day Catch-Up / Unstop Challenge ${if (targetNote.isNotBlank()) "($targetNote)" else "(Day $dayNum)"}".trim()
        }

        return listOf(
            RoadmapBlock(
                id = nextId(),
                title = firstTitle.take(130),
                estMinutes = 60,
                preferredStartMin = 9 * 60,
                tinySteps = listOf("Re-solve missed problems without looking at solutions", "Mark weak patterns")
            ),
            RoadmapBlock(
                id = nextId(),
                title = secondTitle.take(130),
                estMinutes = 60,
                preferredStartMin = 10 * 60 + 10,
                tinySteps = listOf("Explain this week's topic without notes", "Check 5-day GitHub commit streak")
            ),
            RoadmapBlock(
                id = nextId(),
                title = thirdTitle.take(130),
                estMinutes = 90,
                preferredStartMin = 11 * 60 + 25,
                tinySteps = listOf("Finish backlog / Unstop challenge", "Rest after 4h — Sunday is full rest")
            )
        )
    }

    private fun splitIntoSteps(text: String, tailSteps: List<String>): List<String> {
        val chunks = text
            .split(Regex("[.;]\\s+"))
            .map { it.trim().trimEnd('.') }
            .filter { it.length >= 4 }
            .take(2)
        val combined = chunks + tailSteps
        return combined.distinct().take(4)
    }

    private fun weekdayForPlanDay(dayNumber: Int): Int {
        return when ((dayNumber - 1).coerceAtLeast(0) % 6) {
            0 -> Calendar.MONDAY
            1 -> Calendar.TUESDAY
            2 -> Calendar.WEDNESDAY
            3 -> Calendar.THURSDAY
            4 -> Calendar.FRIDAY
            else -> Calendar.SATURDAY
        }
    }

    private fun defaultFlexForWeek(weekNum: Int): String = when {
        weekNum <= 3 -> "SQL drills & weekly revision (1 h)"
        weekNum <= 5 -> "Send 5-8 targeted job applications & outreach"
        else -> "Job applications + mock interview practice"
    }

    private fun roadmapToFirstWeekItems(roadmap: RoadmapPlan, baseId: Long): List<WeeklyScheduleItem> {
        val weekDays = roadmap.days.take(6)
        var seq = 0L
        return weekDays.flatMap { day ->
            day.blocks.map { blk ->
                WeeklyScheduleItem(
                    id = baseId + seq++,
                    dayOfWeek = day.dayOfWeek,
                    title = blk.title,
                    estMinutes = blk.estMinutes,
                    preferredStartMin = blk.preferredStartMin
                )
            }
        }
    }

    private fun looksLikeCsv(text: String, hint: String): Boolean {
        if (hint.endsWith(".csv") || hint.endsWith(".tsv")) return true
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size < 2) return false
        val first = lines.first().lowercase()
        return first.contains(",") && (first.contains("day") || first.contains("task") || first.contains("title"))
    }

    private fun parseCsv(text: String, baseId: Long): List<WeeklyScheduleItem> {
        val out = mutableListOf<WeeklyScheduleItem>()
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return out

        val sep = if (lines.first().contains('\t')) '\t' else ','
        val headerCols = lines.first().split(sep).map { it.trim().lowercase().removeSurrounding("\"") }
        val hasHeader = headerCols.any { it.contains("day") || it.contains("task") || it.contains("title") }
        val dayIdx = headerCols.indexOfFirst { it.contains("day") }.takeIf { it >= 0 } ?: 0
        val titleIdx = headerCols.indexOfFirst { it.contains("task") || it.contains("title") || it.contains("work") }
            .takeIf { it >= 0 } ?: 1
        val startIdx = headerCols.indexOfFirst { it.contains("start") || it.contains("time") }
        val durIdx = headerCols.indexOfFirst { it.contains("min") || it.contains("dur") || it.contains("length") }

        var seq = 0L
        val startRow = if (hasHeader) 1 else 0
        for (i in startRow until lines.size) {
            val cols = lines[i].split(sep).map { it.trim().removeSurrounding("\"") }
            if (cols.size < 2) continue
            val days = matchDaysInToken(cols.getOrElse(dayIdx) { "" })
            val targetDays = if (days.isNotEmpty()) days else listOf(Calendar.MONDAY)
            val rawTitle = cols.getOrElse(titleIdx) { "" }.trim()
            if (rawTitle.isEmpty()) continue

            val timeCol = if (startIdx in cols.indices) cols[startIdx] else ""
            val durCol = if (durIdx in cols.indices) cols[durIdx] else ""
            val (startMin, rangeDur) = extractTimeRange("$timeCol $rawTitle")
            val explicitDur = parseDurationMinutes(durCol)
                ?: durCol.trim().toIntOrNull()?.takeIf { it > 0 }?.coerceIn(5, 180)
                ?: parseDurationMinutes(rawTitle)
            val estMin = (explicitDur ?: rangeDur ?: 25).coerceIn(5, 180)
            val cleanTitle = cleanTaskTitle(rawTitle)
            if (cleanTitle.isEmpty()) continue

            for (d in targetDays) {
                out.add(WeeklyScheduleItem(baseId + seq++, d, cleanTitle, estMin, startMin))
            }
        }
        return out
    }

    private fun parseJson(text: String, baseId: Long): List<WeeklyScheduleItem> {
        val out = mutableListOf<WeeklyScheduleItem>()
        var seq = 0L
        val arr = if (text.startsWith("[")) {
            JSONArray(text)
        } else {
            val obj = JSONObject(text)
            obj.optJSONArray("tasks") ?: obj.optJSONArray("schedule") ?: run {
                // Support { "Monday": ["Task A", ...], "Tuesday": ... }
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val days = matchDaysInToken(key)
                    val list = obj.optJSONArray(key) ?: continue
                    for (j in 0 until list.length()) {
                        val raw = list.optString(j, "").trim()
                        if (raw.isEmpty()) continue
                        val (startMin, rangeDur) = extractTimeRange(raw)
                        val dur = (parseDurationMinutes(raw) ?: rangeDur ?: 25).coerceIn(5, 180)
                        val clean = cleanTaskTitle(raw)
                        if (clean.isNotEmpty()) {
                            for (d in days.ifEmpty { listOf(Calendar.MONDAY) }) {
                                out.add(WeeklyScheduleItem(baseId + seq++, d, clean, dur, startMin))
                            }
                        }
                    }
                }
                return out
            }
        }

        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val rawTitle = (item.optString("title").ifBlank { item.optString("task") }).trim()
            if (rawTitle.isEmpty()) continue
            val days = matchDaysInToken(item.optString("day", ""))
            val (startMin, rangeDur) = extractTimeRange(item.optString("time", "") + " " + rawTitle)
            val dur = (item.optInt("minutes", 0).takeIf { it > 0 }
                ?: item.optInt("estMinutes", 0).takeIf { it > 0 }
                ?: parseDurationMinutes(rawTitle)
                ?: rangeDur
                ?: 25).coerceIn(5, 180)
            val clean = cleanTaskTitle(rawTitle)
            if (clean.isNotEmpty()) {
                for (d in days.ifEmpty { listOf(Calendar.MONDAY) }) {
                    out.add(WeeklyScheduleItem(baseId + seq++, d, clean, dur, startMin))
                }
            }
        }
        return out
    }

    private fun parseIcs(text: String, baseId: Long): List<WeeklyScheduleItem> {
        val out = mutableListOf<WeeklyScheduleItem>()
        val events = text.split("BEGIN:VEVENT").drop(1)
        var seq = 0L
        for (block in events) {
            val summary = Regex("SUMMARY(?:;[^:]*)?:(.+)").find(block)?.groupValues?.get(1)?.trim() ?: continue
            val dtStart = Regex("DTSTART(?:;[^:]*)?:(\\d{8})(?:T(\\d{4}))?").find(block)
            val dtEnd = Regex("DTEND(?:;[^:]*)?:(\\d{8})(?:T(\\d{4}))?").find(block)
            val rrule = Regex("BYDAY=([A-Z,]+)").find(block)?.groupValues?.get(1).orEmpty()

            val startMin = dtStart?.groupValues?.getOrNull(2)?.takeIf { it.length == 4 }?.let { hhmm ->
                hhmm.substring(0, 2).toInt() * 60 + hhmm.substring(2, 4).toInt()
            }
            val endMin = dtEnd?.groupValues?.getOrNull(2)?.takeIf { it.length == 4 }?.let { hhmm ->
                hhmm.substring(0, 2).toInt() * 60 + hhmm.substring(2, 4).toInt()
            }
            val dur = if (startMin != null && endMin != null && endMin > startMin) {
                (endMin - startMin).coerceIn(5, 180)
            } else 30

            val days = if (rrule.isNotEmpty()) {
                rrule.split(",").mapNotNull { code ->
                    when (code.takeLast(2)) {
                        "MO" -> Calendar.MONDAY
                        "TU" -> Calendar.TUESDAY
                        "WE" -> Calendar.WEDNESDAY
                        "TH" -> Calendar.THURSDAY
                        "FR" -> Calendar.FRIDAY
                        "SA" -> Calendar.SATURDAY
                        "SU" -> Calendar.SUNDAY
                        else -> null
                    }
                }
            } else if (dtStart != null) {
                val ymd = dtStart.groupValues[1]
                val cal = Calendar.getInstance().apply {
                    set(ymd.substring(0, 4).toInt(), ymd.substring(4, 6).toInt() - 1, ymd.substring(6, 8).toInt())
                }
                listOf(cal.get(Calendar.DAY_OF_WEEK))
            } else {
                listOf(Calendar.MONDAY)
            }

            for (d in days.distinct()) {
                out.add(WeeklyScheduleItem(baseId + seq++, d, summary.take(80), dur, startMin))
            }
        }
        return out
    }

    private fun parsePlainText(text: String, baseId: Long): List<WeeklyScheduleItem> {
        val out = mutableListOf<WeeklyScheduleItem>()
        var activeDays = listOf(Calendar.getInstance().get(Calendar.DAY_OF_WEEK))
        var seq = 0L

        for (rawLine in text.lines()) {
            val line = rawLine.trim().removePrefix("-").removePrefix("*").removePrefix("•").trim()
            if (line.isEmpty()) continue

            // Check if whole line is a day header like "Monday:" or "Mon - Wed" or "## Tuesday"
            val cleanedHeader = line.removePrefix("#").removePrefix("#").trim().trimEnd(':').trim()
            val headerDays = matchDaysInToken(cleanedHeader)
            if (headerDays.isNotEmpty() && cleanedHeader.split(Regex("\\s+|,|/|-|&")).all { tok ->
                    tok.isBlank() || tok.equals("and", true) || tok.equals("to", true) || matchDaysInToken(tok).isNotEmpty()
                }
            ) {
                activeDays = headerDays
                continue
            }

            // Check inline prefix like "Mon: Standup 9:00 AM 30m" or "Tuesday - Report (45m)"
            var lineDays = activeDays
            var remainder = line
            val prefixMatch = Regex("^([A-Za-z,\\s/&]+?)\\s*[:\\-|]\\s+(.+)$").find(line)
            if (prefixMatch != null) {
                val candidateDays = matchDaysInToken(prefixMatch.groupValues[1])
                if (candidateDays.isNotEmpty()) {
                    lineDays = candidateDays
                    remainder = prefixMatch.groupValues[2].trim()
                }
            }

            // Support semicolon or pipe separated tasks on same day line
            val segments = remainder.split(';').map { it.trim() }.filter { it.isNotEmpty() }
            for (seg in segments) {
                val (startMin, rangeDur) = extractTimeRange(seg)
                val explicitDur = parseDurationMinutes(seg)
                val dur = (explicitDur ?: rangeDur ?: 25).coerceIn(5, 180)
            val cleanTitle = cleanTaskTitle(seg)
            if (cleanTitle.isEmpty() || cleanTitle.contains('\uFFFD')) continue
            for (d in lineDays) {
                if (out.size >= 250) return out
                out.add(WeeklyScheduleItem(baseId + seq++, d, cleanTitle, dur, startMin))
            }
            }
        }
        return out
    }

    fun matchDaysInToken(token: String): List<Int> {
        val low = token.lowercase().trim()
        if (low.isEmpty()) return emptyList()
        if (low.contains("every day") || low.contains("everyday") || low == "daily") {
            return ORDERED_WEEK_DAYS
        }
        if (low.contains("weekday")) {
            return listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY)
        }
        if (low.contains("weekend")) {
            return listOf(Calendar.SATURDAY, Calendar.SUNDAY)
        }

        val found = mutableListOf<Int>()
        val dayPatterns = listOf(
            Regex("\\b(mon|monday)\\b") to Calendar.MONDAY,
            Regex("\\b(tue|tues|tuesday)\\b") to Calendar.TUESDAY,
            Regex("\\b(wed|wednesday)\\b") to Calendar.WEDNESDAY,
            Regex("\\b(thu|thur|thurs|thursday)\\b") to Calendar.THURSDAY,
            Regex("\\b(fri|friday)\\b") to Calendar.FRIDAY,
            Regex("\\b(sat|saturday)\\b") to Calendar.SATURDAY,
            Regex("\\b(sun|sunday)\\b") to Calendar.SUNDAY
        )
        for ((rx, dayConst) in dayPatterns) {
            if (rx.containsMatchIn(low)) found.add(dayConst)
        }
        return found.distinct()
    }

    private fun extractTimeRange(text: String): Pair<Int?, Int?> {
        val rangeRx = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?\\s*(?:-|to|–|—)\\s*(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?", RegexOption.IGNORE_CASE)
        val rm = rangeRx.find(text)
        if (rm != null) {
            val sAp = rm.groupValues[3].ifBlank { rm.groupValues[6] }
            val eAp = rm.groupValues[6].ifBlank { rm.groupValues[3] }
            val sMin = toMinutesOfDay(rm.groupValues[1].toInt(), rm.groupValues[2].toIntOrNull() ?: 0, sAp)
            val eMin = toMinutesOfDay(rm.groupValues[4].toInt(), rm.groupValues[5].toIntOrNull() ?: 0, eAp)
            val dur = if (eMin > sMin) (eMin - sMin).coerceIn(5, 180) else null
            return sMin to dur
        }
        val singleRx = Regex("(?:@|at)?\\s*(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)\\b", RegexOption.IGNORE_CASE)
        val sm = singleRx.find(text)
        if (sm != null) {
            val sMin = toMinutesOfDay(sm.groupValues[1].toInt(), sm.groupValues[2].toIntOrNull() ?: 0, sm.groupValues[3])
            return sMin to null
        }
        return null to null
    }

    private fun toMinutesOfDay(hourRaw: Int, minRaw: Int, amPm: String): Int {
        var h = hourRaw.coerceIn(0, 23)
        val ap = amPm.lowercase()
        if (ap == "pm" && h in 1..11) h += 12
        if (ap == "am" && h == 12) h = 0
        return h * 60 + minRaw.coerceIn(0, 59)
    }

    private fun parseDurationMinutes(text: String): Int? {
        val hrMinRx = Regex("(\\d+)\\s*(?:h|hr|hrs|hour|hours)(?:\\s*(\\d+)\\s*m)?\\b", RegexOption.IGNORE_CASE)
        hrMinRx.find(text)?.let {
            val h = it.groupValues[1].toInt()
            val m = it.groupValues[2].toIntOrNull() ?: 0
            return (h * 60 + m).coerceIn(5, 180)
        }
        val minRx = Regex("\\b(\\d{1,3})\\s*(?:m|min|mins|minute|minutes)\\b", RegexOption.IGNORE_CASE)
        minRx.find(text)?.let {
            return abs(it.groupValues[1].toInt()).coerceIn(5, 180)
        }
        return null
    }

    private fun cleanTaskTitle(raw: String): String {
        return raw
            .replace(Regex("\\(\\s*\\d{1,3}\\s*(?:m|min|mins|h|hr|hrs)[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("(\\d{1,2})(?::\\d{2})?\\s*(?:am|pm)?\\s*(?:-|to|–|—)\\s*(\\d{1,2})(?::\\d{2})?\\s*(?:am|pm)?", RegexOption.IGNORE_CASE), "")
            .replace(Regex("(?:@|at\\s+)?\\b\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\b\\d{1,3}\\s*(?:m|min|mins|minute|minutes|h|hr|hrs|hour|hours)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '-', ':', '|', ',', '.')
    }
}
