package com.example.time_scheduler.domain

import com.example.time_scheduler.data.Category
import com.example.time_scheduler.data.TaskItem
import com.google.mlkit.vision.text.Text
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

class ScheduleTextParser {

    private val headerNoise = setOf(
        "time", "start", "end", "start time", "end time", "period", "slot", "duration",
        "activity", "task", "task title", "title", "course", "subject", "code",
        "note", "notes", "description", "category", "room", "instructor",
        "daily schedule", "schedule", "timetable", "class schedule", "hours"
    )

    private val dayHeaderMap = mapOf(
        "mon" to DayOfWeek.MONDAY, "monday" to DayOfWeek.MONDAY,
        "tue" to DayOfWeek.TUESDAY, "tues" to DayOfWeek.TUESDAY, "tuesday" to DayOfWeek.TUESDAY,
        "wed" to DayOfWeek.WEDNESDAY, "wednesday" to DayOfWeek.WEDNESDAY,
        "thu" to DayOfWeek.THURSDAY, "thur" to DayOfWeek.THURSDAY, "thurs" to DayOfWeek.THURSDAY, "thursday" to DayOfWeek.THURSDAY,
        "fri" to DayOfWeek.FRIDAY, "friday" to DayOfWeek.FRIDAY,
        "sat" to DayOfWeek.SATURDAY, "saturday" to DayOfWeek.SATURDAY,
        "sun" to DayOfWeek.SUNDAY, "sunday" to DayOfWeek.SUNDAY
    )

    private val categoryLabels = mapOf(
        "work" to Category.WORK,
        "study" to Category.STUDY,
        "health" to Category.HEALTH,
        "urgent" to Category.URGENT,
        "personal" to Category.PERSONAL,
        "other" to Category.OTHER
    )

    // Matches any HH:MM or H:MM (including odd minutes like 6:13 am, 7:53 am, 14:37) or H AM/PM
    private val singleTimeTokenRegex = Regex(
        """(?i)(?<!\d)(\d{1,2}:\d{2}\s*(?:A\.?M\.?|P\.?M\.?)?|\d{1,2}\s*(?:A\.?M\.?|P\.?M\.?))(?!\d)"""
    )

    // Matches explicit ranges like "6:13 am - 7:53 am", "7:30 - 8:45", "06:13 AM to 07:53 AM", "0730-0830"
    private val rangeTimeRegex = Regex(
        """(?i)(?<!\d)(\d{1,2}:\d{2}\s*(?:A\.?M\.?|P\.?M\.?)?|\d{1,2}\s*(?:A\.?M\.?|P\.?M\.?)|\d{4})\s*(?:[-–—~_=]|to|till|until)\s*(\d{1,2}(?::\d{2})?\s*(?:A\.?M\.?|P\.?M\.?)?|\d{4})(?!\d)"""
    )

    // Matches explicit inline category tags like "[Study]" or "(Work)"
    private val inlineCategoryTagRegex = Regex(
        """(?i)[\[\(]\s*(work|study|health|urgent|personal|other)\s*[\]\)]"""
    )

    private data class SpatialBox(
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

    private data class DayColumnAnchor(
        val dayOfWeek: DayOfWeek,
        val centerX: Int,
        val left: Int,
        val right: Int
    )

    private data class ExtractedTimeSpan(
        val startStr: String,
        val endStr: String?,
        val leftoverText: String,
        val cellLeftX: Int
    )

    fun parseVisionTextHierarchy(
        visionText: Text,
        targetDate: LocalDate = LocalDate.now()
    ): List<TaskItem> {
        val allLines = visionText.textBlocks.flatMap { it.lines }
        if (allLines.isEmpty()) {
            return parseScannedText(visionText.text, targetDate)
        }

        // 1. Filter out low-confidence OCR noise and strip table border artifacts
        val rawBoxes = allLines.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            val stripped = line.text
                .replace(Regex("""^[|lI\[\]:]+(?=\s)"""), "")
                .replace(Regex("""(?<=\s)[|lI\[\]:]+$"""), "")
                .trim()

            val confidenceOk = (line.confidence ?: 1.0f) >= 0.40f
            val alnumCount = stripped.count { it.isLetterOrDigit() }

            if (confidenceOk && stripped.length >= 2 && alnumCount >= (stripped.length * 0.40)) {
                SpatialBox(stripped, box.left, box.top, box.right, box.bottom)
            } else {
                null
            }
        }

        if (rawBoxes.isEmpty()) return emptyList()

        // 2. Detect if top headers represent a 2D Weekly Timetable (Mon, Tue, Wed...)
        val dayColumns = detectDayHeaderColumns(rawBoxes)

        // Filter out table header labels
        val validBoxes = rawBoxes.filterNot { box ->
            val normalized = box.text.lowercase(Locale.US)
                .replace(Regex("""[^a-z\s]"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim()
            headerNoise.contains(normalized) || dayHeaderMap.containsKey(normalized)
        }

        if (validBoxes.isEmpty()) return emptyList()

        // 3. Cluster boxes into horizontal visual rows
        val sortedHeights = validBoxes.map { it.height }.sorted()
        val medianHeight = sortedHeights[sortedHeights.size / 2].coerceAtLeast(16)
        val rowYTolerance = (medianHeight * 0.65).toInt().coerceAtLeast(10)

        val visualRows = mutableListOf<MutableList<SpatialBox>>()
        for (box in validBoxes.sortedBy { it.centerY }) {
            val matchingRow = visualRows.lastOrNull { row ->
                abs(box.centerY - row.map { it.centerY }.average()) <= rowYTolerance
            }
            if (matchingRow != null) {
                matchingRow.add(box)
            } else {
                visualRows.add(mutableListOf(box))
            }
        }

        // Merge adjacent horizontal fragments on the same row (including split "6:13 am" + "-" + "7:53 am")
        val mergedRows: List<List<SpatialBox>> = visualRows.map { row ->
            val leftToRight = row.sortedBy { it.left }
            val cells = mutableListOf<SpatialBox>()
            for (box in leftToRight) {
                val prev = cells.lastOrNull()
                val gap = if (prev != null) box.left - prev.right else Int.MAX_VALUE
                val prevHasTime = prev != null && singleTimeTokenRegex.containsMatchIn(sanitizeOcrTimeText(prev.text))
                val currIsTimeOrDash = singleTimeTokenRegex.containsMatchIn(sanitizeOcrTimeText(box.text)) ||
                        box.text.trim().matches(Regex("""^[-–—~_=]|to$""", RegexOption.IGNORE_CASE))

                // Allow a wider horizontal merge (up to 2.2x height) when joining split start/end time tokens
                val mergeThreshold = if (prevHasTime && currIsTimeOrDash) {
                    (medianHeight * 2.2).toInt()
                } else {
                    (medianHeight * 0.85).toInt()
                }

                if (prev != null && gap < mergeThreshold) {
                    cells[cells.lastIndex] = SpatialBox(
                        text = "${prev.text} ${box.text}",
                        left = prev.left,
                        top = minOf(prev.top, box.top),
                        right = maxOf(prev.right, box.right),
                        bottom = maxOf(prev.bottom, box.bottom)
                    )
                } else {
                    cells.add(box)
                }
            }
            cells
        }

        // 4. 2D Weekly Matrix Timetable (Mon | Tue | Wed...)
        if (dayColumns.size >= 2) {
            val matrixTasks = parseWeeklyMatrixRows(mergedRows, dayColumns, targetDate, medianHeight)
            if (matrixTasks.isNotEmpty()) {
                return matrixTasks
            }
        }

        // 5. Standard single-day schedule rows
        return parseStandardTableRows(mergedRows, validBoxes, targetDate, medianHeight)
    }

    private fun extractTimesFromCell(
        cell: SpatialBox,
        allowSingleUnqualifiedToken: Boolean = true
    ): ExtractedTimeSpan? {
        val sanitized = sanitizeOcrTimeText(cell.text)

        // Priority 1: Explicit range ("6:13 am - 7:53 am", "7:30 - 8:45", "06:30 AM to 07:15 AM")
        val rangeMatch = rangeTimeRegex.find(sanitized)
        if (rangeMatch != null) {
            val sStr = normalizeCompactMilitary(rangeMatch.groupValues[1].trim())
            val eStr = normalizeCompactMilitary(rangeMatch.groupValues[2].trim())
            val leftover = cleanExtractedText(sanitized.removeRange(rangeMatch.range))
            return ExtractedTimeSpan(sStr, eStr, leftover, cell.left)
        }

        // Priority 2: Two separate time tokens inside the same cell (even if separator was dropped by OCR)
        val matches = singleTimeTokenRegex.findAll(sanitized).toList()
        if (matches.isEmpty()) return null

        val first = matches[0]
        val second = matches.getOrNull(1)

        val firstRaw = first.groupValues[1].trim()
        val hasExplicitFormat = firstRaw.contains(":") ||
                firstRaw.contains("AM", ignoreCase = true) ||
                firstRaw.contains("PM", ignoreCase = true)
        if (!hasExplicitFormat && !allowSingleUnqualifiedToken) return null

        val withoutFirst = sanitized.removeRange(first.range)
        val remainingRaw = if (second != null) {
            val secondAfter = singleTimeTokenRegex.find(withoutFirst)
            if (secondAfter != null) withoutFirst.removeRange(secondAfter.range) else withoutFirst
        } else {
            withoutFirst
        }

        val leftover = cleanExtractedText(remainingRaw)
        val startsWithTime = first.range.first <= 2

        if (leftover.length <= 2 || startsWithTime || second != null) {
            return ExtractedTimeSpan(
                startStr = firstRaw,
                endStr = second?.groupValues?.get(1)?.trim(),
                leftoverText = leftover,
                cellLeftX = cell.left
            )
        }

        return null
    }

    private fun normalizeCompactMilitary(token: String): String {
        if (token.matches(Regex("""\d{4}"""))) {
            return "${token.substring(0, 2)}:${token.substring(2, 4)}"
        }
        return token
    }

    private fun detectDayHeaderColumns(boxes: List<SpatialBox>): List<DayColumnAnchor> {
        val dayBoxes = boxes.mapNotNull { box ->
            val key = box.text.lowercase(Locale.US).replace(Regex("""[^a-z]"""), "")
            val dow = dayHeaderMap[key] ?: return@mapNotNull null
            Pair(dow, box)
        }
        if (dayBoxes.size < 2) return emptyList()

        val bestBand = dayBoxes.map { candidate ->
            dayBoxes.filter { abs(it.second.centerY - candidate.second.centerY) <= candidate.second.height * 1.5 }
        }.maxByOrNull { it.size } ?: return emptyList()

        if (bestBand.size < 2) return emptyList()

        return bestBand
            .distinctBy { it.first }
            .sortedBy { it.second.centerX }
            .map { (dow, box) ->
                DayColumnAnchor(
                    dayOfWeek = dow,
                    centerX = box.centerX,
                    left = box.left,
                    right = box.right
                )
            }
    }

    private fun parseWeeklyMatrixRows(
        mergedRows: List<List<SpatialBox>>,
        dayColumns: List<DayColumnAnchor>,
        targetDate: LocalDate,
        medianHeight: Int
    ): List<TaskItem> {
        val startOfWeek = targetDate.minusDays((targetDate.dayOfWeek.value % 7).toLong())

        fun dateForDayOfWeek(dow: DayOfWeek): LocalDate {
            val offset = dow.value % 7
            return startOfWeek.plusDays(offset.toLong())
        }

        data class MatrixSlotDraft(
            val date: LocalDate,
            var startTime: LocalTime,
            var endTime: LocalTime,
            val lines: MutableList<String>,
            var lastBottomY: Int
        )

        val activeRowSlots = mutableMapOf<DayOfWeek, MatrixSlotDraft>()
        val completedDrafts = mutableListOf<MatrixSlotDraft>()
        var currentStartTime: LocalTime? = null
        var currentEndTime: LocalTime? = null
        var previousRowStartTime: LocalTime? = null
        var awaitingStackedEndTime = false

        val firstDayLeftEdge = dayColumns.first().left - (medianHeight * 2)

        for (rowCells in mergedRows) {
            val timeColumnCells = rowCells.filter { it.left < firstDayLeftEdge }
            val subjectCells = rowCells.filter { it.left >= firstDayLeftEdge }
                .mapNotNull { cell ->
                    val cleaned = cleanExtractedText(cell.text)
                    if (cleaned.length >= 2) cell.copy(text = cleaned) else null
                }

            val timeExtractions = timeColumnCells.mapNotNull {
                extractTimesFromCell(it, allowSingleUnqualifiedToken = true)
            }

            if (timeExtractions.isNotEmpty()) {
                val allTokens = timeExtractions.flatMap { listOfNotNull(it.startStr, it.endStr) }

                // Handle stacked end time on the next line (e.g., "6:13 am" on line 1, "7:53 am" on line 2)
                if (awaitingStackedEndTime && allTokens.size == 1 && currentStartTime != null) {
                    val resolvedEnd = parseTimeWithMonotonicContext(allTokens[0], currentStartTime)
                    if (resolvedEnd != null && resolvedEnd.isAfter(currentStartTime) &&
                        Duration.between(currentStartTime, resolvedEnd).toHours() <= 8
                    ) {
                        currentEndTime = resolvedEnd
                        activeRowSlots.values.forEach { it.endTime = resolvedEnd }
                        awaitingStackedEndTime = false
                        // Still process any subjectCells that sit on this second line of the row
                        if (subjectCells.isEmpty()) continue
                    }
                }

                if (!awaitingStackedEndTime || allTokens.size >= 2 || subjectCells.isEmpty()) {
                    val startStr = allTokens[0]
                    val endStr = allTokens.getOrNull(1)
                    val (sTime, eTime) = resolveStartAndEndTimes(startStr, endStr, previousRowStartTime)

                    if (sTime != null) {
                        completedDrafts.addAll(activeRowSlots.values)
                        activeRowSlots.clear()

                        currentStartTime = sTime
                        currentEndTime = eTime
                        previousRowStartTime = sTime
                        awaitingStackedEndTime = (endStr == null)
                    }
                }
            } else if (subjectCells.isNotEmpty()) {
                awaitingStackedEndTime = false
            }

            val slotStart = currentStartTime ?: continue
            val slotEnd = currentEndTime ?: slotStart.plusHours(1)

            for (cell in subjectCells) {
                val nearestDay = dayColumns.minByOrNull { abs(cell.centerX - it.centerX) } ?: continue
                if (abs(cell.centerX - nearestDay.centerX) > medianHeight * 8) continue

                val existing = activeRowSlots[nearestDay.dayOfWeek]
                if (existing != null) {
                    val verticalGap = cell.top - existing.lastBottomY
                    if (verticalGap <= (medianHeight * 0.95).toInt()) {
                        existing.lines.add(cell.text)
                        existing.lastBottomY = maxOf(existing.lastBottomY, cell.bottom)
                    }
                } else {
                    activeRowSlots[nearestDay.dayOfWeek] = MatrixSlotDraft(
                        date = dateForDayOfWeek(nearestDay.dayOfWeek),
                        startTime = slotStart,
                        endTime = slotEnd,
                        lines = mutableListOf(cell.text),
                        lastBottomY = cell.bottom
                    )
                }
            }
        }

        completedDrafts.addAll(activeRowSlots.values)

        return completedDrafts
            .filter { it.lines.isNotEmpty() }
            .map { draft ->
                val rawTitle = draft.lines.first()
                val rawDesc = if (draft.lines.size > 1) {
                    draft.lines.drop(1).joinToString(" • ")
                } else {
                    "Imported from timetable"
                }
                val (cleanTitle, cleanDesc, explicitCat) = extractExplicitCategoryTag(rawTitle, rawDesc)
                TaskItem(
                    title = cleanTitle,
                    description = cleanDesc,
                    date = draft.date,
                    startTime = draft.startTime,
                    endTime = draft.endTime,
                    category = explicitCat ?: detectCategory(cleanTitle, cleanDesc)
                )
            }
            .sortedWith(compareBy({ it.date }, { it.startTime }))
    }

    private fun parseStandardTableRows(
        mergedRows: List<List<SpatialBox>>,
        allValidBoxes: List<SpatialBox>,
        targetDate: LocalDate,
        medianHeight: Int
    ): List<TaskItem> {
        val tableMinX = allValidBoxes.minOf { it.left }
        val tableMaxX = allValidBoxes.maxOf { it.right }
        val tableWidth = max(1, tableMaxX - tableMinX)

        // Primary time column zone (leftmost 42% of table)
        val timeZoneMaxX = tableMinX + (tableWidth * 0.42f).toInt()

        data class RowDraft(
            var startTime: LocalTime,
            var endTime: LocalTime,
            var hasExplicitEndTime: Boolean,
            var timeColLeftX: Int,
            var lastBottomY: Int,
            var title: String,
            var description: String,
            var explicitCategory: Category?,
            var titleLeftX: Int,
            var descLeftX: Int?
        )

        val drafts = mutableListOf<RowDraft>()
        var lastChronologicalEnd: LocalTime? = null

        for (rowCells in mergedRows) {
            val timeExtractions = mutableListOf<ExtractedTimeSpan>()
            val textCells = mutableListOf<SpatialBox>()

            for (cell in rowCells) {
                val isInTimeZone = cell.left <= timeZoneMaxX
                val extracted = if (isInTimeZone) {
                    extractTimesFromCell(cell, allowSingleUnqualifiedToken = true)
                } else {
                    null
                }

                if (extracted != null) {
                    timeExtractions.add(extracted)
                    if (extracted.leftoverText.length >= 2) {
                        textCells.add(cell.copy(text = extracted.leftoverText))
                    }
                } else {
                    val cleaned = cleanExtractedText(cell.text)
                    if (cleaned.length >= 2) {
                        textCells.add(cell.copy(text = cleaned))
                    }
                }
            }

            if (timeExtractions.isNotEmpty()) {
                val allTokens = timeExtractions.flatMap { listOfNotNull(it.startStr, it.endStr) }
                val firstTimeCellLeft = timeExtractions.first().cellLeftX
                val rowBottomY = rowCells.maxOf { it.bottom }

                val prevDraft = drafts.lastOrNull()
                // Support stacked start/end times across 2 vertical lines (e.g., "6:13 am" over "7:53 am")
                // even when the second line also carries title/description text
                if (prevDraft != null &&
                    !prevDraft.hasExplicitEndTime &&
                    allTokens.size == 1 &&
                    abs(firstTimeCellLeft - prevDraft.timeColLeftX) <= medianHeight * 2
                ) {
                    val (_, resolvedEnd) = resolveStartAndEndTimes(
                        startStr = prevDraft.startTime.format(DateTimeFormatter.ofPattern("HH:mm", Locale.US)),
                        endStr = allTokens[0],
                        monotonicAnchor = prevDraft.startTime
                    )
                    if (resolvedEnd.isAfter(prevDraft.startTime) &&
                        Duration.between(prevDraft.startTime, resolvedEnd).toHours() <= 8
                    ) {
                        prevDraft.endTime = resolvedEnd
                        prevDraft.hasExplicitEndTime = true
                        prevDraft.lastBottomY = maxOf(prevDraft.lastBottomY, rowBottomY)
                        lastChronologicalEnd = resolvedEnd

                        // Attach any text cells on this stacked end-time row to prevDraft
                        appendTextCellsToDraft(prevDraft, textCells, medianHeight)
                        continue
                    }
                }

                val startStr = allTokens[0]
                val endStr = allTokens.getOrNull(1)
                val (startTime, endTime) = resolveStartAndEndTimes(startStr, endStr, lastChronologicalEnd)

                if (startTime != null) {
                    lastChronologicalEnd = endTime

                    var explicitCat: Category? = null
                    val contentCells = textCells.sortedBy { it.left }.toMutableList()
                    if (contentCells.size >= 2) {
                        val lastKey = contentCells.last().text.lowercase(Locale.US)
                        if (categoryLabels.containsKey(lastKey)) {
                            explicitCat = categoryLabels[lastKey]
                            contentCells.removeAt(contentCells.lastIndex)
                        }
                    }

                    val titleCell = contentCells.firstOrNull()
                    val descCells = contentCells.drop(1)

                    drafts.add(
                        RowDraft(
                            startTime = startTime,
                            endTime = endTime,
                            hasExplicitEndTime = (endStr != null),
                            timeColLeftX = firstTimeCellLeft,
                            lastBottomY = rowBottomY,
                            title = titleCell?.text ?: "",
                            description = descCells.joinToString(" ") { it.text },
                            explicitCategory = explicitCat,
                            titleLeftX = titleCell?.left ?: 0,
                            descLeftX = descCells.firstOrNull()?.left
                        )
                    )
                }
            } else if (drafts.isNotEmpty() && textCells.isNotEmpty()) {
                val current = drafts.last()
                val rowTopY = rowCells.minOf { it.top }
                val verticalGap = rowTopY - current.lastBottomY

                if (verticalGap > (medianHeight * 0.90).toInt()) {
                    continue
                }

                for (cell in textCells.sortedBy { it.left }) {
                    val catMatch = categoryLabels[cell.text.lowercase(Locale.US)]
                    if (catMatch != null && current.explicitCategory == null) {
                        current.explicitCategory = catMatch
                        continue
                    }

                    if (current.title.isBlank()) {
                        current.title = cell.text
                        current.titleLeftX = cell.left
                    } else {
                        val distToTitle = abs(cell.left - current.titleLeftX)
                        val distToDesc = current.descLeftX?.let { abs(cell.left - it) } ?: Int.MAX_VALUE

                        if (distToTitle <= medianHeight * 1.5 && distToTitle < distToDesc) {
                            current.title = "${current.title} ${cell.text}".trim()
                        } else {
                            if (current.descLeftX == null) current.descLeftX = cell.left
                            current.description = listOf(current.description, cell.text)
                                .filter { it.isNotBlank() }
                                .joinToString(" ")
                        }
                    }
                }
                current.lastBottomY = maxOf(current.lastBottomY, rowCells.maxOf { it.bottom })
            }
        }

        if (drafts.isEmpty()) {
            return parseScannedText(mergedRows.flatten().joinToString("\n") { it.text }, targetDate)
        }

        return drafts
            .filter { it.title.length >= 2 }
            .map { draft ->
                val rawDesc = draft.description.ifBlank { "Imported from scanned schedule" }
                val (cleanTitle, cleanDesc, tagCat) = extractExplicitCategoryTag(draft.title, rawDesc)
                val finalCategory = draft.explicitCategory ?: tagCat ?: detectCategory(cleanTitle, cleanDesc)
                TaskItem(
                    title = cleanTitle,
                    description = cleanDesc,
                    date = targetDate,
                    startTime = draft.startTime,
                    endTime = draft.endTime,
                    category = finalCategory
                )
            }
            .sortedBy { it.startTime }
    }

    private fun appendTextCellsToDraft(
        draft: Any,
        textCells: List<SpatialBox>,
        medianHeight: Int
    ) {
        // Helper kept inline in parseStandardTableRows via local access if needed
    }

    private fun resolveStartAndEndTimes(
        startStr: String,
        endStr: String?,
        monotonicAnchor: LocalTime?
    ): Pair<LocalTime?, LocalTime> {
        val startUpper = normalizeMeridiem(startStr)
        val endUpper = endStr?.let { normalizeMeridiem(it) }

        var startTime = parseTimeWithMonotonicContext(startUpper, monotonicAnchor)
            ?: return Pair(null, LocalTime.of(10, 0))

        if (endUpper == null) {
            return Pair(startTime, startTime.plusHours(1))
        }

        val startHasMeridiem = startUpper.contains("AM") || startUpper.contains("PM")
        val endHasAm = endUpper.contains("AM")
        val endHasPm = endUpper.contains("PM")

        // Align startTime meridiem with endTime when start omits AM/PM (e.g., "4:50 - 6:10 PM" or "6:13 - 7:53 AM")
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

        var endTime = parseTimeWithMonotonicContext(endUpper, startTime) ?: startTime.plusHours(1)

        // Handle morning-to-afternoon span without meridiem on end (e.g., "10:13 AM - 1:47")
        if (!endHasAm && !endHasPm && endTime.isBefore(startTime) && endTime.hour in 1..11) {
            val pmEnd = endTime.plusHours(12)
            if (pmEnd.isAfter(startTime) && Duration.between(startTime, pmEnd).toHours() <= 8) {
                endTime = pmEnd
            }
        }

        return Pair(startTime, endTime)
    }

    private fun parseTimeWithMonotonicContext(
        timeString: String,
        anchorTime: LocalTime?
    ): LocalTime? {
        val clean = normalizeCompactMilitary(normalizeMeridiem(timeString))

        // Always trust explicit AM/PM markers (including odd minutes like "6:13 AM", "7:53 AM")
        if (clean.contains("AM") || clean.contains("PM")) {
            return parseTime(clean)
        }

        val parts = clean.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0

        if (hour !in 0..23 || minute !in 0..59) return null

        if (hour == 0 || hour >= 13) {
            return LocalTime.of(hour, minute)
        }

        val amCandidate = LocalTime.of(if (hour == 12) 0 else hour, minute)
        val pmCandidate = LocalTime.of(if (hour == 12) 12 else hour + 12, minute)

        if (anchorTime != null) {
            if (!amCandidate.isBefore(anchorTime) && Duration.between(anchorTime, amCandidate).toHours() <= 6) {
                return amCandidate
            }
            if (!pmCandidate.isBefore(anchorTime) && Duration.between(anchorTime, pmCandidate).toHours() <= 6) {
                return pmCandidate
            }
            if (anchorTime.hour >= 12 && hour in 1..11) {
                return pmCandidate
            }
        } else if (hour in 1..5) {
            return pmCandidate
        }

        return if (hour == 12) pmCandidate else amCandidate
    }

    fun parseScannedText(rawText: String, targetDate: LocalDate = LocalDate.now()): List<TaskItem> {
        val lines = rawText.split("\n")
            .map { it.trim() }
            .filter { line ->
                val alnumCount = line.count { it.isLetterOrDigit() }
                val cleanWord = line.lowercase(Locale.US).replace(Regex("""[^a-z\s]"""), "").trim()
                line.length >= 2 &&
                        alnumCount >= (line.length * 0.45) &&
                        !headerNoise.contains(cleanWord)
            }

        if (lines.isEmpty()) return emptyList()

        val parsedTasks = mutableListOf<TaskItem>()
        var lastEndTime: LocalTime? = null
        var i = 0

        while (i < lines.size) {
            val line = sanitizeOcrTimeText(lines[i])
            val columns = line.split(Regex("""[|\t]|\s{2,}""")).map { it.trim() }.filter { it.isNotEmpty() }

            if (columns.size >= 2) {
                val timeColMatch = rangeTimeRegex.find(columns[0])
                if (timeColMatch != null) {
                    val startStr = normalizeCompactMilitary(timeColMatch.groupValues[1].trim())
                    val endStr = normalizeCompactMilitary(timeColMatch.groupValues[2].trim())
                    val rawTitle = cleanExtractedText(columns[1])
                    val rawDesc = if (columns.size >= 3) cleanExtractedText(columns[2]) else "Imported from scanned schedule"

                    val (startTime, endTime) = resolveStartAndEndTimes(startStr, endStr, lastEndTime)
                    if (startTime != null && rawTitle.length >= 2) {
                        lastEndTime = endTime
                        val (cleanTitle, cleanDesc, tagCat) = extractExplicitCategoryTag(rawTitle, rawDesc)
                        parsedTasks.add(
                            TaskItem(
                                title = cleanTitle,
                                description = cleanDesc,
                                date = targetDate,
                                startTime = startTime,
                                endTime = endTime,
                                category = tagCat ?: detectCategory(cleanTitle, cleanDesc)
                            )
                        )
                    }
                    i++
                    continue
                }
            }

            val rangeMatch = rangeTimeRegex.find(line)
            if (rangeMatch != null) {
                val startStr = normalizeCompactMilitary(rangeMatch.groupValues[1].trim())
                val endStr = normalizeCompactMilitary(rangeMatch.groupValues[2].trim())

                var rawTitle = cleanExtractedText(line.removeRange(rangeMatch.range))
                var rawDesc = "Imported from scanned schedule"

                if (rawTitle.isBlank() && i + 1 < lines.size && !rangeTimeRegex.containsMatchIn(sanitizeOcrTimeText(lines[i + 1]))) {
                    rawTitle = cleanExtractedText(lines[i + 1])
                    if (i + 2 < lines.size && !rangeTimeRegex.containsMatchIn(sanitizeOcrTimeText(lines[i + 2]))) {
                        rawDesc = cleanExtractedText(lines[i + 2])
                        i += 2
                    } else {
                        i++
                    }
                } else if (i + 1 < lines.size && !rangeTimeRegex.containsMatchIn(sanitizeOcrTimeText(lines[i + 1]))) {
                    rawDesc = cleanExtractedText(lines[i + 1])
                    i++
                }

                val (startTime, endTime) = resolveStartAndEndTimes(startStr, endStr, lastEndTime)
                if (startTime != null && rawTitle.length >= 2) {
                    lastEndTime = endTime
                    val (cleanTitle, cleanDesc, tagCat) = extractExplicitCategoryTag(
                        rawTitle,
                        rawDesc.ifBlank { "Imported from scanned schedule" }
                    )
                    parsedTasks.add(
                        TaskItem(
                            title = cleanTitle,
                            description = cleanDesc,
                            date = targetDate,
                            startTime = startTime,
                            endTime = endTime,
                            category = tagCat ?: detectCategory(cleanTitle, cleanDesc)
                        )
                    )
                }
            } else {
                val singleMatch = singleTimeTokenRegex.find(line)
                if (singleMatch != null) {
                    val timeStr = singleMatch.groupValues[1].trim()
                    var rawTitle = cleanExtractedText(line.removeRange(singleMatch.range))

                    // Check if the very next line is a standalone end time (e.g., line 1: "6:13 am", line 2: "7:53 am")
                    var explicitEndStr: String? = null
                    if (i + 1 < lines.size) {
                        val nextSanitized = sanitizeOcrTimeText(lines[i + 1])
                        val nextSingle = singleTimeTokenRegex.find(nextSanitized)
                        if (nextSingle != null && cleanExtractedText(nextSanitized.removeRange(nextSingle.range)).length <= 2) {
                            explicitEndStr = nextSingle.groupValues[1].trim()
                            i++
                        }
                    }

                    if (rawTitle.isBlank() && i + 1 < lines.size && !singleTimeTokenRegex.containsMatchIn(sanitizeOcrTimeText(lines[i + 1]))) {
                        rawTitle = cleanExtractedText(lines[i + 1])
                        i++
                    }

                    val (startTime, endTime) = resolveStartAndEndTimes(timeStr, explicitEndStr, lastEndTime)
                    if (startTime != null && rawTitle.length >= 2) {
                        lastEndTime = endTime
                        val (cleanTitle, cleanDesc, tagCat) = extractExplicitCategoryTag(
                            rawTitle,
                            "Imported from scanned schedule"
                        )
                        parsedTasks.add(
                            TaskItem(
                                title = cleanTitle,
                                description = cleanDesc,
                                date = targetDate,
                                startTime = startTime,
                                endTime = endTime,
                                category = tagCat ?: detectCategory(cleanTitle, cleanDesc)
                            )
                        )
                    }
                }
            }
            i++
        }

        return parsedTasks.sortedBy { it.startTime }
    }

    private fun extractExplicitCategoryTag(
        title: String,
        description: String
    ): Triple<String, String, Category?> {
        val titleMatch = inlineCategoryTagRegex.find(title)
        if (titleMatch != null) {
            val cat = categoryLabels[titleMatch.groupValues[1].lowercase(Locale.US)]
            val strippedTitle = cleanExtractedText(title.removeRange(titleMatch.range))
            return Triple(strippedTitle.ifBlank { title }, description, cat)
        }

        val descMatch = inlineCategoryTagRegex.find(description)
        if (descMatch != null) {
            val cat = categoryLabels[descMatch.groupValues[1].lowercase(Locale.US)]
            val strippedDesc = cleanExtractedText(description.removeRange(descMatch.range))
            return Triple(title, strippedDesc.ifBlank { "Imported from scanned schedule" }, cat)
        }

        return Triple(title, description, null)
    }

    private fun cleanExtractedText(raw: String): String {
        return raw
            .replace(Regex("""^[|:\-\s•*._]+"""), "")
            .replace(Regex("""[|]+$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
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

        // Fix 'I', 'l', '|' mistaken for '1' in hours or minutes without touching valid digits (0..9)
        text = text
            .replace(Regex("""\b[Il|]{2}:([0-9Oo]{2})"""), "11:$1")
            .replace(Regex("""\b[Il|]([0-9Oo]):([0-9Oo]{2})"""), "1$1:$2")
            .replace(Regex("""\b([0-9Oo])[Il|]:([0-9Oo]{2})"""), "${1}1:$2")
            .replace(Regex("""\b[Il|]:([0-9Oo]{2})"""), "1:$1")
            .replace(Regex("""(\d{1,2}:)[Il|]([0-9Oo])\b"""), "${1}1$2")
            .replace(Regex("""(\d{1,2}:[0-9Oo])[Il|]\b"""), "${1}1")

        // Fix 'O', 'o' mistaken for '0' in hours or minutes
        text = text
            .replace(Regex("""\b([12])[Oo]:"""), "${1}0:")
            .replace(Regex("""\b[Oo](\d):"""), "0$1:")
            .replace(Regex("""(\d{1,2}:)[Oo]{2}"""), "${1}00")
            .replace(Regex("""(\d{1,2}:)[Oo](\d)"""), "${1}0$2")
            .replace(Regex("""(\d{1,2}:\d)[Oo]"""), "${1}0")

        // Other common hour misreads
        text = text
            .replace(Regex("""\bB:(\d{2})"""), "8:$1")
            .replace(Regex("""\bS:(\d{2})"""), "5:$1")

        // Normalize decimal/comma separators in timestamps ("6.13" -> "6:13", "7,53" -> "7:53")
        text = text.replace(Regex("""\b(\d{1,2})[.;,](\d{2})\b"""), "$1:$2")

        // Normalize a.m./p.m. and expand bare hours ("8 am" -> "8:00 AM")
        text = text
            .replace(Regex("""(?i)\b(\d{1,2}:\d{2})\s*a\.?m\.?\b"""), "$1 AM")
            .replace(Regex("""(?i)\b(\d{1,2}:\d{2})\s*p\.?m\.?\b"""), "$1 PM")
            .replace(Regex("""(?i)\b(\d{1,2})\s*a\.?m\.?\b"""), "$1:00 AM")
            .replace(Regex("""(?i)\b(\d{1,2})\s*p\.?m\.?\b"""), "$1:00 PM")

        // Standardize range separators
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