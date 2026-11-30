package com.example.time_scheduler.ui.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Title
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.time_scheduler.data.Category
import com.example.time_scheduler.data.TaskItem
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.UUID

@Composable
fun TaskDialog(
    initialTask: TaskItem? = null,
    selectedDate: LocalDate,
    onDismiss: () -> Unit,
    onSaveTask: (TaskItem) -> Unit,
    onSaveRecurringTasks: ((List<TaskItem>) -> Unit)? = null
) {
    var title by remember { mutableStateOf(initialTask?.title ?: "") }
    var description by remember { mutableStateOf(initialTask?.description ?: "") }
    var startHour by remember { mutableIntStateOf(initialTask?.startTime?.hour ?: 9) }
    var startMinute by remember { mutableIntStateOf(initialTask?.startTime?.minute ?: 0) }
    var endHour by remember { mutableIntStateOf(initialTask?.endTime?.hour ?: 10) }
    var endMinute by remember { mutableIntStateOf(initialTask?.endTime?.minute ?: 0) }
    var selectedCategory by remember { mutableStateOf(initialTask?.category ?: Category.WORK) }
    var bufferMinutes by remember { mutableIntStateOf(initialTask?.bufferMinutes ?: 15) }
    var leadTimeMinutes by remember { mutableIntStateOf(initialTask?.leadTimeMinutes ?: 15) }

    // Repeat & Specified Days state
    val anchorDate = initialTask?.date ?: selectedDate
    var selectedDays by remember { mutableStateOf(setOf(anchorDate.dayOfWeek)) }
    var repeatEveryWeek by remember { mutableStateOf(false) }
    var repeatWeeks by remember { mutableIntStateOf(4) }
    var isCustomWeeks by remember { mutableStateOf(false) }
    var customWeeksText by remember { mutableStateOf("4") }

    var isCategoryDropdownOpen by remember { mutableStateOf(false) }
    var activeCustomTimeTarget by remember { mutableStateOf<String?>(null) } // "START" or "END"

    val timeFormatter = remember { DateTimeFormatter.ofPattern("h:mm a") }
    val shortDateFormatter = remember { DateTimeFormatter.ofPattern("MMM d", Locale.US) }

    val dayButtons = listOf(
        DayOfWeek.MONDAY to "M",
        DayOfWeek.TUESDAY to "T",
        DayOfWeek.WEDNESDAY to "W",
        DayOfWeek.THURSDAY to "Th",
        DayOfWeek.FRIDAY to "F",
        DayOfWeek.SATURDAY to "S",
        DayOfWeek.SUNDAY to "Su"
    )

    val effectiveWeeks = if (isCustomWeeks) {
        (customWeeksText.toIntOrNull() ?: 0).coerceIn(0, 52)
    } else {
        repeatWeeks
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (initialTask == null) "Schedule New Task" else "Edit Task",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Task Title") },
                    leadingIcon = { Icon(Icons.Default.Title, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description / Notes") },
                    leadingIcon = { Icon(Icons.Default.Description, contentDescription = null) },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                // Category Selector
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { isCategoryDropdownOpen = true }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Category, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(12.dp))
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(selectedCategory.color)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Category: ${selectedCategory.displayName}",
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    DropdownMenu(
                        expanded = isCategoryDropdownOpen,
                        onDismissRequest = { isCategoryDropdownOpen = false }
                    ) {
                        Category.entries.forEach { category ->
                            DropdownMenuItem(
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(category.color)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(category.displayName)
                                    }
                                },
                                onClick = {
                                    selectedCategory = category
                                    isCategoryDropdownOpen = false
                                }
                            )
                        }
                    }
                }

                // Arrow Steppers + Direct Custom Time Input
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Start Time Controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.AccessTime, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Start Time:", fontWeight = FontWeight.SemiBold)
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    val time = LocalTime.of(startHour, startMinute).minusMinutes(15)
                                    startHour = time.hour
                                    startMinute = time.minute
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                    contentDescription = "Decrease Start Time",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }

                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .clickable { activeCustomTimeTarget = "START" }
                                    .padding(horizontal = 2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = LocalTime.of(startHour, startMinute).format(timeFormatter),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = "Edit Custom Time",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = {
                                    val time = LocalTime.of(startHour, startMinute).plusMinutes(15)
                                    startHour = time.hour
                                    startMinute = time.minute
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = "Increase Start Time",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    // End Time Controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.AccessTime, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("End Time:", fontWeight = FontWeight.SemiBold)
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    val time = LocalTime.of(endHour, endMinute).minusMinutes(15)
                                    endHour = time.hour
                                    endMinute = time.minute
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                    contentDescription = "Decrease End Time",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }

                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .clickable { activeCustomTimeTarget = "END" }
                                    .padding(horizontal = 2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = LocalTime.of(endHour, endMinute).format(timeFormatter),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = "Edit Custom Time",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = {
                                    val time = LocalTime.of(endHour, endMinute).plusMinutes(15)
                                    endHour = time.hour
                                    endMinute = time.minute
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = "Increase End Time",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                // Specified Days Picker (Mon, Tue, Wed, Thu, Fri, Sat, Sun) + Alternating Presets
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Specified Days",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val mwf = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
                            val tths = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY, DayOfWeek.SATURDAY)

                            FilterChip(
                                selected = selectedDays == mwf,
                                onClick = { selectedDays = mwf },
                                label = { Text("MWF", fontSize = 11.sp) }
                            )
                            FilterChip(
                                selected = selectedDays == tths,
                                onClick = { selectedDays = tths },
                                label = { Text("TThS", fontSize = 11.sp) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        dayButtons.forEach { (dow, label) ->
                            val isSelected = selectedDays.contains(dow)
                            Surface(
                                shape = CircleShape,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        selectedDays = if (isSelected) {
                                            if (selectedDays.size > 1) selectedDays - dow else selectedDays
                                        } else {
                                            selectedDays + dow
                                        }
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = label,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Tickbox: Repeat Every Week + Preset Chips (greyed out when Custom is ticked) + Custom Input Below
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (repeatEveryWeek) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { repeatEveryWeek = !repeatEveryWeek }
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = repeatEveryWeek,
                                onCheckedChange = { repeatEveryWeek = it }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text(
                                    text = "Repeat Every Week",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = if (repeatEveryWeek) {
                                        val displayWks = if (effectiveWeeks > 0) effectiveWeeks else 1
                                        "Repeats for $displayWks ${if (displayWks == 1) "week" else "weeks"} starting ${anchorDate.format(shortDateFormatter)}"
                                    } else {
                                        "Applies to selected days this week only"
                                    },
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (repeatEveryWeek) {
                            // Preset week chips (greyed out when Custom is checked)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (isCustomWeeks) 0.45f else 1f),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(4 to "4 Wks", 12 to "12 Wks", 18 to "18 Wks").forEach { (weeks, label) ->
                                    FilterChip(
                                        selected = !isCustomWeeks && repeatWeeks == weeks,
                                        enabled = !isCustomWeeks,
                                        onClick = {
                                            repeatWeeks = weeks
                                            customWeeksText = weeks.toString()
                                        },
                                        label = {
                                            Text(
                                                text = label,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            // Custom tickbox
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        isCustomWeeks = !isCustomWeeks
                                        if (isCustomWeeks && customWeeksText.isBlank()) {
                                            customWeeksText = repeatWeeks.toString()
                                        }
                                    }
                            ) {
                                Checkbox(
                                    checked = isCustomWeeks,
                                    onCheckedChange = { checked ->
                                        isCustomWeeks = checked
                                        if (checked && customWeeksText.isBlank()) {
                                            customWeeksText = repeatWeeks.toString()
                                        }
                                    }
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Custom",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            // Custom weeks input box underneath when Custom is checked
                            if (isCustomWeeks) {
                                OutlinedTextField(
                                    value = customWeeksText,
                                    onValueChange = { input ->
                                        val digits = input.filter { it.isDigit() }.take(2)
                                        customWeeksText = digits
                                        digits.toIntOrNull()?.let { parsed ->
                                            if (parsed >= 1) {
                                                repeatWeeks = parsed.coerceIn(1, 52)
                                            }
                                        }
                                    },
                                    label = { Text("Custom Number of Weeks (1–52)") },
                                    placeholder = { Text("e.g. 6") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank() &&
                        selectedDays.isNotEmpty() &&
                        (!repeatEveryWeek || !isCustomWeeks || (customWeeksText.toIntOrNull() ?: 0) in 1..52),
                onClick = {
                    val startTime = LocalTime.of(startHour, startMinute)
                    val endTime = LocalTime.of(endHour, endMinute)
                    val safeEndTime = if (endTime.isBefore(startTime)) startTime.plusHours(1) else endTime

                    val baseTask = (initialTask ?: TaskItem(
                        title = title,
                        startTime = startTime,
                        endTime = safeEndTime,
                        date = anchorDate
                    )).copy(
                        title = title,
                        description = description,
                        startTime = startTime,
                        endTime = safeEndTime,
                        category = selectedCategory,
                        bufferMinutes = bufferMinutes,
                        leadTimeMinutes = leadTimeMinutes,
                        date = anchorDate
                    )

                    val finalWeeks = if (repeatEveryWeek) {
                        if (isCustomWeeks) {
                            (customWeeksText.toIntOrNull() ?: 1).coerceIn(1, 52)
                        } else {
                            repeatWeeks
                        }
                    } else {
                        1
                    }

                    val generatedTasks = expandIndividualTaskOccurrences(
                        baseTask = baseTask,
                        anchorDate = anchorDate,
                        selectedDays = selectedDays,
                        weeksCount = finalWeeks
                    )

                    if (generatedTasks.size > 1 && onSaveRecurringTasks != null) {
                        onSaveRecurringTasks(generatedTasks)
                    } else {
                        onSaveTask(generatedTasks.firstOrNull() ?: baseTask)
                    }
                }
            ) {
                Text("Save", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )

    // Custom Direct Time Entry Modal Dialog
    activeCustomTimeTarget?.let { target ->
        val currentHour = if (target == "START") startHour else endHour
        val currentMin = if (target == "START") startMinute else endMinute

        CustomTimePickerDialog(
            initialHour = currentHour,
            initialMinute = currentMin,
            title = if (target == "START") "Set Custom Start Time" else "Set Custom End Time",
            onDismiss = { activeCustomTimeTarget = null },
            onTimeSet = { h, m ->
                if (target == "START") {
                    startHour = h
                    startMinute = m
                } else {
                    endHour = h
                    endMinute = m
                }
            }
        )
    }
}

/**
 * Generates task occurrences across [selectedDays] for [weeksCount] weeks starting from [anchorDate]'s week.
 * Preserves [baseTask.id] on the primary anchor day so editing an existing task updates it in place.
 */
private fun expandIndividualTaskOccurrences(
    baseTask: TaskItem,
    anchorDate: LocalDate,
    selectedDays: Set<DayOfWeek>,
    weeksCount: Int
): List<TaskItem> {
    val weekSunday = anchorDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
    val orderedDays = selectedDays.sortedBy { it.value % 7 }
    val occurrences = mutableListOf<TaskItem>()
    var keptOriginalId = false

    for (weekIdx in 0 until weeksCount.coerceAtLeast(1)) {
        val currentWeekSunday = weekSunday.plusWeeks(weekIdx.toLong())
        for (dow in orderedDays) {
            val targetDate = currentWeekSunday.plusDays((dow.value % 7).toLong())
            val isPrimarySlot = !keptOriginalId && (targetDate == anchorDate || (weekIdx == 0 && dow == orderedDays.first()))
            if (isPrimarySlot) {
                keptOriginalId = true
                occurrences.add(baseTask.copy(date = targetDate))
            } else {
                occurrences.add(
                    baseTask.copy(
                        id = UUID.randomUUID().toString(),
                        date = targetDate
                    )
                )
            }
        }
    }

    return occurrences.sortedWith(compareBy({ it.date }, { it.startTime }))
}

/**
 * Converts a 24-hour value (0..23) into a Pair(hour12: 1..12, isPm: Boolean).
 */
fun to12HourComponents(hour24: Int): Pair<Int, Boolean> {
    val clamped = hour24.coerceIn(0, 23)
    val isPm = clamped >= 12
    val hour12 = when {
        clamped == 0 -> 12
        clamped > 12 -> clamped - 12
        else -> clamped
    }
    return Pair(hour12, isPm)
}

/**
 * Converts a 12-hour value (1..12) and AM/PM flag back into a 24-hour value (0..23).
 */
fun to24Hour(hour12: Int, isPm: Boolean): Int {
    val clamped = hour12.coerceIn(1, 12)
    return when {
        isPm && clamped != 12 -> clamped + 12
        !isPm && clamped == 12 -> 0
        else -> clamped
    }
}

@Composable
fun CustomTimePickerDialog(
    initialHour: Int,
    initialMinute: Int,
    title: String,
    onDismiss: () -> Unit,
    onTimeSet: (Int, Int) -> Unit
) {
    val (initialHour12, initialIsPm) = remember(initialHour) { to12HourComponents(initialHour) }

    var hourText by remember { mutableStateOf(String.format(Locale.US, "%02d", initialHour12)) }
    var minuteText by remember { mutableStateOf(String.format(Locale.US, "%02d", initialMinute)) }
    var isPm by remember { mutableStateOf(initialIsPm) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Type custom exact time (12-hour format):",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = hourText,
                        onValueChange = { input ->
                            val digits = input.filter { it.isDigit() }
                            if (digits.length <= 2) hourText = digits
                        },
                        label = { Text("Hr (1-12)", fontSize = 11.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(84.dp)
                    )

                    Text(
                        text = ":",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )

                    OutlinedTextField(
                        value = minuteText,
                        onValueChange = { input ->
                            val digits = input.filter { it.isDigit() }
                            if (digits.length <= 2) minuteText = digits
                        },
                        label = { Text("Min (0-59)", fontSize = 11.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(88.dp)
                    )

                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { isPm = !isPm }
                    ) {
                        Text(
                            text = if (isPm) "PM" else "AM",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val parsedHour12 = (hourText.toIntOrNull() ?: initialHour12).coerceIn(1, 12)
                    val parsedMinute = (minuteText.toIntOrNull() ?: initialMinute).coerceIn(0, 59)
                    val convertedHour24 = to24Hour(parsedHour12, isPm)
                    onTimeSet(convertedHour24, parsedMinute)
                    onDismiss()
                }
            ) {
                Text("Set Time", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}