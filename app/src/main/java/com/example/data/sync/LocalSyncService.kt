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
import com.example.data.local.PlaybackPreferences
import com.example.util.ConnectivityObserver
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class SyncPhase {
    SIGNED_OUT,
    IDLE,
    WAITING_FOR_NETWORK,
    CHECKING_CLOUD,
    SYNCING_TRACKS,
    SYNCING_PLAYLISTS,
    SYNCING_PROFILE,
    UP_TO_DATE,
    ERROR;

    val isActive: Boolean
        get() = this == CHECKING_CLOUD ||
            this == SYNCING_TRACKS ||
            this == SYNCING_PLAYLISTS ||
            this == SYNCING_PROFILE

    companion object {
        fun fromWireName(raw: String?): SyncPhase =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: CHECKING_CLOUD
    }
}

data class LocalSyncStatus(
    val isSyncing: Boolean = false,
    val phase: SyncPhase = SyncPhase.IDLE,
    val progressCurrent: Int = 0,
    val progressTotal: Int = 0,
    val statusHeadline: String = "Cloud sync ready",
    val statusDetail: String = "",
    val pendingChanges: Boolean = false,
    val lastSyncedCount: Int = 0,
    val lastFailedCount: Int = 0,
    val lastSyncEpochMs: Long? = null,
    val lastSummary: String? = null
)

/**
 * Apple iCloud-grade synchronization coordinator.
 *
 * Key guarantees:
 * 1. Never cancels an active in-flight sync when local edits happen — instead marks a dirty flag
 *    so one clean delta follow-up pass runs right after completion.
 * 2. Never spins infinitely when offline or inside a debounce window — clearly surfaces
 *    [SyncPhase.WAITING_FOR_NETWORK] or scheduled state.
 * 3. Streams live phase and progress counters directly from [FirestoreSyncWorker].
 */
class LocalSyncService(
    private val context: Context,
    private val playbackPreferences: PlaybackPreferences? = null,
    private val connectivityObserver: ConnectivityObserver? = null,
    private val auth: FirebaseAuth? = runCatching { Firebase.auth }.getOrNull()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val workManager: WorkManager by lazy { WorkManager.getInstance(context) }

    private val _syncStatus = MutableStateFlow(
        if (auth?.currentUser == null) {
            LocalSyncStatus(
                phase = SyncPhase.SIGNED_OUT,
                statusHeadline = "Not signed in",
                statusDetail = "Sign in with Google to back up your library"
            )
        } else {
            LocalSyncStatus()
        }
    )
    val syncStatus: StateFlow<LocalSyncStatus> = _syncStatus.asStateFlow()

    @Volatile
    private var lastObservedUid: String? = null

    @Volatile
    private var started = false

    @Volatile
    private var isWorkRunning = false

    private val localChangeDuringActiveRun = AtomicBoolean(false)

    private val authStateListener = auth?.let {
        FirebaseAuth.AuthStateListener { firebaseAuth ->
            val newUid = firebaseAuth.currentUser?.uid
            val previousUid = lastObservedUid
            lastObservedUid = newUid

            if (newUid != null && newUid != previousUid) {
                Log.d(TAG, "Login detected for user=$newUid; triggering delta Firestore sync.")
                _syncStatus.update {
                    it.copy(
                        phase = if (isOnlineNow()) SyncPhase.CHECKING_CLOUD else SyncPhase.WAITING_FOR_NETWORK,
                        statusHeadline = if (isOnlineNow()) "Preparing cloud sync..." else "Paused • Offline",
                        statusDetail = if (isOnlineNow()) "Checking your cloud library" else "Will sync automatically once connected"
                    )
                }
                enqueueBackgroundSync(
                    reason = REASON_LOGIN,
                    expedited = false,
                    policy = ExistingWorkPolicy.KEEP
                )
            } else if (newUid == null) {
                if (previousUid != null) {
                    Log.d(TAG, "Sign-out detected; cancelling pending cloud sync jobs.")
                    workManager.cancelUniqueWork(UNIQUE_SYNC_WORK_NAME)
                    scope.launch { playbackPreferences?.resetSyncCheckpoints() }
                }
                isWorkRunning = false
                localChangeDuringActiveRun.set(false)
                _syncStatus.value = LocalSyncStatus(
                    phase = SyncPhase.SIGNED_OUT,
                    statusHeadline = "Not signed in",
                    statusDetail = "Sign in with Google to sync across devices"
                )
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        hydratePersistedSyncState()
        observeConnectivity()
        observeWorkState()
        val listener = authStateListener ?: return
        auth?.addAuthStateListener(listener)
    }

    fun triggerManualSync() {
        if (auth?.currentUser == null) return
        if (!isOnlineNow()) {
            _syncStatus.update {
                it.copy(
                    isSyncing = false,
                    phase = SyncPhase.WAITING_FOR_NETWORK,
                    statusHeadline = "Paused • Offline",
                    statusDetail = "Connect to Wi-Fi or mobile data to sync now",
                    lastSummary = "Paused • Waiting for internet"
                )
            }
            return
        }
        scope.launch { playbackPreferences?.markLocalChangesPending(true) }
        if (isWorkRunning) {
            localChangeDuringActiveRun.set(true)
            return
        }
        _syncStatus.update {
            it.copy(
                isSyncing = true,
                phase = SyncPhase.CHECKING_CLOUD,
                progressCurrent = 0,
                progressTotal = 4,
                statusHeadline = "Checking cloud...",
                statusDetail = "Comparing device and cloud changes"
            )
        }
        enqueueBackgroundSync(
            reason = REASON_MANUAL,
            expedited = true,
            initialDelaySeconds = 0L,
            policy = ExistingWorkPolicy.REPLACE
        )
    }

    fun scheduleSyncAfterLocalChange() {
        if (auth?.currentUser == null) return
        scope.launch { playbackPreferences?.markLocalChangesPending(true) }
        if (isWorkRunning) {
            // Do NOT cancel an active sync; queue a clean delta follow-up pass once it finishes.
            localChangeDuringActiveRun.set(true)
            _syncStatus.update { it.copy(pendingChanges = true) }
            return
        }
        _syncStatus.update { current ->
            if (!isOnlineNow()) {
                current.copy(
                    isSyncing = false,
                    phase = SyncPhase.WAITING_FOR_NETWORK,
                    pendingChanges = true,
                    statusHeadline = "Changes saved locally",
                    statusDetail = "Will sync automatically when back online",
                    lastSummary = "Waiting for internet to sync"
                )
            } else {
                current.copy(
                    pendingChanges = true
                )
            }
        }
        enqueueBackgroundSync(
            reason = REASON_LOCAL_CHANGE,
            expedited = false,
            initialDelaySeconds = 3L,
            policy = ExistingWorkPolicy.KEEP
        )
    }

    private fun isOnlineNow(): Boolean = connectivityObserver?.isCurrentlyOnline() ?: true

    private fun hydratePersistedSyncState() {
        val prefs = playbackPreferences ?: return
        scope.launch {
            prefs.settingsFlow
                .map { it.lastSuccessfulSyncAtMs to it.hasPendingLocalChanges }
                .distinctUntilChanged()
                .collect { (lastSyncMs, hasPending) ->
                    if (auth?.currentUser == null) return@collect
                    _syncStatus.update { current ->
                        if (current.isSyncing) {
                            current.copy(pendingChanges = hasPending)
                        } else {
                            val resolvedLastMs = lastSyncMs.takeIf { it > 0L } ?: current.lastSyncEpochMs
                            val isOnline = isOnlineNow()
                            val resolvedPhase = when {
                                current.phase == SyncPhase.ERROR -> SyncPhase.ERROR
                                !isOnline && hasPending -> SyncPhase.WAITING_FOR_NETWORK
                                !isOnline -> SyncPhase.WAITING_FOR_NETWORK
                                resolvedLastMs != null -> SyncPhase.UP_TO_DATE
                                else -> SyncPhase.IDLE
                            }
                            val resolvedHeadline = when (resolvedPhase) {
                                SyncPhase.ERROR -> current.statusHeadline
                                SyncPhase.WAITING_FOR_NETWORK -> if (hasPending) "Changes waiting for internet" else "Paused • Offline"
                                SyncPhase.UP_TO_DATE -> "Everything synced"
                                else -> current.statusHeadline
                            }
                            current.copy(
                                phase = resolvedPhase,
                                statusHeadline = resolvedHeadline,
                                pendingChanges = hasPending,
                                lastSyncEpochMs = resolvedLastMs
                            )
                        }
                    }
                }
        }
    }

    private fun observeConnectivity() {
        val observer = connectivityObserver ?: return
        scope.launch {
            var wasOnline = observer.isCurrentlyOnline()
            observer.isOnline.collect { online ->
                val signedIn = auth?.currentUser != null
                if (!signedIn) {
                    wasOnline = online
                    return@collect
                }
                if (!online && !isWorkRunning) {
                    _syncStatus.update { current ->
                        current.copy(
                            isSyncing = false,
                            phase = SyncPhase.WAITING_FOR_NETWORK,
                            statusHeadline = if (current.pendingChanges) "Changes saved locally" else "Paused • Offline",
                            statusDetail = "Will sync automatically when you reconnect"
                        )
                    }
                } else if (online && !wasOnline) {
                    val hasPending = playbackPreferences?.hasPendingLocalChangesOnce() ?: false
                    if (hasPending && !isWorkRunning) {
                        enqueueBackgroundSync(
                            reason = REASON_RECONNECT,
                            expedited = false,
                            initialDelaySeconds = 1L,
                            policy = ExistingWorkPolicy.KEEP
                        )
                    } else if (!isWorkRunning) {
                        _syncStatus.update { current ->
                            if (current.phase == SyncPhase.WAITING_FOR_NETWORK) {
                                current.copy(
                                    phase = if (current.lastSyncEpochMs != null) SyncPhase.UP_TO_DATE else SyncPhase.IDLE,
                                    statusHeadline = if (current.lastSyncEpochMs != null) "Everything synced" else "Cloud sync ready",
                                    statusDetail = ""
                                )
                            } else {
                                current
                            }
                        }
                    }
                }
                wasOnline = online
            }
        }
    }

    private fun enqueueBackgroundSync(
        reason: String,
        expedited: Boolean,
        initialDelaySeconds: Long = 0L,
        policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP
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
            policy,
            builder.build()
        )
    }

    private fun observeWorkState() {
        scope.launch {
            val wm = runCatching { workManager }.getOrNull() ?: return@launch
            wm.getWorkInfosForUniqueWorkFlow(UNIQUE_SYNC_WORK_NAME)
                .collect { infos ->
                    if (auth?.currentUser == null) return@collect
                    val latest = infos.firstOrNull() ?: return@collect
                    when (latest.state) {
                        WorkInfo.State.RUNNING -> {
                            isWorkRunning = true
                            val progress = latest.progress
                            val phase = SyncPhase.fromWireName(progress.getString(FirestoreSyncWorker.KEY_PROGRESS_PHASE))
                            val currentStep = progress.getInt(FirestoreSyncWorker.KEY_PROGRESS_CURRENT, 0)
                            val totalSteps = progress.getInt(FirestoreSyncWorker.KEY_PROGRESS_TOTAL, 4)
                            val headline = progress.getString(FirestoreSyncWorker.KEY_PROGRESS_HEADLINE)
                                ?.takeIf { it.isNotBlank() }
                                ?: when (phase) {
                                    SyncPhase.CHECKING_CLOUD -> "Checking cloud..."
                                    SyncPhase.SYNCING_TRACKS -> "Syncing songs..."
                                    SyncPhase.SYNCING_PLAYLISTS -> "Syncing playlists..."
                                    SyncPhase.SYNCING_PROFILE -> "Syncing preferences..."
                                    else -> "Syncing library..."
                                }
                            val detail = progress.getString(FirestoreSyncWorker.KEY_PROGRESS_DETAIL).orEmpty()
                            _syncStatus.update {
                                it.copy(
                                    isSyncing = true,
                                    phase = phase,
                                    progressCurrent = currentStep,
                                    progressTotal = totalSteps,
                                    statusHeadline = headline,
                                    statusDetail = detail,
                                    lastSummary = headline
                                )
                            }
                        }

                        WorkInfo.State.ENQUEUED -> {
                            isWorkRunning = false
                            val online = isOnlineNow()
                            _syncStatus.update { current ->
                                if (!online) {
                                    current.copy(
                                        isSyncing = false,
                                        phase = SyncPhase.WAITING_FOR_NETWORK,
                                        statusHeadline = "Changes saved locally",
                                        statusDetail = "Waiting for Wi-Fi or mobile data",
                                        pendingChanges = true,
                                        lastSummary = "Paused • Offline"
                                    )
                                } else {
                                    // Never spin infinitely during the short debounce window
                                    current.copy(
                                        isSyncing = false,
                                        pendingChanges = true
                                    )
                                }
                            }
                        }

                        WorkInfo.State.SUCCEEDED -> {
                            isWorkRunning = false
                            val pushed = latest.outputData.getInt(FirestoreSyncWorker.KEY_SYNCED_COUNT, 0)
                            val pulled = latest.outputData.getInt(FirestoreSyncWorker.KEY_PULLED_COUNT, 0)
                            val deleted = latest.outputData.getInt(FirestoreSyncWorker.KEY_DELETED_COUNT, 0)
                            val failed = latest.outputData.getInt(FirestoreSyncWorker.KEY_FAILED_COUNT, 0)
                            val syncedAt = latest.outputData.getLong(
                                FirestoreSyncWorker.KEY_SYNCED_AT_MS,
                                System.currentTimeMillis()
                            )

                            val hasFollowUp = localChangeDuringActiveRun.getAndSet(false)
                            val detail = buildHumanSyncDetail(pushed, pulled, deleted, failed)
                            val headline = if (failed > 0) "Partially synced" else "Everything synced"
                            val phase = if (failed > 0) SyncPhase.ERROR else SyncPhase.UP_TO_DATE

                            _syncStatus.value = LocalSyncStatus(
                                isSyncing = false,
                                phase = phase,
                                progressCurrent = 4,
                                progressTotal = 4,
                                statusHeadline = headline,
                                statusDetail = detail,
                                pendingChanges = hasFollowUp,
                                lastSyncedCount = pushed + pulled + deleted,
                                lastFailedCount = failed,
                                lastSyncEpochMs = syncedAt,
                                lastSummary = detail
                            )

                            if (hasFollowUp && auth?.currentUser != null) {
                                enqueueBackgroundSync(
                                    reason = REASON_FOLLOW_UP,
                                    expedited = false,
                                    initialDelaySeconds = 2L,
                                    policy = ExistingWorkPolicy.KEEP
                                )
                            }
                        }

                        WorkInfo.State.FAILED -> {
                            isWorkRunning = false
                            val online = isOnlineNow()
                            _syncStatus.update {
                                it.copy(
                                    isSyncing = false,
                                    phase = if (online) SyncPhase.ERROR else SyncPhase.WAITING_FOR_NETWORK,
                                    statusHeadline = if (online) "Sync couldn't complete" else "Paused • Offline",
                                    statusDetail = if (online) "Tap Sync Now to retry" else "Will retry automatically when connected",
                                    lastSummary = if (online) "Sync paused • Tap to retry" else "Paused • Offline"
                                )
                            }
                        }

                        WorkInfo.State.CANCELLED,
                        WorkInfo.State.BLOCKED -> {
                            isWorkRunning = false
                            _syncStatus.update { it.copy(isSyncing = false) }
                        }
                    }
                }
        }
    }

    private fun buildHumanSyncDetail(pushed: Int, pulled: Int, deleted: Int, failed: Int): String {
        if (failed > 0) {
            return "$failed change${if (failed == 1) "" else "s"} couldn't sync • Tap Sync Now to retry"
        }
        val parts = mutableListOf<String>()
        if (pushed > 0) parts += "$pushed backed up"
        if (pulled > 0) parts += "$pulled updated from cloud"
        if (deleted > 0) parts += "$deleted removed"
        return if (parts.isEmpty()) "All changes up to date" else parts.joinToString(" • ")
    }

    companion object {
        private const val TAG = "LocalSyncService"
        const val UNIQUE_SYNC_WORK_NAME = "afterlife_cloud_sync"

        private const val REASON_LOGIN = "login"
        private const val REASON_MANUAL = "manual"
        private const val REASON_LOCAL_CHANGE = "local_change"
        private const val REASON_RECONNECT = "reconnect"
        private const val REASON_FOLLOW_UP = "follow_up"
    }
}
