/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.vending.splitinstall

import android.annotation.SuppressLint
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build.VERSION.SDK_INT
import android.os.PersistableBundle
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import com.google.android.finsky.isNetworkConnected
import com.google.android.finsky.splitinstallservice.SPLIT_INSTALL_TAG
import com.google.android.finsky.splitinstallservice.SplitInstallManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.microg.gms.profile.ProfileManager
import org.microg.vending.splitinstall.session.RESULT_RECHECK

private const val JOB_ID = 0x53504c54
private const val KEY_RUN_AT = "run_at"
private const val OFFLINE_RECHECK = 30_000L

@RequiresApi(21)
@SuppressLint("SpecifyJobSchedulerIdRange")
class SplitInstallJobService : JobService(), LifecycleOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    private var parameters: JobParameters? = null
    private var worker: Job? = null
    private var requestedWake: Long? = null

    override fun onCreate() {
        super.onCreate()
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    override fun onStartJob(params: JobParameters): Boolean = synchronized(Companion) {
        stopWorker()
        parameters = params
        runningService = this
        finishing = false
        worker = lifecycleScope.launch {
            val nextRun = try {
                withContext(Dispatchers.IO) {
                    ProfileManager.ensureInitialized(this@SplitInstallJobService)
                    SplitInstallManager(applicationContext).runPending()
                }
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive()
                Log.d(SPLIT_INSTALL_TAG, "Split work interrupted while job is active: job=${params.jobId}")
                finish(params, null, retry = true)
                return@launch
            } catch (e: Exception) {
                Log.w(SPLIT_INSTALL_TAG, "Split install work failed (${e.javaClass.simpleName})")
                finish(params, null, retry = true)
                return@launch
            }
            finish(params, nextRun)
        }
        true
    }

    private fun finish(params: JobParameters, nextRun: Long?, retry: Boolean = false) = synchronized(Companion) {
        if (parameters !== params) return@synchronized
        val nextWake = minOf(nextRun ?: Long.MAX_VALUE, requestedWake ?: Long.MAX_VALUE)
        parameters = null
        requestedWake = null
        worker = null
        runningService = null
        finishing = true
        // Replacing the job here ends the completed run and preserves its next wake.
        if (!retry && nextWake != Long.MAX_VALUE && scheduleJob(this, nextWake, replace = true)) {
            finishing = false
            return@synchronized
        }
        val reschedule = retry || nextWake != Long.MAX_VALUE
        if (reschedule) {
            Log.d(SPLIT_INSTALL_TAG, "Split job requesting platform reschedule: job=${params.jobId}, retry=$retry")
        }
        jobFinished(params, reschedule)
    }

    override fun onStopJob(params: JobParameters): Boolean = synchronized(Companion) {
        if (parameters == null) return@synchronized false
        stopWorker()
        true
    }

    override fun onDestroy() {
        synchronized(Companion) { stopWorker() }
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    private fun stopWorker() {
        parameters = null
        requestedWake = null
        worker?.cancel()
        worker = null
        if (runningService === this) runningService = null
    }

    companion object {
        private var runningService: SplitInstallJobService? = null
        private var finishing = false

        @Synchronized
        @SuppressLint("ObsoleteSdkInt") // Keep the runtime guard on the scheduling entry point.
        internal fun schedule(context: Context, atMillis: Long = System.currentTimeMillis()): Boolean {
            if (SDK_INT < 21) return false
            runningService?.let { service ->
                service.requestedWake = minOf(service.requestedWake ?: Long.MAX_VALUE, atMillis)
                return true
            }
            val scheduled = scheduleJob(context, atMillis, replace = finishing)
            if (scheduled) finishing = false
            return scheduled
        }

        private fun scheduleJob(context: Context, atMillis: Long, replace: Boolean): Boolean {
            return try {
                val scheduler = context.getSystemService(JOB_SCHEDULER_SERVICE) as? JobScheduler ?: run {
                    Log.d(SPLIT_INSTALL_TAG, "Split job scheduler unavailable: job=$JOB_ID")
                    return false
                }
                val component = ComponentName(context, SplitInstallJobService::class.java)
                var runAt = atMillis
                if (!replace) {
                    val pending = if (SDK_INT >= 24) scheduler.getPendingJob(JOB_ID)
                    else scheduler.allPendingJobs.firstOrNull { it.id == JOB_ID }
                    if (pending?.service == component) {
                        val pendingAt = pending.extras.getLong(KEY_RUN_AT, Long.MAX_VALUE)
                        if (pending.isPersisted && pendingAt <= atMillis) return true
                        runAt = minOf(atMillis, pendingAt)
                    }
                }
                val delay = (runAt - System.currentTimeMillis()).coerceAtLeast(0L)
                val job = JobInfo.Builder(JOB_ID, component).setMinimumLatency(delay).setOverrideDeadline(delay).setPersisted(true).setExtras(PersistableBundle().apply { putLong(KEY_RUN_AT, runAt) })
                    .build()
                if (scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS) return true
                Log.w(SPLIT_INSTALL_TAG, "Unable to schedule split install work")
                false
            } catch (e: RuntimeException) {
                Log.w(SPLIT_INSTALL_TAG, "Unable to schedule split install work (${e.javaClass.simpleName})")
                false
            }
        }
    }
}

@RequiresApi(21)
internal fun Context.nextSplitWakeAt(enabled: Boolean, nextCleanupAt: Long): Long? {
    val time = System.currentTimeMillis()
    val connected = isNetworkConnected()
    val offlineRecheckAt = time + OFFLINE_RECHECK
    val pending = SplitInstallDatabase.get(this).transaction {
        val live = activeSessions()
        val uninstalling = uninstallCleanups().toSet()
        val workAt = if (enabled) nextDeferredWakeAt(connected, offlineRecheckAt) else null
        val reconcileAt = live.filterNot { it.snapshot.installation in uninstalling }.mapNotNull {
            val resultRecheckAt = it.missingSince.takeIf { since -> since != 0L }?.plus(RESULT_RECHECK)
            when (it.phase) {
                SplitPhase.QUEUED, SplitPhase.DOWNLOADING -> when {
                    !enabled -> null
                    connected || !it.deferred || it.removal -> time
                    else -> offlineRecheckAt
                }

                SplitPhase.WAIT_CONFIRMATION -> resultRecheckAt ?: minOf(it.deadline, time + RESULT_RECHECK)
                SplitPhase.COMMIT_REQUESTED, SplitPhase.VERIFYING_RESULT -> resultRecheckAt ?: time + RESULT_RECHECK
                else -> time + RESULT_RECHECK
            }
        }.minOrNull()
        val cleanupAt = if (live.isNotEmpty() || hasSessions()) nextCleanupAt else Long.MAX_VALUE
        val uninstallCleanupAt = if (uninstalling.isEmpty()) Long.MAX_VALUE else time + RESULT_RECHECK
        minOf(workAt ?: Long.MAX_VALUE, reconcileAt ?: Long.MAX_VALUE, cleanupAt, uninstallCleanupAt)
    }
    return pending.takeUnless { it == Long.MAX_VALUE }
}
