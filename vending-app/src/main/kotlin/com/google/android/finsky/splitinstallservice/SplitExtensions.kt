/**
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.finsky.splitinstallservice

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.res.Resources
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.pm.PackageInfoCompat
import com.android.vending.installer.splitInstallerLabel
import org.microg.vending.splitinstall.SplitPhase
import org.microg.vending.splitinstall.SplitSession
import org.microg.vending.splitinstall.SplitSnapshot
import org.xmlpull.v1.XmlPullParserException
import java.io.File
import java.io.IOException

internal const val SPLIT_INSTALL_TAG = "SplitInstallTAG"

internal val publicationLock = Any()

internal fun Context.getInstalledPackageInfoOrNull(packageName: String): PackageInfo? = try {
    packageManager.getPackageInfo(packageName, 0)
} catch (_: PackageManager.NameNotFoundException) {
    null
}

internal fun PackageInfo.toSplitSnapshot(): SplitSnapshot = SplitSnapshot(packageName, PackageInfoCompat.getLongVersionCode(this), firstInstallTime)

internal fun Context.getInstalledSplitSnapshot(packageName: String): SplitSnapshot? = getInstalledPackageInfoOrNull(packageName)?.toSplitSnapshot()

@RequiresApi(21)
internal fun Context.checkSplitIntentSnapshot(expected: SplitSnapshot, previous: PackageInfo) {
    val current = getInstalledPackageInfoOrNull(expected.packageName) ?: throw SplitInstallException(ERROR_SESSION_NOT_FOUND)
    if (current.toSplitSnapshot() != expected || current.lastUpdateTime != previous.lastUpdateTime || !current.splitNames.orEmpty()
            .contentEquals(previous.splitNames.orEmpty())
    ) throw SplitInstallException(ERROR_SESSION_NOT_FOUND)
}

@RequiresApi(21)
internal fun Context.findSplitInstallerSession(session: SplitSession): PackageInstaller.SessionInfo? {
    val attempt = session.attempt ?: return null
    val installer = packageManager.packageInstaller
    val candidates = session.nativeId?.let { listOfNotNull(installer.getSessionInfo(it)) } ?: installer.mySessions
    return candidates.singleOrNull {
        it.appPackageName == session.snapshot.packageName && it.appLabel?.toString() == splitInstallerLabel(attempt)
    }
}

@RequiresApi(21)
internal fun Context.abandonSplitInstallerSession(nativeId: Int): Boolean {
    val installer = packageManager.packageInstaller
    return try {
        if (installer.getSessionInfo(nativeId) != null) installer.abandonSession(nativeId)
        installer.getSessionInfo(nativeId) == null
    } catch (e: Exception) {
        Log.w(SPLIT_INSTALL_TAG, "Unable to abandon split installer session $nativeId (${e.javaClass.simpleName})")
        false
    }
}

internal fun Context.splitInstallCacheDirectory(): File = File(cacheDir, "split-install")

internal fun Context.splitInstallSessionDirectory(id: Int): File = File(splitInstallCacheDirectory(), id.toString())

internal fun coversSplit(target: String, split: String): Boolean = split == target || split.startsWith("$target.config.")

internal fun Exception.toSplitTargetResolutionError(): Int? = when (this) {
    is SplitInstallException -> errorCode
    is PackageManager.NameNotFoundException -> ERROR_SESSION_NOT_FOUND
    is Resources.NotFoundException, is XmlPullParserException, is IOException -> ERROR_MODULE_UNAVAILABLE
    else -> null
}

internal fun SplitSession.moveTo(next: SplitPhase): SplitSession = copy(
    phase = next, revision = revision + if (phase.clientStatus != next.clientStatus) 1 else 0
)

internal fun SplitSession.usesDeferredConfirmation(): Boolean = deferred && !removal
