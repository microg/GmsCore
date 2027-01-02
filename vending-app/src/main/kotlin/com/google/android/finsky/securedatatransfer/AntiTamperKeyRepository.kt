/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.finsky.securedatatransfer

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "AntiTamperKeys"

internal class AntiTamperKeyRepository(
    private val cache: AntiTamperKeyCache,
    private val keyStore: ProtectionKeyStore,
    private val fetch: suspend (packageName: String, versionCode: Int, wrappingKey: ByteArray?) -> AntiTamperEncryptionKeyData,
) {
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<AntiTamperKey?>>()

    suspend fun rawKey(packageName: String, versionCode: Int): AntiTamperKey? {
        val key = "$packageName:$versionCode"
        while (true) {
            val existing = inFlight[key]
            if (existing != null) return existing.await()

            val owned = CompletableDeferred<AntiTamperKey?>()
            val winner = inFlight.putIfAbsent(key, owned)
            if (winner != null) return winner.await()

            return try {
                val result = resolveUncoordinated(packageName, versionCode)
                owned.complete(result)
                result
            } catch (t: Throwable) {
                owned.completeExceptionally(t)
                throw t
            } finally {
                inFlight.remove(key, owned)
            }
        }
    }

    private suspend fun resolveUncoordinated(packageName: String, versionCode: Int): AntiTamperKey? {
        cache.load(packageName, versionCode)?.let { return it }
        val wrappingKey = try {
            keyStore.wrappingKeySpki()
        } catch (e: Exception) {
            Log.w(TAG, "No wrapping key (${e.javaClass.simpleName}); requesting unwrapped protection key")
            null
        }
        if (wrappingKey != null) {
            val keyData = fetch(packageName, versionCode, wrappingKey)
            if (keyData.status != SecureDataTransferClient.STATUS_SUCCESS) return refused(packageName, versionCode, keyData)
            try {
                return cache.store(packageName, versionCode, keyData)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Wrapped protection key for $packageName:$versionCode unusable (${e.javaClass.simpleName}); retrying unwrapped")
            }
        }
        val keyData = fetch(packageName, versionCode, null)
        if (keyData.status != SecureDataTransferClient.STATUS_SUCCESS) return refused(packageName, versionCode, keyData)
        return cache.store(packageName, versionCode, keyData)
    }

    private fun refused(packageName: String, versionCode: Int, keyData: AntiTamperEncryptionKeyData): AntiTamperKey? {
        val reason = when (keyData.status) {
            SecureDataTransferClient.STATUS_NOT_TRUSTED -> "not trusted"
            SecureDataTransferClient.STATUS_ENCRYPTION_KEY_NOT_REQUIRED -> "no key required"
            SecureDataTransferClient.STATUS_NOT_LICENSED -> "not licensed"
            else -> "status ${keyData.status}"
        }
        Log.w(TAG, "Google returned no anti-tamper key for $packageName:$versionCode: $reason")
        return null
    }
}
