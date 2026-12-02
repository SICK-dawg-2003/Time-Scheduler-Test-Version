package com.example.time_scheduler.ui.calendar

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.time_scheduler.data.Category
import com.example.time_scheduler.data.TaskItem
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

@Composable
fun ScannerTimeDateWarningBanner(
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.WarningAmber,
                contentDescription = "Warning",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Please Specify Time and Date",
                color = MaterialTheme.colorScheme.onErrorContainer,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TaskDialog(
    initialTask: TaskItem? = null,
    selectedDate: LocalDate,
    isFromScanner: Boolean = false,
    onDismiss: () -> Unit,
    onSaveTask: (TaskItem) -> Unit,
    onSaveRecurringTasks: (List<TaskItem>) -> Unit = {},
    onBreakRecurrence: (keepTask: TaskItem, oldGroupId: String) -> Unit = { task, _ -> onSaveTask(task) },
    onDeleteTask: ((TaskItem) -> Unit)? = null,
    onDeleteRecurringSeries: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val isEditing = initialTask != null
    val existingGroupId = initialTask?.recurringGroupId

    var title by remember { mutableStateOf(initialTask?.title ?: "") }
    var description by remember { mutableStateOf(initialTask?.description ?: "") }
    var taskDate by remember { mutableStateOf(initialTask?.date ?: selectedDate) }
    var startTime by remember { mutableStateOf(initialTask?.startTime ?: LocalTime.of(8, 0)) }
    var endTime by remember { mutableStateOf(initialTask?.endTime ?: LocalTime.of(9, 0)) }
    var selectedCategory by remember { mutableStateOf(initialTask?.category ?: Category.STUDY) }

    var isRecurring by remember {
        mutableStateOf(existingGroupId != null || !initialTask?.recurringDays.isNullOrEmpty())
    }
    var repeatWeeks by remember { mutableIntStateOf(16) }
    var isDeleteConfirmOpen by remember { mutableStateOf(false) }

    val selectedDays = remember {
        mutableStateListOf<DayOfWeek>().apply {
            val savedDays = initialTask?.recurringDays.orEmpty()
            if (savedDays.isNotEmpty()) {
                addAll(savedDays)
            } else {
                add(initialTask?.date?.dayOfWeek ?: selectedDate.dayOfWeek)
            }
        }
    }

    val dateFormatter = remember { DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US) }
    val timeFormatter = remember { DateTimeFormatter.ofPattern("h:mm a", Locale.US) }

    // Allow overnight schedules (e.g. 11:59 PM -> 12:01 AM); only reject identical start & end times
    val isTimeInvalid = endTime == startTime
    val isOvernight = endTime.isBefore(startTime)
    val isFormValid = title.isNotBlank() && !isTimeInvalid && (!isRecurring || selectedDays.isNotEmpty())

    if (isDeleteConfirmOpen && initialTask != null) {
        AlertDialog(
            onDismissRequest = { isDeleteConfirmOpen = false },
            title = {
                Text(
                    text = if (existingGroupId != null) "Delete Recurring Task" else "Delete Task",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (existingGroupId != null) {
                            "'${initialTask.title}' repeats weekly. Choose what you want to delete:"
                        } else {
                            "Are you sure you want to delete '${initialTask.title}'?"
                        }
                    )

                    if (existingGroupId != null && onDeleteRecurringSeries != null) {
                        Button(
                            onClick = {
                                isDeleteConfirmOpen = false
                                onDeleteRecurringSeries(existingGroupId)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Delete All Weekly Occurrences", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    if (onDeleteTask != null) {
                        if (existingGroupId != null) {
                            OutlinedButton(
                                onClick = {
                                    isDeleteConfirmOpen = false
                                    onDeleteTask(initialTask)
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Delete This Occurrence Only")
                            }
                        } else {
                            Button(
                                onClick = {
                                    isDeleteConfirmOpen = false
                                    onDeleteTask(initialTask)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Delete Task", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { isDeleteConfirmOpen = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (isEditing) "Edit Task" else "New Task",
                    fontWeight = FontWeight.Bold
                )
                if (isEditing && !isFromScanner && (onDeleteTask != null || onDeleteRecurringSeries != null)) {
                    IconButton(
                        onClick = { isDeleteConfirmOpen = true },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete Task",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (isFromScanner) {
                    ScannerTimeDateWarningBanner()
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Task Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Notes / Section & Room") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                // Date Selector
                OutlinedButton(
                    onClick = {
                        DatePickerDialog(
                            context,
                            { _, year, month, dayOfMonth ->
                                taskDate = LocalDate.of(year, month + 1, dayOfMonth)
                            },
                            taskDate.year,
                            taskDate.monthValue - 1,
                            taskDate.dayOfMonth
                        ).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.CalendarToday,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = "Date: ${taskDate.format(dateFormatter)}")
                }

                // Start & End Time Selectors
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            TimePickerDialog(
                                context,
                                { _, hourOfDay, minute ->
                                    startTime = LocalTime.of(hourOfDay, minute)
                                    if (endTime == startTime) {
                                        endTime = startTime.plusHours(1)
                                    }
                                },
                                startTime.hour,
                                startTime.minute,
                                false
                            ).show()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccessTime,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = startTime.format(timeFormatter),
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            TimePickerDialog(
                                context,
                                { _, hourOfDay, minute ->
                                    endTime = LocalTime.of(hourOfDay, minute)
                                },
                                endTime.hour,
                                endTime.minute,
                                false
                            ).show()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccessTime,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = endTime.format(timeFormatter),
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                }

                if (isTimeInvalid) {
                    Text(
                        text = "End time cannot be the same as start time.",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 11.sp
                    )
                } else if (isOvernight) {
                    Text(
                        text = "Ends next day (${endTime.format(timeFormatter)}).",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                // Category Chips
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Category",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Category.entries.forEach { category ->
                            val selected = selectedCategory == category
                            FilterChip(
                                selected = selected,
                                onClick = { selectedCategory = category },
                                label = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(category.color)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(text = category.displayName, fontSize = 11.sp)
                                    }
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = category.color.copy(alpha = 0.22f)
                                )
                            )
                        }
                    }
                }

                // Repeat Weekly Option
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Repeat,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "Repeat Weekly",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    if (existingGroupId != null && !isRecurring && !isFromScanner) {
                                        Text(
                                            text = "Saving will remove all other duplicated occurrences",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                            Switch(
                                checked = isRecurring,
                                onCheckedChange = { checked ->
                                    isRecurring = checked
                                    if (checked && selectedDays.isEmpty()) {
                                        selectedDays.add(taskDate.dayOfWeek)
                                    }
                                }
                            )
                        }

                        if (isRecurring) {
                            Spacer(modifier = Modifier.height(8.dp))
                            val orderedDays = listOf(
                                DayOfWeek.MONDAY to "M",
                                DayOfWeek.TUESDAY to "T",
                                DayOfWeek.WEDNESDAY to "W",
                                DayOfWeek.THURSDAY to "TH",
                                DayOfWeek.FRIDAY to "F",
                                DayOfWeek.SATURDAY to "S",
                                DayOfWeek.SUNDAY to "SU"
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                orderedDays.forEach { (dow, label) ->
                                    val active = selectedDays.contains(dow)
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (active) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.surfaceVariant
                                            )
                                            .clickable {
                                                if (active) selectedDays.remove(dow) else selectedDays.add(dow)
                                            }
                                    ) {
                                        Text(
                                            text = label,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (active) MaterialTheme.colorScheme.onPrimary
                                            else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = isFormValid,
                onClick = {
                    val baseTask = (initialTask ?: TaskItem(
                        title = title.trim(),
                        description = description.trim(),
                        date = taskDate,
                        startTime = startTime,
                        endTime = endTime,
                        category = selectedCategory
                    )).copy(
                        title = title.trim(),
                        description = description.trim(),
                        date = taskDate,
                        startTime = startTime,
                        endTime = endTime,
                        category = selectedCategory
                    )

                    if (isRecurring && selectedDays.isNotEmpty()) {
                        val sharedGroupId = existingGroupId ?: UUID.randomUUID().toString()
                        val daysSnapshot = selectedDays.distinct()

                        if (isFromScanner) {
                            val primaryDow = daysSnapshot.first()
                            val weekStart = taskDate.minusDays((taskDate.dayOfWeek.value % 7).toLong())
                            val alignedDate = weekStart.plusDays((primaryDow.value % 7).toLong())
                            onSaveTask(
                                baseTask.copy(
                                    date = alignedDate,
                                    recurringGroupId = sharedGroupId,
                                    recurringDays = daysSnapshot
                                )
                            )
                        } else {
                            val generated = mutableListOf<TaskItem>()
                            val weekStart = taskDate.minusDays((taskDate.dayOfWeek.value % 7).toLong())

                            for (weekOffset in 0 until repeatWeeks) {
                                for (dow in daysSnapshot) {
                                    val occurrenceDate = weekStart
                                        .plusWeeks(weekOffset.toLong())
                                        .plusDays((dow.value % 7).toLong())
                                    if (!occurrenceDate.isBefore(taskDate)) {
                                        val isCurrentItem = initialTask != null && occurrenceDate == initialTask.date
                                        generated.add(
                                            baseTask.copy(
                                                id = if (isCurrentItem) initialTask.id else UUID.randomUUID().toString(),
                                                date = occurrenceDate,
                                                recurringGroupId = sharedGroupId,
                                                recurringDays = daysSnapshot
                                            )
                                        )
                                    }
                                }
                            }

                            if (generated.isNotEmpty()) {
                                onSaveRecurringTasks(generated)
                            } else {
                                onSaveTask(
                                    baseTask.copy(
                                        recurringGroupId = sharedGroupId,
                                        recurringDays = daysSnapshot
                                    )
                                )
                            }
                        }
                    } else if (existingGroupId != null && !isRecurring && !isFromScanner) {
                        val unlinkedTask = baseTask.copy(
                            recurringGroupId = null,
                            recurringDays = emptyList()
                        )
                        onBreakRecurrence(unlinkedTask, existingGroupId)
                    } else {
                        onSaveTask(
                            baseTask.copy(
                                recurringGroupId = null,
                                recurringDays = emptyList()
                            )
                        )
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
}