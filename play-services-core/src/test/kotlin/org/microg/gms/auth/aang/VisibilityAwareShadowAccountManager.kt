/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.aang

import android.accounts.Account
import android.accounts.AccountManager
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAccountManager
import java.util.concurrent.ConcurrentHashMap

@Implements(AccountManager::class)
class VisibilityAwareShadowAccountManager : ShadowAccountManager() {

    @Implementation
    fun getAccountVisibility(account: Account, packageName: String): Int {
        return visibilities[account to packageName] ?: AccountManager.VISIBILITY_UNDEFINED
    }

    @Implementation
    fun setAccountVisibility(account: Account, packageName: String, visibility: Int): Boolean {
        visibilities[account to packageName] = visibility
        return true
    }

    @Implementation
    override fun getAccountsByTypeForPackage(type: String?, packageName: String?): Array<Account> {
        val byType = getAccountsByType(type)
        if (packageName == null) return byType
        return byType.filter { account ->
            val visibility = getAccountVisibility(account, packageName)
            visibility == AccountManager.VISIBILITY_VISIBLE ||
                visibility == AccountManager.VISIBILITY_USER_MANAGED_VISIBLE
        }.toTypedArray()
    }

    companion object {
        private val visibilities = ConcurrentHashMap<Pair<Account, String>, Int>()

        fun resetVisibilities() {
            visibilities.clear()
        }
    }
}
