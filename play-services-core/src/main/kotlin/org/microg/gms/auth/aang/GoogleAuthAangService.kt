/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.aang

import android.content.Context
import android.os.Parcel
import android.os.RemoteException
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.auth.aang.AccountUplevelRequest
import com.google.android.gms.auth.aang.FetchAppRestrictionRequest
import com.google.android.gms.auth.aang.GetAccountsRequest
import com.google.android.gms.auth.aang.GetTokenRequest
import com.google.android.gms.auth.aang.GoogleAccount
import com.google.android.gms.auth.aang.HasCapabilitiesRequest
import com.google.android.gms.auth.aang.ReauthRequest
import com.google.android.gms.auth.aang.SyncAccountStateRequest
import com.google.android.gms.auth.aang.internal.IGoogleAuthAangCallbacks
import com.google.android.gms.auth.aang.internal.IGoogleAuthAangService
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
import org.microg.gms.common.GmsService
import org.microg.gms.common.PackageUtils
import org.microg.gms.utils.warnOnTransactionIssues

private const val TAG = "GoogleAuthAang"
private val NOT_IMPLEMENTED = Status(CommonStatusCodes.INTERNAL_ERROR, "Not yet implemented")

class GoogleAuthAangService : BaseService(TAG, GmsService.GOOGLE_AUTH_AANG) {
    override fun handleServiceRequest(callback: IGmsCallbacks, request: GetServiceRequest, service: GmsService) {
        val packageName = PackageUtils.getAndCheckCallingPackage(this, request.packageName)
            ?: throw IllegalArgumentException("Missing package name")
        Log.d(TAG, "handleServiceRequest packageName: ${request.packageName}")
        callback.onPostInitCompleteWithConnectionInfo(
            CommonStatusCodes.SUCCESS,
            GoogleAuthAangServiceImpl(applicationContext, lifecycle, packageName),
            ConnectionInfo().apply {
                features = arrayOf(
                    Feature("google_auth_api", 1),
                    Feature("sync_account_state_api", 1),
                    Feature("embedded_reauth", 1),
                    Feature("remove_account_api", 1),
                    Feature("commit_transient_account_api", 1),
                )
            }
        )
    }
}

private class GoogleAuthAangServiceImpl(
    private val context: Context,
    override val lifecycle: Lifecycle,
    private val packageName: String,
) : IGoogleAuthAangService.Stub(), LifecycleOwner {

    override fun getAccounts(callbacks: IGoogleAuthAangCallbacks?, request: GetAccountsRequest?) {
        Log.d(TAG, "getAccounts called by $packageName, request=$request")
        replyNotImplemented("getAccounts") { status ->
            callbacks?.onGetAccounts(status, null)
        }
    }

    override fun getToken(callbacks: IGoogleAuthAangCallbacks?, request: GetTokenRequest?) {
        Log.d(TAG, "getToken called by $packageName, request=$request")
        replyNotImplemented("getToken") { status ->
            if (request != null && request.clientVersion > 0) {
                callbacks?.onGetTokenWithErrorDetails(status, null, null)
            } else {
                callbacks?.onGetToken(status, null)
            }
        }
    }

    override fun clearToken(callback: IStatusCallback?, token: String?) {
        Log.d(TAG, "clearToken called by $packageName, hasToken=${!token.isNullOrEmpty()}")
        replyNotImplemented("clearToken") { status ->
            callback?.onResult(status)
        }
    }

    override fun hasCapabilities(callbacks: IGoogleAuthAangCallbacks?, request: HasCapabilitiesRequest?) {
        Log.d(TAG, "hasCapabilities called by $packageName, request=$request")
        replyNotImplemented("hasCapabilities") { status ->
            callbacks?.onHasCapabilities(status, -1)
        }
    }

    override fun fetchAppRestriction(callbacks: IGoogleAuthAangCallbacks?, request: FetchAppRestrictionRequest?) {
        Log.d(TAG, "fetchAppRestriction called by $packageName, request=$request")
        replyNotImplemented("fetchAppRestriction") { status ->
            callbacks?.onFetchAppRestriction(status, null)
        }
    }

    override fun syncAccountState(callbacks: IGoogleAuthAangCallbacks?, request: SyncAccountStateRequest?) {
        Log.d(TAG, "syncAccountState called by $packageName, request=$request")
        replyNotImplemented("syncAccountState") { status ->
            callbacks?.onSyncAccountState(status)
        }
    }

    override fun reauthenticateAccount(callbacks: IGoogleAuthAangCallbacks?, request: ReauthRequest?) {
        Log.d(TAG, "reauthenticateAccount called by $packageName, request=$request")
        replyNotImplemented("reauthenticateAccount") { status ->
            callbacks?.onReauthenticateAccount(status, null)
        }
    }

    override fun removeAccount(callback: IStatusCallback?, account: GoogleAccount?) {
        Log.d(TAG, "removeAccount called by $packageName, account=$account")
        replyNotImplemented("removeAccount") { status ->
            callback?.onResult(status)
        }
    }

    override fun authorizeAccountForProductFeatureAccess(callbacks: IGoogleAuthAangCallbacks?, request: AccountUplevelRequest?) {
        Log.d(TAG, "authorizeAccountForProductFeatureAccess called by $packageName, request=$request")
        replyNotImplemented("authorizeAccountForProductFeatureAccess") { status ->
            callbacks?.onAuthorizeAccountForProductFeatureAccess(status, null)
        }
    }

    override fun commitTransientAccount(callback: IStatusCallback?, account: GoogleAccount?) {
        Log.d(TAG, "commitTransientAccount called by $packageName, account=$account")
        replyNotImplemented("commitTransientAccount") { status ->
            callback?.onResult(status)
        }
    }

    private fun replyNotImplemented(methodName: String, reply: (Status) -> Unit) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                reply(NOT_IMPLEMENTED)
            } catch (e: RemoteException) {
                Log.w(TAG, "Could not deliver $methodName result to $packageName")
            }
        }
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int) =
        warnOnTransactionIssues(code, reply, flags, TAG) { super.onTransact(code, data, reply, flags) }
}
