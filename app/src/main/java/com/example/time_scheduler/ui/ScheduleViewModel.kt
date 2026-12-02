package com.example.time_scheduler.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.example.time_scheduler.data.Category
import com.example.time_scheduler.data.TaskItem
import com.example.time_scheduler.domain.ScheduleConflict
import com.example.time_scheduler.domain.ScheduleTextParser
import com.example.time_scheduler.repository.ScheduleRepository
import com.google.mlkit.vision.text.Text
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.util.UUID

class ScheduleViewModel @JvmOverloads constructor(
    application: Application,
    private val repository: ScheduleRepository = ScheduleRepository(application)
) : AndroidViewModel(application) {

    private val textParser = ScheduleTextParser()

    val selectedDate: StateFlow<LocalDate> = repository.selectedDate
    val allTasks: StateFlow<List<TaskItem>> = repository.tasks
    val conflicts: StateFlow<List<ScheduleConflict>> = repository.conflicts
    val selectedCategoryFilter: StateFlow<Category?> = repository.selectedCategoryFilter
    val syncStatus: StateFlow<String> = repository.syncStatus

    private val _scannedEntries = MutableStateFlow<List<ScheduleTextParser.ParsedScheduleEntry>>(emptyList())
    val scannedEntries: StateFlow<List<ScheduleTextParser.ParsedScheduleEntry>> = _scannedEntries.asStateFlow()

    private val _scannedCandidateTasks = MutableStateFlow<List<TaskItem>>(emptyList())
    val scannedCandidateTasks: StateFlow<List<TaskItem>> = _scannedCandidateTasks.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    fun onDateSelected(date: LocalDate) {
        repository.setSelectedDate(date)
    }

    fun onCategoryFilterSelected(category: Category?) {
        repository.setCategoryFilter(category)
    }

    fun addTask(task: TaskItem) {
        repository.addTask(task)
    }

    fun updateTask(task: TaskItem) {
        repository.updateTask(task)
    }

    fun dropTask(taskId: String) {
        repository.dropTask(taskId)
    }

    fun clearAllTasks() {
        repository.clearAllTasks()
    }

    fun deduplicateTasks(): Int {
        return repository.deduplicateTasks()
    }

    fun toggleTaskCompletion(taskId: String) {
        repository.toggleTaskCompletion(taskId)
    }

    fun onTaskDragged(draggedTask: TaskItem, newStartTime: LocalTime) {
        repository.handleDragAndDropReorder(draggedTask, newStartTime)
    }

    fun syncNow() {
        repository.forceSyncNow()
    }

    fun restartCloudSync() {
        repository.startFirestoreSync()
    }

    fun processScannedImageText(rawText: String) {
        _isScanning.value = true
        val entries = textParser.parseScannedTextWithRecurrence(rawText, selectedDate.value)
        _scannedEntries.value = entries
        _scannedCandidateTasks.value = entries.map { it.task }
        _isScanning.value = false
    }

    fun processVisionTextHierarchy(visionText: Text) {
        _isScanning.value = true
        val entries = textParser.parseVisionTextWithRecurrence(visionText, selectedDate.value)
        _scannedEntries.value = entries
        _scannedCandidateTasks.value = entries.map { it.task }
        _isScanning.value = false
    }

    /**
     * Imports checked candidate tasks, automatically expanding any weekly recurring entries
     * (MWF, TTHS, TTH, MW) across the semester while importing single-day tasks once.
     */
    fun confirmImportScannedTasks(
        tasksToImport: List<TaskItem>,
        numberOfWeeks: Int = 18
    ) {
        if (tasksToImport.isEmpty()) return

        val entryById = _scannedEntries.value.associateBy { it.task.id }
        val recurringTasks = mutableListOf<TaskItem>()
        val singleTasks = mutableListOf<TaskItem>()

        for (task in tasksToImport) {
            val metadata = entryById[task.id]
            if (metadata?.isWeeklyRecurring == true) {
                recurringTasks.add(task)
            } else {
                singleTasks.add(task)
            }
        }

        if (recurringTasks.isNotEmpty()) {
            confirmImportScannedTasksWithRecurrence(
                tasksToImport = recurringTasks,
                targetWeekReferenceDate = selectedDate.value,
                repeatEveryWeek = true,
                numberOfWeeks = numberOfWeeks
            )
        }

        if (singleTasks.isNotEmpty()) {
            repository.importScannedTasks(singleTasks)
        }

        clearScannedCandidates()
    }

    fun confirmImportScannedTasksWithRecurrence(
        tasksToImport: List<TaskItem>,
        targetWeekReferenceDate: LocalDate,
        repeatEveryWeek: Boolean,
        numberOfWeeks: Int = 18
    ) {
        if (tasksToImport.isEmpty()) return

        val startSunday = targetWeekReferenceDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
        val totalWeeks = if (repeatEveryWeek) numberOfWeeks.coerceIn(1, 52) else 1
        val expandedTasks = mutableListOf<TaskItem>()

        for (weekOffset in 0 until totalWeeks) {
            val currentWeekSunday = startSunday.plusWeeks(weekOffset.toLong())

            for (task in tasksToImport) {
                val dayOffset = task.date.dayOfWeek.value % 7
                val resolvedDate = currentWeekSunday.plusDays(dayOffset.toLong())

                expandedTasks.add(
                    task.copy(
                        id = UUID.randomUUID().toString(),
                        date = resolvedDate
                    )
                )
            }
        }

        repository.importScannedTasks(expandedTasks)
        clearScannedCandidates()
    }

    fun updateScannedCandidateTask(updatedTask: TaskItem) {
        _scannedCandidateTasks.value = _scannedCandidateTasks.value.map { task ->
            if (task.id == updatedTask.id) updatedTask else task
        }
        _scannedEntries.value = _scannedEntries.value.map { entry ->
            if (entry.task.id == updatedTask.id) entry.copy(task = updatedTask) else entry
        }
    }

    fun clearScannedCandidates() {
        _scannedEntries.value = emptyList()
        _scannedCandidateTasks.value = emptyList()
    }
}