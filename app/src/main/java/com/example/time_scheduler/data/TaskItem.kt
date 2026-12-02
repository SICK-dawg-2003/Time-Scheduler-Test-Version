package com.example.time_scheduler.data

import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

data class TaskItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val description: String = "",
    val date: LocalDate = LocalDate.now(),
    val startTime: LocalTime,
    val endTime: LocalTime,
    val category: Category = Category.WORK,
    val isCompleted: Boolean = false,
    val isSyncedGoogle: Boolean = false,
    val isSyncedOutlook: Boolean = false,
    val bufferMinutes: Int = 15,
    val leadTimeMinutes: Int = 15,
    val recurringGroupId: String? = null,
    val recurringDays: List<DayOfWeek> = emptyList()
) {
    val isOvernight: Boolean
        get() = endTime.isBefore(startTime)

    val formattedTimeString: String
        get() {
            val formatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
            val suffix = if (isOvernight) " (next day)" else ""
            return "${startTime.format(formatter)} - ${endTime.format(formatter)}$suffix"
        }

    val durationMinutes: Long
        get() {
            val raw = Duration.between(startTime, endTime).toMinutes()
            return if (raw <= 0L) raw + (24L * 60L) else raw
        }
}