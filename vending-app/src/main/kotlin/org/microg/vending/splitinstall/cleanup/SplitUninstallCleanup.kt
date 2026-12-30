/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.vending.splitinstall.cleanup

import android.content.Context
import android.util.Log
import androidx.annotation.RequiresApi
import com.google.android.finsky.splitinstallservice.ERROR_SESSION_NOT_FOUND
import com.google.android.finsky.splitinstallservice.SPLIT_INSTALL_TAG
import com.google.android.finsky.splitinstallservice.SplitSessionPublisher
import com.google.android.finsky.splitinstallservice.abandonSplitInstallerSession
import com.google.android.finsky.splitinstallservice.findSplitInstallerSession
import com.google.android.finsky.splitinstallservice.getInstalledPackageInfoOrNull
import com.google.android.finsky.splitinstallservice.splitInstallSessionDirectory
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.microg.vending.splitinstall.SplitInstallDatabase
import org.microg.vending.splitinstall.SplitPhase
import org.microg.vending.splitinstall.session.SplitSessionTransitions

internal class SplitUninstallCleanup(
    private val context: Context, private val publisher: SplitSessionPublisher, private val transitions: SplitSessionTransitions
) {
    private val database get() = SplitInstallDatabase.get(context)

    fun register(database: SplitInstallDatabase, packageName: String): Pair<Boolean, Int?> = database.transaction {
        val installedAt = context.getInstalledPackageInfoOrNull(packageName)?.firstInstallTime
        val removed = installations(packageName).filter { it.firstInstallTime != installedAt }
        if (removed.isEmpty()) return@transaction false to null
        removed.forEach(::putUninstallCleanup)
        val activeId = activeSessionIdentity(packageName)?.takeIf { (_, firstInstallTime) -> removed.any { it.firstInstallTime == firstInstallTime } }?.first
        true to activeId
    }

    @RequiresApi(21)
    suspend fun processPending() {
        for (installation in database.transaction { uninstallCleanups() }) {
            currentCoroutineContext().ensureActive()
            val oldSessions = database.transaction {
                if (context.getInstalledPackageInfoOrNull(installation.packageName)?.firstInstallTime == installation.firstInstallTime) {
                    Log.d(SPLIT_INSTALL_TAG, "Discarding uninstall cleanup for a still-installed instance: package=${installation.packageName}")
                    deleteUninstallCleanup(installation)
                    return@transaction null
                }
                deleteTasksAndMarkers(installation)
                sessions(installation)
            } ?: continue
            var complete = true
            for (session in oldSessions) {
                currentCoroutineContext().ensureActive()
                val native = context.findSplitInstallerSession(session)
                if (native != null && !context.abandonSplitInstallerSession(native.sessionId)) {
                    Log.d(SPLIT_INSTALL_TAG, "Uninstall cleanup could not abandon installer session: session=${session.id}, nativeSession=${native.sessionId}")
                    complete = false
                    continue
                }
                if (session.phase.terminal) publisher.publish(session.id)
                else transitions.completeIfCurrent(session, SplitPhase.FAILED, ERROR_SESSION_NOT_FOUND)
                if (!context.splitInstallSessionDirectory(session.id).deleteRecursively()) {
                    Log.d(SPLIT_INSTALL_TAG, "Uninstall cleanup could not delete split cache: session=${session.id}")
                    complete = false
                }
            }
            if (complete) database.transaction {
                if (hasActiveSession(installation)) {
                    Log.d(SPLIT_INSTALL_TAG, "Uninstall cleanup waiting for an active split session: package=${installation.packageName}")
                    return@transaction
                }
                deleteUninstallCleanup(installation)
            }
        }
    }
}
