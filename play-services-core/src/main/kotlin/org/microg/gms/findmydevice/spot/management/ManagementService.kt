/**
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.findmydevice.spot.management

import android.content.Context
import android.os.Parcel
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.internal.ConnectionInfo
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import com.google.android.gms.findmydevice.spot.CachedSpotDevice
import com.google.android.gms.findmydevice.spot.ChangeFindMyDeviceSettingsRequest
import com.google.android.gms.findmydevice.spot.GetCachedDevicesRequest
import com.google.android.gms.findmydevice.spot.GetCachedDevicesResponse
import com.google.android.gms.findmydevice.spot.GetFindMyDeviceSettingsRequest
import com.google.android.gms.findmydevice.spot.GetFindMyDeviceSettingsResponse
import com.google.android.gms.findmydevice.spot.GetKeychainLockScreenKnowledgeFactorSupportRequest
import com.google.android.gms.findmydevice.spot.GetOwnerKeyRequest
import com.google.android.gms.findmydevice.spot.GetOwnerKeyResponse
import com.google.android.gms.findmydevice.spot.ImportGivenOwnerKeyRequest
import com.google.android.gms.findmydevice.spot.ImportRequiredOwnerKeysRequest
import com.google.android.gms.findmydevice.spot.SetOwnerKeyRequest
import com.google.android.gms.findmydevice.spot.SyncOwnerKeyRequest
import com.google.android.gms.findmydevice.spot.internal.ISpotManagementCallbacks
import com.google.android.gms.findmydevice.spot.internal.ISpotManagementService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.microg.gms.BaseService
import org.microg.gms.auth.AuthPrefs
import org.microg.gms.common.GmsService
import org.microg.gms.common.PackageUtils
import org.microg.gms.findmydevice.FEATURES
import org.microg.gms.findmydevice.spot.OwnerKeyRepository
import org.microg.gms.findmydevice.spot.OwnerKeyResult
import org.microg.gms.utils.warnOnTransactionIssues

private const val TAG = "ManagementService"

class ManagementService : BaseService(TAG, GmsService.FIND_MY_DEVICE_SPOT) {
    override fun handleServiceRequest(callback: IGmsCallbacks, request: GetServiceRequest, service: GmsService) {
        val packageName = PackageUtils.getAndCheckCallingPackage(this, request.packageName)
            ?: throw IllegalArgumentException("Missing package name")
        val spotManagementServiceImpl = SpotManagementServiceImpl(packageName, this, lifecycle)
        callback.onPostInitCompleteWithConnectionInfo(0, spotManagementServiceImpl.asBinder(), ConnectionInfo().apply {
            features = FEATURES
        })
    }
}

class SpotManagementServiceImpl(val packageName: String, val context: Context, override val lifecycle: Lifecycle) : ISpotManagementService.Stub(), LifecycleOwner {

    override fun getOwnerKey(callbacks: ISpotManagementCallbacks?, request: GetOwnerKeyRequest?) {
        Log.d(TAG, "getOwnerKey: $request")
        if (callbacks == null) return
        val accountName = request?.account?.name
        if (accountName.isNullOrEmpty()) {
            callbacks.onGetOwnerKey(Status(CommonStatusCodes.DEVELOPER_ERROR), GetOwnerKeyResponse())
            return
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val result = try {
                OwnerKeyRepository.getInstance(context).getOwnerKey(accountName)
            } catch (e: Exception) {
                Log.w(TAG, "getOwnerKey failed", e)
                OwnerKeyResult.Failure(e.javaClass.simpleName)
            }
            runCatching {
                when (result) {
                    // keyType carries the owner key version, the meaning of this field is not confirmed yet.
                    is OwnerKeyResult.Success -> callbacks.onGetOwnerKey(Status.SUCCESS, GetOwnerKeyResponse(result.keyVersion, result.key))
                    is OwnerKeyResult.NeedsUserAction -> callbacks.onGetOwnerKey(result.status, GetOwnerKeyResponse())
                    is OwnerKeyResult.Failure -> {
                        Log.w(TAG, "getOwnerKey: ${result.reason}")
                        callbacks.onGetOwnerKey(Status(CommonStatusCodes.INTERNAL_ERROR, result.reason), GetOwnerKeyResponse())
                    }
                }
            }.onFailure { Log.w(TAG, "getOwnerKey: callback failed", it) }
        }
    }

    override fun setOwnerKey(callbacks: ISpotManagementCallbacks?, request: SetOwnerKeyRequest?) {
        Log.d(TAG, "Unimplement setOwnerKey: $request")
    }

    override fun importRequiredOwnerKeys(
        callbacks: ISpotManagementCallbacks?,
        request: ImportRequiredOwnerKeysRequest?
    ) {
        Log.d(TAG, "Unimplement importRequiredOwnerKeys: $request")
    }

    override fun syncOwnerKey(callbacks: ISpotManagementCallbacks?, request: SyncOwnerKeyRequest?) {
        Log.d(TAG, "Unimplement syncOwnerKey: $request")
    }

    override fun importGivenOwnerKey(
        callbacks: ISpotManagementCallbacks?,
        request: ImportGivenOwnerKeyRequest?
    ) {
        Log.d(TAG, "Unimplement importGivenOwnerKey: $request")
    }

    override fun getFindMyDeviceSettings(
        callbacks: ISpotManagementCallbacks?,
        request: GetFindMyDeviceSettingsRequest?
    ) {
        Log.d(TAG, "Unimplement getFindMyDeviceSettings: $request")
        callbacks?.onGetFindMyDeviceSettings(Status.SUCCESS, GetFindMyDeviceSettingsResponse().apply {
            isFmdEnable = AuthPrefs.allowedFindDevices(context)
            deviceStatus = 1
            // Only reflects a key already fetched by getOwnerKey, the request has no account to look up.
            hasOwnerKey = OwnerKeyRepository.getInstance(context).hasCachedOwnerKey()
        })
    }

    override fun changeFindMyDeviceSettings(
        callbacks: ISpotManagementCallbacks?,
        request: ChangeFindMyDeviceSettingsRequest?
    ) {
        Log.d(TAG, "Unimplement changeFindMyDeviceSettings: $request")
    }

    override fun getKeychainLockScreenKnowledgeFactorSupport(
        callbacks: ISpotManagementCallbacks?,
        request: GetKeychainLockScreenKnowledgeFactorSupportRequest?
    ) {
        Log.d(TAG, "Unimplement getKeychainLockScreenKnowledgeFactorSupport: $request")
    }

    override fun getCachedDevices(callbacks: ISpotManagementCallbacks?, request: GetCachedDevicesRequest?) {
        Log.d(TAG, "Unimplement getCachedDevices: $request")
        callbacks?.onGetCachedDevices(Status.SUCCESS, GetCachedDevicesResponse(emptyArray<CachedSpotDevice>()))
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        warnOnTransactionIssues(code, reply, flags, TAG) { super.onTransact(code, data, reply, flags) }
}