/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.finsky.securedatatransfer

import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.google.crypto.tink.config.TinkConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.microg.gms.common.PackageUtils
import org.microg.gms.profile.ProfileManager
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "AntiTamperKeyTransfer"

/**
 * Play Store anti-tamper key transfer service (`com.android.vending.securedatatransfer.IAntiTamperKeyTransferService`).
 * Apps protected by PairIP VM encryption bind to this service from `KeyImportActivity` on first launch after install or update.
 */
class AntiTamperKeyTransferService : LifecycleService() {
    private val protocol by lazy {
        val repository = sharedRepository(applicationContext)
        AntiTamperKeyTransferProtocol(
            deliveryScope = lifecycleScope,
            fetchScope = processFetchScope,
            checkCallingPackage = { PackageUtils.getAndCheckCallingPackage(this, it) },
            rawKey = repository::rawKey,
        )
    }

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        ProfileManager.ensureInitialized(this)
        TinkConfig.register()
        return protocol
    }

    companion object {
        private val processFetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile
        private var repositoryInstance: AntiTamperKeyRepository? = null

        private fun sharedRepository(appContext: Context): AntiTamperKeyRepository =
            repositoryInstance ?: synchronized(this) {
                repositoryInstance ?: run {
                    val keyStore = AndroidProtectionKeyStore(appContext)
                    val cache = AntiTamperKeyCache(
                        appContext.getSharedPreferences(AntiTamperKeyCache.PREFERENCES, MODE_PRIVATE),
                        keyStore,
                    )
                    AntiTamperKeyRepository(cache, keyStore) { packageName, versionCode, wrappingKey ->
                        SecureDataTransferClient.getAntiTamperKeyData(appContext, packageName, versionCode, wrappingKey)
                    }.also { repositoryInstance = it }
                }
            }
    }
}

internal class AntiTamperKeyTransferProtocol(
    private val deliveryScope: CoroutineScope,
    private val fetchScope: CoroutineScope = deliveryScope,
    private val checkCallingPackage: (String?) -> String?,
    private val rawKey: suspend (packageName: String, versionCode: Int) -> AntiTamperKey?,
    private val timeoutMs: Long = RESULT_TIMEOUT_MS,
) : Binder() {
    init {
        attachInterface(null, DESCRIPTOR)
    }

    private class KeyRequest(val packageName: String, val versionCode: Int, val wrappingKey: ByteArray?)

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code == INTERFACE_TRANSACTION) {
            reply?.writeString(DESCRIPTOR)
            return true
        }
        if (code != GET_WRAPPED_KEY && code != GET_UNWRAPPED_KEY) return super.onTransact(code, data, reply, flags)
        val claimedPackage: String?
        val versionCode: Int
        val wrappingKey: ByteArray?
        val listener: IBinder
        try {
            data.enforceInterface(DESCRIPTOR)
            claimedPackage = data.readString()
            versionCode = data.readInt()
            wrappingKey = if (code == GET_WRAPPED_KEY) data.createByteArray() else null
            listener = data.readStrongBinder() ?: return false
        } catch (e: Exception) {
            Log.w(TAG, "Malformed anti-tamper key request (${e.javaClass.simpleName})")
            return false
        }
        val packageName = try {
            claimedPackage?.let(checkCallingPackage)
        } catch (e: Exception) {
            null
        }
        if (packageName == null || packageName != claimedPackage) {
            Log.w(TAG, "Refusing anti-tamper key for $claimedPackage to uid ${Binder.getCallingUid()}")
            deliver(listener, Bundle())
            return true
        }
        dispatch(KeyRequest(packageName, versionCode, wrappingKey), listener)
        return true
    }

    private fun dispatch(request: KeyRequest, listener: IBinder) {
        val delivered = AtomicBoolean(false)
        fun deliverOnce(result: Bundle) {
            if (delivered.compareAndSet(false, true)) deliver(listener, result)
        }
        val work = fetchScope.async(Dispatchers.IO) { answer(request) }
        deliveryScope.launch(Dispatchers.IO) {
            val result = withTimeoutOrNull(timeoutMs) { work.await() }
            if (result == null) Log.w(TAG, "Anti-tamper key for ${request.packageName}:${request.versionCode} timed out")
            deliverOnce(result ?: Bundle())
        }.invokeOnCompletion {
            deliverOnce(Bundle())
        }
    }

    private suspend fun answer(request: KeyRequest): Bundle = try {
        val key = rawKey(request.packageName, request.versionCode)
        when {
            key == null -> Bundle()
            key.wrapped && request.wrappingKey != null && request.wrappingKey.isNotEmpty() -> try {
                Bundle().apply { putByteArray(KEY_WRAPPED_KEY, SecureKeyWrapperEncoder.wrap(key.bytes, request.wrappingKey)) }
            } catch (e: Exception) {
                Log.w(TAG, "Could not wrap key for ${request.packageName} (${e.javaClass.simpleName}); delivering unwrapped")
                Bundle().apply { putByteArray(KEY_UNWRAPPED_KEY, key.bytes) }
            }
            else -> Bundle().apply { putByteArray(KEY_UNWRAPPED_KEY, key.bytes) }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "No anti-tamper key for ${request.packageName}:${request.versionCode}", e)
        Bundle()
    }

    private fun deliver(listener: IBinder, result: Bundle) {
        val data = Parcel.obtain()
        try {
            data.writeInterfaceToken(LISTENER_DESCRIPTOR)
            data.writeInt(1)
            result.writeToParcel(data, 0)
            listener.transact(ON_COMPLETED, data, null, IBinder.FLAG_ONEWAY)
            Log.i(TAG, "Anti-tamper key result: ${result.keySet().firstOrNull() ?: "empty"}")
        } catch (e: Exception) {
            Log.w(TAG, "Anti-tamper key listener unreachable (${e.javaClass.simpleName})")
        } finally {
            data.recycle()
        }
    }

    companion object {
        const val DESCRIPTOR = "com.android.vending.securedatatransfer.IAntiTamperKeyTransferService"
        const val LISTENER_DESCRIPTOR = "com.android.vending.securedatatransfer.IAntiTamperKeyTransferResultListener"
        const val GET_WRAPPED_KEY = IBinder.FIRST_CALL_TRANSACTION
        const val GET_UNWRAPPED_KEY = IBinder.FIRST_CALL_TRANSACTION + 1
        const val ON_COMPLETED = IBinder.FIRST_CALL_TRANSACTION
        const val KEY_WRAPPED_KEY = "WRAPPED_KEY"
        const val KEY_UNWRAPPED_KEY = "UNWRAPPED_KEY"
        const val RESULT_TIMEOUT_MS = 45_000L
    }
}
