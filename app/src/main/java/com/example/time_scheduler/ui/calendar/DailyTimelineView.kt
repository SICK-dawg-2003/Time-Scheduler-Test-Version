package com.example.time_scheduler.ui.calendar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.time_scheduler.data.TaskItem
import com.example.time_scheduler.domain.ScheduleConflict
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private const val HOUR_HEIGHT_DP = 76
private val TIME_GUTTER_WIDTH = 76.dp
private val CELL_END_PADDING = 16.dp

@Composable
fun DailyTimelineView(
    tasks: List<TaskItem>,
    conflicts: List<ScheduleConflict>,
    onToggleTaskCompletion: (String) -> Unit,
    onDropTask: (String) -> Unit,
    onDropTasks: (List<String>) -> Unit = { ids -> ids.forEach(onDropTask) },
    onDropRecurringSeries: (String) -> Unit = {},
    onEditTask: (TaskItem) -> Unit,
    onTaskDragged: (TaskItem, LocalTime) -> Unit,
    onAutoResolveConflicts: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    val density = LocalDensity.current

    var currentTime by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            currentTime = LocalTime.now()
            delay(10000L)
        }
    }

    val selectedTaskIds = remember { mutableStateListOf<String>() }
    val isSelectionMode = selectedTaskIds.isNotEmpty()
    var showBulkDeleteDialog by remember { mutableStateOf(false) }

    // Active only while finger is dragging from a task card
    var isDragSelecting by remember { mutableStateOf(false) }
    var viewportHeightPx by remember { mutableFloatStateOf(0f) }
    var lastPointerViewportY by remember { mutableFloatStateOf(-1f) }
    var activeDragSelectTarget by remember { mutableStateOf<Boolean?>(null) }
    val visitedDuringDrag = remember { mutableSetOf<String>() }

    LaunchedEffect(tasks) {
        val validIds = tasks.map { it.id }.toSet()
        selectedTaskIds.removeAll { it !in validIds }
    }

    val hourHeightPx = with(density) { HOUR_HEIGHT_DP.dp.toPx() }
    val minCardHeightPx = with(density) { 54.dp.toPx() }
    val topPaddingPx = with(density) { 4.dp.toPx() }

    fun findTaskAtContentY(contentY: Float): TaskItem? {
        val adjustedY = contentY - topPaddingPx
        return tasks.firstOrNull { task ->
            val startHourOffset = task.startTime.hour + (task.startTime.minute / 60f)
            val topPx = startHourOffset * hourHeightPx
            val maxVisibleMinutes = ((24f - startHourOffset) * 60f).coerceAtLeast(30f)
            val clampedMinutes = task.durationMinutes.toFloat().coerceAtMost(maxVisibleMinutes)
            val heightPx = ((clampedMinutes / 60f) * hourHeightPx).coerceAtLeast(minCardHeightPx)
            adjustedY in topPx..(topPx + heightPx)
        }
    }

    fun applySwipeSelectAtContentY(contentY: Float) {
        val hitTask = findTaskAtContentY(contentY) ?: return
        if (hitTask.id !in visitedDuringDrag) {
            visitedDuringDrag.add(hitTask.id)
            val target = activeDragSelectTarget ?: true
            if (target) {
                if (hitTask.id !in selectedTaskIds) selectedTaskIds.add(hitTask.id)
            } else {
                selectedTaskIds.remove(hitTask.id)
            }
        }
    }

    // Edge auto-scroll while dragging from a task card near the top/bottom of screen
    LaunchedEffect(isDragSelecting, lastPointerViewportY, viewportHeightPx) {
        if (!isDragSelecting || viewportHeightPx <= 0f || lastPointerViewportY < 0f) return@LaunchedEffect
        val edgeZonePx = with(density) { 64.dp.toPx() }
        val maxStepPx = with(density) { 18.dp.toPx() }

        while (isDragSelecting) {
            val delta = when {
                lastPointerViewportY < edgeZonePx -> {
                    val ratio = ((edgeZonePx - lastPointerViewportY) / edgeZonePx).coerceIn(0f, 1f)
                    -maxStepPx * ratio
                }
                lastPointerViewportY > (viewportHeightPx - edgeZonePx) -> {
                    val ratio = ((lastPointerViewportY - (viewportHeightPx - edgeZonePx)) / edgeZonePx).coerceIn(0f, 1f)
                    maxStepPx * ratio
                }
                else -> 0f
            }

            if (delta != 0f) {
                val consumed = scrollState.scrollBy(delta)
                if (consumed != 0f) {
                    applySwipeSelectAtContentY(lastPointerViewportY + scrollState.value)
                }
            }
            delay(16L)
        }
    }

    val selectedTasks = remember(tasks, selectedTaskIds.size) {
        tasks.filter { it.id in selectedTaskIds }
    }
    val selectedRecurringGroupIds = remember(selectedTasks) {
        selectedTasks.mapNotNull { it.recurringGroupId }.distinct()
    }

    val activeTask = remember(tasks, currentTime) {
        tasks.find { task ->
            val isInWindow = if (task.isOvernight) {
                !currentTime.isBefore(task.startTime)
            } else {
                !currentTime.isBefore(task.startTime) && currentTime.isBefore(task.endTime)
            }
            !task.isCompleted && isInWindow
        }
    }

    if (showBulkDeleteDialog && selectedTasks.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showBulkDeleteDialog = false },
            title = {
                Text(
                    text = "Delete ${selectedTasks.size} Selected ${if (selectedTasks.size == 1) "Task" else "Tasks"}",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (selectedRecurringGroupIds.isNotEmpty()) {
                            "${selectedRecurringGroupIds.size} selected ${if (selectedRecurringGroupIds.size == 1) "item repeats" else "items repeat"} weekly. Choose what to delete:"
                        } else {
                            "This will permanently remove the selected schedule entries."
                        }
                    )

                    if (selectedRecurringGroupIds.isNotEmpty()) {
                        Button(
                            onClick = {
                                val nonRecurringIds = selectedTasks
                                    .filter { it.recurringGroupId == null }
                                    .map { it.id }
                                if (nonRecurringIds.isNotEmpty()) {
                                    onDropTasks(nonRecurringIds)
                                }
                                selectedRecurringGroupIds.forEach { groupId ->
                                    onDropRecurringSeries(groupId)
                                }
                                selectedTaskIds.clear()
                                showBulkDeleteDialog = false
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
                            Text("Delete All Duplicates", fontWeight = FontWeight.SemiBold)
                        }

                        OutlinedButton(
                            onClick = {
                                onDropTasks(selectedTaskIds.toList())
                                selectedTaskIds.clear()
                                showBulkDeleteDialog = false
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Delete Today's Selected Only")
                        }
                    } else {
                        Button(
                            onClick = {
                                onDropTasks(selectedTaskIds.toList())
                                selectedTaskIds.clear()
                                showBulkDeleteDialog = false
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
                            Text("Delete Selected", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showBulkDeleteDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Multi-Select Action Bar
        AnimatedVisibility(visible = isSelectionMode) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        IconButton(
                            onClick = { selectedTaskIds.clear() },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Exit Selection",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "${selectedTaskIds.size} selected",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TextButton(
                            onClick = {
                                if (selectedTaskIds.size == tasks.size) {
                                    selectedTaskIds.clear()
                                } else {
                                    selectedTaskIds.clear()
                                    selectedTaskIds.addAll(tasks.map { it.id })
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.SelectAll,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (selectedTaskIds.size == tasks.size) "None" else "All",
                                fontSize = 12.sp
                            )
                        }

                        Button(
                            onClick = { showBulkDeleteDialog = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete Selected",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Delete", fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
        }

        // Discrepancy Conflict Alert Banner
        AnimatedVisibility(visible = conflicts.isNotEmpty() && !isSelectionMode) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "Conflict Warning",
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Detected Discrepancy",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = "${conflicts.size} overlapping task slot(s). Click resolve to auto-adjust buffers.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }

                    Button(
                        onClick = onAutoResolveConflicts,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.padding(start = 8.dp)
                    ) {
                        Text("Auto-Resolve", fontSize = 12.sp)
                    }
                }
            }
        }

        // Live Active Task Banner Card
        if (!isSelectionMode) {
            activeTask?.let { task ->
                val rawRemaining = Duration.between(currentTime, task.endTime).toMinutes()
                val remainingMinutes = (if (task.isOvernight && rawRemaining < 0) rawRemaining + 1440L else rawRemaining)
                    .coerceAtLeast(0L)
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clickable { onEditTask(task) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF4CAF50))
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = task.title,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = "${task.formattedTimeString} • $remainingMinutes min remaining",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                )
                            }
                        }

                        Surface(
                            color = task.category.color.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = task.category.displayName,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        // Tabular 24-Hour Scroll Area
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { viewportHeightPx = it.height.toFloat() }
                .verticalScroll(scrollState, enabled = !isDragSelecting)
                .padding(top = 4.dp, bottom = 84.dp)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                val hourFormatter = remember { DateTimeFormatter.ofPattern("h:mm a") }
                for (hour in 0..23) {
                    val hourLabel = LocalTime.of(hour, 0).format(hourFormatter)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(HOUR_HEIGHT_DP.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = hourLabel,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .width(TIME_GUTTER_WIDTH)
                                .padding(start = 16.dp, top = 8.dp)
                        )

                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .padding(end = CELL_END_PADDING, top = 3.dp, bottom = 3.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                            )
                        ) {}
                    }
                }
            }

            // Live Red Current Time Horizontal Line Indicator
            val currentHourOffset = currentTime.hour + (currentTime.minute / 60f)
            val currentTopPx = currentHourOffset * hourHeightPx

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(0, currentTopPx.roundToInt()) }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .padding(start = TIME_GUTTER_WIDTH - 5.dp)
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Color.Red)
                    )
                    HorizontalDivider(
                        color = Color.Red,
                        thickness = 2.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = CELL_END_PADDING)
                    )
                }
            }

            // Scheduled Task Cards Aligned Inside Tabular Cell Bounds
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = TIME_GUTTER_WIDTH, end = CELL_END_PADDING)
            ) {
                tasks.forEach { task ->
                    val isSelected = task.id in selectedTaskIds
                    TimelineTaskCard(
                        task = task,
                        isSelectionMode = isSelectionMode,
                        isSelected = isSelected,
                        onToggleSelect = {
                            if (isSelected) selectedTaskIds.remove(task.id)
                            else selectedTaskIds.add(task.id)
                        },
                        onSwipeSelectStart = { startTask ->
                            isDragSelecting = true
                            visitedDuringDrag.clear()
                            val shouldSelect = startTask.id !in selectedTaskIds
                            activeDragSelectTarget = shouldSelect
                            visitedDuringDrag.add(startTask.id)
                            if (shouldSelect) {
                                selectedTaskIds.add(startTask.id)
                            } else {
                                selectedTaskIds.remove(startTask.id)
                            }
                            val startOffset = (startTask.startTime.hour + startTask.startTime.minute / 60f) * hourHeightPx
                            lastPointerViewportY = (startOffset + topPaddingPx - scrollState.value).coerceIn(0f, viewportHeightPx)
                        },
                        onSwipeSelectDelta = { deltaY ->
                            val newViewportY = (lastPointerViewportY + deltaY).coerceIn(0f, viewportHeightPx)
                            lastPointerViewportY = newViewportY
                            applySwipeSelectAtContentY(newViewportY + scrollState.value)
                        },
                        onSwipeSelectEnd = {
                            isDragSelecting = false
                            lastPointerViewportY = -1f
                            activeDragSelectTarget = null
                            visitedDuringDrag.clear()
                        },
                        onDropTask = { onDropTask(task.id) },
                        onDropRecurringSeries = task.recurringGroupId?.let { gid ->
                            { onDropRecurringSeries(gid) }
                        },
                        onEditTask = { onEditTask(task) },
                        onDragEnd = { newStart -> onTaskDragged(task, newStart) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TimelineTaskCard(
    task: TaskItem,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onSwipeSelectStart: (TaskItem) -> Unit = {},
    onSwipeSelectDelta: (Float) -> Unit = {},
    onSwipeSelectEnd: () -> Unit = {},
    onDropTask: () -> Unit,
    onDropRecurringSeries: (() -> Unit)? = null,
    onEditTask: () -> Unit,
    onDragEnd: (LocalTime) -> Unit
) {
    val density = LocalDensity.current
    var offsetYPx by remember { mutableFloatStateOf(0f) }
    var isMenuExpanded by remember { mutableStateOf(false) }

    val hourHeightPx = with(density) { HOUR_HEIGHT_DP.dp.toPx() }
    val startHourOffset = task.startTime.hour + (task.startTime.minute / 60f)
    val topPx = startHourOffset * hourHeightPx
    val maxVisibleMinutes = ((24f - startHourOffset) * 60f).coerceAtLeast(30f)
    val clampedDurationMinutes = task.durationMinutes.toFloat().coerceAtMost(maxVisibleMinutes)
    val heightDp = ((clampedDurationMinutes / 60f) * HOUR_HEIGHT_DP - 6f).coerceAtLeast(54f)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .height(heightDp.dp)
            .offset { IntOffset(0, (topPx + offsetYPx).roundToInt()) }
            .combinedClickable(
                onClick = {
                    if (isSelectionMode) onToggleSelect() else onEditTask()
                },
                onLongClick = { onToggleSelect() }
            )
            .pointerInput(task, isSelectionMode) {
                if (isSelectionMode) {
                    detectDragGestures(
                        onDragStart = { onSwipeSelectStart(task) },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            onSwipeSelectDelta(dragAmount.y)
                        },
                        onDragEnd = { onSwipeSelectEnd() },
                        onDragCancel = { onSwipeSelectEnd() }
                    )
                } else {
                    detectDragGestures(
                        onDrag = { change, dragAmount ->
                            change.consume()
                            offsetYPx += dragAmount.y
                        },
                        onDragEnd = {
                            val hourDelta = offsetYPx / hourHeightPx
                            val minutesDelta = (hourDelta * 60).roundToInt()
                            var newTime = task.startTime.plusMinutes(minutesDelta.toLong())

                            if (newTime.isBefore(LocalTime.of(0, 0))) {
                                newTime = LocalTime.of(0, 0)
                            }
                            if (newTime.isAfter(LocalTime.of(23, 59))) {
                                newTime = LocalTime.of(23, 59)
                            }

                            offsetYPx = 0f
                            onDragEnd(newTime)
                        }
                    )
                }
            },
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
            } else {
                task.category.color.copy(alpha = 0.22f)
            }
        ),
        shape = RoundedCornerShape(14.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isSelected) 3.dp else 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .border(
                    width = if (isSelected) 2.dp else 1.dp,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else task.category.color.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(14.dp)
                )
        ) {
            Box(
                modifier = Modifier
                    .width(6.dp)
                    .fillMaxSize()
                    .background(if (isSelected) MaterialTheme.colorScheme.primary else task.category.color)
            )

            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    if (isSelectionMode) {
                        Checkbox(
                            checked = isSelected,
                            onCheckedChange = { onToggleSelect() },
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = task.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (task.recurringGroupId != null) {
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Default.Repeat,
                                    contentDescription = "Weekly Recurring",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = task.formattedTimeString,
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (task.isSyncedGoogle || task.isSyncedOutlook) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Default.Sync,
                                    contentDescription = "Synced",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }

                        if (task.description.isNotBlank() && heightDp > 60) {
                            Text(
                                text = task.description,
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(task.category.color.copy(alpha = 0.2f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = task.category.displayName,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = task.category.color
                        )
                    }

                    if (!isSelectionMode) {
                        Box {
                            IconButton(
                                onClick = { isMenuExpanded = true },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "More Actions",
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            DropdownMenu(
                                expanded = isMenuExpanded,
                                onDismissRequest = { isMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Edit Task") },
                                    onClick = {
                                        isMenuExpanded = false
                                        onEditTask()
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (onDropRecurringSeries != null) "Delete" else "Drop Task (Delete)",
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Drop",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    onClick = {
                                        isMenuExpanded = false
                                        onDropTask()
                                    }
                                )
                                if (onDropRecurringSeries != null) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "Delete duplicates",
                                                color = MaterialTheme.colorScheme.error,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.DeleteSweep,
                                                contentDescription = "Delete Series",
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        },
                                        onClick = {
                                            isMenuExpanded = false
                                            onDropRecurringSeries()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}