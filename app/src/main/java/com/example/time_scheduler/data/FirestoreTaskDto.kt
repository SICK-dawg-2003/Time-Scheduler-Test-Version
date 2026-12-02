package com.example.time_scheduler.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

data class FirestoreTaskDto(
    val id: String = "",
    val title: String = "",
    val description: String = "",
    val dateIso: String = "",
    val startTimeIso: String = "",
    val endTimeIso: String = "",
    val categoryName: String = Category.WORK.name,
    val isCompleted: Boolean = false,
    val isSyncedGoogle: Boolean = false,
    val isSyncedOutlook: Boolean = false,
    val bufferMinutes: Int = 15,
    val leadTimeMinutes: Int = 15,
    val recurringGroupId: String? = null,
    val recurringDays: List<String> = emptyList()
) {
    fun toTaskItem(): TaskItem? {
        return try {
            val parsedDays = recurringDays.mapNotNull { dayName ->
                runCatching { DayOfWeek.valueOf(dayName.uppercase()) }.getOrNull()
            }
            TaskItem(
                id = id,
                title = title,
                description = description,
                date = LocalDate.parse(dateIso),
                startTime = LocalTime.parse(startTimeIso),
                endTime = LocalTime.parse(endTimeIso),
                category = runCatching { Category.valueOf(categoryName) }.getOrDefault(Category.OTHER),
                isCompleted = isCompleted,
                isSyncedGoogle = isSyncedGoogle,
                isSyncedOutlook = isSyncedOutlook,
                bufferMinutes = bufferMinutes,
                leadTimeMinutes = leadTimeMinutes,
                recurringGroupId = recurringGroupId?.takeIf { it.isNotBlank() },
                recurringDays = parsedDays
            )
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        fun fromTaskItem(task: TaskItem): FirestoreTaskDto = FirestoreTaskDto(
            id = task.id,
            title = task.title,
            description = task.description,
            dateIso = task.date.toString(),
            startTimeIso = task.startTime.toString(),
            endTimeIso = task.endTime.toString(),
            categoryName = task.category.name,
            isCompleted = task.isCompleted,
            isSyncedGoogle = task.isSyncedGoogle,
            isSyncedOutlook = task.isSyncedOutlook,
            bufferMinutes = task.bufferMinutes,
            leadTimeMinutes = task.leadTimeMinutes,
            recurringGroupId = task.recurringGroupId,
            recurringDays = task.recurringDays.map { it.name }
        )
    }
}