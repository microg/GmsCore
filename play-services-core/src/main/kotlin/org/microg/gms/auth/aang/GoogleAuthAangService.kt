/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.aang

import android.accounts.AccountManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build.VERSION.SDK_INT
import android.os.Parcel
import android.os.RemoteException
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.R
import com.google.android.gms.auth.HasCapabilitiesRequest as LegacyHasCapabilitiesRequest
import com.google.android.gms.auth.aang.AccountWithAppRestrictionState
import com.google.android.gms.auth.aang.AppRestriction
import com.google.android.gms.auth.aang.AppRestrictionState
import com.google.android.gms.auth.aang.ErrorDetails
import com.google.android.gms.auth.aang.FetchAppRestrictionRequest
import com.google.android.gms.auth.aang.GetAccountsRequest
import com.google.android.gms.auth.aang.GetAccountsResponse
import com.google.android.gms.auth.aang.GetTokenRequest
import com.google.android.gms.auth.aang.GetTokenResponse
import com.google.android.gms.auth.aang.GoogleAccount
import com.google.android.gms.auth.aang.HasCapabilitiesRequest
import com.google.android.gms.auth.aang.internal.IGoogleAuthAangCallbacks
import com.google.android.gms.auth.aang.internal.IGoogleAuthAangService
import com.google.android.gms.common.Feature
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.api.internal.IStatusCallback
import com.google.android.gms.common.internal.ConnectionInfo
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.microg.gms.BaseService
import org.microg.gms.accountaction.Reauthenticate
import org.microg.gms.accountaction.RetryFunction
import org.microg.gms.accountaction.UserSatisfyRequirements
import org.microg.gms.accountaction.initiateFromBackgroundBlocking
import org.microg.gms.accountaction.registerAccountNotificationChannel
import org.microg.gms.accountaction.resolveAuthErrorMessage
import org.microg.gms.auth.AuthConstants
import org.microg.gms.auth.AuthManager
import org.microg.gms.auth.AuthResponse
import org.microg.gms.auth.capabilities.HasCapabilitiesHandler
import org.microg.gms.auth.capabilities.HasCapabilitiesResult
import org.microg.gms.common.GmsService
import org.microg.gms.common.NotOkayException
import org.microg.gms.common.PackageUtils
import org.microg.gms.ui.UnpackingRedirectActivity
import org.microg.gms.utils.warnOnTransactionIssues
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val TAG = "GoogleAuthAangService"
private const val ACCOUNT_NOTIFICATION_CHANNEL_ID = "AccountNotification"

private val FEATURES = arrayOf(Feature("google_auth_api", 1))

class GoogleAuthAangService : BaseService(TAG, GmsService.GOOGLE_AUTH_AANG) {

    override fun handleServiceRequest(callback: IGmsCallbacks, request: GetServiceRequest, service: GmsService) {
        val packageName = PackageUtils.getAndCheckCallingPackage(this, request.packageName)
            ?: throw IllegalArgumentException("Missing package name")
        Log.d(TAG, "handleServiceRequest: packageName=$packageName")
        callback.onPostInitCompleteWithConnectionInfo(
            CommonStatusCodes.SUCCESS,
            GoogleAuthAangServiceImpl(this, lifecycle, packageName).asBinder(),
            ConnectionInfo().apply { features = FEATURES }
        )
    }
}

class GoogleAuthAangServiceImpl(
    private val context: Context,
    override val lifecycle: Lifecycle,
    private val packageName: String,
    private val authManagerFactory: (Context, String, String, String) -> AuthManager = ::AuthManager
) : IGoogleAuthAangService.Stub(), LifecycleOwner {

    override fun getAccounts(callbacks: IGoogleAuthAangCallbacks?, request: GetAccountsRequest?) {
        val caller = captureCallerContext(context)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val accountType = request?.accountType?.takeIf { it.isNotBlank() } ?: AuthConstants.DEFAULT_ACCOUNT_TYPE
                val am = AccountManager.get(context)
                var accounts = getVisibleAccounts(context, am, accountType, packageName, caller.hasAccountPermission)

                val features = request?.features?.filter { !it.isNullOrBlank() }.orEmpty()
                if (features.isNotEmpty()) {
                    val featureMatched = try {
                        am.getAccountsByTypeAndFeatures(accountType, features.toTypedArray(), null, null)
                            .getResult(5, TimeUnit.SECONDS)
                            ?.toSet()
                            .orEmpty()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "getAccountsByTypeAndFeatures failed", e)
                        deliverGetAccounts(callbacks, Status(CommonStatusCodes.INTERNAL_ERROR, e.message), null)
                        return@launch
                    }
                    accounts = accounts.filter { it in featureMatched }
                }

                val capabilities = request?.capabilities?.filter { !it.isNullOrBlank() }.orEmpty()
                if (capabilities.isNotEmpty()) {
                    val capHandler = HasCapabilitiesHandler(context)
                    val capArray = capabilities.toTypedArray()
                    accounts = accounts.filter { account ->
                        val legacyRequest = LegacyHasCapabilitiesRequest().apply {
                            this.account = account
                            this.capabilities = capArray
                        }
                        capHandler.handle(legacyRequest) == HasCapabilitiesResult.ALLOWED
                    }
                }

                val visibleGoogleAccounts = accounts.map { account ->
                    val gaiaId = resolveObfuscatedGaiaId(context, am, account)
                    GoogleAccount(gaiaId, account.type, account.name)
                }
                val restrictedAccounts = if (request?.includeRestrictedAccounts == true) {
                    visibleGoogleAccounts.map { googleAccount ->
                        AccountWithAppRestrictionState(googleAccount, AppRestrictionState(false, false))
                    }
                } else {
                    emptyList()
                }
                deliverGetAccounts(callbacks, Status.SUCCESS, GetAccountsResponse(visibleGoogleAccounts, restrictedAccounts))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "getAccounts failed", e)
                deliverGetAccounts(callbacks, Status(CommonStatusCodes.INTERNAL_ERROR, e.message), null)
            }
        }
    }

    override fun getToken(callbacks: IGoogleAuthAangCallbacks?, request: GetTokenRequest?) {
        val caller = captureCallerContext(context)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (request == null) {
                    deliverGetTokenResult(callbacks, null, Status(CommonStatusCodes.DEVELOPER_ERROR, "Missing request"), null)
                    return@launch
                }

                val verifiedPackageName = verifyTokenRequestPackage(context, packageName, request.androidPackageName, caller)
                if (verifiedPackageName == null) {
                    deliverGetTokenResult(callbacks, request, Status(CommonStatusCodes.DEVELOPER_ERROR, "Invalid package name"), null)
                    return@launch
                }

                val am = AccountManager.get(context)
                val account = resolveAccountForGetToken(context, am, request, verifiedPackageName, caller.hasAccountPermission)
                if (account == null) {
                    deliverGetTokenResult(callbacks, request, Status(CommonStatusCodes.INVALID_ACCOUNT, "Missing account"), null)
                    return@launch
                }

                val scope = resolveGetTokenScope(request)
                if (scope == null) {
                    deliverGetTokenResult(callbacks, request, Status(CommonStatusCodes.DEVELOPER_ERROR, "Invalid scopes"), null)
                    return@launch
                }

                val authManager = authManagerFactory(context, account.name, verifiedPackageName, scope).apply {
                    accountType = account.type
                    if (request.delegationType != 0) {
                        setDelegation(request.delegationType, request.delegateeUserId)
                    }
                    setOauth2Foreground(if (request.handleNotification) "0" else "1")
                    encodeTokenRequestOptions(request.tokenRequestOptions)?.let {
                        setTokenRequestOptions(it)
                    }
                }

                if (!authManager.accountExists()) {
                    deliverGetTokenResult(callbacks, request, Status(CommonStatusCodes.INVALID_ACCOUNT, "Account does not exist"), null)
                    return@launch
                }

                val res = try {
                    authManager.requestAuth(false)
                } catch (e: NotOkayException) {
                    val errorMessage = e.message
                    val resolution = errorMessage?.let { context.resolveAuthErrorMessage(it) }
                    if (resolution != null) {
                        try {
                            val resolved = resolution.initiateFromBackgroundBlocking(
                                context,
                                account,
                                object : RetryFunction<AuthResponse> {
                                    override fun run(): AuthResponse = authManager.requestAuth(false)
                                }
                            )
                            if (resolved == null) {
                                val notificationPosted = SDK_INT >= 21 &&
                                    (resolution is Reauthenticate || resolution is UserSatisfyRequirements) &&
                                    hasPostNotificationPermission(context)
                                deliverGetTokenResult(
                                    callbacks,
                                    request,
                                    Status(CommonStatusCodes.INTERNAL_ERROR, errorMessage),
                                    null,
                                    notificationPosted = notificationPosted
                                )
                                return@launch
                            }
                            resolved
                        } catch (retryEx: CancellationException) {
                            throw retryEx
                        } catch (retryEx: Exception) {
                            Log.w(TAG, "Auth background resolution failed", retryEx)
                            deliverGetTokenResult(
                                callbacks,
                                request,
                                Status(CommonStatusCodes.INTERNAL_ERROR, retryEx.message),
                                null
                            )
                            return@launch
                        }
                    } else {
                        Log.w(TAG, "Auth error: $errorMessage")
                        deliverGetTokenResult(callbacks, request, Status(CommonStatusCodes.INTERNAL_ERROR, errorMessage), null)
                        return@launch
                    }
                } catch (e: IOException) {
                    Log.w(TAG, "Auth IO error", e)
                    deliverGetTokenResult(callbacks, request, Status(CommonStatusCodes.INTERNAL_ERROR, e.message), null)
                    return@launch
                } catch (e: NumberFormatException) {
                    Log.w(TAG, "Auth expiry parse error", e)
                    deliverGetTokenResult(callbacks, request, Status(CommonStatusCodes.INTERNAL_ERROR, e.message), null)
                    return@launch
                }

                if (res.auth != null) {
                    val response = buildGetTokenSuccessResponse(res.auth, res.expiry, res.grantedScopes, scope)
                    deliverGetTokenResult(callbacks, request, Status.SUCCESS, response)
                    return@launch
                }

                val consentIntent = buildConsentIntent(
                    context = context,
                    packageName = verifiedPackageName,
                    accountType = authManager.accountType,
                    accountName = account.name,
                    scope = scope,
                    callingUid = caller.callingUid,
                    callingPid = caller.callingPid,
                    consentDataBase64 = res.consentDataBase64
                )
                val pi = UnpackingRedirectActivity.createUniquePendingIntent(context, consentIntent)
                var notificationPosted = false
                if (request.handleNotification) {
                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    if (nm != null && hasPostNotificationPermission(context)) {
                        context.registerAccountNotificationChannel()
                        val appLabel = try {
                            val pm = context.packageManager
                            pm.getApplicationLabel(pm.getApplicationInfo(verifiedPackageName, 0))
                        } catch (_: PackageManager.NameNotFoundException) {
                            verifiedPackageName
                        }
                        val notification = NotificationCompat.Builder(context, ACCOUNT_NOTIFICATION_CHANNEL_ID)
                            .setContentIntent(pi)
                            .setContentTitle(context.getString(R.string.auth_notification_title))
                            .setContentText(context.getString(R.string.auth_notification_content, appLabel))
                            .setSmallIcon(android.R.drawable.stat_notify_error)
                            .setAutoCancel(true)
                            .build()
                        nm.notify(verifiedPackageName.hashCode(), notification)
                        notificationPosted = true
                    }
                }
                deliverGetTokenResult(
                    callbacks,
                    request,
                    Status(CommonStatusCodes.SIGN_IN_REQUIRED, "NeedPermission", pi),
                    null,
                    notificationPosted = notificationPosted
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "getToken failed", e)
                deliverGetTokenResult(callbacks, request, Status(CommonStatusCodes.INTERNAL_ERROR, e.message), null)
            }
        }
    }

    override fun clearToken(callback: IStatusCallback?, token: String?) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (!token.isNullOrBlank()) {
                    invalidateTokenAcrossAccountTypes(AccountManager.get(context), token)
                }
                deliverStatus(callback, Status.SUCCESS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "clearToken failed", e)
                deliverStatus(callback, Status(CommonStatusCodes.INTERNAL_ERROR, e.message))
            }
        }
    }

    override fun hasCapabilities(callbacks: IGoogleAuthAangCallbacks?, request: HasCapabilitiesRequest?) {
        val caller = captureCallerContext(context)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val account = request?.account?.toAccount()
                if (account == null) {
                    deliverHasCapabilities(
                        callbacks,
                        Status(CommonStatusCodes.INVALID_ACCOUNT, "Missing account"),
                        HasCapabilitiesResult.NOT_IN_CACHE
                    )
                    return@launch
                }

                val am = AccountManager.get(context)
                val exists = am.getAccountsByType(account.type)?.any { it == account } == true
                if (!exists) {
                    deliverHasCapabilities(
                        callbacks,
                        Status(CommonStatusCodes.INVALID_ACCOUNT, "Account does not exist"),
                        HasCapabilitiesResult.NOT_IN_CACHE
                    )
                    return@launch
                }
                val visible = caller.hasAccountPermission ||
                    isAuthVisibleSafe(context) ||
                    isAccountVisibleToPackage(am, account, packageName)
                if (!visible) {
                    deliverHasCapabilities(
                        callbacks,
                        Status(CommonStatusCodes.ERROR, "Account not visible"),
                        HasCapabilitiesResult.VIS_DENIED
                    )
                    return@launch
                }

                val legacyRequest = LegacyHasCapabilitiesRequest().apply {
                    this.account = account
                    this.capabilities = request.capabilities?.filter { !it.isNullOrBlank() }?.toTypedArray() ?: emptyArray()
                }
                val result = HasCapabilitiesHandler(context).handle(legacyRequest)
                deliverHasCapabilities(callbacks, Status.SUCCESS, result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "hasCapabilities failed", e)
                deliverHasCapabilities(
                    callbacks,
                    Status(CommonStatusCodes.INTERNAL_ERROR, e.message),
                    HasCapabilitiesResult.NOT_IN_CACHE
                )
            }
        }
    }

    override fun fetchAppRestriction(callbacks: IGoogleAuthAangCallbacks?, request: FetchAppRestrictionRequest?) {
        val caller = captureCallerContext(context)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val account = request?.account?.toAccount()
                if (account == null) {
                    deliverFetchAppRestriction(
                        callbacks,
                        Status(CommonStatusCodes.INVALID_ACCOUNT, "Missing account"),
                        null
                    )
                    return@launch
                }

                val am = AccountManager.get(context)
                val exists = am.getAccountsByType(account.type)?.any { it == account } == true
                val visible = caller.hasAccountPermission ||
                    isAuthVisibleSafe(context) ||
                    isAccountVisibleToPackage(am, account, packageName)
                if (!exists || !visible) {
                    deliverFetchAppRestriction(
                        callbacks,
                        Status(CommonStatusCodes.INVALID_ACCOUNT, "Account not available"),
                        null
                    )
                    return@launch
                }

                deliverFetchAppRestriction(
                    callbacks,
                    Status.SUCCESS,
                    AppRestriction(AppRestrictionState(false, false), null)
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "fetchAppRestriction failed", e)
                deliverFetchAppRestriction(
                    callbacks,
                    Status(CommonStatusCodes.INTERNAL_ERROR, e.message),
                    null
                )
            }
        }
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        warnOnTransactionIssues(code, reply, flags, TAG) { super.onTransact(code, data, reply, flags) }

    private fun deliverGetAccounts(
        callbacks: IGoogleAuthAangCallbacks?,
        status: Status,
        response: GetAccountsResponse?
    ) {
        if (callbacks == null) return
        try {
            callbacks.onGetAccounts(status, response)
        } catch (e: RemoteException) {
            Log.w(TAG, "Failed to deliver onGetAccounts", e)
        }
    }

    private fun deliverGetTokenResult(
        callbacks: IGoogleAuthAangCallbacks?,
        request: GetTokenRequest?,
        status: Status,
        response: GetTokenResponse?,
        notificationPosted: Boolean = false
    ) {
        if (callbacks == null) return
        try {
            if (request != null && request.clientVersion > 0) {
                val errorDetails = if (status.isSuccess) {
                    null
                } else {
                    ErrorDetails(!request.handleNotification, notificationPosted)
                }
                callbacks.onGetTokenWithErrorDetails(status, response, errorDetails)
            } else {
                callbacks.onGetToken(status, response)
            }
        } catch (e: RemoteException) {
            Log.w(TAG, "Failed to deliver getToken callback", e)
        }
    }

    private fun deliverStatus(callback: IStatusCallback?, status: Status) {
        if (callback == null) return
        try {
            callback.onResult(status)
        } catch (e: RemoteException) {
            Log.w(TAG, "Failed to deliver status callback", e)
        }
    }

    private fun deliverHasCapabilities(
        callbacks: IGoogleAuthAangCallbacks?,
        status: Status,
        result: Int
    ) {
        if (callbacks == null) return
        try {
            callbacks.onHasCapabilities(status, result)
        } catch (e: RemoteException) {
            Log.w(TAG, "Failed to deliver onHasCapabilities", e)
        }
    }

    private fun deliverFetchAppRestriction(
        callbacks: IGoogleAuthAangCallbacks?,
        status: Status,
        restriction: AppRestriction?
    ) {
        if (callbacks == null) return
        try {
            callbacks.onFetchAppRestriction(status, restriction)
        } catch (e: RemoteException) {
            Log.w(TAG, "Failed to deliver onFetchAppRestriction", e)
        }
    }
}
