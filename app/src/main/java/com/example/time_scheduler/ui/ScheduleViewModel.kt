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
        val candidates = textParser.parseScannedText(rawText, selectedDate.value)
        _scannedCandidateTasks.value = candidates
        _isScanning.value = false
    }

    fun processVisionTextHierarchy(visionText: Text) {
        _isScanning.value = true
        val candidates = textParser.parseVisionTextHierarchy(visionText, selectedDate.value)
        _scannedCandidateTasks.value = candidates
        _isScanning.value = false
    }

    fun confirmImportScannedTasks(tasksToImport: List<TaskItem>) {
        repository.importScannedTasks(tasksToImport)
        _scannedCandidateTasks.value = emptyList()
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
        _scannedCandidateTasks.value = emptyList()
    }

    fun updateScannedCandidateTask(updatedTask: TaskItem) {
        _scannedCandidateTasks.value = _scannedCandidateTasks.value.map { task ->
            if (task.id == updatedTask.id) updatedTask else task
        }
    }

    fun clearScannedCandidates() {
        _scannedCandidateTasks.value = emptyList()
    }
}
