/**
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.finsky.splitinstallservice

import android.content.Context
import android.content.Intent
import android.os.Build.VERSION.SDK_INT
import android.os.Bundle
import android.util.Log
import androidx.annotation.RequiresApi
import com.android.vending.VendingPreferences
import com.google.android.finsky.isNetworkConnected
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.microg.vending.splitinstall.SplitInstallDatabase
import org.microg.vending.splitinstall.SplitInstallExecutor
import org.microg.vending.splitinstall.SplitInstallJobService
import org.microg.vending.splitinstall.SplitPhase
import org.microg.vending.splitinstall.SplitSession
import org.microg.vending.splitinstall.SplitTaskState
import org.microg.vending.splitinstall.cleanup.SplitUninstallCleanup
import org.microg.vending.splitinstall.deferred.SplitDeferredTasks
import org.microg.vending.splitinstall.nextSplitWakeAt
import org.microg.vending.splitinstall.session.SplitSessionRecovery
import org.microg.vending.splitinstall.session.SplitSessionTransitions
import java.util.concurrent.ConcurrentHashMap

internal const val RECORD_RETENTION = 24 * 60 * 60 * 1000L

internal class SplitInstallManager(context: Context) {
    private val context = context.applicationContext
    private val database get() = SplitInstallDatabase.get(context)
    private val publisher = SplitSessionPublisher(this.context)
    private val transitions = SplitSessionTransitions(this.context, publisher)
    private val recovery = SplitSessionRecovery(this.context, publisher, transitions)
    private val uninstallCleanup = SplitUninstallCleanup(this.context, publisher, transitions)
    private val deferredTasks = SplitDeferredTasks(this.context, transitions)
    private val executor = SplitInstallExecutor(this.context, publisher, transitions, recovery)

    suspend fun startInstall(packageName: String, splits: List<Bundle>, onStarted: (Int) -> Unit) = withContext(Dispatchers.IO) {
        if (SDK_INT < 21) throw SplitInstallException(ERROR_API_NOT_AVAILABLE)
        val targets = parseSplitTargets(splits)
        val info = context.getInstalledPackageInfoOrNull(packageName) ?: run {
            Log.d(SPLIT_INSTALL_TAG, "Split start target is unavailable")
            throw SplitInstallException(ERROR_INTERNAL)
        }
        val snapshot = info.toSplitSnapshot()
        val requested = context.resolveSplitTargets(info, targets)
        val installed = info.splitNames.orEmpty()
        val added = requested.filterNot { it in installed }
        synchronized(publicationLock) {
            val result = database.transaction {
                context.checkSplitIntentSnapshot(snapshot, info)
                deleteStale(snapshot)
                val current = active(packageName)
                if (added.isEmpty()) {
                    val related =
                        current != null && current.snapshot.installation == snapshot.installation && (current.targets.any { it in targets } || (current.requestedSplits + current.addSplits + current.removeSplits).any { split ->
                            requested.any { coversSplit(it, split) || coversSplit(split, it) }
                        })
                    if (!related) {
                        val revision = nextRevision()
                        tasks(snapshot).filter { it.target in targets }.forEach(::deleteTask)
                        transitions.clearMarkers(this, snapshot, requested, revision)
                        return@transaction SplitSession(snapshot = snapshot, targets = targets, phase = SplitPhase.INSTALLED, createdAt = now())
                    }
                }
                val session = if (current != null) {
                    if (current.snapshot != snapshot || current.removal || current.phase == SplitPhase.CANCEL_REQUESTED || current.targets != targets) {
                        val overlap = current.targets.any { it in targets } || current.addSplits.any { it in requested } || current.removeSplits.any { it in requested }
                        Log.d(SPLIT_INSTALL_TAG, "Split start conflicts with active session: session=${current.id}, phase=${current.phase}, overlap=$overlap")
                        val error = if (overlap) ERROR_INCOMPATIBLE_WITH_EXISTING_SESSION else ERROR_ACTIVE_SESSIONS_LIMIT_EXCEEDED
                        throw SplitInstallException(error)
                    }
                    val preparing = current.phase == SplitPhase.QUEUED || current.phase == SplitPhase.DOWNLOADING
                    if (!preparing && (current.requestedSplits.toSet() != requested.toSet() || !current.addSplits.containsAll(added))) {
                        Log.d(SPLIT_INSTALL_TAG, "Split request changed after preparation: session=${current.id}, phase=${current.phase}")
                        throw SplitInstallException(ERROR_INCOMPATIBLE_WITH_EXISTING_SESSION)
                    }
                    val takingOverConfirmation = current.phase == SplitPhase.WAIT_CONFIRMATION && current.usesDeferredConfirmation()
                    current.copy(
                        deferred = false,
                        requestedSplits = requested,
                        addSplits = if (preparing) added else current.addSplits,
                        deadline = if (takingOverConfirmation) now() + RECORD_RETENTION else current.deadline,
                        revision = current.revision + if (takingOverConfirmation) 1 else 0,
                        intentRevision = nextRevision()
                    ).also(::updateSession)
                } else {
                    val revision = nextRevision()
                    val related = tasks(snapshot).filter { it.target in targets }
                    val created = insertSession(
                        SplitSession(
                            snapshot = snapshot, targets = targets, requestedSplits = requested, addSplits = added, createdAt = now(), revision = 1, intentRevision = revision
                        )
                    )
                    related.forEach { task ->
                        putTask(task.copy(remove = false, state = SplitTaskState.CLAIMED, sessionId = created.id, revision = revision, tries = 0))
                    }
                    created
                }
                // The worker waits on the same database transaction before scanning for work.
                if (!SplitInstallJobService.schedule(context)) {
                    Log.d(SPLIT_INSTALL_TAG, "Split start rolled back because scheduling failed: session=${session.id}")
                    throw SplitInstallException(ERROR_INTERNAL)
                }
                session
            }
            onStarted(result.id)
            if (result.id == 0) publisher.sendUpdate(result) else publisher.publish(result.id, force = true)
        }
    }

    suspend fun deferredInstall(packageName: String, splits: List<Bundle>, languages: Boolean = false) = deferredTasks.register(packageName, splits, languages, remove = false)

    suspend fun deferredUninstall(packageName: String, splits: List<Bundle>, languages: Boolean) = deferredTasks.register(packageName, splits, languages, remove = true)

    suspend fun getSessionState(packageName: String, id: Int): Bundle = withContext(Dispatchers.IO) {
        checkSupported()
        val snapshot = context.getInstalledSplitSnapshot(packageName) ?: throw SplitInstallException(ERROR_SESSION_NOT_FOUND)
        val session = database.transaction { session(id) }?.takeIf { it.snapshot == snapshot && !it.removal } ?: throw SplitInstallException(ERROR_SESSION_NOT_FOUND)
        publisher.clientState(session)
    }

    suspend fun getSessionStates(packageName: String): List<Bundle> = withContext(Dispatchers.IO) {
        checkSupported()
        val snapshot = context.getInstalledSplitSnapshot(packageName) ?: return@withContext emptyList()
        val session = database.transaction { active(snapshot.packageName) }?.takeIf { it.snapshot == snapshot && !it.removal } ?: return@withContext emptyList()
        listOf(publisher.clientState(session))
    }

    suspend fun cancelInstall(packageName: String, id: Int) = withContext(Dispatchers.IO) {
        checkSupported()
        val snapshot = context.getInstalledSplitSnapshot(packageName) ?: throw SplitInstallException(ERROR_SESSION_NOT_FOUND)
        requestCancellation(id) { it.snapshot == snapshot && !it.removal }
    }

    suspend fun cancelNativeSession(splitSessionId: Int, nativeId: Int, attempt: String) = withContext(Dispatchers.IO) {
        if (SDK_INT >= 21) requestCancellation(splitSessionId, ignoreMissing = true) {
            it.nativeId == nativeId && it.attempt == attempt && it.phase == SplitPhase.WAIT_CONFIRMATION
        }
    }

    private fun requestCancellation(id: Int, ignoreMissing: Boolean = false, match: (SplitSession) -> Boolean) {
        val changed = database.transaction {
            val current = session(id)
            if (current == null || !match(current)) {
                if (ignoreMissing) {
                    Log.d(SPLIT_INSTALL_TAG, "Stale split confirmation cancellation ignored: session=$id, phase=${current?.phase}")
                    return@transaction false
                }
                throw SplitInstallException(ERROR_SESSION_NOT_FOUND)
            }
            if (current.phase.terminal || current.phase == SplitPhase.CANCEL_REQUESTED || current.phase == SplitPhase.VERIFYING_RESULT) return@transaction false
            updateSession(current.moveTo(SplitPhase.CANCEL_REQUESTED))
            true
        }
        if (changed) {
            Log.d(SPLIT_INSTALL_TAG, "Split cancellation requested: session=$id")
            workers[id]?.cancel()
            publisher.publish(id)
            wake()
        }
    }

    @RequiresApi(21)
    suspend fun onPackageFullyRemoved(packageName: String) = withContext(Dispatchers.IO) {
        val existingDatabase = SplitInstallDatabase.existing(context) ?: return@withContext
        val registered = synchronized(publicationLock) {
            val (hasWork, activeId) = uninstallCleanup.register(existingDatabase, packageName)
            activeId?.let { workers[it]?.cancel() }
            hasWork
        }
        if (registered) wake()
    }

    @RequiresApi(21)
    suspend fun runRequested(id: Int) = withContext(Dispatchers.IO) {
        try {
            workerLock.withLock { process(id) }
        } finally {
            wake()
        }
    }

    @RequiresApi(21)
    suspend fun runPending(): Long? = withContext(Dispatchers.IO) {
        workerLock.withLock {
            uninstallCleanup.processPending()
            val active = database.transaction {
                val sessions = activeSessions()
                if (sessions.isEmpty()) return@transaction sessions
                val uninstalling = uninstallCleanups().toHashSet()
                sessions.filterNot { it.snapshot.installation in uninstalling }
            }
            active.forEach { session ->
                currentCoroutineContext().ensureActive()
                recovery.reconcile(session)
            }
            database.transaction { unpublishedSessionIds() }.forEach { publisher.refreshAfterChange(it) }
            val enabled = VendingPreferences.isSplitInstallEnabled(context)
            if (enabled) {
                while (VendingPreferences.isSplitInstallEnabled(context)) {
                    currentCoroutineContext().ensureActive()
                    val connected = context.isNetworkConnected()
                    val next = database.transaction {
                        activeSessions().firstOrNull {
                            (it.phase == SplitPhase.QUEUED || it.phase == SplitPhase.DOWNLOADING) && (connected || !it.deferred || it.removal) && !hasUninstallCleanup(it.snapshot.installation)
                        }
                    } ?: deferredTasks.claim(connected) ?: break
                    process(next.id)
                    uninstallCleanup.processPending()
                }
            }
            collectExpired()
            context.nextSplitWakeAt(enabled, nextCleanupAt)
        }
    }

    @RequiresApi(21)
    private suspend fun process(id: Int) = coroutineScope {
        val worker = async(start = CoroutineStart.LAZY) {
            executor.execute(id) { workers[id]?.isActive == true }
        }
        workers[id] = worker
        try {
            worker.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            Log.d(SPLIT_INSTALL_TAG, "Split worker interrupted, checking session for recovery: session=$id")
            database.transaction { session(id) }?.let(recovery::reconcile)
        } finally {
            workers.remove(id, worker)
        }
    }

    @RequiresApi(21)
    suspend fun onInstallerResult(intent: Intent) = withContext(Dispatchers.IO) {
        if (recovery.handleInstallerResult(intent)) wake()
    }

    private fun collectExpired() {
        val time = now()
        if (time < nextCleanupAt) return
        database.transaction { finishedNativeSessionKeys() }.forEach { (id, nativeId, attempt) ->
            publisher.cancelInstallerBroadcasts(id, nativeId, attempt)
        }
        nextCleanupAt = time + RECORD_RETENTION
        val ids = database.transaction {
            deleteExpired(time - RECORD_RETENTION)
            sessionIds()
        }
        context.splitInstallCacheDirectory().listFiles()?.filter {
            it.name.toIntOrNull()?.let { id -> id !in ids } ?: (it.lastModified() < time - RECORD_RETENTION)
        }?.forEach { entry ->
            if (!entry.deleteRecursively()) {
                Log.d(SPLIT_INSTALL_TAG, "Split expired cache cleanup failed: session=${entry.name.toIntOrNull()}")
            }
        }
    }

    private fun wake() {
        if (SDK_INT >= 21) SplitInstallJobService.schedule(context)
    }

    private fun checkSupported() {
        if (SDK_INT < 21) throw SplitInstallException(ERROR_API_NOT_AVAILABLE)
    }

    private fun now() = System.currentTimeMillis()

    companion object {
        private val workerLock = Mutex()
        private val workers = ConcurrentHashMap<Int, Job>()
        private var nextCleanupAt = 0L
    }
}
