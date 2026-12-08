package com.example.data.sync

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

data class LocalSyncStatus(
    val isSyncing: Boolean = false,
    val lastSyncedCount: Int = 0,
    val lastFailedCount: Int = 0,
    val lastSyncEpochMs: Long? = null,
    val lastSummary: String? = null
)

/**
 * Local synchronization coordinator that observes Firebase Authentication state.
 * The moment a user signs in (including returning sessions or opting in later from local mode),
 * it enqueues a reliable background WorkManager task to upload local Room SQLite playlists
 * and favorites to Firestore.
 */
class LocalSyncService(
    private val context: Context,
    private val auth: FirebaseAuth? = runCatching { Firebase.auth }.getOrNull()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val workManager: WorkManager by lazy { WorkManager.getInstance(context) }

    private val _syncStatus = MutableStateFlow(LocalSyncStatus())
    val syncStatus: StateFlow<LocalSyncStatus> = _syncStatus.asStateFlow()

    @Volatile
    private var lastObservedUid: String? = null

    @Volatile
    private var started = false

    private val authStateListener = auth?.let {
        FirebaseAuth.AuthStateListener { firebaseAuth ->
            val newUid = firebaseAuth.currentUser?.uid
            val previousUid = lastObservedUid
            lastObservedUid = newUid

            if (newUid != null && newUid != previousUid) {
                Log.d(TAG, "Login detected for user=$newUid; triggering background Firestore sync.")
                enqueueBackgroundSync(reason = REASON_LOGIN, expedited = false)
            } else if (newUid == null && previousUid != null) {
                Log.d(TAG, "Sign-out detected; cancelling pending cloud sync jobs.")
                workManager.cancelUniqueWork(UNIQUE_SYNC_WORK_NAME)
                _syncStatus.value = LocalSyncStatus()
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        observeWorkState()
        val listener = authStateListener ?: return
        auth?.addAuthStateListener(listener)
    }

    fun triggerManualSync() {
        if (auth?.currentUser == null) return
        enqueueBackgroundSync(reason = REASON_MANUAL, expedited = true)
    }

    fun scheduleSyncAfterLocalChange() {
        if (auth?.currentUser == null) return
        enqueueBackgroundSync(reason = REASON_LOCAL_CHANGE, expedited = false, initialDelaySeconds = 4L)
    }

    private fun enqueueBackgroundSync(
        reason: String,
        expedited: Boolean,
        initialDelaySeconds: Long = 0L
    ) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val builder = OneTimeWorkRequestBuilder<FirestoreSyncWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(FirestoreSyncWorker.KEY_REASON to reason))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.SECONDS)

        if (initialDelaySeconds > 0L) {
            builder.setInitialDelay(initialDelaySeconds, TimeUnit.SECONDS)
        } else if (expedited) {
            builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        }

        workManager.enqueueUniqueWork(
            UNIQUE_SYNC_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            builder.build()
        )
    }

    private fun observeWorkState() {
        scope.launch {
            workManager.getWorkInfosForUniqueWorkFlow(UNIQUE_SYNC_WORK_NAME)
                .collect { infos ->
                    val latest = infos.firstOrNull() ?: return@collect
                    when (latest.state) {
                        WorkInfo.State.RUNNING -> {
                            _syncStatus.update { it.copy(isSyncing = true) }
                        }
                        WorkInfo.State.ENQUEUED -> {
                            _syncStatus.update { it.copy(isSyncing = true) }
                        }
                        WorkInfo.State.SUCCEEDED -> {
                            val synced = latest.outputData.getInt(FirestoreSyncWorker.KEY_SYNCED_COUNT, 0)
                            val pulled = latest.outputData.getInt(FirestoreSyncWorker.KEY_PULLED_COUNT, 0)
                            val failed = latest.outputData.getInt(FirestoreSyncWorker.KEY_FAILED_COUNT, 0)
                            val syncedAt = latest.outputData.getLong(
                                FirestoreSyncWorker.KEY_SYNCED_AT_MS,
                                System.currentTimeMillis()
                            )
                            val summary = buildString {
                                append("Synced")
                                if (synced > 0) append(" • $synced backed up")
                                if (pulled > 0) append(" • $pulled restored locally")
                                if (synced == 0 && pulled == 0 && failed == 0) append(" • Up to date")
                                if (failed > 0) append(" • $failed failed")
                            }
                            _syncStatus.value = LocalSyncStatus(
                                isSyncing = false,
                                lastSyncedCount = synced + pulled,
                                lastFailedCount = failed,
                                lastSyncEpochMs = syncedAt,
                                lastSummary = summary
                            )
                        }
                        WorkInfo.State.FAILED -> {
                            _syncStatus.update {
                                it.copy(
                                    isSyncing = false,
                                    lastSummary = "Cloud sync paused. Will retry on next connection."
                                )
                            }
                        }
                        WorkInfo.State.CANCELLED -> {
                            _syncStatus.update { it.copy(isSyncing = false) }
                        }
                        WorkInfo.State.BLOCKED -> {
                            _syncStatus.update { it.copy(isSyncing = false) }
                        }
                    }
                }
        }
    }

    companion object {
        private const val TAG = "LocalSyncService"
        const val UNIQUE_SYNC_WORK_NAME = "afterlife_cloud_sync"

        private const val REASON_LOGIN = "login"
        private const val REASON_MANUAL = "manual"
        private const val REASON_LOCAL_CHANGE = "local_change"
    }
}
