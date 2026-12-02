package com.example.time_scheduler.util

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.AlarmManagerCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.time_scheduler.MainActivity
import com.example.time_scheduler.R
import com.example.time_scheduler.data.TaskItem
import com.example.time_scheduler.service.ScheduleReminderReceiver
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId

enum class AlarmSoundType(val displayName: String, val ringtoneType: Int) {
    NOTIFICATION("Notification Chime", RingtoneManager.TYPE_NOTIFICATION),
    ALARM("Loud Alarm Clock", RingtoneManager.TYPE_ALARM),
    RINGTONE("Phone Ringtone", RingtoneManager.TYPE_RINGTONE)
}

object NotificationHelper {

    private const val PREFS_NAME = "time_scheduler_alarm_prefs"
    private const val KEY_LEAD_TIME = "lead_time_minutes"
    private const val KEY_SOUND_TYPE = "sound_type"

    fun savePreferences(context: Context, leadTimeMinutes: Int, soundType: AlarmSoundType) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_LEAD_TIME, leadTimeMinutes)
            .putString(KEY_SOUND_TYPE, soundType.name)
            .apply()
    }

    fun getSavedLeadTimeMinutes(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_LEAD_TIME, 15)
    }

    fun getSavedSoundType(context: Context): AlarmSoundType {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SOUND_TYPE, AlarmSoundType.NOTIFICATION.name)
        return AlarmSoundType.entries.firstOrNull { it.name == raw } ?: AlarmSoundType.NOTIFICATION
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun canScheduleExactAlarms(context: Context): Boolean {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    fun openExactAlarmSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        }
    }

    fun showReminderNotification(
        context: Context,
        title: String,
        message: String,
        notificationId: Int = (System.currentTimeMillis() and 0x7FFFFFFF).toInt(),
        soundType: AlarmSoundType = getSavedSoundType(context)
    ) {
        if (!hasNotificationPermission(context)) return

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val soundUri = RingtoneManager.getDefaultUri(soundType.ringtoneType)
        val channelId = "schedule_reminder_v2_${soundType.name.lowercase()}"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Schedule Alarms (${soundType.displayName})",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Time Scheduler reminders using ${soundType.displayName}"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 500, 250, 500)
                setSound(
                    soundUri,
                    AudioAttributes.Builder()
                        .setUsage(
                            if (soundType == AlarmSoundType.ALARM) AudioAttributes.USAGE_ALARM
                            else AudioAttributes.USAGE_NOTIFICATION_EVENT
                        )
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
            }
            notificationManager.createNotificationChannel(channel)
        }

        val contentIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingContentIntent = PendingIntent.getActivity(
            context,
            notificationId,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSound(soundUri)
            .setVibrate(longArrayOf(0, 500, 250, 500))
            .setAutoCancel(true)
            .setContentIntent(pendingContentIntent)

        val notification = builder.build()
        if (soundType == AlarmSoundType.ALARM || soundType == AlarmSoundType.RINGTONE) {
            notification.flags = notification.flags or Notification.FLAG_INSISTENT
        }

        notificationManager.notify(notificationId, notification)
    }

    /**
     * Schedules BOTH:
     * 1. The Lead-Time Reminder Alarm (fires immediately if the task was created inside the lead-time window).
     * 2. The Exact Start Threshold Alarm (fires when the task start time arrives).
     */
    fun scheduleTaskDualAlarms(
        context: Context,
        task: TaskItem,
        soundType: AlarmSoundType = getSavedSoundType(context),
        overrideLeadTimeMinutes: Int? = null
    ): Int {
        var alarmsScheduled = 0
        val effectiveLeadMinutes = overrideLeadTimeMinutes
            ?: if (task.leadTimeMinutes > 0) task.leadTimeMinutes else getSavedLeadTimeMinutes(context)

        cancelTaskAlarms(context, task.id)

        val now = LocalDateTime.now()
        val taskStart = LocalDateTime.of(task.date, task.startTime)

        // Skip completely if the task's start time has already passed
        if (!taskStart.isAfter(now)) {
            return 0
        }

        // 1. Lead-Time Reminder
        if (effectiveLeadMinutes > 0) {
            val leadTrigger = taskStart.minusMinutes(effectiveLeadMinutes.toLong())
            if (leadTrigger.isAfter(now)) {
                val leadSuccess = scheduleSingleAlarm(
                    context = context,
                    triggerTime = leadTrigger,
                    requestCode = (task.id + "_lead").hashCode(),
                    title = "Upcoming in $effectiveLeadMinutes mins: ${task.title}",
                    message = "Starts at ${task.formattedTimeString} (${task.category.displayName})",
                    soundType = soundType
                )
                if (leadSuccess) alarmsScheduled++
            } else {
                // Task was created inside the lead-time window -> notify immediately
                val minsUntilStart = Duration.between(now, taskStart).toMinutes().coerceAtLeast(1)
                showReminderNotification(
                    context = context,
                    title = "Upcoming in $minsUntilStart mins: ${task.title}",
                    message = "Starts at ${task.formattedTimeString} (${task.category.displayName})",
                    notificationId = (task.id + "_lead").hashCode(),
                    soundType = soundType
                )
                alarmsScheduled++
            }
        }

        // 2. Exact Start Threshold Alarm
        val exactSuccess = scheduleSingleAlarm(
            context = context,
            triggerTime = taskStart,
            requestCode = (task.id + "_exact").hashCode(),
            title = "Starting Now: ${task.title}",
            message = "Scheduled from ${task.formattedTimeString} (${task.category.displayName})",
            soundType = soundType
        )
        if (exactSuccess) alarmsScheduled++

        return alarmsScheduled
    }

    private fun scheduleSingleAlarm(
        context: Context,
        triggerTime: LocalDateTime,
        requestCode: Int,
        title: String,
        message: String,
        soundType: AlarmSoundType
    ): Boolean {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerMillis = triggerTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        if (triggerMillis <= System.currentTimeMillis()) {
            return false
        }

        val intent = Intent(context, ScheduleReminderReceiver::class.java).apply {
            putExtra("EXTRA_TASK_TITLE", title)
            putExtra("EXTRA_TASK_MESSAGE", message)
            putExtra("EXTRA_NOTIFICATION_ID", requestCode)
            putExtra("EXTRA_SOUND_TYPE", soundType.name)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return try {
            if (canScheduleExactAlarms(context)) {
                AlarmManagerCompat.setExactAndAllowWhileIdle(
                    alarmManager,
                    AlarmManager.RTC_WAKEUP,
                    triggerMillis,
                    pendingIntent
                )
            } else {
                AlarmManagerCompat.setAndAllowWhileIdle(
                    alarmManager,
                    AlarmManager.RTC_WAKEUP,
                    triggerMillis,
                    pendingIntent
                )
            }
            true
        } catch (e: SecurityException) {
            AlarmManagerCompat.setAndAllowWhileIdle(
                alarmManager,
                AlarmManager.RTC_WAKEUP,
                triggerMillis,
                pendingIntent
            )
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun cancelTaskAlarms(context: Context, taskId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ScheduleReminderReceiver::class.java)

        val leadIntent = PendingIntent.getBroadcast(
            context,
            (taskId + "_lead").hashCode(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (leadIntent != null) {
            alarmManager.cancel(leadIntent)
            leadIntent.cancel()
        }

        val exactIntent = PendingIntent.getBroadcast(
            context,
            (taskId + "_exact").hashCode(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (exactIntent != null) {
            alarmManager.cancel(exactIntent)
            exactIntent.cancel()
        }
    }
}