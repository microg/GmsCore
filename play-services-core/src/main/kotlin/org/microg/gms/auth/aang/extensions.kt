/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.aang

import android.accounts.Account
import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build.VERSION.SDK_INT
import android.os.Process
import android.util.Base64
import androidx.core.app.PendingIntentCompat
import androidx.core.os.BundleCompat
import com.google.android.gms.auth.aang.FetchAppRestrictionRequest
import com.google.android.gms.auth.aang.GetAccountsRequest
import com.google.android.gms.auth.aang.GetAccountsResponse
import com.google.android.gms.auth.aang.GetTokenRequest
import com.google.android.gms.auth.aang.GetTokenResponse
import com.google.android.gms.auth.aang.GoogleAccount
import com.google.android.gms.auth.aang.HasCapabilitiesRequest
import com.google.android.gms.auth.aang.Oauth2TokenMetadata
import com.google.android.gms.auth.aang.ReauthRequest
import com.google.android.gms.auth.aang.SyncAccountStateRequest
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import org.microg.gms.auth.AskPermissionActivity
import org.microg.gms.auth.AuthConstants
import org.microg.gms.auth.AuthManager
import org.microg.gms.auth.capabilities.CapabilityStore
import org.microg.gms.auth.capabilities.HasCapabilitiesHandler
import org.microg.gms.auth.capabilities.HasCapabilitiesResult
import org.microg.gms.auth.capabilities.UserDataKeys
import org.microg.gms.auth.login.LoginActivity
import org.microg.gms.common.GooglePackagePermission
import org.microg.gms.common.PackageUtils
import org.microg.gms.ui.UnpackingRedirectActivity
import org.microg.gms.utils.ExtendedPackageInfo
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.random.Random

internal const val NO_CAPABILITY_RESULT = -1
private const val RESERVED_GAIA_ID = "specialGaiaIdDoNotUse"
private const val ACCOUNT_NOT_VISIBLE = 49500
private const val INVALID_SCOPE = 49502
private const val NEED_PERMISSION = 49503
private const val SERVICE_UNAVAILABLE = 49508
private const val ACCOUNT_NOT_FOUND = 49509
private const val ACCOUNT_REMOVAL_BLOCKED = 49521
private const val CALLER_NOT_AUTHORIZED = 49528
private const val NETWORK_ERROR = 49531
private val APP_RESTRICTION_UNAVAILABLE = Status(CommonStatusCodes.INTERNAL_ERROR, "Account restriction state unavailable")

internal fun Context.readAccounts(request: GetAccountsRequest, packageName: String): Pair<Status, GetAccountsResponse?> {
    val type = requireNotNull(request.accountType)
    require(type == AuthConstants.DEFAULT_ACCOUNT_TYPE || type == AuthConstants.WORK_ACCOUNT_TYPE)
    val features = request.features.orEmpty()
    val capabilities = request.capabilities.orEmpty()
    require(features.none { it.isNullOrBlank() } && capabilities.none { it.isNullOrBlank() })

    val accountManager = AccountManager.get(this)
    val featureMatches = if (features.isEmpty()) null else {
        accountManager.getAccountsByTypeAndFeatures(type, features.toTypedArray(), null, null)
            .getResult(5, TimeUnit.SECONDS).toSet()
    }
    val accounts = accountManager.getAccountsByTypeForPackage(type, packageName).mapNotNull { account ->
        if (featureMatches != null && account !in featureMatches) return@mapNotNull null
        val gaiaId = accountManager.getUserData(account, AuthConstants.GOOGLE_USER_ID)
            ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val capabilityResult = accountManager.readCapabilityResult(account, capabilities, packageName)
        if (capabilityResult != HasCapabilitiesResult.ALLOWED) return@mapNotNull null
        if (!accountManager.isVisibleTo(account, packageName)) return@mapNotNull null
        GoogleAccount(gaiaId, account.type, account.name)
    }

    if (request.includeRestrictedAccounts && accounts.isNotEmpty()) {
        return APP_RESTRICTION_UNAVAILABLE to null
    }
    return Status.SUCCESS to GetAccountsResponse(accounts, if (request.includeRestrictedAccounts) emptyList() else null)
}

internal fun Context.getTokenWithRequest(
    request: GetTokenRequest,
    packageName: String,
    callerUid: Int,
    callerPid: Int,
    signature: String?,
): Pair<Status, GetTokenResponse?> {
    if (request.androidPackageName != null && request.androidPackageName != packageName) {
        return Status(CALLER_NOT_AUTHORIZED) to null
    }
    if (signature.isNullOrBlank() || !isTokenCaller(packageName, callerUid, signature)) {
        return Status(CALLER_NOT_AUTHORIZED) to null
    }
    val scopes = request.oauth2Scopes ?: run {
        val otherTokenType = request.oauth2TokenIdScopes != null || request.clientLoginScopes != null || request.webLoginUrls != null
        return Status(if (otherTokenType) SERVICE_UNAVAILABLE else ACCOUNT_NOT_FOUND) to null
    }
    if (scopes.isEmpty() || scopes.any { it.isNullOrBlank() || '?' in it || it.any { char -> char.isWhitespace() || char.isISOControl() } }) {
        return Status(INVALID_SCOPE) to null
    }
    if (request.delegationType != 0 || request.delegateeUserId != null ||
        request.network != null || request.tokenRequestOptions?.isNotEmpty() == true
    ) {
        return Status(SERVICE_UNAVAILABLE) to null
    }

    val accountManager = AccountManager.get(this)
    val (account, gaiaId) = accountManager.resolveTokenAccount(request, packageName)
        ?: return Status(if (request.account == null) ACCOUNT_NOT_FOUND else ACCOUNT_NOT_VISIBLE) to null
    val service = "oauth2:" + scopes.joinToString(" ")
    val authManager = AuthManager(this, account.name, packageName, service).apply {
        accountType = account.type
        packageSignature = signature
        setOauth2Foreground(if (request.handleNotification) "0" else "1")
    }
    val response = try {
        authManager.requestAuthWithBackgroundResolution(false)
    } catch (e: IOException) {
        return Status(NETWORK_ERROR) to null
    }
    if (!isTokenCaller(packageName, callerUid, signature)) return Status(CALLER_NOT_AUTHORIZED) to null
    if (account !in accountManager.getAccountsByTypeForPackage(account.type, packageName) ||
        !accountManager.isVisibleTo(account, packageName) ||
        accountManager.getUserData(account, AuthConstants.GOOGLE_USER_ID) != gaiaId ||
        (response.accountId != null && response.accountId != gaiaId)
    ) {
        return Status(ACCOUNT_NOT_VISIBLE) to null
    }

    val token = response.auth?.takeIf { it.isNotBlank() }
        ?: return Status(NEED_PERMISSION, null, UnpackingRedirectActivity.createUniquePendingIntent(this, Intent(this, AskPermissionActivity::class.java).apply {
            putExtra(AccountManager.KEY_ANDROID_PACKAGE_NAME, packageName)
            putExtra(AccountManager.KEY_ACCOUNT_TYPE, authManager.getAccountType())
            putExtra(AccountManager.KEY_ACCOUNT_NAME, account.name)
            putExtra(AccountManager.KEY_AUTHTOKEN, service)
            putExtra(AccountManager.KEY_CALLER_UID, callerUid)
            putExtra(AccountManager.KEY_CALLER_PID, callerPid)
            putExtra(AskPermissionActivity.EXTRA_FROM_ACCOUNT_MANAGER, false)
            putExtra(AskPermissionActivity.EXTRA_CONSENT_DATA, null as ByteArray?)
            try {
                if (response.consentDataBase64 != null) putExtra(AskPermissionActivity.EXTRA_CONSENT_DATA, Base64.decode(response.consentDataBase64, Base64.URL_SAFE))
            } catch (_: Exception){}
        })) to null
    val grantedScopes = response.grantedScopes?.removePrefix("oauth2:")?.split(' ')?.filter { it.isNotEmpty() }
    val metadata = response.expiry.takeIf { it > 0 }?.let { Oauth2TokenMetadata(it, grantedScopes) }
    return Status.SUCCESS to GetTokenResponse(token, metadata)
}

@SuppressLint("MissingPermission")
internal fun Context.clearCachedToken(token: String?, packageName: String, callerUid: Int, signature: String?): Status {
    if (signature.isNullOrBlank() || !isTokenCaller(packageName, callerUid, signature)) {
        return Status(CALLER_NOT_AUTHORIZED)
    }
    if (token != null) {
        val accountManager = AccountManager.get(this)
        val trimmedToken = token.trim { it <= ' ' }
        accountManager.invalidateAuthToken(AuthConstants.DEFAULT_ACCOUNT_TYPE, trimmedToken)
        accountManager.invalidateAuthToken(AuthConstants.WORK_ACCOUNT_TYPE, trimmedToken)
    }
    return Status.SUCCESS
}

internal fun Context.readAppRestriction(
    request: FetchAppRestrictionRequest,
    packageName: String,
    callerUid: Int,
    signature: String?,
): Status {
    if (signature.isNullOrBlank() || !isTokenCaller(packageName, callerUid, signature)) {
        return Status(CALLER_NOT_AUTHORIZED)
    }

    val requestedAccount = requireNotNull(request.account)
    val account = requireNotNull(requestedAccount.toAccount())
    val gaiaId = requireNotNull(requestedAccount.obfuscatedGaiaId)
    require(gaiaId.isNotBlank() && gaiaId != RESERVED_GAIA_ID)
    requireNotNull(request.languageTag)
    if (account.type != AuthConstants.DEFAULT_ACCOUNT_TYPE && account.type != AuthConstants.WORK_ACCOUNT_TYPE) {
        return Status(ACCOUNT_NOT_VISIBLE)
    }
    if (!AccountManager.get(this).matchesVisibleAccount(account, gaiaId, packageName)) {
        return Status(ACCOUNT_NOT_VISIBLE)
    }

    return APP_RESTRICTION_UNAVAILABLE
}

internal fun Context.syncAccountState(
    request: SyncAccountStateRequest?,
    packageName: String,
    callerUid: Int,
): Status {
    if (callerUid != Process.myUid()) return Status(CALLER_NOT_AUTHORIZED)

    requireNotNull(request)
    require(request.flowName in 0..47)
    val requestedAccount = requireNotNull(request.account)
    val account = requireNotNull(requestedAccount.toAccount())
    if (account.type != AuthConstants.DEFAULT_ACCOUNT_TYPE && account.type != AuthConstants.WORK_ACCOUNT_TYPE) {
        return Status(CommonStatusCodes.INVALID_ACCOUNT)
    }
    if (!AccountManager.get(this).matchesVisibleAccount(account, requestedAccount.obfuscatedGaiaId, packageName)) {
        return Status(CommonStatusCodes.INVALID_ACCOUNT)
    }

    return if (HasCapabilitiesHandler(this).syncOnce(account, request.flowName)) {
        Status.SUCCESS
    } else {
        Status(CommonStatusCodes.NETWORK_ERROR, "Account state sync failed")
    }
}

internal fun Context.reauthenticateAccount(
    request: ReauthRequest?,
    packageName: String,
    callerUid: Int,
): Pair<Status, PendingIntent?> {
    if (callerUid != Process.myUid()) return Status(CALLER_NOT_AUTHORIZED) to null

    requireNotNull(request)
    val requestedAccount = requireNotNull(request.account)
    val account = requireNotNull(requestedAccount.toAccount())
    if (account.type != AuthConstants.DEFAULT_ACCOUNT_TYPE && account.type != AuthConstants.WORK_ACCOUNT_TYPE) {
        return Status(ACCOUNT_NOT_VISIBLE) to null
    }

    val accountManager = AccountManager.get(this)
    if (!accountManager.matchesVisibleAccount(account, requestedAccount.obfuscatedGaiaId, packageName)) {
        return Status(ACCOUNT_NOT_VISIBLE) to null
    }
    if (account.type == AuthConstants.WORK_ACCOUNT_TYPE ||
        !request.reauthRequestToken.isNullOrEmpty() || !request.packagedLookupToken.isNullOrEmpty()
    ) {
        return Status(SERVICE_UNAVAILABLE) to null
    }

    val intent = Intent(this, LoginActivity::class.java)
        .putExtra(LoginActivity.EXTRA_RE_AUTH_ACCOUNT, account)
    val pendingIntent = PendingIntentCompat.getActivity(this, Random.nextInt(), intent, PendingIntent.FLAG_ONE_SHOT, false)
        ?: return Status.INTERNAL_ERROR to null
    return Status.SUCCESS to pendingIntent
}

@SuppressLint("MissingPermission")
internal fun Context.removeLocalAccount(
    requestedAccount: GoogleAccount?,
    packageName: String,
    callerUid: Int,
): Status {
    if (callerUid != Process.myUid()) return Status(CALLER_NOT_AUTHORIZED)

    requireNotNull(requestedAccount)
    val account = requireNotNull(requestedAccount.toAccount())
    val gaiaId = requireNotNull(requestedAccount.obfuscatedGaiaId)
    require(gaiaId.isNotBlank() && gaiaId != RESERVED_GAIA_ID)
    if (account.type != AuthConstants.DEFAULT_ACCOUNT_TYPE && account.type != AuthConstants.WORK_ACCOUNT_TYPE) {
        return Status(ACCOUNT_NOT_VISIBLE)
    }
    val accountManager = AccountManager.get(this)
    if (!accountManager.matchesVisibleAccount(account, gaiaId, packageName)) {
        return Status(ACCOUNT_NOT_VISIBLE)
    }

    if (SDK_INT < 22) {
        @Suppress("DEPRECATION")
        val removed = accountManager.removeAccount(account, null, null).result
        return if (removed) Status.SUCCESS else Status(ACCOUNT_REMOVAL_BLOCKED)
    }

    val result = accountManager.removeAccount(account, null, null, null).result
    if (result.getBoolean(AccountManager.KEY_BOOLEAN_RESULT)) return Status.SUCCESS
    val intent = BundleCompat.getParcelable(result, AccountManager.KEY_INTENT, Intent::class.java)
        ?: return Status(ACCOUNT_REMOVAL_BLOCKED)
    val resolution = PendingIntentCompat.getActivity(this, Random.nextInt(), intent, PendingIntent.FLAG_ONE_SHOT, false)
        ?: return Status.INTERNAL_ERROR
    return Status(CommonStatusCodes.RESOLUTION_REQUIRED, null, resolution)
}

private fun AccountManager.matchesVisibleAccount(account: Account, gaiaId: String?, packageName: String): Boolean =
    account in getAccountsByTypeForPackage(account.type, packageName).orEmpty() &&
        getUserData(account, AuthConstants.GOOGLE_USER_ID).let { storedGaiaId ->
            !storedGaiaId.isNullOrBlank() && storedGaiaId != RESERVED_GAIA_ID && (gaiaId == null || storedGaiaId == gaiaId)
        } &&
        isVisibleTo(account, packageName)

private fun Context.isTokenCaller(packageName: String, callerUid: Int, signature: String): Boolean = try {
    packageManager.getApplicationInfo(packageName, 0).uid == callerUid &&
        PackageUtils.firstSignatureDigest(this, packageName) == signature &&
        (callerUid == Process.myUid() ||
            ExtendedPackageInfo(this, packageName).hasGooglePackagePermission(GooglePackagePermission.ACCOUNT) ||
            packageManager.checkPermission("org.microg.gms.EXTENDED_ACCESS", packageName) == PackageManager.PERMISSION_GRANTED)
} catch (e: PackageManager.NameNotFoundException) {
    false
}

private fun AccountManager.resolveTokenAccount(request: GetTokenRequest, packageName: String): Pair<Account, String>? {
    val requestedAccount = request.account?.let { requireNotNull(it.toAccount()) }
    val requestedGaiaId = request.obfuscatedGaiaId
    require(requestedAccount != null || !requestedGaiaId.isNullOrBlank())
    val types = listOf(AuthConstants.DEFAULT_ACCOUNT_TYPE, AuthConstants.WORK_ACCOUNT_TYPE)
    if (requestedAccount != null && requestedAccount.type !in types) return null

    return (requestedAccount?.let { listOf(it.type) } ?: types).asSequence()
        .flatMap { getAccountsByTypeForPackage(it, packageName).asSequence() }
        .filter { (requestedAccount == null || it == requestedAccount) && isVisibleTo(it, packageName) }
        .mapNotNull { account ->
            val gaiaId = getUserData(account, AuthConstants.GOOGLE_USER_ID)
            if (gaiaId.isNullOrBlank() || gaiaId == RESERVED_GAIA_ID) return@mapNotNull null
            if (requestedGaiaId != null && requestedGaiaId != gaiaId) return@mapNotNull null
            val accountGaiaId = request.account?.obfuscatedGaiaId
            if (accountGaiaId != null && accountGaiaId != gaiaId) return@mapNotNull null
            account to gaiaId
        }.singleOrNull()
}

internal fun Context.readCapabilities(request: HasCapabilitiesRequest, packageName: String): Int {
    val requestedAccount = requireNotNull(request.account)
    val account = requireNotNull(requestedAccount.toAccount())
    val capabilities = requireNotNull(request.capabilities)
    require(capabilities.none { it.isNullOrBlank() })
    if (account.type != AuthConstants.DEFAULT_ACCOUNT_TYPE && account.type != AuthConstants.WORK_ACCOUNT_TYPE) {
        return NO_CAPABILITY_RESULT
    }

    val accountManager = AccountManager.get(this)
    if (account !in accountManager.getAccountsByTypeForPackage(account.type, packageName)) return NO_CAPABILITY_RESULT
    val gaiaId = accountManager.getUserData(account, AuthConstants.GOOGLE_USER_ID)
    if (gaiaId.isNullOrBlank() || gaiaId == RESERVED_GAIA_ID) return NO_CAPABILITY_RESULT
    val requestedGaiaId = requestedAccount.obfuscatedGaiaId
    if (requestedGaiaId != null && requestedGaiaId != gaiaId) return NO_CAPABILITY_RESULT

    val requestedCapabilities = capabilities.distinct()
    val result = accountManager.readCapabilityResult(account, requestedCapabilities, packageName)
    if (!accountManager.isVisibleTo(account, packageName)) return NO_CAPABILITY_RESULT
    if (result != HasCapabilitiesResult.NOT_IN_CACHE && result != HasCapabilitiesResult.NETWORK_RETRY) return result

    val handler = HasCapabilitiesHandler(this)
    fun refreshAndRead(): Int {
        handler.syncOnce(account, forceRefresh = true)
        if (!accountManager.matchesVisibleAccount(account, gaiaId, packageName)) return NO_CAPABILITY_RESULT
        return accountManager.readCapabilityResult(account, requestedCapabilities, packageName)
    }

    val refreshed = refreshAndRead()
    return if (result == HasCapabilitiesResult.NOT_IN_CACHE && refreshed == HasCapabilitiesResult.NETWORK_RETRY) {
        refreshAndRead()
    } else {
        refreshed
    }
}

private fun AccountManager.isVisibleTo(account: Account, packageName: String): Boolean {
    if (SDK_INT < 26) return true
    val visibility = getAccountVisibility(account, packageName)
    return visibility == AccountManager.VISIBILITY_VISIBLE || visibility == AccountManager.VISIBILITY_USER_MANAGED_VISIBLE
}

private fun AccountManager.readCapabilityResult(account: Account, capabilities: List<String>, packageName: String): Int {
    if (capabilities.isEmpty()) return HasCapabilitiesResult.ALLOWED

    val state = CapabilityStore.read(this, account)
    if (capabilities.any { state.visibilityByCap[it]?.let { packages -> packageName !in packages } == true }) {
        return HasCapabilitiesResult.VIS_DENIED
    }
    if (capabilities.any { it in state.disabled }) return HasCapabilitiesResult.DENIED

    val services = getUserData(account, UserDataKeys.SERVICES)?.split(',').orEmpty().toSet()
    val unresolved = capabilities.filterNot { it.removePrefix("service_") in services }
    if (unresolved.isNotEmpty() && !state.isValidCache) return HasCapabilitiesResult.NOT_IN_CACHE
    return CapabilityStore.evaluate(state, unresolved)
}
