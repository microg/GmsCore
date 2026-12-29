/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.vending.splitinstall.deferred

import android.content.Context
import android.os.Build.VERSION.SDK_INT
import android.os.Bundle
import android.util.Log
import androidx.annotation.RequiresApi
import com.google.android.finsky.splitinstallservice.ERROR_API_NOT_AVAILABLE
import com.google.android.finsky.splitinstallservice.ERROR_INTERNAL
import com.google.android.finsky.splitinstallservice.SPLIT_INSTALL_TAG
import com.google.android.finsky.splitinstallservice.SplitInstallException
import com.google.android.finsky.splitinstallservice.checkSplitIntentSnapshot
import com.google.android.finsky.splitinstallservice.coversSplit
import com.google.android.finsky.splitinstallservice.getInstalledPackageInfoOrNull
import com.google.android.finsky.splitinstallservice.getInstalledSplitSnapshot
import com.google.android.finsky.splitinstallservice.parseSplitTargets
import com.google.android.finsky.splitinstallservice.resolveSplitTargets
import com.google.android.finsky.splitinstallservice.toSplitSnapshot
import com.google.android.finsky.splitinstallservice.toSplitTargetResolutionError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.microg.vending.splitinstall.SplitInstallDatabase
import org.microg.vending.splitinstall.SplitInstallJobService
import org.microg.vending.splitinstall.SplitRemovalMarker
import org.microg.vending.splitinstall.SplitSession
import org.microg.vending.splitinstall.SplitTargetKind
import org.microg.vending.splitinstall.SplitTask
import org.microg.vending.splitinstall.SplitTaskState
import org.microg.vending.splitinstall.session.SplitSessionTransitions

internal class SplitDeferredTasks(
    private val context: Context, private val transitions: SplitSessionTransitions
) {
    private val database get() = SplitInstallDatabase.get(context)

    suspend fun register(packageName: String, splits: List<Bundle>, languages: Boolean, remove: Boolean): Unit = withContext(Dispatchers.IO) {
        if (SDK_INT < 21) throw SplitInstallException(ERROR_API_NOT_AVAILABLE)
        val kind = if (languages) SplitTargetKind.LANGUAGE else SplitTargetKind.MODULE
        val targets = parseSplitTargets(splits, kind, allowEmpty = !languages)
        val info = context.getInstalledPackageInfoOrNull(packageName) ?: throw SplitInstallException(ERROR_INTERNAL)
        if (targets.isEmpty()) return@withContext
        val snapshot = info.toSplitSnapshot()
        val names = if (remove) context.resolveSplitTargets(info, targets, removal = true) else emptyList()
        val wakeScheduled = database.transaction {
            context.checkSplitIntentSnapshot(snapshot, info)
            deleteStale(snapshot)
            val revision = nextRevision()
            if (remove) names.forEach { putMarker(SplitRemovalMarker(snapshot, it, revision)) }
            var needsWake = false
            if (!remove || SDK_INT >= 24) {
                val existing = tasks(snapshot).associateBy { it.target }
                targets.forEach { target ->
                    val previous = existing[target]
                    if (previous?.remove == remove && previous.state != SplitTaskState.FAILED) {
                        val updated = when {
                            remove -> previous
                            // The older session's result must not consume this newer request.
                            previous.state == SplitTaskState.CLAIMED -> previous.copy(
                                revision = revision, state = SplitTaskState.PENDING, sessionId = null
                            )

                            else -> previous.copy(revision = revision)
                        }
                        if (!remove) putTask(updated)
                        needsWake = needsWake || updated.state == SplitTaskState.PENDING
                        return@forEach
                    }
                    putTask(SplitTask(snapshot, target, remove, revision))
                    needsWake = true
                }
            } else {
                tasks(snapshot).filter { it.target in targets }.forEach(::deleteTask)
            }
            // The worker also opens a write transaction, so it cannot scan before this commits.
            if (needsWake && !SplitInstallJobService.schedule(context)) {
                Log.d(SPLIT_INSTALL_TAG, "Deferred split registration schedule failed: package=$packageName, revision=$revision")
                throw SplitInstallException(ERROR_INTERNAL)
            }
            needsWake
        }
        if (!wakeScheduled && !SplitInstallJobService.schedule(context)) {
            Log.d(SPLIT_INSTALL_TAG, "Deferred split follow-up schedule failed: package=$packageName")
        }
    }

    @RequiresApi(21)
    fun claim(connected: Boolean): SplitSession? {
        val groups = database.transaction {
            claimableTasks(connected).filter { it.runAt <= System.currentTimeMillis() }
        }.groupBy { Triple(it.snapshot, it.revision, it.remove) }
        for (batch in groups.values) {
            val first = batch.first()
            val packageName = first.snapshot.packageName
            val revision = first.revision
            val info = context.getInstalledPackageInfoOrNull(packageName)
            if (info == null || info.toSplitSnapshot() != first.snapshot) {
                Log.d(SPLIT_INSTALL_TAG, "Dropping stale deferred split tasks: package=$packageName, revision=$revision")
                database.transaction { batch.forEach(::deleteTask) }
                continue
            }
            val targets = batch.map { it.target }.sortedWith(compareBy({ it.kind }, { it.name }))
            val requested = try {
                context.resolveSplitTargets(info, targets, first.remove)
            } catch (e: Exception) {
                val error = e.toSplitTargetResolutionError() ?: throw e
                Log.d(
                    SPLIT_INSTALL_TAG, "Deferred split target resolution failed: package=$packageName, revision=$revision, " + "error=$error, exception=${e.javaClass.simpleName}"
                )
                database.transaction {
                    val current = pendingBatchTasks(first).associateBy { it.target }
                    batch.filter { current[it.target] == it }.forEach {
                        putTask(it.copy(state = SplitTaskState.FAILED, errorCode = error))
                    }
                }
                continue
            }
            val installed = info.splitNames.orEmpty()
            val result = database.transaction {
                val uninstallPending = hasUninstallCleanup(first.snapshot.installation)
                if (uninstallPending || hasActiveSession(packageName)) {
                    val reason = if (uninstallPending) "uninstall cleanup pending" else "active install session"
                    Log.d(SPLIT_INSTALL_TAG, "Deferred split claim skipped: package=$packageName, revision=$revision, reason=$reason")
                    return@transaction null
                }
                if (context.getInstalledSplitSnapshot(packageName) != first.snapshot) {
                    Log.d(SPLIT_INSTALL_TAG, "Package changed while claiming deferred splits: package=$packageName, revision=$revision")
                    batch.forEach(::deleteTask)
                    return@transaction null
                }
                val current = pendingBatchTasks(first).associateBy { it.target }
                if (batch.any { current[it.target] != it }) {
                    Log.d(SPLIT_INSTALL_TAG, "Deferred split tasks changed before claim: package=$packageName, revision=$revision")
                    return@transaction null
                }
                val activeMarkers = markers(first.snapshot)
                val newerRemovals = activeMarkers.filter { it.revision > first.revision }
                val changes = if (first.remove) requested.filter { split ->
                    split in installed && activeMarkers.any { coversSplit(it.name, split) }
                } else requested.filterNot { it in installed || newerRemovals.any { marker -> coversSplit(marker.name, it) } }
                if (changes.isEmpty()) {
                    batch.forEach(::deleteTask)
                    if (!first.remove) {
                        transitions.clearMarkers(this, first.snapshot, requested, first.revision, markers = activeMarkers)
                    }
                    return@transaction null
                }
                val session = insertSession(
                    SplitSession(
                        snapshot = first.snapshot,
                        deferred = true,
                        removal = first.remove,
                        targets = targets,
                        requestedSplits = if (first.remove) emptyList() else requested,
                        addSplits = if (first.remove) emptyList() else changes,
                        removeSplits = if (first.remove) changes else emptyList(),
                        createdAt = System.currentTimeMillis(),
                        revision = 1,
                        intentRevision = first.revision
                    )
                )
                batch.forEach { putTask(it.copy(state = SplitTaskState.CLAIMED, sessionId = session.id)) }
                session
            }
            if (result != null) return result
        }
        return null
    }
}
