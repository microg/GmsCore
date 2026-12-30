/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.vending.splitinstall.confirmation

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build.VERSION.SDK_INT
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.annotation.RequiresApi
import androidx.core.content.IntentCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.google.android.finsky.splitinstallservice.SPLIT_INSTALL_TAG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.microg.vending.splitinstall.SplitInstallDatabase
import org.microg.vending.splitinstall.SplitPhase

@RequiresApi(23)
internal class SplitInstallConfirmationActivity : ComponentActivity() {
    private var dispatched = false
    private var routing: Job? = null
    private var handoffUntil = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dispatched = savedInstanceState?.getBoolean(STATE_DISPATCHED) == true
        if (!dispatched) intent.data?.let { pendingEntries[it] = this }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            routing?.cancel()
            return
        }
        if (isFinishing || routing?.isActive == true) return
        routing = lifecycleScope.launch { routeConfirmation() }
    }

    override fun onPause() {
        routing?.cancel()
        super.onPause()
    }

    private suspend fun routeConfirmation() {
        val key = intent.data
        val session = key?.let(::confirmationSession)
        if (key == null || session == null || !isWaitingForConfirmation(session)) {
            Log.d(SPLIT_INSTALL_TAG, "Ignoring inactive split confirmation entry: session=${session?.id}, nativeSession=${session?.nativeId}")
            if (canRoute()) closeEntry()
            return
        }
        if (!canRoute()) return

        var tasks = liveConfirmationTasks(key, session)
        val inFlight = handoffs[key]
        if (!dispatched && tasks.isEmpty() && inFlight != null && inFlight !== this) {
            val remaining = inFlight.handoffUntil - SystemClock.uptimeMillis()
            if (remaining > 0) {
                delay(remaining)
                val waiting = isWaitingForConfirmation(session)
                if (!canRoute()) return
                if (!waiting) {
                    closeEntry()
                    return
                }
                tasks = liveConfirmationTasks(key, session)
            }
        }

        if (!dispatched && pendingEntries[key] !== this) {
            closeEntry()
            return
        }
        if (pendingEntries[key] === this) pendingEntries.remove(key)

        if (tasks.any { (id, _) -> id == taskId }) {
            dispatched = true
            return
        }
        if (dispatched) {
            closeEntry()
            return
        }

        dispatched = true
        val reused = tasks.any { (id, task) ->
            runCatching { task.moveToFront() }.onSuccess {
                Log.d(SPLIT_INSTALL_TAG, "Requested split confirmation task reuse: session=${session.id}, nativeSession=${session.nativeId}, task=$id")
            }.onFailure { error ->
                Log.d(SPLIT_INSTALL_TAG, "Split confirmation task unavailable: session=${session.id}, task=$id, exception=${error.javaClass.simpleName}")
            }.isSuccess
        }
        if (reused) {
            closeEntry()
            return
        }

        val installer = IntentCompat.getParcelableExtra(intent, EXTRA_INSTALLER, PendingIntent::class.java)
        if (installer == null || installer.creatorPackage != packageName) {
            Log.d(SPLIT_INSTALL_TAG, "Missing split installer confirmation: session=${session.id}, nativeSession=${session.nativeId}")
            closeEntry()
            return
        }
        handoffUntil = SystemClock.uptimeMillis() + HANDOFF_SETTLE_MS
        handoffs[key] = this
        Log.d(SPLIT_INSTALL_TAG, "Handing off split confirmation: session=${session.id}, nativeSession=${session.nativeId}, task=$taskId")
        runCatching { startIntentSenderForResult(installer.intentSender, -1, null, 0, 0, 0) }
            .onFailure { error ->
                Log.d(SPLIT_INSTALL_TAG, "Split installer confirmation handoff failed: session=${session.id}, nativeSession=${session.nativeId}, exception=${error.javaClass.simpleName}")
                closeEntry()
            }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_DISPATCHED, dispatched)
    }

    override fun onDestroy() {
        intent.data?.let {
            if (pendingEntries[it] === this) pendingEntries.remove(it)
            if (handoffs[it] === this) handoffs.remove(it)
        }
        super.onDestroy()
    }

    private fun canRoute(): Boolean = !isFinishing && hasWindowFocus() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    private suspend fun isWaitingForConfirmation(identity: ConfirmationSession): Boolean = withContext(Dispatchers.IO) {
        SplitInstallDatabase.get(applicationContext).transaction {
            val current = session(identity.id) ?: return@transaction false
            current.phase == SplitPhase.WAIT_CONFIRMATION && !current.removal && current.nativeId == identity.nativeId &&
                current.attempt == identity.attempt && current.deadline > System.currentTimeMillis() && !hasUninstallCleanup(current.snapshot.installation)
        }
    }

    @Suppress("DEPRECATION")
    private fun liveConfirmationTasks(key: Uri, session: ConfirmationSession): List<Pair<Int, ActivityManager.AppTask>> {
        val manager = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        return runCatching { manager.appTasks }.onFailure { error ->
            Log.d(SPLIT_INSTALL_TAG, "Split confirmation tasks unavailable: session=${session.id}, exception=${error.javaClass.simpleName}")
        }.getOrDefault(emptyList()).mapNotNull { task ->
            val info = runCatching { task.taskInfo }.getOrNull() ?: return@mapNotNull null
            val id = if (SDK_INT >= 29) info.taskId else info.id
            val base = info.baseIntent
            val top = info.topActivity
            val running = if (SDK_INT >= 29) info.isRunning else id >= 0
            if (running && isConfirmationIntent(base) && base.data == key && info.numActivities > 1 && top != null && top != base.component) {
                id to task
            } else null
        }
    }

    private fun confirmationSession(key: Uri): ConfirmationSession? {
        if (!isConfirmationIntent(intent) || key.scheme != SCHEME || key.authority != packageName) return null
        val parts = key.pathSegments
        if (parts.size != 3) return null
        val id = parts[0].toIntOrNull()?.takeIf { it > 0 } ?: return null
        val nativeId = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
        return ConfirmationSession(id, nativeId, parts[2])
    }

    private fun closeEntry() {
        if (isTaskRoot) finishAndRemoveTask() else finish()
    }

    private data class ConfirmationSession(val id: Int, val nativeId: Int, val attempt: String)

    companion object {
        private const val ACTION_CONFIRM = "org.microg.vending.action.CONFIRM_SPLIT_INSTALL"
        private const val SCHEME = "microg-split-confirmation"
        private const val EXTRA_INSTALLER = "installer"
        private const val STATE_DISPATCHED = "dispatched"
        private const val HANDOFF_SETTLE_MS = 500L
        // Lifecycle and window-focus callbacks serialize routing on the main thread.
        private val pendingEntries = mutableMapOf<Uri, SplitInstallConfirmationActivity>()
        private val handoffs = mutableMapOf<Uri, SplitInstallConfirmationActivity>()

        fun createIntent(context: Context, id: Int, nativeId: Int, attempt: String, installer: PendingIntent): Intent =
            Intent(context, SplitInstallConfirmationActivity::class.java).apply {
                action = ACTION_CONFIRM
                data = Uri.Builder().scheme(SCHEME).authority(context.packageName)
                    .appendPath(id.toString()).appendPath(nativeId.toString()).appendPath(attempt).build()
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                putExtra(EXTRA_INSTALLER, installer)
            }

        fun isConfirmationIntent(intent: Intent): Boolean =
            intent.action == ACTION_CONFIRM && intent.component?.className == SplitInstallConfirmationActivity::class.java.name
    }
}
