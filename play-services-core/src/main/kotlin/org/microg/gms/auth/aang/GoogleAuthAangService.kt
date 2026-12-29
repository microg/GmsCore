/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.aang

import android.accounts.AuthenticatorException
import android.accounts.OperationCanceledException
import android.content.Context
import android.os.Binder
import android.os.Parcel
import android.os.Process
import android.os.RemoteException
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.microg.gms.BaseService
import org.microg.gms.common.GmsService
import org.microg.gms.common.GooglePackagePermission
import org.microg.gms.common.PackageUtils
import org.microg.gms.utils.warnOnTransactionIssues
import java.io.IOException

private const val TAG = "GoogleAuthAang"

class GoogleAuthAangService : BaseService(TAG, GmsService.GOOGLE_AUTH_AANG) {
    override fun handleServiceRequest(callback: IGmsCallbacks, request: GetServiceRequest, service: GmsService) {
        val packageName = PackageUtils.getAndCheckCallingPackage(this, request.packageName)
            ?: throw IllegalArgumentException("Missing package name")
        Log.d(TAG, "handleServiceRequest packageName: ${request.packageName}")
        val callerUid = Binder.getCallingUid()
        if (callerUid != Process.myUid()) {
            PackageUtils.assertGooglePackagePermission(this, GooglePackagePermission.ACCOUNT)
        }
        callback.onPostInitCompleteWithConnectionInfo(CommonStatusCodes.SUCCESS,
            GoogleAuthAangServiceImpl(applicationContext, lifecycle, packageName, callerUid),
            ConnectionInfo().apply {
                features = arrayOf(
                    Feature("google_auth_api", 1),
                    Feature("sync_account_state_api", 1),
                    Feature("embedded_reauth", 1),
                    Feature("remove_account_api", 1),
                )
            }
        )
    }
}

private class GoogleAuthAangServiceImpl(
    private val context: Context,
    override val lifecycle: Lifecycle,
    private val packageName: String,
    private val callerUid: Int,
) : IGoogleAuthAangService.Stub(), LifecycleOwner {

    override fun getAccounts(callbacks: IGoogleAuthAangCallbacks?, request: GetAccountsRequest?) {
        Log.d(TAG, "getAccounts called by $packageName, request=$request")
        PackageUtils.getAndCheckCallingPackage(context, packageName, callerUid) ?: throw SecurityException("Missing calling package")
        lifecycleScope.launch(Dispatchers.IO) {
            val (status, response) = try {
                context.readAccounts(requireNotNull(request), packageName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "getAccounts failed: ${e.javaClass.simpleName}")
                val code = when (e) {
                    is IllegalArgumentException -> CommonStatusCodes.DEVELOPER_ERROR
                    is AuthenticatorException, is OperationCanceledException, is IOException -> CommonStatusCodes.ERROR
                    else -> CommonStatusCodes.INTERNAL_ERROR
                }
                Status(code) to null
            }
            Log.d(TAG, "getAccounts returning to $packageName, status=$status, result=$response")
            try {
                callbacks?.onGetAccounts(status, response)
            } catch (e: RemoteException) {
                Log.w(TAG, "Could not deliver getAccounts result to $packageName")
            }
        }
    }

    override fun getToken(callbacks: IGoogleAuthAangCallbacks?, request: GetTokenRequest?) {
        Log.d(TAG, "getToken called by $packageName, request=$request")
        PackageUtils.getAndCheckCallingPackage(context, packageName, callerUid) ?: throw SecurityException("Missing calling package")
        val callerPid = Binder.getCallingPid()
        val signature = PackageUtils.firstSignatureDigest(context, packageName)
        lifecycleScope.launch(Dispatchers.IO) {
            val (status, response) = try {
                context.getTokenWithRequest(requireNotNull(request), packageName, callerUid, callerPid, signature)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "getToken failed: ${e.javaClass.simpleName}")
                val code = when (e) {
                    is IllegalArgumentException -> CommonStatusCodes.DEVELOPER_ERROR
                    else -> CommonStatusCodes.INTERNAL_ERROR
                }
                Status(code) to null
            }
            Log.d(TAG, "getToken returning to $packageName, status=$status, hasToken=${response != null}")
            try {
                if (request != null && request.clientVersion > 0) {
                    callbacks?.onGetTokenWithErrorDetails(status, response, null)
                } else {
                    callbacks?.onGetToken(status, response)
                }
            } catch (e: RemoteException) {
                Log.w(TAG, "Could not deliver getToken result to $packageName")
            }
        }
    }

    override fun clearToken(callback: IStatusCallback?, token: String?) {
        Log.d(TAG, "clearToken called by $packageName, hasToken=${!token.isNullOrEmpty()}")
        PackageUtils.getAndCheckCallingPackage(context, packageName, callerUid) ?: throw SecurityException("Missing calling package")
        val signature = PackageUtils.firstSignatureDigest(context, packageName)
        lifecycleScope.launch(Dispatchers.IO) {
            val status = try {
                context.clearCachedToken(token, packageName, callerUid, signature)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "clearToken failed: ${e.javaClass.simpleName}")
                Status.INTERNAL_ERROR
            }
            Log.d(TAG, "clearToken returning to $packageName, status=$status")
            try {
                callback?.onResult(status)
            } catch (e: RemoteException) {
                Log.w(TAG, "Could not deliver clearToken result to $packageName")
            }
        }
    }

    override fun hasCapabilities(callbacks: IGoogleAuthAangCallbacks?, request: HasCapabilitiesRequest?) {
        Log.d(TAG, "hasCapabilities called by $packageName, request=$request")
        PackageUtils.getAndCheckCallingPackage(context, packageName, callerUid) ?: throw SecurityException("Missing calling package")
        lifecycleScope.launch(Dispatchers.IO) {
            val (status, result) = try {
                Status.SUCCESS to context.readCapabilities(requireNotNull(request), packageName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                Status(CommonStatusCodes.DEVELOPER_ERROR) to NO_CAPABILITY_RESULT
            } catch (e: Exception) {
                Log.w(TAG, "hasCapabilities failed: ${e.javaClass.simpleName}")
                Status.INTERNAL_ERROR to NO_CAPABILITY_RESULT
            }
            Log.d(TAG, "hasCapabilities returning to $packageName, status=$status, result=$result")
            try {
                callbacks?.onHasCapabilities(status, result)
            } catch (e: RemoteException) {
                Log.w(TAG, "Could not deliver hasCapabilities result to $packageName")
            }
        }
    }

    override fun fetchAppRestriction(callbacks: IGoogleAuthAangCallbacks?, request: FetchAppRestrictionRequest?) {
        Log.d(TAG, "fetchAppRestriction called by $packageName, request=$request")
        PackageUtils.getAndCheckCallingPackage(context, packageName, callerUid) ?: throw SecurityException("Missing calling package")
        val signature = PackageUtils.firstSignatureDigest(context, packageName)
        lifecycleScope.launch(Dispatchers.IO) {
            val status = try {
                context.readAppRestriction(requireNotNull(request), packageName, callerUid, signature)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "fetchAppRestriction failed: ${e.javaClass.simpleName}")
                if (e is IllegalArgumentException) Status(CommonStatusCodes.DEVELOPER_ERROR) else Status.INTERNAL_ERROR
            }
            Log.d(TAG, "fetchAppRestriction returning to $packageName, status=$status, result=null")
            try {
                callbacks?.onFetchAppRestriction(status, null)
            } catch (e: RemoteException) {
                Log.w(TAG, "Could not deliver fetchAppRestriction result to $packageName")
            }
        }
    }

    override fun syncAccountState(callbacks: IGoogleAuthAangCallbacks?, request: SyncAccountStateRequest?) {
        Log.d(TAG, "syncAccountState called by $packageName, request=$request")
        PackageUtils.getAndCheckCallingPackage(context, packageName, callerUid) ?: throw SecurityException("Missing calling package")
        lifecycleScope.launch(Dispatchers.IO) {
            val status = try {
                context.syncAccountState(request, packageName, callerUid)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "syncAccountState failed: ${e.javaClass.simpleName}")
                if (e is IllegalArgumentException) Status(CommonStatusCodes.DEVELOPER_ERROR) else Status.INTERNAL_ERROR
            }
            Log.d(TAG, "syncAccountState returning to $packageName, status=$status")
            try {
                callbacks?.onSyncAccountState(status)
            } catch (e: RemoteException) {
                Log.w(TAG, "Could not deliver syncAccountState result to $packageName")
            }
        }
    }

    override fun reauthenticateAccount(callbacks: IGoogleAuthAangCallbacks?, request: ReauthRequest?) {
        Log.d(TAG, "reauthenticateAccount called by $packageName, request=$request")
        PackageUtils.getAndCheckCallingPackage(context, packageName, callerUid) ?: throw SecurityException("Missing calling package")
        lifecycleScope.launch(Dispatchers.IO) {
            val (status, pendingIntent) = try {
                context.reauthenticateAccount(request, packageName, callerUid)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "reauthenticateAccount failed: ${e.javaClass.simpleName}")
                val error = if (e is IllegalArgumentException) Status(CommonStatusCodes.DEVELOPER_ERROR) else Status.INTERNAL_ERROR
                error to null
            }
            Log.d(TAG, "reauthenticateAccount returning to $packageName, status=$status, hasPendingIntent=${pendingIntent != null}")
            try {
                callbacks?.onReauthenticateAccount(status, pendingIntent)
            } catch (e: RemoteException) {
                Log.w(TAG, "Could not deliver reauthenticateAccount result to $packageName")
            }
        }
    }

    override fun removeAccount(callback: IStatusCallback?, account: GoogleAccount?) {
        Log.d(TAG, "removeAccount called by $packageName, account=$account")
        PackageUtils.getAndCheckCallingPackage(context, packageName, callerUid) ?: throw SecurityException("Missing calling package")
        lifecycleScope.launch(Dispatchers.IO) {
            val status = try {
                context.removeLocalAccount(account, packageName, callerUid)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "removeAccount failed: ${e.javaClass.simpleName}")
                if (e is IllegalArgumentException) Status(CommonStatusCodes.DEVELOPER_ERROR) else Status.INTERNAL_ERROR
            }
            Log.d(TAG, "removeAccount returning to $packageName, status=$status")
            try {
                callback?.onResult(status)
            } catch (e: RemoteException) {
                Log.w(TAG, "Could not deliver removeAccount result to $packageName")
            }
        }
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int) =
        warnOnTransactionIssues(code, reply, flags, TAG) { super.onTransact(code, data, reply, flags) }
}
