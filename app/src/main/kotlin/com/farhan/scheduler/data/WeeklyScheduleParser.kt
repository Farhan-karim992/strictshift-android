package com.farhan.scheduler.data

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.util.Calendar
import java.util.zip.ZipInputStream
import kotlin.math.abs

object WeeklyScheduleParser {

    fun parseFromUri(context: Context, uri: Uri, displayName: String? = null): Result<List<WeeklyScheduleItem>> {
        return runCatching {
            val mime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
            val name = (displayName ?: uri.lastPathSegment.orEmpty()).lowercase()
            if (name.endsWith(".pdf") || mime.contains("pdf")) {
                error("PDF files can't be read offline yet — export .txt, .csv, .ics, .docx or paste your schedule text.")
            }

            val rawText = context.contentResolver.openInputStream(uri)?.use { stream ->
                if (name.endsWith(".docx") || mime.contains("wordprocessingml")) {
                    extractDocxText(stream)
                } else {
                    stream.bufferedReader(Charsets.UTF_8).readText()
                }
            } ?: error("Could not read the selected file.")

            val parsed = parseText(rawText, fileNameHint = name)
            if (parsed.isEmpty()) {
                error("No tasks found. Use day names (e.g. 'Monday: 9:00 AM Standup 30m') or CSV/ICS format.")
            }
            parsed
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

    fun parseText(
        rawInput: String,
        fileNameHint: String = "",
        baseId: Long = System.currentTimeMillis()
    ): List<WeeklyScheduleItem> {
        val text = rawInput.trim()
        if (text.isEmpty()) return emptyList()

        return when {
            fileNameHint.endsWith(".ics") || text.contains("BEGIN:VEVENT") -> parseIcs(text, baseId)
            fileNameHint.endsWith(".json") || text.startsWith("[") || text.startsWith("{") -> parseJson(text, baseId)
            looksLikeCsv(text, fileNameHint) -> parseCsv(text, baseId)
            else -> parsePlainText(text, baseId)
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
                if (cleanTitle.isEmpty()) continue
                for (d in lineDays) {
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
