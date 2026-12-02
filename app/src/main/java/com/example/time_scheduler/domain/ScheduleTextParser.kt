package com.example.time_scheduler.domain

import com.example.time_scheduler.data.Category
import com.example.time_scheduler.data.TaskItem
import com.google.mlkit.vision.text.Text
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max

class ScheduleTextParser {

    data class ParsedScheduleEntry(
        val task: TaskItem,
        val isWeeklyRecurring: Boolean,
        val assignedDaysOfWeek: List<DayOfWeek>,
        val dayCode: String
    )

    private val categoryLabels = mapOf(
        "work" to Category.WORK,
        "study" to Category.STUDY,
        "health" to Category.HEALTH,
        "urgent" to Category.URGENT,
        "personal" to Category.PERSONAL,
        "other" to Category.OTHER
    )

    private val rangeTimeRegex = Regex(
        """(?i)(?<!\d)(\d{1,2}:\d{2}\s*(?:A\.?M\.?|P\.?M\.?)?|\d{1,2}\s*(?:A\.?M\.?|P\.?M\.?)|\d{4})\s*(?:[-–—~_=]|to|till|until)\s*(\d{1,2}(?::\d{2})?\s*(?:A\.?M\.?|P\.?M\.?)?|\d{4})(?!\d)"""
    )

    private val inlineCategoryTagRegex = Regex(
        """(?i)[\[\(]\s*(work|study|health|urgent|personal|other)\s*[\]\)]"""
    )

    private enum class ColumnRole {
        COURSE_CODE,
        SUBJECT_NAME,
        SCHEDULE,
        TIME,
        DAYS,
        ROOM,
        UNITS,
        START_TIME,
        END_TIME,
        TASK_TITLE,
        DESCRIPTION,
        CATEGORY,
        UNKNOWN
    }

    private data class WordBox(
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) {
        val centerX: Int get() = (left + right) / 2
        val centerY: Int get() = (top + bottom) / 2
        val height: Int get() = max(1, bottom - top)
    }

    private data class SemanticColumn(
        val index: Int,
        val role: ColumnRole,
        val minX: Int,
        val maxX: Int,
        val centerX: Int
    )

    fun parseVisionTextHierarchy(
        visionText: Text,
        targetDate: LocalDate = LocalDate.now()
    ): List<TaskItem> {
        return parseVisionTextWithRecurrence(visionText, targetDate).map { it.task }
    }

    fun parseVisionTextWithRecurrence(
        visionText: Text,
        targetDate: LocalDate = LocalDate.now()
    ): List<ParsedScheduleEntry> {
        val wordBoxes = extractWordBoxes(visionText)
        if (wordBoxes.isEmpty()) {
            return parseScannedTextWithRecurrence(visionText.text, targetDate)
        }

        val sortedHeights = wordBoxes.map { it.height }.sorted()
        val medianHeight = sortedHeights[sortedHeights.size / 2].coerceAtLeast(12)

        val headerGuidedEntries = tryParseHeaderGuidedTable(wordBoxes, targetDate, medianHeight)
        if (headerGuidedEntries.isNotEmpty()) {
            return deduplicateEntries(headerGuidedEntries)
        }

        return parseScannedTextWithRecurrence(visionText.text, targetDate)
    }

    fun parseScannedText(
        rawText: String,
        targetDate: LocalDate = LocalDate.now()
    ): List<TaskItem> {
        return parseScannedTextWithRecurrence(rawText, targetDate).map { it.task }
    }

    fun parseScannedTextWithRecurrence(
        rawText: String,
        targetDate: LocalDate = LocalDate.now()
    ): List<ParsedScheduleEntry> {
        val lines = rawText.lines()
        return deduplicateEntries(parseGeneralTimeLines(lines, targetDate))
    }

    private fun extractWordBoxes(visionText: Text): List<WordBox> {
        val boxes = mutableListOf<WordBox>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                if (line.elements.isEmpty()) {
                    val b = line.boundingBox ?: continue
                    val clean = stripNoiseTokens(line.text)
                    if (clean.isNotBlank()) boxes.add(WordBox(clean, b.left, b.top, b.right, b.bottom))
                } else {
                    for (element in line.elements) {
                        val b = element.boundingBox ?: continue
                        val clean = stripNoiseTokens(element.text)
                        if (clean.isNotBlank()) {
                            boxes.add(WordBox(clean, b.left, b.top, b.right, b.bottom))
                        }
                    }
                }
            }
        }
        return boxes
    }

    private fun stripNoiseTokens(raw: String): String {
        val cleaned = raw
            .replace(Regex("""^[|]+|[|]+$"""), "")
            .replace(Regex("""[↓↑←→↖↗↘↙]"""), "")
            .trim()
        if (cleaned.length == 1 && !cleaned[0].isLetterOrDigit()) return ""
        return cleaned
    }

    private fun tryParseHeaderGuidedTable(
        allBoxes: List<WordBox>,
        targetDate: LocalDate,
        medianHeight: Int
    ): List<ParsedScheduleEntry> {
        val headerTriggerWords = setOf(
            "COURSE", "SUBJECT", "CODE", "NAME", "SCHEDULE", "SECTION", "ROOM",
            "UNITS", "TIME", "DAYS", "DAY", "START", "END", "TASK", "TITLE",
            "DESCRIPTION", "CATEGORY"
        )

        val candidateWords = allBoxes.filter { box ->
            val norm = box.text.uppercase(Locale.US).replace(Regex("""[^A-Z]"""), "")
            headerTriggerWords.contains(norm)
        }
        if (candidateWords.size < 2) return emptyList()

        val headerRowWords = candidateWords.map { seed ->
            candidateWords.filter { abs(it.centerY - seed.centerY) <= (medianHeight * 1.1).toInt() }
        }.maxByOrNull { it.size } ?: return emptyList()

        if (headerRowWords.size < 2) return emptyList()

        val headerMinY = headerRowWords.minOf { it.top }
        val headerMaxY = headerRowWords.maxOf { it.bottom }

        val fullHeaderWords = allBoxes
            .filter { it.centerY in (headerMinY - medianHeight / 2)..(headerMaxY + medianHeight / 2) }
            .sortedBy { it.left }

        val mergedHeaderBoxes = mutableListOf<WordBox>()
        val headerGapLimit = (medianHeight * 1.5).toInt().coerceAtLeast(18)
        for (w in fullHeaderWords) {
            val prev = mergedHeaderBoxes.lastOrNull()
            if (prev != null && (w.left - prev.right) <= headerGapLimit) {
                mergedHeaderBoxes[mergedHeaderBoxes.lastIndex] = WordBox(
                    text = "${prev.text} ${w.text}",
                    left = prev.left,
                    top = minOf(prev.top, w.top),
                    right = w.right,
                    bottom = maxOf(prev.bottom, w.bottom)
                )
            } else {
                mergedHeaderBoxes.add(w)
            }
        }

        val semanticColumns = mergedHeaderBoxes.mapIndexed { idx, hBox ->
            SemanticColumn(
                index = idx,
                role = classifyHeaderRole(hBox.text),
                minX = hBox.left,
                maxX = hBox.right,
                centerX = hBox.centerX
            )
        }

        val recognizedRoles = semanticColumns.map { it.role }.toSet()
        if (recognizedRoles.count { it != ColumnRole.UNKNOWN } < 2) return emptyList()

        val blockBanner = extractBlockBanner(allBoxes, headerMinY, medianHeight)
        val footerCutoffY = findFooterCutoffY(allBoxes, headerMaxY)
        val bodyWords = allBoxes.filter { box ->
            box.top > headerMaxY + 2 && box.centerY < footerCutoffY
        }
        if (bodyWords.isEmpty()) return emptyList()

        val colBounds: List<Pair<Int, Int>> = semanticColumns.indices.map { i ->
            val leftBound = if (i == 0) Int.MIN_VALUE else computeSplitX(semanticColumns[i - 1], semanticColumns[i])
            val rightBound = if (i == semanticColumns.lastIndex) Int.MAX_VALUE else computeSplitX(semanticColumns[i], semanticColumns[i + 1])
            Pair(leftBound, rightBound)
        }

        fun assignColumn(word: WordBox): SemanticColumn {
            val byCenter = semanticColumns.indices.firstOrNull { idx ->
                word.centerX in colBounds[idx].first..colBounds[idx].second
            }
            if (byCenter != null) return semanticColumns[byCenter]

            val byLeft = semanticColumns.indices.firstOrNull { idx ->
                word.left in colBounds[idx].first..colBounds[idx].second
            }
            if (byLeft != null) return semanticColumns[byLeft]

            return semanticColumns.minByOrNull { abs(word.centerX - it.centerX) } ?: semanticColumns.first()
        }

        if (recognizedRoles.contains(ColumnRole.COURSE_CODE) &&
            recognizedRoles.contains(ColumnRole.TIME) &&
            recognizedRoles.contains(ColumnRole.DAYS)
        ) {
            return extractCourseGridRows(
                bodyWords = bodyWords,
                assignColumn = ::assignColumn,
                blockBanner = blockBanner,
                targetDate = targetDate,
                medianHeight = medianHeight
            )
        }

        if (recognizedRoles.contains(ColumnRole.START_TIME) &&
            recognizedRoles.contains(ColumnRole.TASK_TITLE)
        ) {
            return extractDailyTaskTableRows(
                bodyWords = bodyWords,
                assignColumn = ::assignColumn,
                targetDate = targetDate,
                medianHeight = medianHeight
            )
        }

        return emptyList()
    }

    private fun computeSplitX(leftCol: SemanticColumn, rightCol: SemanticColumn): Int {
        return when {
            leftCol.role == ColumnRole.COURSE_CODE && rightCol.role == ColumnRole.DESCRIPTION -> {
                leftCol.maxX + ((rightCol.minX - leftCol.maxX) * 0.25).toInt()
            }
            leftCol.role == ColumnRole.DESCRIPTION && rightCol.role == ColumnRole.UNITS -> {
                rightCol.minX - ((rightCol.minX - leftCol.maxX) * 0.25).toInt()
            }
            else -> (leftCol.maxX + rightCol.minX) / 2
        }
    }

    /**
     * Produces ONE canonical candidate [TaskItem] per course row (no weekday duplication loop).
     * Carries [TaskItem.recurringGroupId] and [TaskItem.recurringDays] so both the review UI
     * ([CameraScanScreen] + [TaskDialog]) and database import ([ScheduleViewModel] + [ScheduleRepository])
     * recognize MWF, TTH, TTHS/TTHSAT, and MW automatically.
     */
    private fun extractCourseGridRows(
        bodyWords: List<WordBox>,
        assignColumn: (WordBox) -> SemanticColumn,
        blockBanner: String?,
        targetDate: LocalDate,
        medianHeight: Int
    ): List<ParsedScheduleEntry> {
        val wordsByRole = bodyWords.groupBy { assignColumn(it).role }

        val codeLines = groupWordsIntoColumnLines(wordsByRole[ColumnRole.COURSE_CODE].orEmpty(), medianHeight)
        val descLines = groupWordsIntoColumnLines(wordsByRole[ColumnRole.DESCRIPTION].orEmpty(), medianHeight)
        val timeLines = groupWordsIntoColumnLines(wordsByRole[ColumnRole.TIME].orEmpty(), medianHeight)
        val daysLines = groupWordsIntoColumnLines(wordsByRole[ColumnRole.DAYS].orEmpty(), medianHeight)
        val roomLines = groupWordsIntoColumnLines(wordsByRole[ColumnRole.ROOM].orEmpty(), medianHeight)

        if (codeLines.isEmpty() || timeLines.isEmpty()) return emptyList()

        val results = mutableListOf<ParsedScheduleEntry>()

        for (i in codeLines.indices) {
            val codeLine = codeLines[i]
            val upperCode = codeLine.text.uppercase(Locale.US)
            if (upperCode.contains("TOTAL")) continue

            val bandTop = codeLine.top - (medianHeight * 0.7).toInt()
            val bandBottom = if (i + 1 < codeLines.size) {
                codeLines[i + 1].top - (medianHeight * 0.45).toInt()
            } else {
                Int.MAX_VALUE
            }

            val courseCode = buildCourseTaskTitle(codeLine.text)
            if (courseCode.isBlank()) continue

            val courseDescriptionText = descLines
                .filter { it.centerY in bandTop..bandBottom }
                .sortedBy { it.top }
                .joinToString(" ") { cleanSubjectTitle(it.text) }
                .trim()

            val roomText = roomLines
                .filter { it.centerY in bandTop..bandBottom }
                .sortedBy { it.top }
                .joinToString(" ") { it.text.trim() }
                .uppercase(Locale.US)
                .trim()

            val combinedNotes = buildCourseNotesFromDescAndRoom(
                descriptionText = courseDescriptionText,
                roomText = roomText,
                blockBanner = blockBanner
            )

            val rawTimeText = timeLines
                .filter { it.centerY in bandTop..bandBottom }
                .minByOrNull { abs(it.centerY - codeLine.centerY) }
                ?.text
                ?: continue

            val (startTime, endTime) = parseCourseTimeColumnRange(rawTimeText)
            if (startTime == null || endTime == null) continue

            val rawDaysText = daysLines
                .filter { it.centerY in bandTop..bandBottom }
                .minByOrNull { abs(it.centerY - codeLine.centerY) }
                ?.text
                .orEmpty()

            val weeklyPlan = resolveWeeklyRecurrenceDays(rawDaysText)
            val assignedDays = weeklyPlan.days.ifEmpty { listOf(targetDate.dayOfWeek) }
            val primaryDay = assignedDays.first()
            val anchorDate = resolveDateForDayOfWeekInTargetWeek(targetDate, primaryDay)
            val groupId = if (weeklyPlan.isWeeklyRecurring) UUID.randomUUID().toString() else null

            val task = TaskItem(
                title = courseCode,
                description = combinedNotes,
                date = anchorDate,
                startTime = startTime,
                endTime = endTime,
                category = Category.STUDY,
                recurringGroupId = groupId,
                recurringDays = if (weeklyPlan.isWeeklyRecurring) assignedDays else emptyList()
            )

            results.add(
                ParsedScheduleEntry(
                    task = task,
                    isWeeklyRecurring = weeklyPlan.isWeeklyRecurring,
                    assignedDaysOfWeek = assignedDays,
                    dayCode = weeklyPlan.normalizedCode.ifBlank { primaryDay.name.take(3) }
                )
            )
        }

        return results
    }

    private fun buildCourseTaskTitle(rawCourseCode: String): String {
        return rawCourseCode
            .replace(Regex("""\s+"""), " ")
            .replace(Regex("""\(\s*LEC\s*\)""", RegexOption.IGNORE_CASE), "(LEC)")
            .replace(Regex("""\(\s*LAB\s*\)""", RegexOption.IGNORE_CASE), "(LAB)")
            .uppercase(Locale.US)
            .trim()
    }

    private fun buildCourseNotesFromDescAndRoom(
        descriptionText: String,
        roomText: String,
        blockBanner: String?
    ): String {
        val parts = mutableListOf<String>()
        if (descriptionText.isNotBlank()) parts.add(descriptionText)
        if (roomText.isNotBlank()) {
            val formattedRoom = if (roomText.startsWith("ROOM", ignoreCase = true)) roomText else "Room $roomText"
            parts.add(formattedRoom)
        }
        if (!blockBanner.isNullOrBlank()) parts.add(blockBanner)
        return parts.joinToString(" • ")
    }

    private fun parseCourseTimeColumnRange(rawTimeCell: String): Pair<LocalTime?, LocalTime?> {
        val sanitized = sanitizeOcrTimeText(rawTimeCell)
        val match = rangeTimeRegex.find(sanitized) ?: return Pair(null, null)

        val startStr = normalizeCompactMilitary(match.groupValues[1].trim())
        val endStr = normalizeCompactMilitary(match.groupValues[2].trim())

        if (startStr.contains("AM", true) || startStr.contains("PM", true) ||
            endStr.contains("AM", true) || endStr.contains("PM", true)
        ) {
            return resolveStrictStartAndEndTimes(startStr, endStr, null)
        }

        val startParts = startStr.split(":")
        val endParts = endStr.split(":")
        if (startParts.size != 2 || endParts.size != 2) return Pair(null, null)

        val sHourRaw = startParts[0].toIntOrNull() ?: return Pair(null, null)
        val sMin = startParts[1].toIntOrNull() ?: return Pair(null, null)
        val eHourRaw = endParts[0].toIntOrNull() ?: return Pair(null, null)
        val eMin = endParts[1].toIntOrNull() ?: return Pair(null, null)

        if (sHourRaw !in 0..23 || sMin !in 0..59 || eHourRaw !in 0..23 || eMin !in 0..59) {
            return Pair(null, null)
        }

        val startHour24 = inferAcademicHour24(sHourRaw)
        var endHour24 = inferAcademicHour24(eHourRaw)

        if (eHourRaw == 12 && startHour24 in 7..11) {
            endHour24 = 12
        }

        val startTime = LocalTime.of(startHour24, sMin)
        val endTime = LocalTime.of(endHour24, eMin)

        if (!endTime.isAfter(startTime) || Duration.between(startTime, endTime).toHours() > 6) {
            return Pair(null, null)
        }

        return Pair(startTime, endTime)
    }

    private fun inferAcademicHour24(hour12Or24: Int): Int {
        return when {
            hour12Or24 >= 13 -> hour12Or24
            hour12Or24 == 12 -> 12
            hour12Or24 in 7..11 -> hour12Or24
            hour12Or24 in 1..6 -> hour12Or24 + 12
            else -> hour12Or24
        }
    }

    data class WeeklyRecurrencePlan(
        val isWeeklyRecurring: Boolean,
        val days: List<DayOfWeek>,
        val normalizedCode: String
    )

    fun resolveWeeklyRecurrenceDays(rawDays: String): WeeklyRecurrencePlan {
        val code = rawDays.uppercase(Locale.US).replace(Regex("""[^A-Z]"""), "")
        return when (code) {
            "MWF" -> WeeklyRecurrencePlan(
                isWeeklyRecurring = true,
                days = listOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
                normalizedCode = "MWF"
            )
            "TTHS", "TTHSAT" -> WeeklyRecurrencePlan(
                isWeeklyRecurring = true,
                days = listOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY, DayOfWeek.SATURDAY),
                normalizedCode = "TTHS"
            )
            "TTH" -> WeeklyRecurrencePlan(
                isWeeklyRecurring = true,
                days = listOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY),
                normalizedCode = "TTH"
            )
            "MW" -> WeeklyRecurrencePlan(
                isWeeklyRecurring = true,
                days = listOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
                normalizedCode = "MW"
            )
            else -> {
                val parsed = parseAcademicDaysToken(code)
                WeeklyRecurrencePlan(
                    isWeeklyRecurring = parsed.isNotEmpty(),
                    days = parsed,
                    normalizedCode = code
                )
            }
        }
    }

    private fun extractDailyTaskTableRows(
        bodyWords: List<WordBox>,
        assignColumn: (WordBox) -> SemanticColumn,
        targetDate: LocalDate,
        medianHeight: Int
    ): List<ParsedScheduleEntry> {
        val wordsByRole = bodyWords.groupBy { assignColumn(it).role }

        val startLines = stitchVerticalTimeLines(
            groupWordsIntoColumnLines(wordsByRole[ColumnRole.START_TIME].orEmpty(), medianHeight),
            medianHeight
        )
        val endLines = stitchVerticalTimeLines(
            groupWordsIntoColumnLines(wordsByRole[ColumnRole.END_TIME].orEmpty(), medianHeight),
            medianHeight
        )
        val titleLines = groupWordsIntoColumnLines(wordsByRole[ColumnRole.TASK_TITLE].orEmpty(), medianHeight)
        val descLines = groupWordsIntoColumnLines(wordsByRole[ColumnRole.DESCRIPTION].orEmpty(), medianHeight)
        val catLines = groupWordsIntoColumnLines(wordsByRole[ColumnRole.CATEGORY].orEmpty(), medianHeight)

        if (startLines.isEmpty()) return emptyList()

        val results = mutableListOf<ParsedScheduleEntry>()

        for (i in startLines.indices) {
            val sLine = startLines[i]
            val bandTop = sLine.top - (medianHeight * 0.8).toInt()
            val bandBottom = if (i + 1 < startLines.size) {
                startLines[i + 1].top - (medianHeight * 0.4).toInt()
            } else {
                Int.MAX_VALUE
            }

            val eLine = endLines
                .filter { it.centerY in bandTop..bandBottom }
                .minByOrNull { abs(it.centerY - sLine.centerY) }
                ?: continue

            val sClean = sanitizeOcrTimeText(sLine.text)
            val eClean = sanitizeOcrTimeText(eLine.text)
            val (startTime, endTime) = resolveStrictStartAndEndTimes(sClean, eClean, null)
            if (startTime == null || endTime == null) continue

            val rawTitle = titleLines
                .filter { it.centerY in bandTop..bandBottom }
                .sortedBy { it.top }
                .joinToString(" ") { it.text.trim() }
                .replace(Regex("""\s+"""), " ")
                .trim()

            if (rawTitle.isBlank()) continue

            val rawDesc = descLines
                .filter { it.centerY in bandTop..bandBottom }
                .sortedBy { it.top }
                .joinToString(" ") { it.text.trim() }
                .replace(Regex("""\s+"""), " ")
                .trim()

            val rawCatText = catLines
                .filter { it.centerY in bandTop..bandBottom }
                .sortedBy { it.top }
                .joinToString(" ") { it.text.trim() }
                .lowercase(Locale.US)
                .replace(Regex("""[^a-z]"""), "")

            val explicitCategory = categoryLabels[rawCatText]
            val (cleanTitle, cleanDesc, tagCat) = extractExplicitCategoryTag(
                rawTitle,
                rawDesc.ifBlank { "Imported from schedule" }
            )

            val finalCategory = explicitCategory ?: tagCat ?: detectCategory(cleanTitle, cleanDesc)

            val task = TaskItem(
                title = cleanTitle,
                description = cleanDesc,
                date = targetDate,
                startTime = startTime,
                endTime = endTime,
                category = finalCategory
            )
            results.add(
                ParsedScheduleEntry(
                    task = task,
                    isWeeklyRecurring = false,
                    assignedDaysOfWeek = listOf(targetDate.dayOfWeek),
                    dayCode = targetDate.dayOfWeek.name.take(3)
                )
            )
        }

        return results
    }

    private fun extractBlockBanner(allBoxes: List<WordBox>, headerMinY: Int, medianHeight: Int): String? {
        val aboveHeader = allBoxes.filter { it.bottom < headerMinY - 2 }
        if (aboveHeader.isEmpty()) return null
        val lines = groupWordsIntoColumnLines(aboveHeader, medianHeight)
        return lines.firstOrNull { line ->
            val u = line.text.uppercase(Locale.US)
            u.contains("BLOCK") || u.contains("GROUP") || u.contains("SECTION")
        }?.text?.trim()
    }

    private fun resolveDateForDayOfWeekInTargetWeek(
        targetDate: LocalDate,
        dayOfWeek: DayOfWeek
    ): LocalDate {
        val sundayOfTargetWeek = targetDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
        val offsetFromSunday = dayOfWeek.value % 7
        return sundayOfTargetWeek.plusDays(offsetFromSunday.toLong())
    }

    private fun stitchVerticalTimeLines(
        lines: List<WordBox>,
        medianHeight: Int
    ): List<WordBox> {
        if (lines.isEmpty()) return emptyList()
        val result = mutableListOf<WordBox>()
        var idx = 0
        while (idx < lines.size) {
            val curr = lines[idx]
            val next = lines.getOrNull(idx + 1)

            val currClean = curr.text.trim().uppercase(Locale.US)
            val nextClean = next?.text?.trim()?.uppercase(Locale.US) ?: ""

            if (next != null &&
                (next.top - curr.bottom) <= (medianHeight * 1.2).toInt() &&
                currClean.matches(Regex("""^\d{1,2}:\d{2}$""")) &&
                nextClean.matches(Regex("""^(AM|PM|A\.M\.?|P\.?M\.?)$"""))
            ) {
                result.add(
                    WordBox(
                        text = "${curr.text} ${next.text}",
                        left = minOf(curr.left, next.left),
                        top = curr.top,
                        right = maxOf(curr.right, next.right),
                        bottom = next.bottom
                    )
                )
                idx += 2
            } else {
                result.add(curr)
                idx += 1
            }
        }
        return result
    }

    private fun groupWordsIntoColumnLines(
        words: List<WordBox>,
        medianHeight: Int
    ): List<WordBox> {
        if (words.isEmpty()) return emptyList()
        val yTolerance = (medianHeight * 0.55).toInt().coerceAtLeast(6)

        val buckets = mutableListOf<MutableList<WordBox>>()
        for (w in words.sortedBy { it.centerY }) {
            val match = buckets.lastOrNull { grp ->
                abs(w.centerY - grp.map { it.centerY }.average()) <= yTolerance
            }
            if (match != null) match.add(w) else buckets.add(mutableListOf(w))
        }

        return buckets.map { grp ->
            val sorted = grp.sortedBy { it.left }
            WordBox(
                text = sorted.joinToString(" ") { it.text }.replace(Regex("""\s+"""), " ").trim(),
                left = sorted.minOf { it.left },
                top = sorted.minOf { it.top },
                right = sorted.maxOf { it.right },
                bottom = sorted.maxOf { it.bottom }
            )
        }.sortedBy { it.top }
    }

    private fun classifyHeaderRole(rawHeader: String): ColumnRole {
        val norm = rawHeader.uppercase(Locale.US).replace(Regex("""[^A-Z\s]"""), " ").replace(Regex("""\s+"""), " ").trim()
        return when {
            norm.contains("COURSE CODE") || norm.contains("SUBJECT CODE") || norm == "CODE" -> ColumnRole.COURSE_CODE
            norm.contains("SUBJECT NAME") || norm.contains("COURSE TITLE") || norm.contains("DESCRIPTIVE") -> ColumnRole.SUBJECT_NAME
            norm.contains("SCHEDULE") -> ColumnRole.SCHEDULE
            norm == "TIME" -> ColumnRole.TIME
            norm == "DAYS" || norm == "DAY" -> ColumnRole.DAYS
            norm.contains("SECTION") || norm.contains("ROOM") -> ColumnRole.ROOM
            norm.contains("UNIT") || norm.contains("LEC") || norm.contains("TOT") -> ColumnRole.UNITS
            norm.contains("START") -> ColumnRole.START_TIME
            norm.contains("END") -> ColumnRole.END_TIME
            norm.contains("TASK") || norm.contains("TITLE") || norm.contains("ACTIVITY") -> ColumnRole.TASK_TITLE
            norm.contains("DESCRIPTION") || norm.contains("NOTE") -> ColumnRole.DESCRIPTION
            norm.contains("CATEGORY") -> ColumnRole.CATEGORY
            else -> ColumnRole.UNKNOWN
        }
    }

    private fun findFooterCutoffY(boxes: List<WordBox>, minY: Int): Int {
        var cutoff = Int.MAX_VALUE
        for (box in boxes) {
            if (box.top <= minY) continue
            val upper = box.text.uppercase(Locale.US)
            if (upper == "TOTAL" || upper == "GEMINI" || upper == "HYDROGEN") {
                cutoff = minOf(cutoff, box.top - 4)
            }
        }
        return cutoff
    }

    private fun parseGeneralTimeLines(
        rawLines: List<String>,
        targetDate: LocalDate
    ): List<ParsedScheduleEntry> {
        val entries = mutableListOf<ParsedScheduleEntry>()
        for (raw in rawLines) {
            val line = sanitizeOcrTimeText(stripNoiseTokens(raw))
            val match = rangeTimeRegex.find(line) ?: continue
            val startStr = normalizeCompactMilitary(match.groupValues[1].trim())
            val endStr = normalizeCompactMilitary(match.groupValues[2].trim())
            val remaining = line.removeRange(match.range)

            // Detect inline day tokens like MWF, TTH, TTHSAT, MW in plain-text lines
            val dayTokenRegex = Regex("""(?i)\b(TTHSAT|TTHS|MWF|TTH|MW)\b""")
            val dayMatch = dayTokenRegex.find(remaining)
            val weeklyPlan = dayMatch?.let { resolveWeeklyRecurrenceDays(it.groupValues[1]) }
            val titleWithoutDays = dayMatch?.let { remaining.removeRange(it.range) } ?: remaining

            val title = cleanSubjectTitle(titleWithoutDays)
            if (title.length < 2) continue

            val (startTime, endTime) = resolveStrictStartAndEndTimes(startStr, endStr, null)
            if (startTime != null && endTime != null) {
                val (cleanTitle, cleanDesc, tagCat) = extractExplicitCategoryTag(title, "Imported from scanned schedule")
                val isRecurring = weeklyPlan?.isWeeklyRecurring == true
                val assignedDays = weeklyPlan?.days?.ifEmpty { listOf(targetDate.dayOfWeek) } ?: listOf(targetDate.dayOfWeek)
                val anchorDate = if (isRecurring) {
                    resolveDateForDayOfWeekInTargetWeek(targetDate, assignedDays.first())
                } else {
                    targetDate
                }

                val task = TaskItem(
                    title = cleanTitle,
                    description = cleanDesc,
                    date = anchorDate,
                    startTime = startTime,
                    endTime = endTime,
                    category = tagCat ?: detectCategory(cleanTitle, cleanDesc),
                    recurringGroupId = if (isRecurring) UUID.randomUUID().toString() else null,
                    recurringDays = if (isRecurring) assignedDays else emptyList()
                )
                entries.add(
                    ParsedScheduleEntry(
                        task = task,
                        isWeeklyRecurring = isRecurring,
                        assignedDaysOfWeek = assignedDays,
                        dayCode = weeklyPlan?.normalizedCode ?: targetDate.dayOfWeek.name.take(3)
                    )
                )
            }
        }
        return entries
    }

    private fun deduplicateEntries(entries: List<ParsedScheduleEntry>): List<ParsedScheduleEntry> {
        val seenKeys = LinkedHashSet<String>()
        val unique = mutableListOf<ParsedScheduleEntry>()
        for (entry in entries) {
            val t = entry.task
            val key = "${t.title.uppercase(Locale.US)}|${entry.dayCode}|${t.startTime}|${t.endTime}|${t.description.uppercase(Locale.US)}"
            if (seenKeys.add(key)) {
                unique.add(entry)
            }
        }
        return unique
    }

    private fun parseAcademicDaysToken(rawDays: String): List<DayOfWeek> {
        if (rawDays.isBlank()) return emptyList()
        val normalized = rawDays.uppercase(Locale.US).replace(Regex("""[^A-Z]"""), "")
        if (normalized.isEmpty()) return emptyList()

        val days = linkedSetOf<DayOfWeek>()
        var idx = 0
        while (idx < normalized.length) {
            val rem = normalized.substring(idx)
            when {
                rem.startsWith("THURS") -> { days.add(DayOfWeek.THURSDAY); idx += 5 }
                rem.startsWith("THUR") -> { days.add(DayOfWeek.THURSDAY); idx += 4 }
                rem.startsWith("TUES") -> { days.add(DayOfWeek.TUESDAY); idx += 4 }
                rem.startsWith("MON") -> { days.add(DayOfWeek.MONDAY); idx += 3 }
                rem.startsWith("TUE") -> { days.add(DayOfWeek.TUESDAY); idx += 3 }
                rem.startsWith("WED") -> { days.add(DayOfWeek.WEDNESDAY); idx += 3 }
                rem.startsWith("THU") -> { days.add(DayOfWeek.THURSDAY); idx += 3 }
                rem.startsWith("FRI") -> { days.add(DayOfWeek.FRIDAY); idx += 3 }
                rem.startsWith("SAT") -> { days.add(DayOfWeek.SATURDAY); idx += 3 }
                rem.startsWith("SUN") -> { days.add(DayOfWeek.SUNDAY); idx += 3 }
                rem.startsWith("TH") -> { days.add(DayOfWeek.THURSDAY); idx += 2 }
                rem.startsWith("SU") -> { days.add(DayOfWeek.SUNDAY); idx += 2 }
                rem.startsWith("M") -> { days.add(DayOfWeek.MONDAY); idx += 1 }
                rem.startsWith("T") -> { days.add(DayOfWeek.TUESDAY); idx += 1 }
                rem.startsWith("W") -> { days.add(DayOfWeek.WEDNESDAY); idx += 1 }
                rem.startsWith("F") -> { days.add(DayOfWeek.FRIDAY); idx += 1 }
                rem.startsWith("S") -> { days.add(DayOfWeek.SATURDAY); idx += 1 }
                else -> idx += 1
            }
        }
        return days.toList()
    }

    private fun cleanSubjectTitle(raw: String): String {
        return raw
            .replace(Regex("""\b\d+(\.\d+)?\s*(units?|hrs?|hours?)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""^[|:\-\s•*._/]+"""), "")
            .replace(Regex("""[|:\-\s•*._/]+$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun normalizeCompactMilitary(token: String): String {
        if (token.matches(Regex("""\d{4}"""))) {
            return "${token.substring(0, 2)}:${token.substring(2, 4)}"
        }
        return token
    }

    private fun resolveStrictStartAndEndTimes(
        startStr: String,
        endStr: String?,
        monotonicAnchor: LocalTime?
    ): Pair<LocalTime?, LocalTime?> {
        val startUpper = normalizeMeridiem(startStr)
        val endUpper = endStr?.let { normalizeMeridiem(it) } ?: return Pair(null, null)

        var startTime = parseStrictTime(startUpper, monotonicAnchor) ?: return Pair(null, null)

        val startHasMeridiem = startUpper.contains("AM") || startUpper.contains("PM")
        val endHasAm = endUpper.contains("AM")
        val endHasPm = endUpper.contains("PM")

        if (!startHasMeridiem && endHasPm && startTime.hour in 1..11) {
            val candidatePmStart = startTime.plusHours(12)
            val parsedEnd = parseTime(endUpper)
            if (parsedEnd != null && !candidatePmStart.isAfter(parsedEnd) &&
                Duration.between(candidatePmStart, parsedEnd).toHours() <= 8
            ) {
                startTime = candidatePmStart
            }
        } else if (!startHasMeridiem && endHasAm && startTime.hour >= 12) {
            startTime = startTime.minusHours(12)
        }

        var endTime = parseStrictTime(endUpper, startTime) ?: return Pair(null, null)

        if (!endHasAm && !endHasPm && endTime.isBefore(startTime) && endTime.hour in 1..11) {
            val pmEnd = endTime.plusHours(12)
            if (pmEnd.isAfter(startTime) && Duration.between(startTime, pmEnd).toHours() <= 8) {
                endTime = pmEnd
            }
        }

        if (!endTime.isAfter(startTime) || Duration.between(startTime, endTime).toHours() > 10) {
            return Pair(null, null)
        }

        return Pair(startTime, endTime)
    }

    private fun parseStrictTime(
        timeString: String,
        anchorTime: LocalTime?
    ): LocalTime? {
        val clean = normalizeCompactMilitary(normalizeMeridiem(timeString))

        if (clean.contains("AM") || clean.contains("PM")) {
            return parseTime(clean)
        }

        val parts = clean.split(":")
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null

        if (hour !in 0..23 || minute !in 0..59) return null
        if (hour == 0 || hour >= 13) return LocalTime.of(hour, minute)

        if (anchorTime != null) {
            val amCandidate = LocalTime.of(if (hour == 12) 0 else hour, minute)
            val pmCandidate = LocalTime.of(if (hour == 12) 12 else hour + 12, minute)

            if (!amCandidate.isBefore(anchorTime) && Duration.between(anchorTime, amCandidate).toHours() <= 6) {
                return amCandidate
            }
            if (!pmCandidate.isBefore(anchorTime) && Duration.between(anchorTime, pmCandidate).toHours() <= 6) {
                return pmCandidate
            }
        }

        return null
    }

    private fun extractExplicitCategoryTag(
        title: String,
        description: String
    ): Triple<String, String, Category?> {
        val titleMatch = inlineCategoryTagRegex.find(title)
        if (titleMatch != null) {
            val cat = categoryLabels[titleMatch.groupValues[1].lowercase(Locale.US)]
            val strippedTitle = cleanSubjectTitle(title.removeRange(titleMatch.range))
            return Triple(strippedTitle.ifBlank { title }, description, cat)
        }

        val descMatch = inlineCategoryTagRegex.find(description)
        if (descMatch != null) {
            val cat = categoryLabels[descMatch.groupValues[1].lowercase(Locale.US)]
            val strippedDesc = cleanSubjectTitle(description.removeRange(descMatch.range))
            return Triple(title, strippedDesc.ifBlank { "Imported from scanned schedule" }, cat)
        }

        return Triple(title, description, null)
    }

    private fun normalizeMeridiem(raw: String): String {
        return raw.trim()
            .uppercase(Locale.US)
            .replace("A.M.", "AM")
            .replace("P.M.", "PM")
            .replace("A.M", "AM")
            .replace("P.M", "PM")
            .replace(Regex("""[.,;]+$"""), "")
            .trim()
    }

    private fun sanitizeOcrTimeText(rawText: String): String {
        var text = rawText

        text = text
            .replace(Regex("""\b[Il|]{2}:([0-9Oo]{2})"""), "11:$1")
            .replace(Regex("""\b[Il|]([0-9Oo]):([0-9Oo]{2})"""), "1$1:$2")
            .replace(Regex("""\b([0-9Oo])[Il|]:([0-9Oo]{2})"""), "${1}1:$2")
            .replace(Regex("""\b[Il|]:([0-9Oo]{2})"""), "1:$1")
            .replace(Regex("""(\d{1,2}:)[Il|]([0-9Oo])\b"""), "${1}1$2")
            .replace(Regex("""(\d{1,2}:[0-9Oo])[Il|]\b"""), "${1}1")

        text = text
            .replace(Regex("""\b([12])[Oo]:"""), "${1}0:")
            .replace(Regex("""\b[Oo](\d):"""), "0$1:")
            .replace(Regex("""(\d{1,2}:)[Oo]{2}"""), "${1}00")
            .replace(Regex("""(\d{1,2}:)[Oo](\d)"""), "${1}0$2")
            .replace(Regex("""(\d{1,2}:\d)[Oo]"""), "${1}0")

        text = text
            .replace(Regex("""\bB:(\d{2})"""), "8:$1")
            .replace(Regex("""\bS:(\d{2})"""), "5:$1")

        text = text.replace(Regex("""\b(\d{1,2})[.;,](\d{2})\b"""), "$1:$2")

        text = text
            .replace(Regex("""(?i)\b(\d{1,2}:\d{2})\s*a\.?m\.?\b"""), "$1 AM")
            .replace(Regex("""(?i)\b(\d{1,2}:\d{2})\s*p\.?m\.?\b"""), "$1 PM")
            .replace(Regex("""(?i)\b(\d{1,2})\s*a\.?m\.?\b"""), "$1:00 AM")
            .replace(Regex("""(?i)\b(\d{1,2})\s*p\.?m\.?\b"""), "$1:00 PM")

        text = text.replace(
            Regex("""\s*(?:[-–—~_=]|(?:\bto\b|\btill\b|\buntil\b))\s*""", RegexOption.IGNORE_CASE),
            " - "
        )

        return text.replace(Regex("""\s+"""), " ").trim()
    }

    private fun parseTime(timeString: String): LocalTime? {
        var clean = normalizeMeridiem(timeString)
        if (clean.matches(Regex("""\d{1,2}(?:AM|PM)"""))) {
            clean = clean.replace(Regex("""(AM|PM)"""), ":00 $1")
        } else if (clean.matches(Regex("""\d{1,2}:\d{2}(?:AM|PM)"""))) {
            clean = clean.replace(Regex("""(AM|PM)"""), " $1")
        }

        val formatters = listOf(
            DateTimeFormatter.ofPattern("h:mm a", Locale.US),
            DateTimeFormatter.ofPattern("hh:mm a", Locale.US),
            DateTimeFormatter.ofPattern("H:mm", Locale.US),
            DateTimeFormatter.ofPattern("HH:mm", Locale.US),
            DateTimeFormatter.ofPattern("h a", Locale.US),
            DateTimeFormatter.ofPattern("hh a", Locale.US)
        )

        for (formatter in formatters) {
            try {
                return LocalTime.parse(clean, formatter)
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun detectCategory(title: String, description: String): Category {
        val titleLower = title.lowercase(Locale.US)
        val descLower = description.lowercase(Locale.US)
        val scores = mutableMapOf<Category, Int>().withDefault { 0 }

        val categoryKeywords = mapOf(
            Category.WORK to listOf("work", "meeting", "sync", "project", "review", "client", "office", "standup", "team", "planning", "sprint"),
            Category.STUDY to listOf("study", "read", "books", "class", "exam", "homework", "lecture", "assignment", "research", "quiz", "math", "science", "english", "lessons", "practice", "lab"),
            Category.HEALTH to listOf("gym", "health", "doctor", "run", "workout", "cardio", "yoga", "meditation", "hospital", "fitness", "nap", "sleep", "walk", "cycling", "bath", "rest"),
            Category.URGENT to listOf("urgent", "priority", "deadline", "asap", "important", "critical"),
            Category.PERSONAL to listOf("wake up", "play", "snack", "lunch", "dinner", "breakfast", "movie", "coffee", "personal", "family", "birthday", "party", "home", "dad", "mom", "tv")
        )

        for ((category, keywords) in categoryKeywords) {
            for (kw in keywords) {
                val pattern = Regex("""\b${Regex.escape(kw)}\b""")
                if (pattern.containsMatchIn(titleLower)) {
                    scores[category] = scores.getValue(category) + 2
                }
                if (pattern.containsMatchIn(descLower)) {
                    scores[category] = scores.getValue(category) + 1
                }
            }
        }

        val maxEntry = scores.maxByOrNull { it.value }
        return if (maxEntry != null && maxEntry.value >= 2) maxEntry.key else Category.OTHER
    }
}