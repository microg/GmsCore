/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.vending.splitinstall

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build.VERSION.SDK_INT
import com.android.vending.installer.handleSplitInstallCallback

internal class SplitInstallPackageRemovedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (SDK_INT < 21 || intent.action != Intent.ACTION_PACKAGE_FULLY_REMOVED || intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
        val packageName = intent.data?.takeIf { it.isOpaque && it.scheme == "package" }?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return
        handleSplitInstallCallback(context) { onPackageFullyRemoved(packageName) }
    }
}
