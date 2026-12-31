/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.smartdevice

import android.content.Context
import android.util.Log
import org.microg.gms.common.GmsService
import org.microg.gms.common.GooglePackagePermission
import org.microg.gms.common.PackageAndCertHash
import org.microg.gms.common.PackageUtils
import org.microg.gms.utils.ExtendedPackageInfo
import org.microg.gms.utils.digest
import org.microg.gms.utils.toHexString

/**
 * Decides who may bind the account-transfer source services.
 *
 * Callers with Google account access, such as the Pixel Watch app, may use both services. Other watch companions may use
 * only the direct-transfer service, and only when their package and single signing certificate are listed below. The
 * legacy service lists the phone's accounts without any approval, so it stays limited to callers with account access.
 * Copying an account still needs the user's approval in microG, and the device credential when a secure lock screen is set.
 */
object SourceTransferCallers {
    private const val TAG = "SourceDevice"

    /** Package name and SHA-256 of its single signing certificate, as printed by `apksigner verify --print-certs`. */
    private val COMPANIONS = setOf(
        // Mobvoi Health (TicWatch), checked against version 5.3.0-2997.1962
        PackageAndCertHash("com.mobvoi.companion.at", "SHA-256", "639250f44a41120e225636905835bc2c142524ded45c40136258167b74665669"),
    )

    private fun isApprovedCompanion(packageName: String?, certificateSha256: List<String>): Boolean =
        packageName != null && certificateSha256.size == 1 &&
                PackageAndCertHash(packageName, "SHA-256", certificateSha256.single().lowercase()) in COMPANIONS

    @JvmStatic
    fun isAllowed(service: GmsService, hasAccountAccess: Boolean, packageName: String?, certificateSha256: List<String>): Boolean =
        hasAccountAccess || (service == GmsService.SMARTDEVICE_SOURCE_DIRECT_TRANSFER && isApprovedCompanion(packageName, certificateSha256))

    /** Must run on the binder thread of the bind request, so the calling identity is the caller's. */
    fun assertAllowed(context: Context, service: GmsService, packageName: String?) {
        val hasAccountAccess = PackageUtils.callerHasGooglePackagePermission(context, GooglePackagePermission.ACCOUNT)
        val certificates = if (hasAccountAccess || packageName == null) emptyList()
        else ExtendedPackageInfo(context, packageName).certificates.map { it.digest("SHA-256").toHexString() }
        if (!isAllowed(service, hasAccountAccess, packageName, certificates)) {
            Log.w(TAG, "$packageName may not bind $service")
            throw SecurityException("$packageName is not authorized")
        }
    }
}
