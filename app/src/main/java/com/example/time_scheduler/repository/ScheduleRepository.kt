package com.example.time_scheduler.repository

import android.content.Context
import com.example.time_scheduler.data.Category
import com.example.time_scheduler.data.FirestoreTaskDto
import com.example.time_scheduler.data.TaskItem
import com.example.time_scheduler.domain.ScheduleConflict
import com.example.time_scheduler.domain.ScheduleConflictResolver
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class ScheduleRepository(context: Context? = null) {

    private val taskStorage = context?.let { TaskStorage(it.applicationContext) }
    private val conflictResolver = ScheduleConflictResolver()

    private val firestore: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }
    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private var snapshotListener: ListenerRegistration? = null
    private var activeUid: String? = null

    private val _selectedDate = MutableStateFlow(LocalDate.now())
    val selectedDate: StateFlow<LocalDate> = _selectedDate.asStateFlow()

    private val _tasks = MutableStateFlow<List<TaskItem>>(taskStorage?.loadTasks() ?: emptyList())
    val tasks: StateFlow<List<TaskItem>> = _tasks.asStateFlow()

    private val _conflicts = MutableStateFlow<List<ScheduleConflict>>(emptyList())
    val conflicts: StateFlow<List<ScheduleConflict>> = _conflicts.asStateFlow()

    private val _selectedCategoryFilter = MutableStateFlow<Category?>(null)
    val selectedCategoryFilter: StateFlow<Category?> = _selectedCategoryFilter.asStateFlow()

    private val _syncStatus = MutableStateFlow("Local only")
    val syncStatus: StateFlow<String> = _syncStatus.asStateFlow()

    private val authStateListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        val newUid = firebaseAuth.currentUser?.uid
        if (newUid != activeUid) {
            activeUid = newUid
            startFirestoreSync()
        }
    }

    init {
        recalculateConflicts()
        runCatching {
            activeUid = auth.currentUser?.uid
            auth.addAuthStateListener(authStateListener)
        }
        startFirestoreSync()
    }

    private fun getTasksCollection(): CollectionReference {
        val uid = runCatching { auth.currentUser?.uid }.getOrNull()
        return if (!uid.isNullOrBlank()) {
            firestore.collection("users").document(uid).collection("tasks")
        } else {
            firestore.collection("tasks")
        }
    }

    fun startFirestoreSync() {
        snapshotListener?.remove()
        val uid = runCatching { auth.currentUser?.uid }.getOrNull()
        _syncStatus.value = if (!uid.isNullOrBlank()) "Syncing..." else "Local only"

        runCatching {
            snapshotListener = getTasksCollection().addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) {
                    _syncStatus.value = if (!uid.isNullOrBlank()) "Offline (Cached)" else "Local only"
                    return@addSnapshotListener
                }

                if (snapshot.isEmpty && _tasks.value.isNotEmpty() && !snapshot.metadata.isFromCache) {
                    syncAllToFirestore(_tasks.value)
                    markSyncedNow(uid)
                    return@addSnapshotListener
                }

                val cloudTasks = snapshot.documents
                    .mapNotNull { doc -> doc.toObject(FirestoreTaskDto::class.java)?.toTaskItem() }
                    .sortedBy { it.startTime }

                _tasks.value = cloudTasks
                recalculateConflicts()
                saveTasksToStorage()
                markSyncedNow(uid)
            }
        }
    }

    fun forceSyncNow() {
        val uid = runCatching { auth.currentUser?.uid }.getOrNull()
        _syncStatus.value = "Syncing..."
        syncAllToFirestore(_tasks.value)
        startFirestoreSync()
        markSyncedNow(uid)
    }

    private fun markSyncedNow(uid: String?) {
        val timeLabel = LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm a"))
        _syncStatus.value = if (!uid.isNullOrBlank()) "Synced $timeLabel" else "Local • $timeLabel"
    }

    fun setSelectedDate(date: LocalDate) {
        _selectedDate.value = date
        recalculateConflicts()
    }

    fun setCategoryFilter(category: Category?) {
        _selectedCategoryFilter.value = category
    }

    fun addTask(task: TaskItem) {
        _tasks.update { current ->
            (current + task).sortedBy { it.startTime }
        }
        recalculateConflicts()
        saveTasksToStorage()
        upsertTaskToFirestore(task)
    }

    fun updateTask(task: TaskItem) {
        _tasks.update { current ->
            current.map { if (it.id == task.id) task else it }.sortedBy { it.startTime }
        }
        recalculateConflicts()
        saveTasksToStorage()
        upsertTaskToFirestore(task)
    }

    fun dropTask(taskId: String) {
        _tasks.update { current ->
            current.filterNot { it.id == taskId }
        }
        recalculateConflicts()
        saveTasksToStorage()
        deleteTaskFromFirestore(taskId)
    }

    fun dropTasks(taskIds: Collection<String>): List<String> {
        val idSet = taskIds.toSet()
        if (idSet.isEmpty()) return emptyList()

        val removedIds = _tasks.value.filter { it.id in idSet }.map { it.id }
        if (removedIds.isEmpty()) return emptyList()

        _tasks.update { current ->
            current.filterNot { it.id in idSet }
        }
        recalculateConflicts()
        saveTasksToStorage()
        deleteTasksFromFirestore(removedIds)
        return removedIds
    }

    fun dropRecurringSeries(recurringGroupId: String): List<String> {
        if (recurringGroupId.isBlank()) return emptyList()

        val removedIds = _tasks.value
            .filter { it.recurringGroupId == recurringGroupId }
            .map { it.id }

        if (removedIds.isEmpty()) return emptyList()

        val idSet = removedIds.toSet()
        _tasks.update { current ->
            current.filterNot { it.id in idSet }
        }
        recalculateConflicts()
        saveTasksToStorage()
        deleteTasksFromFirestore(removedIds)
        return removedIds
    }

    fun clearAllTasks() {
        val taskIdsToDelete = _tasks.value.map { it.id }
        _tasks.value = emptyList()
        recalculateConflicts()
        saveTasksToStorage()
        deleteTasksFromFirestore(taskIdsToDelete)
    }

    fun deduplicateTasks(): Int {
        var removedCount = 0
        _tasks.update { current ->
            val unique = current.distinctBy { "${it.title.trim().lowercase()}_${it.date}_${it.startTime}" }
            removedCount = current.size - unique.size
            unique
        }
        if (removedCount > 0) {
            recalculateConflicts()
            saveTasksToStorage()
            syncAllToFirestore(_tasks.value)
        }
        return removedCount
    }

    fun toggleTaskCompletion(taskId: String) {
        var toggledTask: TaskItem? = null
        _tasks.update { current ->
            current.map {
                if (it.id == taskId) {
                    val updated = it.copy(isCompleted = !it.isCompleted)
                    toggledTask = updated
                    updated
                } else {
                    it
                }
            }
        }
        saveTasksToStorage()
        toggledTask?.let { upsertTaskToFirestore(it) }
    }

    fun handleDragAndDropReorder(draggedTask: TaskItem, newStartTime: LocalTime) {
        var updatedTasks: List<TaskItem> = emptyList()
        _tasks.update { current ->
            val resolvedList = conflictResolver.autoResolveDiscrepancy(
                draggedTask = draggedTask,
                newStartTime = newStartTime,
                existingTasks = current
            )
            updatedTasks = resolvedList
            resolvedList
        }
        recalculateConflicts()
        saveTasksToStorage()
        syncAllToFirestore(updatedTasks)
    }

    fun importScannedTasks(scannedTasks: List<TaskItem>) {
        if (scannedTasks.isEmpty()) return

        val incomingKeys = scannedTasks.map {
            "${it.title.trim().lowercase()}_${it.date}_${it.startTime}"
        }.toSet()

        val deduplicatedIncoming = scannedTasks.distinctBy {
            "${it.title.trim().lowercase()}_${it.date}_${it.startTime}"
        }

        val replacedIds = _tasks.value
            .filter { "${it.title.trim().lowercase()}_${it.date}_${it.startTime}" in incomingKeys }
            .map { it.id }

        _tasks.update { current ->
            val keptExisting = current.filterNot {
                "${it.title.trim().lowercase()}_${it.date}_${it.startTime}" in incomingKeys
            }
            (keptExisting + deduplicatedIncoming).sortedBy { it.startTime }
        }
        recalculateConflicts()
        saveTasksToStorage()

        if (replacedIds.isNotEmpty()) {
            deleteTasksFromFirestore(replacedIds)
        }
        syncAllToFirestore(deduplicatedIncoming)
    }

    private fun upsertTaskToFirestore(task: TaskItem) {
        runCatching {
            val dto = FirestoreTaskDto.fromTaskItem(task)
            getTasksCollection().document(task.id).set(dto)
        }
    }

    private fun deleteTaskFromFirestore(taskId: String) {
        runCatching {
            getTasksCollection().document(taskId).delete()
        }
    }

    private fun deleteTasksFromFirestore(taskIds: List<String>) {
        if (taskIds.isEmpty()) return
        runCatching {
            val collection = getTasksCollection()
            for (chunk in taskIds.chunked(400)) {
                val batch = firestore.batch()
                for (id in chunk) {
                    batch.delete(collection.document(id))
                }
                batch.commit()
            }
        }
    }

    private fun syncAllToFirestore(tasksToSync: List<TaskItem>) {
        if (tasksToSync.isEmpty()) return
        runCatching {
            val collection = getTasksCollection()
            for (chunk in tasksToSync.chunked(400)) {
                val batch = firestore.batch()
                for (task in chunk) {
                    val docRef = collection.document(task.id)
                    batch.set(docRef, FirestoreTaskDto.fromTaskItem(task))
                }
                batch.commit()
            }
        }
    }

    private fun saveTasksToStorage() {
        taskStorage?.saveTasks(_tasks.value)
    }

    private fun recalculateConflicts() {
        val dateTasks = _tasks.value.filter { it.date == _selectedDate.value }
        _conflicts.value = conflictResolver.findConflicts(dateTasks)
    }
}