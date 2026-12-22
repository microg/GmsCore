/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.aang

import android.Manifest
import android.accounts.Account
import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Build.VERSION.SDK_INT
import android.util.Base64
import android.util.Log
import androidx.core.app.ActivityCompat
import com.google.android.gms.auth.aang.GetTokenRequest
import com.google.android.gms.auth.aang.GetTokenResponse
import com.google.android.gms.auth.aang.Oauth2TokenMetadata
import org.microg.gms.auth.AskPermissionActivity
import org.microg.gms.auth.AuthConstants
import org.microg.gms.auth.AuthPrefs
import org.microg.gms.common.GooglePackagePermission
import org.microg.gms.common.PackageUtils
import org.microg.gms.people.DatabaseHelper
import org.microg.gms.utils.toHexString
import java.security.MessageDigest

private const val TAG = "GoogleAuthAang"
private const val IMPERSONATION_SCOPE = "https://www.googleapis.com/auth/identity.plus.page.impersonation"

internal data class CallerContext(
    val callingUid: Int,
    val callingPid: Int,
    val hasAccountPermission: Boolean,
    val hasImpersonatePermission: Boolean
)

internal fun captureCallerContext(context: Context): CallerContext {
    return CallerContext(
        callingUid = Binder.getCallingUid(),
        callingPid = Binder.getCallingPid(),
        hasAccountPermission = PackageUtils.callerHasGooglePackagePermission(context, GooglePackagePermission.ACCOUNT),
        hasImpersonatePermission = PackageUtils.callerHasGooglePackagePermission(context, GooglePackagePermission.IMPERSONATE)
    )
}

internal fun hasPostNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

internal fun isAuthVisibleSafe(context: Context): Boolean {
    return runCatching { AuthPrefs.isAuthVisible(context) }.getOrDefault(false)
}

internal fun isAccountVisibleToPackage(
    accountManager: AccountManager,
    account: Account,
    packageName: String
): Boolean {
    val visibleAccounts = if (SDK_INT >= 26) {
        accountManager.getAccountsByTypeForPackage(account.type, packageName)
    } else {
        accountManager.getAccountsByType(account.type)
    }
    return visibleAccounts?.any { it == account } == true
}

internal fun getVisibleAccounts(
    context: Context,
    accountManager: AccountManager,
    accountType: String,
    packageName: String,
    hasAccountPermission: Boolean
): List<Account> {
    val accounts = if (hasAccountPermission || isAuthVisibleSafe(context)) {
        val all = accountManager.getAccountsByType(accountType)?.toList().orEmpty()
        if (SDK_INT >= 26 && accountType == AuthConstants.DEFAULT_ACCOUNT_TYPE) {
            for (account in all) {
                if (accountManager.getAccountVisibility(account, packageName) == AccountManager.VISIBILITY_UNDEFINED) {
                    accountManager.setAccountVisibility(account, packageName, AccountManager.VISIBILITY_VISIBLE)
                }
            }
        }
        all
    } else {
        if (SDK_INT >= 26) {
            accountManager.getAccountsByTypeForPackage(accountType, packageName)?.toList().orEmpty()
        } else {
            accountManager.getAccountsByType(accountType)?.toList().orEmpty()
        }
    }
    return accounts
}

internal fun deriveFallbackGaiaId(account: Account): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("${account.type}:${account.name}".toByteArray(Charsets.UTF_8))
    return digest.toHexString().take(32)
}

internal fun resolveObfuscatedGaiaId(
    context: Context,
    accountManager: AccountManager,
    account: Account
): String {
    accountManager.getUserData(account, AuthConstants.GOOGLE_USER_ID)
        ?.takeIf { it.isNotBlank() }
        ?.let { return it }

    val dbGaiaId = try {
        DatabaseHelper(context).use { dbHelper ->
            dbHelper.getOwner(account.name)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex("gaia_id")
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        cursor.getString(idx)?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                } else {
                    null
                }
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "Failed to read gaia_id from DatabaseHelper", e)
        null
    }

    if (dbGaiaId != null) {
        runCatching { accountManager.setUserData(account, AuthConstants.GOOGLE_USER_ID, dbGaiaId) }
        return dbGaiaId
    }

    return deriveFallbackGaiaId(account)
}

internal fun resolveAccountForGetToken(
    context: Context,
    accountManager: AccountManager,
    request: GetTokenRequest,
    packageName: String,
    hasAccountPermission: Boolean
): Account? {
    request.account?.toAccount()?.let { account ->
        val visible = hasAccountPermission ||
            isAuthVisibleSafe(context) ||
            isAccountVisibleToPackage(accountManager, account, packageName)
        return if (visible) account else null
    }

    val targetGaiaId = request.obfuscatedGaiaId?.takeIf { it.isNotBlank() } ?: return null
    val accountTypes = listOf(AuthConstants.DEFAULT_ACCOUNT_TYPE, AuthConstants.WORK_ACCOUNT_TYPE)
    for (accountType in accountTypes) {
        val visible = getVisibleAccounts(context, accountManager, accountType, packageName, hasAccountPermission)
        val matched = visible.firstOrNull { account ->
            resolveObfuscatedGaiaId(context, accountManager, account) == targetGaiaId
        }
        if (matched != null) return matched
    }
    return null
}

internal fun verifyTokenRequestPackage(
    context: Context,
    boundPackageName: String,
    requestedPackageName: String?,
    caller: CallerContext
): String? {
    val requested = requestedPackageName?.takeIf { it.isNotBlank() } ?: return boundPackageName
    if (requested == boundPackageName) return boundPackageName
    if (caller.hasImpersonatePermission) return requested

    return try {
        val verified = PackageUtils.getAndCheckPackage(context, requested, caller.callingUid, caller.callingPid)
        if (verified == requested) verified else null
    } catch (e: SecurityException) {
        Log.w(TAG, "Caller package verification failed for $requested", e)
        null
    }
}

internal fun resolveGetTokenScope(request: GetTokenRequest): String? {
    val oauth2 = request.oauth2Scopes?.filter { !it.isNullOrBlank() }.orEmpty()
    val webLogin = request.webLoginUrls?.filter { !it.isNullOrBlank() }.orEmpty()
    val clientLogin = request.clientLoginScopes?.filter { !it.isNullOrBlank() }.orEmpty()
    val tokenId = request.oauth2TokenIdScopes?.filter { !it.isNullOrBlank() }.orEmpty()

    val nonEmptyTypeCount = listOf(oauth2, webLogin, clientLogin, tokenId).count { it.isNotEmpty() }
    if (nonEmptyTypeCount != 1) return null

    return when {
        oauth2.isNotEmpty() -> {
            if (oauth2.size == 1 && oauth2[0] == AuthConstants.SCOPE_OAUTH2) {
                AuthConstants.SCOPE_EM_OP_PRO
            } else {
                val filteredScopes = oauth2
                    .flatMap { it.split(" ") }
                    .filter { it.isNotBlank() && it != IMPERSONATION_SCOPE }
                if (filteredScopes.isEmpty() ||
                    (filteredScopes.size == 1 && filteredScopes[0] == AuthConstants.SCOPE_OAUTH2)
                ) {
                    AuthConstants.SCOPE_EM_OP_PRO
                } else {
                    "oauth2:" + filteredScopes.joinToString(" ")
                }
            }
        }
        webLogin.size == 1 -> "weblogin:${webLogin[0]}"
        clientLogin.size == 1 -> clientLogin[0]
        tokenId.size == 1 -> "audience:server:client_id:${tokenId[0]}"
        else -> null
    }
}

internal fun encodeTokenRequestOptions(tokenRequestOptions: ByteArray?): String? {
    return tokenRequestOptions?.takeIf { it.isNotEmpty() }?.let {
        Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_WRAP)
    }
}

internal fun buildGetTokenSuccessResponse(
    auth: String,
    expiry: Long,
    grantedScopes: String?,
    requestScope: String
): GetTokenResponse {
    val expirationTimeSecs = expiry.takeIf { it > 0L }
    val scopes = if (requestScope.startsWith(AuthConstants.SCOPE_OAUTH2)) {
        val rawScopes = grantedScopes?.takeIf { it.isNotBlank() }
            ?: requestScope.removePrefix(AuthConstants.SCOPE_OAUTH2)
        rawScopes.split(" ").filter { it.isNotBlank() }
    } else {
        null
    }
    return GetTokenResponse(auth, Oauth2TokenMetadata(expirationTimeSecs, scopes))
}

internal fun buildConsentIntent(
    context: Context,
    packageName: String,
    accountType: String,
    accountName: String,
    scope: String,
    callingUid: Int,
    callingPid: Int,
    consentDataBase64: String?
): Intent {
    return Intent(context, AskPermissionActivity::class.java).apply {
        putExtra(AccountManager.KEY_ANDROID_PACKAGE_NAME, packageName)
        putExtra(AccountManager.KEY_ACCOUNT_TYPE, accountType)
        putExtra(AccountManager.KEY_ACCOUNT_NAME, accountName)
        putExtra(AccountManager.KEY_AUTHTOKEN, scope)
        putExtra(AccountManager.KEY_CALLER_UID, callingUid)
        putExtra(AccountManager.KEY_CALLER_PID, callingPid)
        if (!consentDataBase64.isNullOrBlank()) {
            try {
                putExtra(AskPermissionActivity.EXTRA_CONSENT_DATA, Base64.decode(consentDataBase64, Base64.URL_SAFE))
            } catch (e: Exception) {
                Log.w(TAG, "Can't decode consent data", e)
            }
        }
    }
}

@SuppressLint("MissingPermission")
internal fun invalidateTokenAcrossAccountTypes(accountManager: AccountManager, token: String) {
    accountManager.invalidateAuthToken(AuthConstants.DEFAULT_ACCOUNT_TYPE, token)
    if (accountManager.getAccountsByType(AuthConstants.WORK_ACCOUNT_TYPE)?.isNotEmpty() == true) {
        accountManager.invalidateAuthToken(AuthConstants.WORK_ACCOUNT_TYPE, token)
    }
}
