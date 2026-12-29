/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.vending.splitinstall.session

import android.content.Context
import android.util.Log
import androidx.annotation.RequiresApi
import com.google.android.finsky.isNetworkConnected
import com.google.android.finsky.splitinstallservice.ERROR_APP_NOT_OWNED
import com.google.android.finsky.splitinstallservice.ERROR_INSUFFICIENT_STORAGE
import com.google.android.finsky.splitinstallservice.ERROR_INTERNAL
import com.google.android.finsky.splitinstallservice.ERROR_NETWORK
import com.google.android.finsky.splitinstallservice.ERROR_SESSION_NOT_FOUND
import com.google.android.finsky.splitinstallservice.NO_ERROR
import com.google.android.finsky.splitinstallservice.SPLIT_INSTALL_TAG
import com.google.android.finsky.splitinstallservice.SplitSessionPublisher
import com.google.android.finsky.splitinstallservice.coversSplit
import com.google.android.finsky.splitinstallservice.getInstalledPackageInfoOrNull
import com.google.android.finsky.splitinstallservice.moveTo
import com.google.android.finsky.splitinstallservice.resolveSplitTargets
import com.google.android.finsky.splitinstallservice.toSplitSnapshot
import com.google.android.finsky.splitinstallservice.toSplitTargetResolutionError
import org.microg.vending.splitinstall.SplitInstallDatabase
import org.microg.vending.splitinstall.SplitPhase
import org.microg.vending.splitinstall.SplitRemovalMarker
import org.microg.vending.splitinstall.SplitSession
import org.microg.vending.splitinstall.SplitSnapshot
import org.microg.vending.splitinstall.SplitTargetKind
import org.microg.vending.splitinstall.SplitTaskState

private const val MAX_ATTEMPTS = 3

internal class SplitSessionTransitions(
    private val context: Context, private val publisher: SplitSessionPublisher
) {
    private val database get() = SplitInstallDatabase.get(context)

    fun advance(
        id: Int, from: SplitPhase, to: SplitPhase, edit: SplitInstallDatabase.Transaction.(SplitSession) -> SplitSession?
    ): SplitSession? {
        val result = database.transaction {
            val current = session(id) ?: return@transaction null
            if (current.phase != from || hasUninstallCleanup(current.snapshot.installation)) return@transaction null
            edit(current.moveTo(to))?.also(::updateSession)
        }
        if (result != null) publisher.publish(id)
        return result
    }

    fun changeIfCurrent(expected: SplitSession, edit: (SplitSession) -> SplitSession?): SplitSession? {
        val changed = database.transaction {
            val current = session(expected.id) ?: return@transaction null
            if (current.phase != expected.phase || current.attempt != expected.attempt) return@transaction null
            edit(current)?.also(::updateSession)
        }
        if (changed != null) publisher.publish(expected.id)
        return changed
    }

    @RequiresApi(21)
    fun completeIfCurrent(expected: SplitSession, phase: SplitPhase, error: Int = NO_ERROR) {
        val changed = database.transaction {
            val current = session(expected.id) ?: return@transaction false
            if (current.phase != expected.phase || current.attempt != expected.attempt) return@transaction false
            if (phase == SplitPhase.INSTALLED && current.intentRevision != expected.intentRevision) return@transaction false
            finish(this, current, phase, error)
            true
        }
        if (changed) publisher.refreshAfterChange(expected.id)
    }

    @RequiresApi(21)
    fun finish(
        transaction: SplitInstallDatabase.Transaction, session: SplitSession, phase: SplitPhase, error: Int = NO_ERROR
    ) {
        check(phase.terminal)
        val progress = publisher.downloadProgress(session.id)
        transaction.updateSession(
            session.moveTo(phase).copy(
                errorCode = if (phase == SplitPhase.INSTALLED) NO_ERROR else error,
                finishedAt = System.currentTimeMillis(),
                bytesDownloaded = progress?.bytesDownloaded ?: session.bytesDownloaded,
                totalBytesToDownload = progress?.bytesTotal ?: session.totalBytesToDownload
            )
        )
        if (phase != SplitPhase.INSTALLED) {
            Log.d(SPLIT_INSTALL_TAG, "Split session finished: session=${session.id}, nativeSession=${session.nativeId}, from=${session.phase}, phase=$phase, error=$error")
        }
        if (phase == SplitPhase.INSTALLED && !session.removal) {
            val requested = session.requestedSplits.ifEmpty { resolveLegacyRequest(session) }
            val modules = session.targets.filter { it.kind == SplitTargetKind.MODULE }.map { it.name }
            clearMarkers(transaction, session.snapshot, requested + session.addSplits + modules, session.intentRevision)
        }
        val tasks = transaction.claimedTasks(session.id)
        val offline = tasks.isNotEmpty() && phase == SplitPhase.FAILED && (error == ERROR_NETWORK || error == ERROR_APP_NOT_OWNED) && !context.isNetworkConnected()
        tasks.forEach { task ->
            when {
                phase == SplitPhase.INSTALLED || error == ERROR_SESSION_NOT_FOUND -> transaction.deleteTask(task)
                task.state == SplitTaskState.BLOCKED_USER || phase == SplitPhase.CANCELED -> transaction.putTask(
                    task.copy(state = SplitTaskState.BLOCKED_USER, sessionId = null)
                )

                offline && !task.remove -> {
                    transaction.putTask(task.copy(state = SplitTaskState.PENDING, sessionId = null, errorCode = error))
                    Log.d(SPLIT_INSTALL_TAG, "Deferred split waiting for network: session=${session.id}, error=$error")
                }

                task.tries + 1 < MAX_ATTEMPTS && error in listOf(ERROR_NETWORK, ERROR_INSUFFICIENT_STORAGE, ERROR_INTERNAL) -> {
                    val retry = task.copy(
                        state = SplitTaskState.PENDING, sessionId = null, tries = task.tries + 1, runAt = System.currentTimeMillis() + (RESULT_RECHECK shl task.tries), errorCode = error
                    )
                    transaction.putTask(retry)
                    Log.d(SPLIT_INSTALL_TAG, "Deferred split retry queued: session=${session.id}, tries=${retry.tries}, error=$error")
                }

                else -> transaction.putTask(task.copy(state = SplitTaskState.FAILED, sessionId = null, errorCode = error))
            }
        }
    }

    @RequiresApi(21)
    fun expectedSplitsToAdd(transaction: SplitInstallDatabase.Transaction, session: SplitSession): List<String> {
        if (session.removal) return emptyList()
        val requested = session.requestedSplits.ifEmpty { resolveLegacyRequest(session) }
        val expected = (requested + session.addSplits).distinct()
        if (!session.deferred || expected.isEmpty()) return expected
        val newerRemovals = transaction.markers(session.snapshot).filter { it.revision > session.intentRevision }
        return expected.filterNot { split -> newerRemovals.any { coversSplit(it.name, split) } }
    }

    fun clearMarkers(
        transaction: SplitInstallDatabase.Transaction, snapshot: SplitSnapshot, requested: List<String>, revision: Long, markers: List<SplitRemovalMarker> = transaction.markers(snapshot)
    ) {
        markers.filter { marker ->
            marker.revision <= revision && requested.any { coversSplit(it, marker.name) }
        }.forEach(transaction::deleteMarker)
    }

    @RequiresApi(21)
    private fun resolveLegacyRequest(session: SplitSession): List<String> {
        val info = context.getInstalledPackageInfoOrNull(session.snapshot.packageName) ?: return emptyList()
        if (info.toSplitSnapshot() != session.snapshot) return emptyList()
        return try {
            context.resolveSplitTargets(info, session.targets)
        } catch (e: Exception) {
            val error = e.toSplitTargetResolutionError() ?: throw e
            Log.d(SPLIT_INSTALL_TAG, "Legacy split targets could not be resolved: session=${session.id}, error=$error")
            emptyList()
        }
    }
}
