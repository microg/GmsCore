/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.finsky.splitinstallservice

import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build.VERSION.SDK_INT
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import com.android.vending.installer.cancelSplitInstallDismissIntent
import com.android.vending.installer.cancelSplitInstallerResultIntent
import com.android.vending.installer.createSplitInstallDismissIntent
import org.microg.vending.enterprise.CommitingSession
import org.microg.vending.enterprise.Downloading
import org.microg.vending.splitinstall.SplitInstallDatabase
import org.microg.vending.splitinstall.SplitPhase
import org.microg.vending.splitinstall.SplitSession
import org.microg.vending.splitinstall.SplitTargetKind
import org.microg.vending.splitinstall.confirmation.SplitInstallConfirmationActivity
import org.microg.vending.ui.notifyInstallPrompt
import org.microg.vending.ui.notifySplitInstallProgress
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

private const val ACTION_UPDATE_SERVICE = "com.google.android.play.core.splitinstall.receiver.SplitInstallUpdateIntentService"

internal class SplitSessionPublisher(private val context: Context) {
    private val database get() = SplitInstallDatabase.get(context)

    fun refreshAfterChange(id: Int, token: PendingIntent? = null, confirmationAction: Intent? = null) = synchronized(publicationLock) {
        val (session, cleanupPending) = sessionWithCleanupStatus(id) ?: return@synchronized
        if (!cleanupPending && session.phase == SplitPhase.WAIT_CONFIRMATION) {
            if (token != null) confirmationTokens[id] = token
            if (confirmationAction != null && !session.removal) {
                val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                if (keyguard?.isKeyguardLocked == false) {
                    runCatching { context.startActivity(confirmationAction) }.onFailure { error ->
                        Log.d(SPLIT_INSTALL_TAG, "Split confirmation launch failed: session=$id, nativeId=${session.nativeId}, exception=${error.javaClass.simpleName}")
                    }
                } else {
                    val reason = if (keyguard == null) "keyguard unavailable" else "device locked"
                    Log.d(SPLIT_INSTALL_TAG, "Split confirmation launch deferred: session=$id, nativeId=${session.nativeId}, reason=$reason")
                }
            }
            showConfirmation(session, token)
        }
        publish(id)
    }

    fun publish(id: Int, force: Boolean = false) = synchronized(publicationLock) {
        val (session, cleanupPending) = sessionWithCleanupStatus(id) ?: return@synchronized
        if (!force && session.revision == session.publishedRevision) return@synchronized
        if (session.phase.terminal || (session.phase == SplitPhase.CANCEL_REQUESTED && session.usesDeferredConfirmation())) {
            confirmation(session)?.cancel()
            shownConfirmations.remove(id)
            confirmationTokens.remove(id)
            NotificationManagerCompat.from(context).cancel(notificationId(id))
        }
        // Recovery still needs to replay terminal cleanup until this revision is recorded.
        if (session.phase.terminal) {
            if (!context.splitInstallSessionDirectory(id).deleteRecursively()) {
                Log.d(SPLIT_INSTALL_TAG, "Split terminal cache cleanup failed: session=$id, phase=${session.phase}")
            }
            cancelInstallerBroadcasts(session)
        }
        if (!session.removal) {
            if (cleanupPending) {
                Log.d(SPLIT_INSTALL_TAG, "Split update skipped during uninstall cleanup: session=$id, phase=${session.phase}")
            } else {
                sendUpdate(session)
            }
        }
        if (session.phase.terminal) progress.remove(id)
        database.transaction { markSessionPublished(id, session.revision) }
    }

    fun downloadProgress(id: Int): Downloading? = progress[id]

    fun updateProgress(session: SplitSession, bytes: Long, total: Long, isActive: () -> Boolean) = synchronized(publicationLock) {
        if (!isActive()) return@synchronized
        val update = Downloading(bytes, total)
        progress[session.id] = update
        sendUpdate(session)
        context.notifySplitInstallProgress(session.snapshot.packageName, notificationId(session.id), update)
    }

    fun showCommitting(session: SplitSession) = synchronized(publicationLock) {
        if (database.transaction { hasUninstallCleanup(session.snapshot.installation) }) return@synchronized
        context.notifySplitInstallProgress(session.snapshot.packageName, notificationId(session.id), CommitingSession)
    }

    fun clientState(session: SplitSession): Bundle {
        val bytes = if (session.phase.terminal) null else downloadProgress(session.id)
        return Bundle().apply {
            putInt("session_id", session.id)
            putInt("status", session.phase.clientStatus)
            putInt("error_code", session.errorCode)
            putStringArrayList("module_names", ArrayList(session.targets.filter { it.kind == SplitTargetKind.MODULE }.map { it.name }))
            putStringArrayList("languages", ArrayList(session.targets.filter { it.kind == SplitTargetKind.LANGUAGE }.map { it.name }))
            putLong("bytes_downloaded", bytes?.bytesDownloaded ?: session.bytesDownloaded)
            putLong("total_bytes_to_download", bytes?.bytesTotal ?: session.totalBytesToDownload)
            if (session.id == 0) putParcelableArrayList("split_file_intents", arrayListOf<Intent>())
        }
    }

    fun confirmation(session: SplitSession): PendingIntent? {
        confirmationTokens[session.id]?.let { return it }
        val key = session.confirmationKey ?: return null
        val nativeId = session.nativeId ?: return null
        return runCatching {
            PendingIntentCompat.getActivity(
                context, nativeId, Intent.parseUri(key, Intent.URI_INTENT_SCHEME), PendingIntent.FLAG_NO_CREATE, false
            )
        }.onFailure { error ->
            Log.d(SPLIT_INSTALL_TAG, "Split confirmation lookup failed: session=${session.id}, nativeId=$nativeId, exception=${error.javaClass.simpleName}")
        }.getOrNull()
    }

    fun showConfirmation(session: SplitSession, knownToken: PendingIntent? = null) = synchronized(publicationLock) {
        if (SDK_INT < 21) return@synchronized
        val (current, cleanupPending) = sessionWithCleanupStatus(session.id) ?: return@synchronized
        if (cleanupPending || current.phase != SplitPhase.WAIT_CONFIRMATION || current.attempt != session.attempt) return@synchronized
        val token = knownToken ?: confirmation(session) ?: return@synchronized
        val nativeId = session.nativeId ?: return@synchronized
        val attempt = session.attempt ?: return@synchronized
        if (!shownConfirmations.add(session.id)) return@synchronized
        val opensConfirmationActivity = SDK_INT >= 23 && current.confirmationKey?.let { key ->
            runCatching { SplitInstallConfirmationActivity.isConfirmationIntent(Intent.parseUri(key, Intent.URI_INTENT_SCHEME)) }.getOrDefault(false)
        } == true
        context.notifyInstallPrompt(
            session.snapshot.packageName, notificationId(session.id), token, context.createSplitInstallDismissIntent(session.id, nativeId, attempt),
            autoCancel = !opensConfirmationActivity
        )
    }

    fun sendUpdate(session: SplitSession) = context.sendBroadcast(Intent(ACTION_UPDATE_SERVICE).apply {
        setPackage(session.snapshot.packageName)
        putExtra("session_state", clientState(session))
        addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    })

    fun cancelInstallerBroadcasts(session: SplitSession) {
        val nativeId = session.nativeId ?: return
        val attempt = session.attempt ?: return
        cancelInstallerBroadcasts(session.id, nativeId, attempt)
    }

    fun cancelInstallerBroadcasts(id: Int, nativeId: Int, attempt: String) {
        if (SDK_INT < 21) return
        context.cancelSplitInstallerResultIntent(id, nativeId, attempt)
        context.cancelSplitInstallDismissIntent(id, nativeId, attempt)
    }

    private fun sessionWithCleanupStatus(id: Int) = database.transaction {
        session(id)?.let { it to hasUninstallCleanup(it.snapshot.installation) }
    }

    private fun notificationId(id: Int) = Int.MIN_VALUE or id

    companion object {
        private val progress = ConcurrentHashMap<Int, Downloading>()
        private val shownConfirmations = Collections.newSetFromMap(ConcurrentHashMap<Int, Boolean>())
        private val confirmationTokens = ConcurrentHashMap<Int, PendingIntent>()
    }
}
