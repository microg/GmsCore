/*
 * SPDX-FileCopyrightText: 2023 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.vending.licensing

import android.accounts.AccountManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.util.Log
import com.android.vending.VendingPreferences.isLicensingEnabled
import com.android.vending.VendingPreferences.isLicensingPurchaseFreeAppsEnabled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.microg.gms.auth.AuthConstants
import org.microg.gms.profile.ProfileManager.ensureInitialized
import org.microg.vending.billing.acquireFreeAppLicense
import org.microg.vending.billing.core.HttpClient

class LicensingService : Service() {
    private lateinit var accountManager: AccountManager
    private var androidId: String? = null
    private lateinit var httpClient: HttpClient
    private lateinit var licenseCache: LicenseResponseCache
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val backgroundLicenseService: IBinder = object : Binder() {
        init {
            attachInterface(null, ACTION_BACKGROUND_LICENSING_SERVICE)
        }

        override fun getInterfaceDescriptor(): String = ACTION_BACKGROUND_LICENSING_SERVICE

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(ACTION_BACKGROUND_LICENSING_SERVICE)
                return true
            }
            if (code == TRANSACTION_REPORT_SUCCESSFUL_LICENSE_CHECK) {
                data.enforceInterface(ACTION_BACKGROUND_LICENSING_SERVICE)
                val packageName = data.readString()
                if (data.readInt() != 0) {
                    Bundle.CREATOR.createFromParcel(data)
                }
                Log.d(TAG, "reportSuccessfulLicenseCheck (background) for $packageName")
                return true
            }
            return super.onTransact(code, data, reply, flags)
        }
    }

    private val mLicenseService: ILicensingService.Stub = object : ILicensingService.Stub() {

        @Throws(RemoteException::class)
        override fun checkLicense(
            nonce: Long,
            packageName: String,
            listener: ILicenseResultListener
        ) {
            val callingUid = getCallingUid()
            serviceScope.launch {
                val response = try {
                    Log.v(TAG, "checkLicense($nonce, $packageName)")
                    checkLicenseCommon(packageName, callingUid, V1Parameters(nonce))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.e(TAG, "Unexpected error during checkLicense($packageName)", e)
                    ErrorResponse(ERROR_CONTACTING_SERVER)
                }

                try {
                    when (response) {
                        is V1Response -> listener.verifyLicense(response.result, response.signedData, response.signature)
                        is ErrorResponse -> listener.verifyLicense(response.result, null, null)
                        is V2Response -> Unit
                        null -> Unit
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Remote threw an exception while returning license result $response")
                }
            }
        }

        @Throws(RemoteException::class)
        override fun checkLicenseV2(
            packageName: String,
            listener: ILicenseV2ResultListener,
            extraParams: Bundle?
        ) {
            val callingUid = getCallingUid()
            serviceScope.launch {
                val response = try {
                    Log.v(TAG, "checkLicenseV2($packageName, $extraParams)")
                    checkLicenseCommon(packageName, callingUid, V2Parameters)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.e(TAG, "Unexpected error during checkLicenseV2($packageName)", e)
                    ErrorResponse(ERROR_CONTACTING_SERVER)
                }

                if (response == null) return@launch

                val bundle = Bundle()
                if (response.result == LICENSED && response is V2Response) {
                    Log.d(TAG, "checkLicenseV2: delivering LICENSED JWT (${response.jwt?.length ?: 0} chars) for $packageName")
                    bundle.putString(KEY_V2_RESULT_JWT, response.jwt)
                } else {
                    Log.i(TAG, "checkLicenseV2: delivering status ${response.result} for package $packageName")
                }

                try {
                    listener.verifyLicense(response.result, bundle)
                } catch (e: Exception) {
                    Log.w(TAG, "Remote threw an exception while returning V2 license result $response")
                }
            }
        }

        override fun reportSuccessfulLicenseCheck(
            packageName: String?,
            extraParams: Bundle?
        ) {
            Log.d(TAG, "reportSuccessfulLicenseCheck for $packageName")
        }

        suspend fun checkLicenseCommon(
            packageName: String,
            callingUid: Int,
            request: LicenseRequestParameters
        ): LicenseResponse? {
            if (!isLicensingEnabled(this@LicensingService)) {
                Log.d(TAG, "not checking license, as it is disabled by user")
                return null
            }

            val packageInfo = try {
                packageManager.getPackageInfo(packageName, 0)
            } catch (e: PackageManager.NameNotFoundException) {
                Log.e(
                    TAG,
                    "an app tried to request licenses for package $packageName, which does not exist"
                )
                return ErrorResponse(ERROR_INVALID_PACKAGE_NAME)
            }

            if (packageInfo.applicationInfo?.uid != callingUid) {
                Log.e(
                    TAG,
                    "an app illegally tried to request licenses for another app (caller: $callingUid)"
                )
                return ErrorResponse(ERROR_NON_MATCHING_UID)
            }

            val accounts = accountManager.getAccountsByType(AuthConstants.DEFAULT_ACCOUNT_TYPE)
            val pm = packageManager

            if (accounts.isEmpty()) {
                licenseCache.getCachedFallback(packageName, packageInfo.versionCode, request)?.let {
                    return it
                }
                handleNoAccounts(packageName, pm)
                return null
            }

            val purchaseFreeApps = isLicensingPurchaseFreeAppsEnabled(this@LicensingService)
            if (purchaseFreeApps) {
                Log.d(TAG, "Auto-purchase enabled if $packageName is unlicensed")
            } else {
                Log.d(TAG, "Not auto-purchasing $packageName as it is disabled by the user")
            }

            val liveResponse = resolveLicenseAcrossAccounts(
                accounts = accounts.toList(),
                purchaseFreeApps = purchaseFreeApps,
                checkAccount = { account ->
                    httpClient.checkLicense(
                        account, accountManager, androidId, packageInfo, packageName, request
                    )
                },
                acquireFreeApp = { account ->
                    Log.d(TAG, "Attempting to acquire license for free app $packageName on ${account.name}")
                    httpClient.acquireFreeAppLicense(
                        this@LicensingService,
                        account,
                        packageName
                    )
                },
            )

            if (liveResponse.result == LICENSED || liveResponse.result == LICENSED_OLD_KEY) {
                licenseCache.recordIfLicensed(packageName, packageInfo.versionCode, liveResponse)
                return liveResponse
            }

            if (liveResponse.result == ERROR_CONTACTING_SERVER) {
                licenseCache.getCachedFallback(packageName, packageInfo.versionCode, request)?.let {
                    return it
                }
            }

            return liveResponse
        }

        private fun handleNoAccounts(packageName: String, packageManager: PackageManager) {
            try {
                Log.e(TAG, "not checking license, as user is not signed in")

                packageManager.getPackageInfo(packageName, 0)!!.let {
                    sendLicenseServiceNotification(
                        packageName,
                        packageManager.getApplicationLabel(it.applicationInfo!!),
                        it.applicationInfo!!.uid
                    )
                }

            } catch (e: PackageManager.NameNotFoundException) {
                Log.e(TAG, "ignored license request, but package name $packageName was not known!")
            } catch (e: NullPointerException) {
                Log.e(TAG, "ignored license request, but couldn't get package info for $packageName")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureInitialized(this)
        accountManager = AccountManager.get(this)
        httpClient = HttpClient()
        licenseCache = LicenseResponseCache(this)
        refreshAndroidId()
    }

    override fun onBind(intent: Intent): IBinder {
        ensureInitialized(this)

        if (intent.action == ACTION_BACKGROUND_LICENSING_SERVICE) {
            return backgroundLicenseService
        }

        if (androidId == null) {
            refreshAndroidId()
        }

        return mLicenseService
    }

    private fun refreshAndroidId() {
        runCatching {
            contentResolver.query(
                CHECKIN_SETTINGS_PROVIDER,
                arrayOf("androidId"),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToNext()) {
                    androidId = java.lang.Long.toHexString(cursor.getLong(0))
                }
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "FakeLicenseService"
        private const val KEY_V2_RESULT_JWT = "LICENSE_DATA"
        private const val ACTION_BACKGROUND_LICENSING_SERVICE =
            "com.android.vending.licensing.IBackgroundLicensingService"
        private const val TRANSACTION_REPORT_SUCCESSFUL_LICENSE_CHECK = 3

        private val CHECKIN_SETTINGS_PROVIDER: Uri =
            Uri.parse("content://com.google.android.gms.microg.settings/check-in")
    }
}
