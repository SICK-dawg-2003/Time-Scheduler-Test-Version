package com.example.time_scheduler.ui.calendar

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.time_scheduler.data.TaskItem
import kotlinx.coroutines.delay
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TabularTableView(
    tasks: List<TaskItem>,
    onEditTask: (TaskItem) -> Unit,
    onDropTasks: (List<String>) -> Unit = {},
    onDropRecurringSeries: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val timeFormatter = remember { DateTimeFormatter.ofPattern("h:mm a") }
    val density = LocalDensity.current
    val listState = rememberLazyListState()

    val selectedTaskIds = remember { mutableStateListOf<String>() }
    val isSelectionMode = selectedTaskIds.isNotEmpty()
    var showBulkDeleteDialog by remember { mutableStateOf(false) }

    var isDragSelecting by remember { mutableStateOf(false) }
    var viewportHeightPx by remember { mutableFloatStateOf(0f) }
    var lastPointerViewportY by remember { mutableFloatStateOf(-1f) }
    var activeDragSelectTarget by remember { mutableStateOf<Boolean?>(null) }
    val visitedDuringDrag = remember { mutableSetOf<String>() }

    LaunchedEffect(tasks) {
        val validIds = tasks.map { it.id }.toSet()
        selectedTaskIds.removeAll { it !in validIds }
    }

    fun findTaskIdAtViewportY(y: Float): String? {
        val itemInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
            y >= info.offset && y <= (info.offset + info.size)
        }
        return itemInfo?.key as? String
    }

    fun applySwipeSelectAtViewportY(y: Float) {
        val hitId = findTaskIdAtViewportY(y) ?: return
        if (hitId !in visitedDuringDrag) {
            visitedDuringDrag.add(hitId)
            val target = activeDragSelectTarget ?: true
            if (target) {
                if (hitId !in selectedTaskIds) selectedTaskIds.add(hitId)
            } else {
                selectedTaskIds.remove(hitId)
            }
        }
    }

    // Auto-scroll when dragging near the top or bottom edge while sweep-selecting rows
    LaunchedEffect(isDragSelecting, lastPointerViewportY, viewportHeightPx) {
        if (!isDragSelecting || viewportHeightPx <= 0f || lastPointerViewportY < 0f) return@LaunchedEffect
        val edgeZonePx = with(density) { 56.dp.toPx() }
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
                val consumed = listState.scrollBy(delta)
                if (consumed != 0f) {
                    applySwipeSelectAtViewportY(lastPointerViewportY.coerceIn(0f, viewportHeightPx))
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

    if (showBulkDeleteDialog && selectedTasks.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showBulkDeleteDialog = false },
            title = {
                Text(
                    text = "Delete ${selectedTasks.size} Selected ${if (selectedTasks.size == 1) "Entry" else "Entries"}",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (selectedRecurringGroupIds.isNotEmpty()) {
                            "${selectedRecurringGroupIds.size} selected ${if (selectedRecurringGroupIds.size == 1) "subject repeats" else "subjects repeat"} weekly. Choose what to delete:"
                        } else {
                            "This will permanently delete the selected schedule rows."
                        }
                    )

                    if (selectedRecurringGroupIds.isNotEmpty()) {
                        Button(
                            onClick = {
                                val singleIds = selectedTasks
                                    .filter { it.recurringGroupId == null }
                                    .map { it.id }
                                if (singleIds.isNotEmpty()) {
                                    onDropTasks(singleIds)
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
                            Text("Delete All Weekly Occurrences", fontWeight = FontWeight.SemiBold)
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
                            Text("Delete Selected Rows Only")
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        // Bulk Selection Action Bar
        AnimatedVisibility(visible = isSelectionMode) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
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
                                contentDescription = "Clear Selection",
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

        // Table Header Row: TIME | ACTIVITY | CATEGORY
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "TIME",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.width(126.dp)
                )

                Text(
                    text = "ACTIVITY",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f)
                )

                Text(
                    text = "CATEGORY",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.width(84.dp)
                )
            }
        }

        // Table Rows:
        // - Dragging over the Checkbox + Time column on the left swipe-selects across rows
        // - Dragging anywhere on the Activity/Category side or empty space scrolls the table normally
        LazyColumn(
            state = listState,
            userScrollEnabled = !isDragSelecting,
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { viewportHeightPx = it.height.toFloat() }
        ) {
            items(tasks, key = { it.id }) { task ->
                var isNotesExpanded by remember(task.id) { mutableStateOf(false) }
                val hasNotes = task.description.isNotBlank()
                val formattedRange = "${task.startTime.format(timeFormatter)} - ${task.endTime.format(timeFormatter)}"
                val isSelected = task.id in selectedTaskIds

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                            else Color.Transparent
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = {
                                    if (isSelectionMode) {
                                        if (isSelected) selectedTaskIds.remove(task.id) else selectedTaskIds.add(task.id)
                                    } else if (hasNotes) {
                                        isNotesExpanded = !isNotesExpanded
                                    } else {
                                        onEditTask(task)
                                    }
                                },
                                onLongClick = {
                                    if (isSelected) selectedTaskIds.remove(task.id) else selectedTaskIds.add(task.id)
                                }
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Left Sweep-Select Zone (Checkbox + TIME Column)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .pointerInput(task.id, isSelectionMode) {
                                    if (isSelectionMode) {
                                        detectDragGestures(
                                            onDragStart = {
                                                isDragSelecting = true
                                                visitedDuringDrag.clear()
                                                val shouldSelect = task.id !in selectedTaskIds
                                                activeDragSelectTarget = shouldSelect
                                                visitedDuringDrag.add(task.id)
                                                if (shouldSelect) {
                                                    selectedTaskIds.add(task.id)
                                                } else {
                                                    selectedTaskIds.remove(task.id)
                                                }
                                                val itemInfo = listState.layoutInfo.visibleItemsInfo
                                                    .firstOrNull { it.key == task.id }
                                                lastPointerViewportY = itemInfo?.let {
                                                    (it.offset + it.size / 2f).coerceIn(0f, viewportHeightPx)
                                                } ?: 0f
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                val newY = (lastPointerViewportY + dragAmount.y)
                                                    .coerceIn(0f, viewportHeightPx)
                                                lastPointerViewportY = newY
                                                applySwipeSelectAtViewportY(newY)
                                            },
                                            onDragEnd = {
                                                isDragSelecting = false
                                                lastPointerViewportY = -1f
                                                activeDragSelectTarget = null
                                                visitedDuringDrag.clear()
                                            },
                                            onDragCancel = {
                                                isDragSelecting = false
                                                lastPointerViewportY = -1f
                                                activeDragSelectTarget = null
                                                visitedDuringDrag.clear()
                                            }
                                        )
                                    }
                                }
                        ) {
                            if (isSelectionMode) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { checked ->
                                        if (checked) selectedTaskIds.add(task.id) else selectedTaskIds.remove(task.id)
                                    },
                                    modifier = Modifier.size(24.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }

                            Box(
                                contentAlignment = Alignment.CenterStart,
                                modifier = Modifier
                                    .width(if (isSelectionMode) 106.dp else 126.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        if (isSelectionMode) {
                                            if (isSelected) selectedTaskIds.remove(task.id) else selectedTaskIds.add(task.id)
                                        } else {
                                            onEditTask(task)
                                        }
                                    }
                                    .padding(vertical = 4.dp)
                            ) {
                                Text(
                                    text = formattedRange,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        // 2. ACTIVITY Column (scrolls normally when dragged)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f, fill = false)
                                ) {
                                    Text(
                                        text = task.title,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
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

                                if (hasNotes) {
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = if (isNotesExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                        contentDescription = if (isNotesExpanded) "Hide Notes" else "Show Notes",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            AnimatedVisibility(visible = isNotesExpanded && hasNotes) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp)
                                ) {
                                    Text(
                                        text = task.description,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }

                        // 3. CATEGORY Pill (scrolls normally when dragged)
                        Surface(
                            color = task.category.color.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .width(84.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    if (isSelectionMode) {
                                        if (isSelected) selectedTaskIds.remove(task.id) else selectedTaskIds.add(task.id)
                                    } else {
                                        onEditTask(task)
                                    }
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(task.category.color)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = task.category.displayName,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                }
            }
        }
    }
}