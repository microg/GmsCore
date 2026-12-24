/*
 * SPDX-FileCopyrightText: 2023 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.account.data

import android.accounts.Account
import android.accounts.AccountManager
import android.os.Binder
import android.os.Build.VERSION.SDK_INT
import android.os.Bundle
import android.os.Parcel
import android.util.Log
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.auth.*
import com.google.android.gms.auth.account.data.*
import com.google.android.gms.auth.firstparty.dataservice.ClearTokenRequest
import com.google.android.gms.common.Feature
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.api.internal.IStatusCallback
import com.google.android.gms.common.internal.ConnectionInfo
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.microg.gms.BaseService
import org.microg.gms.auth.AuthConstants
import org.microg.gms.auth.AuthManagerServiceImpl
import org.microg.gms.auth.capabilities.HasCapabilitiesHandler
import org.microg.gms.auth.capabilities.HasCapabilitiesResult
import org.microg.gms.common.GmsService
import org.microg.gms.common.GooglePackagePermission
import org.microg.gms.common.PackageUtils
import org.microg.gms.utils.warnOnTransactionIssues

private const val TAG = "GoogleAuthService"

val FEATURES = arrayOf(
    Feature("auth_suw", 224516000),
    Feature("account_capability_api", 1),
    Feature("account_data_service", 6),
    Feature("account_data_service_legacy", 1),
    Feature("account_data_service_token", 8),
    Feature("account_data_service_visibility", 1),
    Feature("config_sync", 1),
    Feature("device_account_api", 1),
    Feature("device_account_jwt_creation", 1),
    Feature("gaiaid_primary_email_api", 1),
    Feature("google_auth_service_accounts", 2),
    Feature("google_auth_service_token", 3),
    Feature("hub_mode_api", 1),
    Feature("user_service_account_management", 1),
    Feature("work_account_client_is_whitelisted", 1),
)

class GoogleAuthService : BaseService(TAG, GmsService.GOOGLE_AUTH) {
    override fun handleServiceRequest(callback: IGmsCallbacks, request: GetServiceRequest, service: GmsService) {
        val packageName = PackageUtils.getAndCheckCallingPackage(this, request.packageName)
        val binder = GoogleAuthServiceImpl(this, packageName).asBinder()
        callback.onPostInitCompleteWithConnectionInfo(CommonStatusCodes.SUCCESS, binder, ConnectionInfo().apply { features = FEATURES })
    }
}

class GoogleAuthServiceImpl(
    private val service: LifecycleService,
    private val defaultPackageName: String? = null
) : IGoogleAuthService.Stub() {
    private val authManagerService by lazy { AuthManagerServiceImpl(service) }

    override fun getTokenWithDetails(callback: IGetTokenWithDetailsCallback?, account: Account?, service: String?, extras: Bundle?) {
        if (account == null || service.isNullOrEmpty()) {
            Log.w(TAG, "getTokenWithDetails: invalid arguments (account=$account, service=$service)")
            runCatching { callback?.onTokenResults(Status(CommonStatusCodes.DEVELOPER_ERROR), Bundle.EMPTY) }
            return
        }
        val safeExtras = extras ?: Bundle.EMPTY
        val suggestedPackage = safeExtras.getString(AuthManagerServiceImpl.KEY_ANDROID_PACKAGE_NAME)
            ?.takeIf { it.isNotEmpty() }
            ?: safeExtras.getString(AuthManagerServiceImpl.KEY_CLIENT_PACKAGE_NAME)
                ?.takeIf { it.isNotEmpty() }
            ?: defaultPackageName
        val callingUid = Binder.getCallingUid()
        val callingPid = Binder.getCallingPid()
        val verifiedPackage = PackageUtils.getAndCheckCallingPackage(
            this.service,
            suggestedPackage,
            safeExtras.getInt(AuthManagerServiceImpl.KEY_CALLER_UID, 0),
            safeExtras.getInt(AccountManager.KEY_CALLER_PID, 0)
        )
        if (verifiedPackage.isNullOrEmpty()) {
            runCatching { callback?.onTokenResults(Status(CommonStatusCodes.DEVELOPER_ERROR, "Missing package name"), Bundle.EMPTY) }
            return
        }
        this.service.lifecycleScope.launch(Dispatchers.IO) {
            try {
                val result = authManagerService.getTokenWithAccountChecked(account, service, safeExtras, verifiedPackage, callingUid, callingPid)
                runCatching { callback?.onTokenResults(Status.SUCCESS, result) }
            } catch (e: Exception) {
                Log.w(TAG, "getTokenWithDetails failed for $verifiedPackage", e)
                runCatching { callback?.onTokenResults(Status(CommonStatusCodes.INTERNAL_ERROR, e.message), Bundle.EMPTY) }
            }
        }
    }

    override fun clearToken(callback: IStatusCallback?, request: ClearTokenRequest?) {
        val token = request?.token
        if (token.isNullOrEmpty()) {
            runCatching { callback?.onResult(Status.SUCCESS) }
            return
        }
        PackageUtils.getAndCheckCallingPackage(service, defaultPackageName)
        service.lifecycleScope.launch(Dispatchers.IO) {
            val status = try {
                AccountManager.get(service).invalidateAuthToken(AuthConstants.DEFAULT_ACCOUNT_TYPE, token)
                Status.SUCCESS
            } catch (e: Exception) {
                Log.w(TAG, "clearToken failed", e)
                Status(CommonStatusCodes.INTERNAL_ERROR, e.message)
            }
            runCatching { callback?.onResult(status) }
        }
    }

    override fun requestAccountsAccess(callback: IBundleCallback?, str: String?) {
        PackageUtils.assertGooglePackagePermission(service, GooglePackagePermission.ACCOUNT)
        if (str.isNullOrEmpty()) {
            runCatching { callback?.onBundle(Status(CommonStatusCodes.DEVELOPER_ERROR), Bundle.EMPTY) }
            return
        }
        if (SDK_INT >= 26) {
            service.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val accountManager = AccountManager.get(service)
                    val visibilityForPackage = accountManager.getAccountsAndVisibilityForPackage(str, AuthConstants.DEFAULT_ACCOUNT_TYPE)
                    for (account in accountManager.getAccountsByType(AuthConstants.DEFAULT_ACCOUNT_TYPE)) {
                        val visibility = visibilityForPackage[account]
                        if (visibility != null && visibility != AccountManager.VISIBILITY_VISIBLE) {
                            accountManager.setAccountVisibility(account, str, AccountManager.VISIBILITY_VISIBLE)
                        }
                    }
                    val res = Bundle().apply { putString("Error", "Ok") }
                    runCatching { callback?.onBundle(Status.SUCCESS, res) }
                } catch (e: Exception) {
                    Log.w(TAG, "requestAccountsAccess failed for $str", e)
                    runCatching { callback?.onBundle(Status(CommonStatusCodes.INTERNAL_ERROR, e.message), Bundle.EMPTY) }
                }
            }
        } else {
            Log.d(TAG, "Not yet implemented: requestAccountsAccess($str) on SDK < 26")
            runCatching { callback?.onBundle(Status.INTERNAL_ERROR, Bundle.EMPTY) }
        }
    }

    override fun getAccountChangeEvents(callback: IGetAccountChangeEventsCallback?, request: AccountChangeEventsRequest?) {
        runCatching { callback?.onAccountChangeEventsResponse(Status.SUCCESS, AccountChangeEventsResponse()) }
    }

    override fun getAccounts(callback: IGetAccountsCallback?, request: GetAccountsRequest?) {
        Log.d(TAG, "Not yet implemented: getAccounts($request)")
        runCatching { callback?.onBundle(Status.INTERNAL_ERROR, emptyList()) }
    }

    override fun removeAccount(callback: IBundleCallback?, account: Account?) {
        Log.d(TAG, "Not yet implemented: removeAccount($account)")
        runCatching { callback?.onBundle(Status.INTERNAL_ERROR, Bundle.EMPTY) }
    }

    override fun hasCapabilities(callback: IHasCapabilitiesCallback?, request: HasCapabilitiesRequest?) {
        PackageUtils.assertGooglePackagePermission(service, GooglePackagePermission.ACCOUNT)
        if (request == null) {
            runCatching { callback?.onHasCapabilities(Status.SUCCESS, HasCapabilitiesResult.NOT_IN_CACHE) }
            return
        }
        service.lifecycleScope.launch(Dispatchers.IO) {
            try {
                val result = HasCapabilitiesHandler(service).handle(request)
                runCatching { callback?.onHasCapabilities(Status.SUCCESS, result) }
            } catch (e: Exception) {
                Log.w(TAG, "hasCapabilities failed", e)
                runCatching { callback?.onHasCapabilities(Status(CommonStatusCodes.INTERNAL_ERROR, e.message), HasCapabilitiesResult.IO_ERROR) }
            }
        }
    }

    override fun getHubToken(callback: IGetHubTokenCallback?, request: GetHubTokenRequest?) {
        Log.d(TAG, "Not yet implemented: getHubToken($request)")
        runCatching { callback?.onGetHubTokenResponse(Status.INTERNAL_ERROR, GetHubTokenInternalResponse()) }
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = warnOnTransactionIssues(code, reply, flags, TAG) {
        super.onTransact(code, data, reply, flags)
    }
}