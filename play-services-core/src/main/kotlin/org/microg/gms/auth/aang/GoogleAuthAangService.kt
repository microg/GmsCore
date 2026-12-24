/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.aang

import android.accounts.AccountManager
import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Parcelable
import android.util.Log
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.common.ConnectionResult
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
import org.microg.gms.auth.AuthManager
import org.microg.gms.common.GmsService
import org.microg.gms.common.GooglePackagePermission
import org.microg.gms.common.PackageUtils
import org.microg.safeparcel.AutoSafeParcelable
import org.microg.safeparcel.SafeParceled

private const val TAG = "GoogleAuthAang"
private const val SERVICE = "com.google.android.gms.auth.aang.internal.IGoogleAuthAangService"
private const val CALLBACKS = "com.google.android.gms.auth.aang.internal.IGoogleAuthAangCallbacks"

// shortcut: interface reverse engineered from Antigravity only, add packages once verified with them
private val SUPPORTED_PACKAGES = setOf("com.google.android.apps.antigravity")

class GoogleAuthAangService : BaseService(TAG, GmsService.GOOGLE_AUTH_AANG) {
    override fun handleServiceRequest(callback: IGmsCallbacks, request: GetServiceRequest, service: GmsService) {
        val packageName = PackageUtils.getAndCheckCallingPackage(this, request.packageName)
        if (packageName == null || packageName !in SUPPORTED_PACKAGES) {
            callback.onPostInitComplete(ConnectionResult.API_DISABLED, null, null)
            return
        }
        callback.onPostInitCompleteWithConnectionInfo(
            CommonStatusCodes.SUCCESS,
            GoogleAuthAangServiceImpl(this, packageName),
            ConnectionInfo().apply { features = arrayOf(Feature("google_auth_api", 1)) })
    }
}

private class GoogleAuthAangServiceImpl(private val service: LifecycleService, private val packageName: String) : Binder() {
    private val context: Context get() = service

    init {
        // the client drops the connection unless the binder reports this descriptor
        attachInterface(null, SERVICE)
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code !in 1..5) return super.onTransact(code, data, reply, flags)
        data.enforceInterface(SERVICE)
        PackageUtils.getAndCheckCallingPackage(context, packageName)
        val callback = data.readStrongBinder()
        when (code) {
            1 -> {
                requirePermission(GooglePackagePermission.ACCOUNT)
                respond(callback, 1) { listAccounts() }
            }

            2 -> {
                requirePermission(GooglePackagePermission.AUTH)
                val request = if (data.readInt() != 0) TokenRequest.CREATOR.createFromParcel(data) else null
                respond(callback, 2) { getToken(request ?: throw IllegalArgumentException("Missing TokenRequest")) }
            }

            else -> {
                Log.w(TAG, "Not yet implemented: transaction $code")
                val error = Status(CommonStatusCodes.INTERNAL_ERROR, "Not implemented")
                when (code) {
                    3 -> runCatching { IStatusCallback.Stub.asInterface(callback)?.onResult(error) }
                        .onFailure { Log.w(TAG, "Could not deliver error result", it) }
                    4 -> send(callback, 3, error) { writeInt(0) }
                    else -> send(callback, 4, error) { writeInt(0) }
                }
            }
        }
        reply?.writeNoException()
        return true
    }

    private fun requirePermission(permission: GooglePackagePermission) {
        if (!PackageUtils.callerHasGooglePackagePermission(context, permission)) {
            throw SecurityException("Missing google package permission $permission")
        }
    }

    private fun respond(callback: IBinder, code: Int, block: () -> Parcelable) {
        service.lifecycleScope.launch(Dispatchers.IO) {
            val result = runCatching(block).onFailure { Log.w(TAG, "Request from $packageName failed", it) }
            val status = result.exceptionOrNull()?.let { Status(CommonStatusCodes.INTERNAL_ERROR, it.message) } ?: Status.SUCCESS
            send(callback, code, status) {
                val value = result.getOrNull()
                if (value == null) {
                    writeInt(0)
                } else {
                    writeInt(1)
                    value.writeToParcel(this, 0)
                }
            }
        }
    }

    private fun send(callback: IBinder, code: Int, status: Status, writeResult: Parcel.() -> Unit) {
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(CALLBACKS)
            data.writeInt(1)
            status.writeToParcel(data, 0)
            data.writeResult()
            callback.transact(code, data, null, IBinder.FLAG_ONEWAY)
        } catch (e: Exception) {
            Log.w(TAG, "Could not deliver result", e)
        } finally {
            data.recycle()
        }
    }

    private fun googleAccounts() = AccountManager.get(context).getAccountsByType(AuthConstants.DEFAULT_ACCOUNT_TYPE)

    private fun listAccounts(): AccountList {
        val accountManager = AccountManager.get(context)
        return AccountList(googleAccounts().map { AccountInfo(accountManager.getUserData(it, "GoogleUserId"), it.type, it.name) })
    }

    private fun getToken(request: TokenRequest): TokenResult {
        val accountManager = AccountManager.get(context)
        val targetName = request.account?.name
        val targetType = request.account?.type
        val targetGaiaId = request.gaiaId ?: request.account?.gaiaId
        val account = googleAccounts().firstOrNull {
            when {
                !targetName.isNullOrEmpty() -> it.name == targetName && (targetType.isNullOrEmpty() || it.type == targetType)
                !targetGaiaId.isNullOrEmpty() -> accountManager.getUserData(it, "GoogleUserId") == targetGaiaId
                else -> false
            }
        } ?: throw IllegalArgumentException("Account not found")
        val authManager = AuthManager(context, account.name, packageName, request.serviceString())
        if (request.delegationType != 0) authManager.setDelegation(request.delegationType, request.delegateeUserId)
        val response = authManager.requestAuthWithBackgroundResolution(false)
        // shortcut: no consent screen, relies on microG "trust Google" setting; add PendingIntent if a user turns it off
        val token = response.auth ?: throw SecurityException("Access to account not granted")
        val scopes = response.grantedScopes?.split(" ")?.filter { it.isNotEmpty() }
        return TokenResult(token, TokenInfo(response.expiry.takeIf { it > 0 }, scopes))
    }
}

private fun TokenRequest.serviceString(): String =
    oauth2Scopes?.takeIf { it.isNotEmpty() }?.let { "oauth2:" + it.joinToString(" ") }
        ?: webLogin?.takeIf { it.isNotEmpty() }?.let { "weblogin:" + it.joinToString(" ") }
        ?: clientLogin?.firstOrNull { it.isNotEmpty() }
        ?: audience?.firstOrNull { it.isNotEmpty() }?.let { "audience:server:client_id:$it" }
        ?: throw IllegalArgumentException("No token type specified")

class AccountInfo(
    @JvmField @SafeParceled(1) var gaiaId: String? = null,
    @JvmField @SafeParceled(2) var type: String? = null,
    @JvmField @SafeParceled(3) var name: String? = null
) : AutoSafeParcelable() {
    companion object {
        @JvmField
        val CREATOR = AutoCreator(AccountInfo::class.java)
    }
}

class AccountList(
    @JvmField @SafeParceled(value = 1, subClass = AccountInfo::class) var accounts: List<AccountInfo> = emptyList(),
    // accounts with app restrictions, we have none
    @JvmField @SafeParceled(value = 2, subClass = AccountInfo::class) var restricted: List<AccountInfo> = emptyList()
) : AutoSafeParcelable() {
    companion object {
        @JvmField
        val CREATOR = AutoCreator(AccountList::class.java)
    }
}

class TokenRequest : AutoSafeParcelable() {
    @JvmField @SafeParceled(1) var account: AccountInfo? = null
    @JvmField @SafeParceled(2) var gaiaId: String? = null
    @JvmField @SafeParceled(value = 3, subClass = String::class) var oauth2Scopes: List<String>? = null
    @JvmField @SafeParceled(value = 4, subClass = String::class) var webLogin: List<String>? = null
    @JvmField @SafeParceled(value = 5, subClass = String::class) var clientLogin: List<String>? = null
    @JvmField @SafeParceled(value = 6, subClass = String::class) var audience: List<String>? = null
    @JvmField @SafeParceled(7) var delegationType: Int = 0
    @JvmField @SafeParceled(8) var delegateeUserId: String? = null

    companion object {
        @JvmField
        val CREATOR = AutoCreator(TokenRequest::class.java)
    }
}

class TokenInfo(
    @JvmField @SafeParceled(1) var expiry: Long? = null,
    @JvmField @SafeParceled(value = 2, subClass = String::class) var scopes: List<String>? = null
) : AutoSafeParcelable() {
    companion object {
        @JvmField
        val CREATOR = AutoCreator(TokenInfo::class.java)
    }
}

class TokenResult(
    @JvmField @SafeParceled(1) var token: String? = null,
    @JvmField @SafeParceled(2) var info: TokenInfo? = null
) : AutoSafeParcelable() {
    companion object {
        @JvmField
        val CREATOR = AutoCreator(TokenResult::class.java)
    }
}
