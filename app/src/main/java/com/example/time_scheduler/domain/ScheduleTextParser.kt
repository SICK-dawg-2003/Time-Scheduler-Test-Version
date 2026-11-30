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
        "subject code", "subject name", "course code", "course title", "descriptive title",
        "section", "sec", "section room", "room", "room no", "room number", "bldg", "building",
        "note", "notes", "description", "category", "instructor", "units", "lec", "lab",
        "leclab units", "total units", "tot un", "daily schedule", "schedule", "timetable",
        "class schedule", "hours"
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

    // Matches any HH:MM or H:MM (including odd minutes like 6:13 am, 7:53 am) or H AM/PM
    private val singleTimeTokenRegex = Regex(
        """(?i)(?<!\d)(\d{1,2}:\d{2}\s*(?:A\.?M\.?|P\.?M\.?)?|\d{1,2}\s*(?:A\.?M\.?|P\.?M\.?))(?!\d)"""
    )

    // Matches explicit ranges like "4:50PM-6:10PM", "2:10 PM - 3:30 PM", "0730-0830"
    private val rangeTimeRegex = Regex(
        """(?i)(?<!\d)(\d{1,2}:\d{2}\s*(?:A\.?M\.?|P\.?M\.?)?|\d{1,2}\s*(?:A\.?M\.?|P\.?M\.?)|\d{4})\s*(?:[-–—~_=]|to|till|until)\s*(\d{1,2}(?::\d{2})?\s*(?:A\.?M\.?|P\.?M\.?)?|\d{4})(?!\d)"""
    )

    // Matches explicit inline category tags like "[Study]" or "(Work)"
    private val inlineCategoryTagRegex = Regex(
        """(?i)[\[\(]\s*(work|study|health|urgent|personal|other)\s*[\]\)]"""
    )

    // Matches single- or multi-word academic course codes: "CC17", "CIT22", "CIT 26", "SOC SCI 103N", "IT 101L"
    private val courseCodeRegex = Regex(
        """(?i)\b((?:[A-Z]{2,8}\s+){0,2}[A-Z]{2,6}\s*[-]?\s*\d{1,4}[A-Z]?)\b"""
    )

    // Matches compact or separated day patterns: "MWF", "TTH", "TTHSAT", "M-W-F", "SAT", "TH"
    private val dayPatternRegex = Regex(
        """(?i)(?<![A-Z0-9])((?:MON|TUES|TUE|THURS|THUR|THU|TH|WED|FRI|SAT|SUN|M|T|W|F|S)(?:\s*[/,\-&]?\s*(?:MON|TUES|TUE|THURS|THUR|THU|TH|WED|FRI|SAT|SUN|M|T|W|F|S))*)(?![A-Z0-9])"""
    )

    // Matches session modality tags like "(lab)", "(LAB)", "(LEC)"
    private val sessionTypeTagRegex = Regex(
        """(?i)[\[\(]\s*(LAB|LABORATORY|LEC|LECTURE)\s*[\]\)]"""
    )

    // Matches room identifiers like "Room M304", "S312", "FLD", "CompLab 2"
    private val roomPatternRegex = Regex(
        """(?i)\b(?:(?:room|rm\.?|bldg\.?)\s*[A-Z0-9\-]+|(?:complab|comp\s*lab|lab|cl|avr|lec)\s*[-]?\s*\d+[A-Z]?|[A-Z]{1,3}[-]?\d{3,4}[A-Z]?)\b"""
    )

    // Matches section identifiers like "CITCS 3I GROUP B", "CITCS 3O Group B", "Sec. 3A"
    private val sectionPatternRegex = Regex(
        """(?i)\b(?:(?:CITCS|BSIT|BSCS|BSIS|ACT|IT|CS)\s*\d[A-Z0-9\-]*(?:\s*GROUP\s*[A-Z0-9]+)?|(?:section|sec\.?|block|blk\.?)\s*[A-Z0-9\-]+)\b"""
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

    private data class UniversityTableColumns(
        val headerBottomY: Int,
        val codeColCenterX: Int,
        val nameColCenterX: Int,
        val scheduleColCenterX: Int,
        val sectionRoomColCenterX: Int,
        val unitsColLeftX: Int?
    )

    private data class ExtractedTimeSpan(
        val startStr: String,
        val endStr: String?,
        val leftoverText: String,
        val cellLeftX: Int
    )

    private data class ParsedScheduleSlot(
        val daysRaw: String,
        val daysOfWeek: List<DayOfWeek>,
        val startTime: LocalTime,
        val endTime: LocalTime,
        val rawTimeLabel: String,
        val sessionTag: String?,
        val sectionAndRoom: String?
    )

    private data class CourseBlockDraft(
        var subjectCode: String,
        var subjectName: String,
        var primarySectionAndRoom: String?,
        val schedules: MutableList<ParsedScheduleSlot>,
        var lastBottomY: Int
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

        val sortedHeights = rawBoxes.map { it.height }.sorted()
        val medianHeight = sortedHeights[sortedHeights.size / 2].coerceAtLeast(16)

        // 2. Check for University Student Load Table headers ("SUBJECT CODE", "SUBJECT NAME", "SCHEDULE", "SECTION & ROOM #")
        val uniColumns = detectUniversityTableColumns(rawBoxes, medianHeight)
        if (uniColumns != null) {
            val uniTasks = parseUniversityPortalTable(rawBoxes, uniColumns, targetDate, medianHeight)
            if (uniTasks.isNotEmpty()) {
                return uniTasks
            }
        }

        // 3. Detect if top headers represent a 2D Weekly Timetable (Mon, Tue, Wed...)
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

        // 4. Cluster boxes into horizontal visual rows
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

        // Merge adjacent horizontal fragments on the same row
        val mergedRows: List<List<SpatialBox>> = visualRows.map { row ->
            val leftToRight = row.sortedBy { it.left }
            val cells = mutableListOf<SpatialBox>()
            for (box in leftToRight) {
                val prev = cells.lastOrNull()
                val gap = if (prev != null) box.left - prev.right else Int.MAX_VALUE
                val prevHasTime = prev != null && singleTimeTokenRegex.containsMatchIn(sanitizeOcrTimeText(prev.text))
                val currIsTimeOrDash = singleTimeTokenRegex.containsMatchIn(sanitizeOcrTimeText(box.text)) ||
                        box.text.trim().matches(Regex("""^[-–—~_=]|to$""", RegexOption.IGNORE_CASE))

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

        // 5. 2D Weekly Matrix Timetable (Mon | Tue | Wed...)
        if (dayColumns.size >= 2) {
            val matrixTasks = parseWeeklyMatrixRows(mergedRows, dayColumns, targetDate, medianHeight)
            if (matrixTasks.isNotEmpty()) {
                return matrixTasks
            }
        }

        // 6. Unheadered Academic Course Rows (e.g., pasted text or cropped schedule without header row)
        val academicTasks = parseAcademicCourseRows(mergedRows, targetDate)
        if (academicTasks.isNotEmpty()) {
            return academicTasks
        }

        // 7. Standard single-day schedule rows
        return parseStandardTableRows(mergedRows, validBoxes, targetDate, medianHeight)
    }

    /**
     * Detects the 4-column university load header band:
     * SUBJECT CODE | SUBJECT NAME | SCHEDULE | SECTION & ROOM #
     */
    private fun detectUniversityTableColumns(
        boxes: List<SpatialBox>,
        medianHeight: Int
    ): UniversityTableColumns? {
        val codeHeader = boxes.find {
            val norm = it.text.uppercase(Locale.US)
            norm.contains("SUBJECT CODE") || norm.contains("COURSE CODE")
        } ?: return null

        val bandBoxes = boxes.filter { abs(it.centerY - codeHeader.centerY) <= medianHeight * 2 }
        val nameHeader = bandBoxes.find {
            val norm = it.text.uppercase(Locale.US)
            norm.contains("SUBJECT NAME") || norm.contains("COURSE TITLE") || norm.contains("DESCRIPTIVE")
        } ?: return null

        val scheduleHeader = bandBoxes.find {
            it.text.uppercase(Locale.US).contains("SCHEDULE")
        } ?: return null

        val sectionRoomHeader = bandBoxes.find {
            val norm = it.text.uppercase(Locale.US)
            norm.contains("SECTION") || norm.contains("ROOM")
        }

        val unitsHeader = bandBoxes.find {
            val norm = it.text.uppercase(Locale.US)
            norm.contains("UNIT") || norm.contains("LEC/LAB")
        }

        val headerBottom = bandBoxes.maxOf { it.bottom }
        val fallbackSectionX = scheduleHeader.centerX + (scheduleHeader.centerX - nameHeader.centerX)

        return UniversityTableColumns(
            headerBottomY = headerBottom,
            codeColCenterX = codeHeader.centerX,
            nameColCenterX = nameHeader.centerX,
            scheduleColCenterX = scheduleHeader.centerX,
            sectionRoomColCenterX = sectionRoomHeader?.centerX ?: fallbackSectionX,
            unitsColLeftX = unitsHeader?.left
        )
    }

    /**
     * Parses a 4-column Student Load & Schedule table using X-column anchors so multi-line
     * Subject Names, wrapped schedules ("TTHSAT 3:30PM-" + "4:50PM(lab)"), and dual-schedule
     * courses (Lecture + Lab) map accurately to Task Title and Notes/Description.
     */
    private fun parseUniversityPortalTable(
        rawBoxes: List<SpatialBox>,
        cols: UniversityTableColumns,
        targetDate: LocalDate,
        medianHeight: Int
    ): List<TaskItem> {
        // Keep only boxes below the header row and left of the LEC/LAB UNITS column
        val bodyBoxes = rawBoxes.filter { box ->
            val belowHeader = box.top >= cols.headerBottomY - (medianHeight / 3)
            val beforeUnits = cols.unitsColLeftX == null || box.centerX < cols.unitsColLeftX
            val isFooter = box.text.uppercase(Locale.US).contains("TOTAL LOAD UNITS")
            belowHeader && beforeUnits && !isFooter
        }.sortedBy { it.top }

        if (bodyBoxes.isEmpty()) return emptyList()

        // Column X boundaries derived from midpoints between header centers
        val codeToNameBoundary = (cols.codeColCenterX + cols.nameColCenterX) / 2
        val nameToScheduleBoundary = (cols.nameColCenterX + cols.scheduleColCenterX) / 2
        val scheduleToSectionBoundary = (cols.scheduleColCenterX + cols.sectionRoomColCenterX) / 2

        val codeBoxes = mutableListOf<SpatialBox>()
        val nameBoxes = mutableListOf<SpatialBox>()
        val scheduleBoxes = mutableListOf<SpatialBox>()
        val sectionBoxes = mutableListOf<SpatialBox>()

        for (box in bodyBoxes) {
            when {
                box.centerX < codeToNameBoundary -> codeBoxes.add(box)
                box.centerX < nameToScheduleBoundary -> nameBoxes.add(box)
                box.centerX < scheduleToSectionBoundary -> scheduleBoxes.add(box)
                else -> sectionBoxes.add(box)
            }
        }

        if (codeBoxes.isEmpty() || scheduleBoxes.isEmpty()) return emptyList()

        // Merge multi-line Subject Codes if a code wraps (rare, e.g., "SOC SCI" over "103N")
        val mergedCodeBoxes = mutableListOf<SpatialBox>()
        for (box in codeBoxes.sortedBy { it.top }) {
            val prev = mergedCodeBoxes.lastOrNull()
            if (prev != null && (box.top - prev.bottom) <= medianHeight * 0.75) {
                mergedCodeBoxes[mergedCodeBoxes.lastIndex] = SpatialBox(
                    text = "${prev.text} ${box.text}".trim(),
                    left = minOf(prev.left, box.left),
                    top = prev.top,
                    right = maxOf(prev.right, box.right),
                    bottom = box.bottom
                )
            } else {
                mergedCodeBoxes.add(box)
            }
        }

        val startOfWeek = targetDate.minusDays((targetDate.dayOfWeek.value % 7).toLong())
        fun dateForDayOfWeek(dow: DayOfWeek): LocalDate {
            val offset = dow.value % 7
            return startOfWeek.plusDays(offset.toLong())
        }

        val results = mutableListOf<TaskItem>()

        for (i in mergedCodeBoxes.indices) {
            val codeBox = mergedCodeBoxes[i]
            val bandTop = codeBox.top - medianHeight
            val bandBottom = if (i + 1 < mergedCodeBoxes.size) {
                mergedCodeBoxes[i + 1].top - (medianHeight / 2)
            } else {
                Int.MAX_VALUE
            }

            val rowNameLines = nameBoxes
                .filter { it.centerY in bandTop..bandBottom }
                .sortedBy { it.top }
                .map { cleanSubjectTitle(it.text) }
                .filter { it.isNotBlank() }

            val rowScheduleLines = scheduleBoxes
                .filter { it.centerY in bandTop..bandBottom }
                .sortedBy { it.top }
                .map { it.text.trim() }
                .filter { it.isNotBlank() }

            val rowSectionLines = sectionBoxes
                .filter { it.centerY in bandTop..bandBottom }
                .sortedBy { it.top }
                .map { it.text.trim() }
                .filter { it.isNotBlank() }

            val subjectCode = codeBox.text.replace(Regex("""\s+"""), " ").uppercase(Locale.US).trim()
            val subjectName = rowNameLines.joinToString(" ").trim()
            val taskTitle = buildCourseTitle(subjectCode, subjectName)

            // Reconstruct wrapped schedule lines inside this cell (e.g., "TTHSAT 3:30PM-" + "4:50PM(lab)")
            val combinedScheduleText = reconstructWrappedScheduleLines(rowScheduleLines)
            val scheduleSlots = extractAllScheduleSlotsFromText(
                sanitizeOcrTimeText(combinedScheduleText),
                monotonicAnchor = null
            )

            // Pair each schedule slot with its corresponding Section & Room line (Lecture vs Lab)
            val baseSectionPrefix = rowSectionLines.firstOrNull()?.substringBefore("/")?.trim()

            scheduleSlots.forEachIndexed { slotIdx, slot ->
                val rawSecRoomLine = rowSectionLines.getOrNull(slotIdx) ?: rowSectionLines.firstOrNull()
                val formattedSecRoom = formatSectionAndRoomForSlot(
                    rawLine = rawSecRoomLine,
                    baseSectionPrefix = baseSectionPrefix,
                    sessionTag = slot.sessionTag
                )

                val description = buildPortalCourseDescription(slot, formattedSecRoom)
                val targetDates = if (slot.daysOfWeek.isNotEmpty()) {
                    slot.daysOfWeek.map { dateForDayOfWeek(it) }
                } else {
                    listOf(targetDate)
                }

                for (date in targetDates) {
                    results.add(
                        TaskItem(
                            title = taskTitle,
                            description = description,
                            date = date,
                            startTime = slot.startTime,
                            endTime = slot.endTime,
                            category = Category.STUDY
                        )
                    )
                }
            }
        }

        return results.sortedWith(compareBy({ it.date }, { it.startTime }, { it.title }))
    }

    /**
     * Joins wrapped schedule lines inside a single cell (such as "TTHSAT 3:30PM-" followed by "4:50PM(lab)")
     * while separating distinct schedule entries with " | ".
     */
    private fun reconstructWrappedScheduleLines(lines: List<String>): String {
        if (lines.isEmpty()) return ""
        val merged = mutableListOf<String>()
        for (line in lines) {
            val prev = merged.lastOrNull()
            val prevEndsWithHyphen = prev != null && prev.trimEnd().endsWith("-")
            val prevHasIncompleteRange = prev != null && !rangeTimeRegex.containsMatchIn(sanitizeOcrTimeText(prev))
            val currStartsWithTime = singleTimeTokenRegex.find(sanitizeOcrTimeText(line))?.range?.first == 0

            if (prev != null && (prevEndsWithHyphen || (prevHasIncompleteRange && currStartsWithTime))) {
                merged[merged.lastIndex] = "${prev.trimEnd()}${line.trimStart()}"
            } else {
                merged.add(line.trim())
            }
        }
        return merged.joinToString(" | ")
    }

    /**
     * Combines inherited section prefix when the second line of SECTION & ROOM # only lists the lab room
     * (e.g., line 1 = "CITCS 3I GROUP B/FLD", line 2 = "FLD(lab)" -> "CITCS 3I GROUP B/FLD(lab)").
     */
    private fun formatSectionAndRoomForSlot(
        rawLine: String?,
        baseSectionPrefix: String?,
        sessionTag: String?
    ): String? {
        val clean = rawLine?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (clean.contains("/")) return clean

        val inheritedSec = baseSectionPrefix?.takeIf {
            it.isNotBlank() && !it.equals(clean, ignoreCase = true)
        }
        val combined = if (inheritedSec != null) "$inheritedSec/$clean" else clean

        return if (sessionTag == "LAB" && !combined.contains("lab", ignoreCase = true)) {
            "$combined(lab)"
        } else {
            combined
        }
    }

    private fun buildPortalCourseDescription(
        slot: ParsedScheduleSlot,
        sectionAndRoom: String?
    ): String {
        val schedulePart = buildString {
            if (slot.daysRaw.isNotBlank()) {
                append(slot.daysRaw)
                append(" ")
            }
            append(slot.rawTimeLabel)
            if (!slot.sessionTag.isNullOrBlank()) {
                append(" (${slot.sessionTag})")
            }
        }.trim()

        return listOfNotNull(
            schedulePart.takeIf { it.isNotBlank() },
            sectionAndRoom?.takeIf { it.isNotBlank() }
        ).joinToString(" | ")
    }

    /**
     * Fallback academic parser when a schedule is pasted as plain text or cropped without table headers.
     */
    private fun parseAcademicCourseRows(
        mergedRows: List<List<SpatialBox>>,
        targetDate: LocalDate
    ): List<TaskItem> {
        val rowTexts = mergedRows.map { row ->
            val combined = row.sortedBy { it.left }.joinToString(" | ") { it.text.trim() }
            Pair(combined, row.maxOf { it.bottom })
        }

        val hasCourseCode = rowTexts.any { courseCodeRegex.containsMatchIn(it.first) }
        val hasRangeTime = rowTexts.any { rangeTimeRegex.containsMatchIn(sanitizeOcrTimeText(it.first)) }
        if (!hasCourseCode || !hasRangeTime) return emptyList()

        val courseBlocks = mutableListOf<CourseBlockDraft>()
        var lastEndTime: LocalTime? = null

        for ((rawRow, bottomY) in rowTexts) {
            val sanitized = sanitizeOcrTimeText(rawRow)
            val scheduleSlots = extractAllScheduleSlotsFromText(sanitized, lastEndTime)
            if (scheduleSlots.isNotEmpty()) {
                lastEndTime = scheduleSlots.last().endTime
            }

            val strippedForSubject = stripScheduleFragments(rawRow)
            val codeMatch = courseCodeRegex.find(strippedForSubject)
            val sectionFromRow = extractSectionToken(strippedForSubject)
            val roomFromRow = extractRoomToken(strippedForSubject)
            val combinedSecRoom = listOfNotNull(sectionFromRow, roomFromRow)
                .joinToString("/")
                .takeIf { it.isNotBlank() }

            if (codeMatch != null) {
                val subjectCode = codeMatch.groupValues[1]
                    .replace(Regex("""\s+"""), " ")
                    .uppercase(Locale.US)
                    .trim()

                var remainder = strippedForSubject.removeRange(codeMatch.range)
                sectionFromRow?.let { sec -> remainder = remainder.replace(sec, " ", ignoreCase = true) }
                roomFromRow?.let { rm -> remainder = remainder.replace(rm, " ", ignoreCase = true) }

                val subjectName = cleanSubjectTitle(remainder)

                courseBlocks.add(
                    CourseBlockDraft(
                        subjectCode = subjectCode,
                        subjectName = subjectName,
                        primarySectionAndRoom = combinedSecRoom,
                        schedules = scheduleSlots.toMutableList(),
                        lastBottomY = bottomY
                    )
                )
            } else if (courseBlocks.isNotEmpty()) {
                val currentCourse = courseBlocks.last()
                if (scheduleSlots.isNotEmpty()) {
                    val enrichedSlots = scheduleSlots.map { slot ->
                        slot.copy(sectionAndRoom = slot.sectionAndRoom ?: combinedSecRoom ?: currentCourse.primarySectionAndRoom)
                    }
                    currentCourse.schedules.addAll(enrichedSlots)
                    currentCourse.lastBottomY = bottomY
                } else {
                    val extraName = cleanSubjectTitle(strippedForSubject)
                    if (extraName.length >= 3 && !extraName.matches(Regex("""^[\d./\s]+$"""))) {
                        currentCourse.subjectName = listOf(currentCourse.subjectName, extraName)
                            .filter { it.isNotBlank() }
                            .joinToString(" ")
                    }
                    currentCourse.lastBottomY = bottomY
                }
            }
        }

        val validBlocks = courseBlocks.filter { it.schedules.isNotEmpty() }
        if (validBlocks.isEmpty()) return emptyList()

        val startOfWeek = targetDate.minusDays((targetDate.dayOfWeek.value % 7).toLong())
        fun dateForDayOfWeek(dow: DayOfWeek): LocalDate {
            val offset = dow.value % 7
            return startOfWeek.plusDays(offset.toLong())
        }

        val results = mutableListOf<TaskItem>()
        for (block in validBlocks) {
            val formattedTitle = buildCourseTitle(block.subjectCode, block.subjectName)
            for (slot in block.schedules) {
                val secRoom = slot.sectionAndRoom ?: block.primarySectionAndRoom
                val formattedDescription = buildPortalCourseDescription(slot, secRoom)
                val targetDates = if (slot.daysOfWeek.isNotEmpty()) {
                    slot.daysOfWeek.map { dateForDayOfWeek(it) }
                } else {
                    listOf(targetDate)
                }

                for (date in targetDates) {
                    results.add(
                        TaskItem(
                            title = formattedTitle,
                            description = formattedDescription,
                            date = date,
                            startTime = slot.startTime,
                            endTime = slot.endTime,
                            category = Category.STUDY
                        )
                    )
                }
            }
        }

        return results.sortedWith(compareBy({ it.date }, { it.startTime }, { it.title }))
    }

    /**
     * Recognizes day + time ranges such as:
     * - "MWF 2:10PM-3:30PM"
     * - "TTH 4:50PM-6:10PM"
     * - "TTHSAT 3:30PM-4:50PM(lab)"
     * Splits multiple schedules inside the same cell into separate [ParsedScheduleSlot] objects.
     */
    private fun extractAllScheduleSlotsFromText(
        sanitizedText: String,
        monotonicAnchor: LocalTime?
    ): List<ParsedScheduleSlot> {
        val rangeMatches = rangeTimeRegex.findAll(sanitizedText).toList()
        if (rangeMatches.isEmpty()) return emptyList()

        val slots = mutableListOf<ParsedScheduleSlot>()
        var runningAnchor = monotonicAnchor

        for (idx in rangeMatches.indices) {
            val match = rangeMatches[idx]
            val prevEnd = if (idx == 0) 0 else rangeMatches[idx - 1].range.last + 1
            val nextStart = if (idx + 1 < rangeMatches.size) rangeMatches[idx + 1].range.first else sanitizedText.length

            val beforeSlice = sanitizedText.substring(prevEnd, match.range.first)
            val afterSlice = sanitizedText.substring(match.range.last + 1, nextStart)

            val startStr = normalizeCompactMilitary(match.groupValues[1].trim())
            val endStr = normalizeCompactMilitary(match.groupValues[2].trim())
            val (startTime, endTime) = resolveStartAndEndTimes(startStr, endStr, runningAnchor)
            if (startTime == null) continue
            runningAnchor = endTime

            val dayMatchesBefore = dayPatternRegex.findAll(beforeSlice).toList()
            val matchedDaysStr = dayMatchesBefore.lastOrNull()?.groupValues?.get(1)?.trim() ?: ""
            val parsedDays = parseAcademicDaysToken(matchedDaysStr)

            val sessionTagMatch = sessionTypeTagRegex.find(afterSlice)
            val sessionTag = sessionTagMatch?.groupValues?.get(1)?.uppercase(Locale.US)?.let {
                if (it.startsWith("LAB")) "LAB" else "LEC"
            }

            val timeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
            val rawTimeLabel = "${startTime.format(timeFormatter)} - ${endTime.format(timeFormatter)}"

            slots.add(
                ParsedScheduleSlot(
                    daysRaw = matchedDaysStr.uppercase(Locale.US).replace(Regex("""\s+"""), ""),
                    daysOfWeek = parsedDays,
                    startTime = startTime,
                    endTime = endTime,
                    rawTimeLabel = rawTimeLabel,
                    sessionTag = sessionTag,
                    sectionAndRoom = null
                )
            )
        }

        return slots
    }

    /**
     * Expands compact or delimited academic day codes ("MWF", "TTH", "TTHSAT", "SAT", "TH")
     * into distinct [DayOfWeek] values.
     */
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

    private fun stripScheduleFragments(rawRow: String): String {
        var cleaned = sanitizeOcrTimeText(rawRow)
        cleaned = rangeTimeRegex.replace(cleaned, " ")
        cleaned = sessionTypeTagRegex.replace(cleaned, " ")
        cleaned = dayPatternRegex.replace(cleaned) { match ->
            val token = match.groupValues[1].trim()
            if (parseAcademicDaysToken(token).isNotEmpty()) " " else match.value
        }
        return cleaned.replace("|", " ").replace(Regex("""\s+"""), " ").trim()
    }

    private fun extractRoomToken(text: String): String? {
        val matches = roomPatternRegex.findAll(text).toList()
        for (m in matches) {
            val candidate = m.value.trim()
            if (!courseCodeRegex.matches(candidate) ||
                candidate.startsWith("Room", ignoreCase = true) ||
                candidate.startsWith("Rm", ignoreCase = true) ||
                candidate.contains("Lab", ignoreCase = true)
            ) {
                return candidate
            }
        }
        return null
    }

    private fun extractSectionToken(text: String): String? {
        val match = sectionPatternRegex.find(text) ?: return null
        val candidate = match.value.trim()
        if (courseCodeRegex.matches(candidate)) return null
        return candidate
    }

    private fun cleanSubjectTitle(raw: String): String {
        return raw
            .replace(Regex("""\b\d+(\.\d+)?\s*(units?|hrs?|hours?)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""^[|:\-\s•*._/]+"""), "")
            .replace(Regex("""[|:\-\s•*._/]+$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun buildCourseTitle(subjectCode: String, subjectName: String): String {
        return if (subjectName.isNotBlank()) {
            "$subjectCode — $subjectName"
        } else {
            subjectCode
        }
    }

    private fun extractTimesFromCell(
        cell: SpatialBox,
        allowSingleUnqualifiedToken: Boolean = true
    ): ExtractedTimeSpan? {
        val sanitized = sanitizeOcrTimeText(cell.text)

        val rangeMatch = rangeTimeRegex.find(sanitized)
        if (rangeMatch != null) {
            val sStr = normalizeCompactMilitary(rangeMatch.groupValues[1].trim())
            val eStr = normalizeCompactMilitary(rangeMatch.groupValues[2].trim())
            val leftover = cleanExtractedText(sanitized.removeRange(rangeMatch.range))
            return ExtractedTimeSpan(sStr, eStr, leftover, cell.left)
        }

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

                if (awaitingStackedEndTime && allTokens.size == 1 && currentStartTime != null) {
                    val resolvedEnd = parseTimeWithMonotonicContext(allTokens[0], currentStartTime)
                    if (resolvedEnd != null && resolvedEnd.isAfter(currentStartTime) &&
                        Duration.between(currentStartTime, resolvedEnd).toHours() <= 8
                    ) {
                        currentEndTime = resolvedEnd
                        activeRowSlots.values.forEach { it.endTime = resolvedEnd }
                        awaitingStackedEndTime = false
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
                    draft.lines.drop(1).joinToString(" | ")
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

        val pseudoRows = lines.mapIndexed { idx, line ->
            listOf(SpatialBox(line, 0, idx * 30, 500, (idx + 1) * 30))
        }
        val academicFromText = parseAcademicCourseRows(pseudoRows, targetDate)
        if (academicFromText.isNotEmpty()) {
            return academicFromText
        }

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