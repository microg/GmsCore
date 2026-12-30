/**
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.vending.splitinstall.session

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.os.Build.VERSION.SDK_INT
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.PendingIntentCompat
import androidx.core.content.IntentCompat
import com.android.vending.installer.SessionResultReceiver
import com.google.android.finsky.splitinstallservice.ERROR_INSUFFICIENT_STORAGE
import com.google.android.finsky.splitinstallservice.ERROR_INTERNAL
import com.google.android.finsky.splitinstallservice.ERROR_SESSION_NOT_FOUND
import com.google.android.finsky.splitinstallservice.NO_ERROR
import com.google.android.finsky.splitinstallservice.RECORD_RETENTION
import com.google.android.finsky.splitinstallservice.SPLIT_INSTALL_TAG
import com.google.android.finsky.splitinstallservice.SplitSessionPublisher
import com.google.android.finsky.splitinstallservice.abandonSplitInstallerSession
import com.google.android.finsky.splitinstallservice.findSplitInstallerSession
import com.google.android.finsky.splitinstallservice.getInstalledPackageInfoOrNull
import com.google.android.finsky.splitinstallservice.getInstalledSplitSnapshot
import com.google.android.finsky.splitinstallservice.moveTo
import com.google.android.finsky.splitinstallservice.toSplitSnapshot
import com.google.android.finsky.splitinstallservice.usesDeferredConfirmation
import org.microg.vending.splitinstall.SplitInstallDatabase
import org.microg.vending.splitinstall.SplitPhase
import org.microg.vending.splitinstall.SplitSession
import org.microg.vending.splitinstall.SplitTaskState
import org.microg.vending.splitinstall.confirmation.SplitInstallConfirmationActivity

internal const val RESULT_RECHECK = 30_000L
private const val DEFERRED_CONFIRMATION_TIMEOUT = 120_000L

internal class SplitSessionRecovery(
    private val context: Context, private val publisher: SplitSessionPublisher, private val transitions: SplitSessionTransitions
) {
    private val database get() = SplitInstallDatabase.get(context)

    @RequiresApi(21)
    fun handleInstallerResult(intent: Intent): Boolean {
        val id = intent.getIntExtra(SessionResultReceiver.KEY_SPLIT_SESSION_ID, -1)
        val nativeId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val attempt = intent.getStringExtra(SessionResultReceiver.KEY_SPLIT_ATTEMPT) ?: return false
        val nativeStatus = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)
        if (nativeStatus == Int.MIN_VALUE) {
            Log.d(SPLIT_INSTALL_TAG, "Ignoring installer result without status: session=$id, nativeSession=$nativeId")
            return false
        }
        val before = database.transaction { session(id) } ?: run {
            Log.d(SPLIT_INSTALL_TAG, "Ignoring result for missing session: session=$id, nativeSession=$nativeId, status=$nativeStatus")
            return false
        }
        if (before.nativeId != nativeId || before.attempt != attempt || before.phase.terminal) {
            Log.d(SPLIT_INSTALL_TAG, "Ignoring stale installer result: session=$id, nativeSession=$nativeId, phase=${before.phase}, status=$nativeStatus")
            return false
        }
        // Success is verified against the installed splits in the result transaction.
        val valid = nativeStatus != PackageInstaller.STATUS_SUCCESS && context.getInstalledSplitSnapshot(before.snapshot.packageName) == before.snapshot
        val action = if (valid && nativeStatus == PackageInstaller.STATUS_PENDING_USER_ACTION && before.phase == SplitPhase.COMMIT_REQUESTED) {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let { confirmation ->
                if (before.removal) {
                    confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                } else if (SDK_INT < 23) {
                    confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    confirmation.flags = confirmation.flags and Intent.FLAG_ACTIVITY_MULTIPLE_TASK.inv()
                    confirmation
                } else {
                    // The confirmation Activity supplies the task for the system installer.
                    confirmation.flags = confirmation.flags and (Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                        Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_CLEAR_TASK).inv()
                    PendingIntentCompat.getActivity(context, nativeId, confirmation, PendingIntent.FLAG_UPDATE_CURRENT, false)?.let { installer ->
                        SplitInstallConfirmationActivity.createIntent(context, id, nativeId, attempt, installer)
                    }
                }
            }
        } else null
        val token = action?.let {
            PendingIntentCompat.getActivity(context, nativeId, it, PendingIntent.FLAG_UPDATE_CURRENT, false)
        }
        val changed = database.transaction {
            val current = session(id)
            if (current == null || current.nativeId != nativeId || current.attempt != attempt || current.phase !in resultPhases) {
                Log.d(SPLIT_INSTALL_TAG, "Session changed before applying installer result: session=$id, nativeSession=$nativeId, phase=${current?.phase}")
                return@transaction false
            }
            if (hasUninstallCleanup(current.snapshot.installation)) {
                Log.d(SPLIT_INSTALL_TAG, "Ignoring installer result during uninstall cleanup: session=$id, nativeSession=$nativeId")
                return@transaction false
            }
            if (nativeStatus != PackageInstaller.STATUS_PENDING_USER_ACTION && nativeStatus != PackageInstaller.STATUS_SUCCESS) {
                Log.d(SPLIT_INSTALL_TAG, "Installer returned failure: session=$id, nativeSession=$nativeId, phase=${current.phase}, status=$nativeStatus")
            }
            when {
                nativeStatus == PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    if (current.phase != SplitPhase.COMMIT_REQUESTED) {
                        Log.d(SPLIT_INSTALL_TAG, "Ignoring confirmation in unexpected phase: session=$id, nativeSession=$nativeId, phase=${current.phase}")
                        return@transaction false
                    }
                    val deferredConfirmation = current.usesDeferredConfirmation()
                    if (!valid || token == null || (current.deferred && !deferredConfirmation)) {
                        val reason = when {
                            !valid -> "installation changed"
                            token == null -> "confirmation unavailable"
                            else -> "deferred operation requires user action"
                        }
                        Log.d(SPLIT_INSTALL_TAG, "Canceling split confirmation: session=$id, nativeSession=$nativeId, reason=$reason")
                        if (current.deferred && valid) claimedTasks(id).forEach {
                            putTask(it.copy(state = SplitTaskState.BLOCKED_USER))
                        }
                        updateSession(
                            current.moveTo(SplitPhase.CANCEL_REQUESTED).copy(
                                errorCode = if (valid && current.deferred) NO_ERROR else if (valid) ERROR_INTERNAL else ERROR_SESSION_NOT_FOUND
                            )
                        )
                    } else {
                        val timeout = if (deferredConfirmation) DEFERRED_CONFIRMATION_TIMEOUT else RECORD_RETENTION
                        updateSession(
                            current.moveTo(SplitPhase.WAIT_CONFIRMATION).copy(
                                confirmationKey = action?.cloneFilter()?.toUri(Intent.URI_INTENT_SCHEME), deadline = System.currentTimeMillis() + timeout
                            )
                        )
                    }
                }

                nativeStatus == PackageInstaller.STATUS_SUCCESS -> return@transaction verifyInstallResult(
                    this, current, context.getInstalledPackageInfoOrNull(current.snapshot.packageName), System.currentTimeMillis(), nativeSucceeded = true
                )

                !valid -> transitions.finish(this, current, SplitPhase.FAILED, ERROR_SESSION_NOT_FOUND)
                nativeStatus == PackageInstaller.STATUS_FAILURE_ABORTED && current.errorCode == NO_ERROR -> transitions.finish(this, current, SplitPhase.CANCELED)

                else -> transitions.finish(
                    this, current, SplitPhase.FAILED, when {
                        current.errorCode != NO_ERROR -> current.errorCode
                        nativeStatus == PackageInstaller.STATUS_FAILURE_STORAGE -> ERROR_INSUFFICIENT_STORAGE
                        else -> ERROR_INTERNAL
                    }
                )
            }
            true
        }
        if (changed) publisher.refreshAfterChange(id, token, action)
        return changed
    }

    @RequiresApi(21)
    fun reconcile(original: SplitSession) {
        if (original.phase.terminal) return
        val native = if (original.phase == SplitPhase.VERIFYING_RESULT) null else context.findSplitInstallerSession(original)
        val time = System.currentTimeMillis()
        if (native == null && (original.phase == SplitPhase.COMMIT_REQUESTED || original.phase == SplitPhase.WAIT_CONFIRMATION || original.phase == SplitPhase.VERIFYING_RESULT)) {
            val changed = database.transaction {
                val current = session(original.id) ?: return@transaction false
                if (current.phase != original.phase || current.attempt != original.attempt || current.intentRevision != original.intentRevision) return@transaction false
                verifyInstallResult(this, current, context.getInstalledPackageInfoOrNull(current.snapshot.packageName), time)
            }
            if (changed) publisher.publish(original.id)
            return
        }
        val valid = context.getInstalledSplitSnapshot(original.snapshot.packageName) == original.snapshot
        if (!valid || original.phase == SplitPhase.CANCEL_REQUESTED) {
            if (native != null && !context.abandonSplitInstallerSession(native.sessionId)) return
            // Installation can win the race with a cancellation.
            val applied = valid && original.nativeId != null && database.transaction {
                installedAsRequested(this, original, context.getInstalledPackageInfoOrNull(original.snapshot.packageName))
            }
            if (valid && !applied && original.deadline != 0L) {
                if (original.missingSince == 0L) {
                    if (transitions.changeIfCurrent(original) { it.copy(missingSince = time) } != null) {
                        Log.d(SPLIT_INSTALL_TAG, "Rechecking cancellation outcome: session=${original.id}, nativeSession=${original.nativeId}")
                    }
                    return
                }
                if (time - original.missingSince < RESULT_RECHECK) return
            }
            transitions.completeIfCurrent(
                original, when {
                    applied -> SplitPhase.INSTALLED
                    !valid || original.errorCode != NO_ERROR -> SplitPhase.FAILED
                    else -> SplitPhase.CANCELED
                }, if (!valid) ERROR_SESSION_NOT_FOUND else original.errorCode
            )
            return
        }
        when (original.phase) {
            SplitPhase.NATIVE_CREATING, SplitPhase.STAGING -> {
                if (native != null && !context.abandonSplitInstallerSession(native.sessionId)) return
                val requeued = transitions.advance(original.id, original.phase, SplitPhase.QUEUED) {
                    it.copy(nativeId = null, attempt = null)
                }
                if (requeued != null) {
                    Log.d(SPLIT_INSTALL_TAG, "Requeued interrupted split install: session=${original.id}, nativeSession=${original.nativeId}, phase=${original.phase}")
                }
            }

            SplitPhase.COMMIT_REQUESTED, SplitPhase.WAIT_CONFIRMATION -> {
                if (original.phase == SplitPhase.COMMIT_REQUESTED && SDK_INT >= 26 && native?.isSealed == false) {
                    if (!context.abandonSplitInstallerSession(native.sessionId)) return
                    publisher.cancelInstallerBroadcasts(original)
                    val applied = database.transaction {
                        installedAsRequested(this, original, context.getInstalledPackageInfoOrNull(original.snapshot.packageName))
                    }
                    if (applied) {
                        transitions.completeIfCurrent(original, SplitPhase.INSTALLED)
                    } else {
                        val requeued = transitions.changeIfCurrent(original) {
                            it.moveTo(SplitPhase.QUEUED).copy(nativeId = null, attempt = null, deadline = 0, missingSince = 0)
                        }
                        if (requeued != null) {
                            Log.d(SPLIT_INSTALL_TAG, "Requeued unsealed installer session: session=${original.id}, nativeSession=${native.sessionId}")
                        }
                    }
                } else if (original.missingSince != 0L) {
                    transitions.changeIfCurrent(original) { it.copy(missingSince = 0) }
                } else if (time >= original.deadline) {
                    val expired = transitions.changeIfCurrent(original) {
                        if (time < it.deadline) return@changeIfCurrent null
                        val confirmationExpired = it.phase == SplitPhase.WAIT_CONFIRMATION && it.usesDeferredConfirmation()
                        it.moveTo(SplitPhase.CANCEL_REQUESTED).copy(errorCode = if (confirmationExpired) NO_ERROR else ERROR_INTERNAL)
                    }
                    if (expired != null) {
                        Log.d(SPLIT_INSTALL_TAG, "Split installer timed out: session=${expired.id}, nativeSession=${expired.nativeId}, phase=${original.phase}")
                    }
                    if (expired?.errorCode == NO_ERROR && expired.usesDeferredConfirmation()) reconcile(expired)
                } else if (original.phase == SplitPhase.WAIT_CONFIRMATION) {
                    val token = publisher.confirmation(original)
                    if (token != null) publisher.showConfirmation(original, token)
                    else if (original.deadline > time + RESULT_RECHECK) {
                        val shortened = transitions.changeIfCurrent(original) {
                            it.takeIf { it.intentRevision == original.intentRevision && it.deadline > time + RESULT_RECHECK }?.copy(deadline = time + RESULT_RECHECK)
                        }
                        if (shortened != null) {
                            Log.d(SPLIT_INSTALL_TAG, "Split confirmation unavailable during recovery: session=${original.id}, nativeSession=${original.nativeId}")
                        }
                    }
                }
            }

            else -> Unit
        }
    }

    @RequiresApi(21)
    private fun verifyInstallResult(
        transaction: SplitInstallDatabase.Transaction, session: SplitSession, info: PackageInfo?, time: Long, nativeSucceeded: Boolean = false
    ): Boolean {
        when {
            info != null && info.toSplitSnapshot() != session.snapshot -> transitions.finish(transaction, session, SplitPhase.FAILED, ERROR_SESSION_NOT_FOUND)

            installedAsRequested(transaction, session, info) -> transitions.finish(transaction, session, SplitPhase.INSTALLED)
            !nativeSucceeded && info != null && session.phase == SplitPhase.WAIT_CONFIRMATION && session.usesDeferredConfirmation() && session.missingSince != 0L && time - session.missingSince >= RESULT_RECHECK -> transitions.finish(
                transaction, session, SplitPhase.CANCELED
            )

            session.missingSince != 0L && time - session.missingSince >= RESULT_RECHECK -> transitions.finish(
                transaction, session, SplitPhase.FAILED, if (info == null) ERROR_SESSION_NOT_FOUND else ERROR_INTERNAL
            )

            session.missingSince == 0L || nativeSucceeded -> {
                val waiting = if (nativeSucceeded) session.moveTo(SplitPhase.VERIFYING_RESULT) else session
                transaction.updateSession(waiting.copy(missingSince = session.missingSince.takeIf { it != 0L } ?: time))
                Log.d(SPLIT_INSTALL_TAG, "Rechecking split install result: session=${session.id}, nativeSession=${session.nativeId}, phase=${session.phase}, nativeSucceeded=$nativeSucceeded")
            }

            else -> return false
        }
        return true
    }

    @RequiresApi(21)
    private fun installedAsRequested(transaction: SplitInstallDatabase.Transaction, session: SplitSession, info: PackageInfo?): Boolean {
        if (info == null || info.toSplitSnapshot() != session.snapshot) return false
        val installed = info.splitNames.orEmpty().toSet()
        return (session.addSplits.isNotEmpty() || session.removeSplits.isNotEmpty()) && (transitions.expectedSplitsToAdd(
            transaction, session
        ) + session.addSplits).all { it in installed } && session.removeSplits.none { it in installed }
    }

    companion object {
        private val resultPhases = setOf(SplitPhase.COMMIT_REQUESTED, SplitPhase.WAIT_CONFIRMATION, SplitPhase.CANCEL_REQUESTED)
    }
}
