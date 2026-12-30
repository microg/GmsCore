/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.vending.splitinstall

import android.content.Context
import android.os.Build.VERSION.SDK_INT
import android.util.Log
import androidx.annotation.RequiresApi
import com.android.vending.VendingPreferences
import com.android.vending.installer.commitSplitInstallerSession
import com.android.vending.installer.createSplitInstallerSession
import com.android.vending.installer.stageSplitInstallerSession
import com.google.android.finsky.splitinstallservice.ERROR_API_NOT_AVAILABLE
import com.google.android.finsky.splitinstallservice.ERROR_INTERNAL
import com.google.android.finsky.splitinstallservice.ERROR_SESSION_NOT_FOUND
import com.google.android.finsky.splitinstallservice.SPLIT_INSTALL_TAG
import com.google.android.finsky.splitinstallservice.SplitInstallException
import com.google.android.finsky.splitinstallservice.SplitSessionPublisher
import com.google.android.finsky.splitinstallservice.abandonSplitInstallerSession
import com.google.android.finsky.splitinstallservice.downloadSplitApks
import com.google.android.finsky.splitinstallservice.findSplitInstallerSession
import com.google.android.finsky.splitinstallservice.getInstalledSplitSnapshot
import com.google.android.finsky.splitinstallservice.isLanguageConfigSplit
import com.google.android.finsky.splitinstallservice.moveTo
import com.google.android.finsky.splitinstallservice.splitInstallSessionDirectory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.microg.vending.splitinstall.session.SplitSessionRecovery
import org.microg.vending.splitinstall.session.SplitSessionTransitions
import java.util.UUID

private const val COMMIT_TIMEOUT = 10 * 60 * 1000L

internal class SplitInstallExecutor(
    private val context: Context, private val publisher: SplitSessionPublisher, private val transitions: SplitSessionTransitions, private val recovery: SplitSessionRecovery
) {
    private val database get() = SplitInstallDatabase.get(context)

    @RequiresApi(21)
    suspend fun execute(id: Int, isWorkerActive: () -> Boolean) {
        val initial = database.transaction {
            val current = session(id) ?: run {
                Log.d(SPLIT_INSTALL_TAG, "Split session no longer exists: session=$id")
                return@transaction null
            }
            if (current.phase != SplitPhase.QUEUED && current.phase != SplitPhase.DOWNLOADING) return@transaction null
            if (hasUninstallCleanup(current.snapshot.installation)) {
                Log.d(SPLIT_INSTALL_TAG, "Skipping execution during uninstall cleanup: session=$id, phase=${current.phase}")
                return@transaction null
            }
            val ready = if (current.removal && current.targets.firstOrNull()?.kind == SplitTargetKind.LANGUAGE) {
                // Guard language removals queued by earlier versions before creating a native session.
                current.copy(removeSplits = current.removeSplits.filter { isLanguageConfigSplit(it) })
            } else current
            ready.moveTo(SplitPhase.DOWNLOADING).also(::updateSession)
        } ?: return
        var openedId: Int? = null
        try {
            publisher.publish(id)
            checkCurrent(initial)
            currentCoroutineContext().ensureActive()
            val expectedAdds = database.transaction { transitions.expectedSplitsToAdd(this, initial) }
            val files = if (expectedAdds.isEmpty()) emptyList() else downloadSplitApks(
                context, initial.copy(addSplits = expectedAdds), context.splitInstallSessionDirectory(id)
            ) { bytes, total ->
                publisher.updateProgress(initial, bytes, total, isWorkerActive)
            }
            checkCurrent(initial)
            currentCoroutineContext().ensureActive()
            if (files.isEmpty() && initial.removeSplits.isEmpty()) {
                transitions.completeIfCurrent(initial, SplitPhase.INSTALLED)
                return
            }
            val attempt = UUID.randomUUID().toString()
            val downloadedBytes = files.sumOf { it.length() }
            val creating = transitions.advance(id, SplitPhase.DOWNLOADING, SplitPhase.NATIVE_CREATING) {
                if (it.intentRevision != initial.intentRevision && transitions.expectedSplitsToAdd(this, it).toSet() != expectedAdds.toSet()) {
                    Log.d(SPLIT_INSTALL_TAG, "Requested splits changed during download: session=$id")
                    return@advance null
                }
                it.copy(
                    attempt = attempt, addSplits = files.map { file -> file.nameWithoutExtension }, bytesDownloaded = downloadedBytes, totalBytesToDownload = downloadedBytes
                )
            } ?: return
            val nativeId = context.createSplitInstallerSession(creating.snapshot.packageName, attempt)
            openedId = nativeId
            if (transitions.advance(id, SplitPhase.NATIVE_CREATING, SplitPhase.STAGING) { it.copy(nativeId = nativeId) } == null) {
                Log.d(SPLIT_INSTALL_TAG, "Abandoning native session before staging: session=$id, nativeId=$nativeId")
                context.abandonSplitInstallerSession(nativeId)
                return
            }
            context.stageSplitInstallerSession(nativeId, files, creating.removeSplits)
            currentCoroutineContext().ensureActive()
            checkCurrent(creating)
            if (transitions.advance(id, SplitPhase.STAGING, SplitPhase.COMMIT_REQUESTED) {
                    it.copy(deadline = System.currentTimeMillis() + COMMIT_TIMEOUT)
                } == null) {
                Log.d(SPLIT_INSTALL_TAG, "Skipping commit after staging: session=$id, nativeId=$nativeId")
                return
            }
            publisher.showCommitting(creating)
            currentCoroutineContext().ensureActive()
            context.commitSplitInstallerSession(nativeId, id, attempt)
            if (!context.splitInstallSessionDirectory(id).deleteRecursively()) {
                Log.d(SPLIT_INSTALL_TAG, "Split cache cleanup failed after commit: session=$id, nativeId=$nativeId")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = (e as? SplitInstallException)?.errorCode ?: ERROR_INTERNAL
            Log.w(SPLIT_INSTALL_TAG, "Split install failed: session=$id, error=$error, exception=${e.javaClass.simpleName}")
            val current = database.transaction { session(id) } ?: return
            if (current.phase.terminal || current.phase == SplitPhase.WAIT_CONFIRMATION || current.phase == SplitPhase.VERIFYING_RESULT) return
            if (current.phase == SplitPhase.COMMIT_REQUESTED) {
                if (SDK_INT >= 26 && context.findSplitInstallerSession(current)?.isSealed == false) {
                    Log.d(SPLIT_INSTALL_TAG, "Requesting cancellation after failed commit: session=$id, nativeId=${current.nativeId}")
                    transitions.changeIfCurrent(current) { it.moveTo(SplitPhase.CANCEL_REQUESTED).copy(errorCode = error) }
                } else {
                    Log.d(SPLIT_INSTALL_TAG, "Reconciling native result after failed commit: session=$id, nativeId=${current.nativeId}")
                    recovery.reconcile(current)
                }
            } else {
                openedId?.let { context.abandonSplitInstallerSession(it) }
                val updated = database.transaction {
                    val latest = session(id) ?: return@transaction false
                    if (latest.phase.terminal || latest.phase == SplitPhase.CANCEL_REQUESTED) return@transaction false
                    if (openedId != null || latest.attempt != null) {
                        updateSession(latest.moveTo(SplitPhase.CANCEL_REQUESTED).copy(errorCode = error))
                    } else {
                        transitions.finish(this, latest, SplitPhase.FAILED, error)
                    }
                    true
                }
                if (updated) publisher.refreshAfterChange(id)
            }
        }
    }

    private fun checkCurrent(session: SplitSession) {
        if (context.getInstalledSplitSnapshot(session.snapshot.packageName) != session.snapshot) {
            Log.d(SPLIT_INSTALL_TAG, "Split target installation changed: session=${session.id}, phase=${session.phase}")
            throw SplitInstallException(ERROR_SESSION_NOT_FOUND)
        }
        if (!VendingPreferences.isSplitInstallEnabled(context)) {
            Log.d(SPLIT_INSTALL_TAG, "Split install was disabled during execution: session=${session.id}, phase=${session.phase}")
            throw SplitInstallException(ERROR_API_NOT_AVAILABLE)
        }
    }
}
