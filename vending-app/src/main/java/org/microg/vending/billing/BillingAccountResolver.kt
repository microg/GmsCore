/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.vending.billing

import android.accounts.Account
import android.accounts.AccountManager
import android.content.Context
import android.content.pm.PackageInfo
import android.os.SystemClock
import android.util.LruCache
import com.android.vending.AUTH_TOKEN_SCOPE
import com.android.vending.buildRequestHeaders
import com.android.vending.licensing.LICENSED
import com.android.vending.licensing.LICENSED_OLD_KEY
import com.android.vending.licensing.NOT_LICENSED
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import org.microg.gms.settings.SettingsContract
import org.microg.vending.billing.core.GooglePlayApi
import org.microg.vending.billing.core.HttpClient
import org.microg.vending.billing.proto.GoogleApiResponse
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal object BillingAccountResolver {
    private const val LICENSE_TIMEOUT_MILLIS = 3_500L
    private const val SELECTION_TTL_MILLIS = 60_000L

    private data class AccountSelection(
        val packageUpdatedAt: Long,
        val accountOrder: List<Account>,
        val account: Account,
        val expiresAt: Long,
    )

    private val accountSelections = LruCache<String, AccountSelection>(64)
    private val licenseNonce = SecureRandom()

    fun resolve(context: Context, packageName: String, accountManager: AccountManager, accounts: Set<Account>): Account? {
        val licensedAccount = try {
            findLicensedAccount(context, packageName, accountManager, accounts)
        } catch (e: CancellationException) {
            throw e
        } catch (e: InterruptedException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (licensedAccount != null) return licensedAccount

        return try {
            accountManager.getAccountsByType(DEFAULT_ACCOUNT_TYPE).firstOrNull()
        } catch (_: SecurityException) {
            accounts.firstOrNull()
        }
    }

    private fun findLicensedAccount(
        context: Context, packageName: String, accountManager: AccountManager, accounts: Set<Account>,
    ): Account? {
        val accountOrder = accounts.toList()
        val packageInfo = context.packageManager.getPackageInfo(packageName, 0)
        accountSelections[packageName]?.takeIf {
            it.packageUpdatedAt == packageInfo.lastUpdateTime && it.accountOrder == accountOrder &&
                it.expiresAt > SystemClock.elapsedRealtime()
        }?.let {
            return it.account
        }

        val checks = ConcurrentHashMap<Account, Int>()
        runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(LICENSE_TIMEOUT_MILLIS) {
                val androidId = SettingsContract.getSettings(
                    context, SettingsContract.CheckIn.getContentUri(context), arrayOf(SettingsContract.CheckIn.ANDROID_ID)
                ) { it.getLong(0) }
                if (androidId == 0L) return@withTimeoutOrNull
                val client = HttpClient()
                accountOrder.map { account ->
                    launch {
                        val result = readBillingLicense(client, accountManager, account, packageInfo, androidId)
                            ?: return@launch
                        checks[account] = result
                    }
                }.joinAll()
            }
        }
        if (LICENSED !in checks.values) return null

        val currentAccounts = accountManager.getAccountsByType(DEFAULT_ACCOUNT_TYPE).toList()
        val account = currentAccounts.firstOrNull { checks[it] == LICENSED } ?: return null
        // Retry the license checks if an earlier account could not be evaluated.
        if (currentAccounts == accountOrder && currentAccounts.takeWhile { it != account }.all { checks[it] == NOT_LICENSED }) {
            val expiresAt = SystemClock.elapsedRealtime() + SELECTION_TTL_MILLIS
            accountSelections.put(packageName, AccountSelection(packageInfo.lastUpdateTime, accountOrder, account, expiresAt))
        }
        return account
    }

    private suspend fun readBillingLicense(
        client: HttpClient, accountManager: AccountManager, account: Account, packageInfo: PackageInfo, androidId: Long,
    ): Int? {
        return try {
            val auth = runInterruptible {
                accountManager.getAuthToken(account, AUTH_TOKEN_SCOPE, false, null, null)
                    .getResult(2, TimeUnit.SECONDS)
                    .getString(AccountManager.KEY_AUTHTOKEN)
            }?.takeIf { it.isNotBlank() } ?: return null
            val response = client.get(
                url = "${GooglePlayApi.URL_FDFE}/apps/checkLicense",
                headers = buildRequestHeaders(auth, androidId),
                params = mapOf(
                    "pkgn" to packageInfo.packageName,
                    "vc" to packageInfo.versionCode.toString(),
                    "nnc" to licenseNonce.nextLong().toString(),
                ),
                adapter = GoogleApiResponse.ADAPTER,
                cache = false,
            ).payload?.licenseV1Response ?: return null
            when (response.result) {
                LICENSED, LICENSED_OLD_KEY -> LICENSED.takeIf {
                    !response.signedData.isNullOrBlank() && !response.signature.isNullOrBlank()
                }
                NOT_LICENSED -> NOT_LICENSED
                else -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
}
