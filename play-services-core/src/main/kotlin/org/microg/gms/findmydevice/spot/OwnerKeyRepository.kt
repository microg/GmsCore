/**
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.findmydevice.spot

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.microg.gms.auth.folsom.buildKeyRetrievalStatus
import org.microg.gms.auth.folsom.requestOauthToken
import org.microg.gms.auth.folsom.utils.LocalKeyManager
import org.microg.gms.findmydevice.spot.api.GetEidInfoForE2eeDevicesRequest
import org.microg.gms.findmydevice.spot.api.SpotServiceClient
import org.microg.gms.gcm.createGrpcClient
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val TAG = "SpotOwnerKey"

const val SPOT_BASE_URL = "https://spot-pa.googleapis.com/"
const val SPOT_OAUTH_SCOPE = "oauth2:https://www.googleapis.com/auth/spot"

/** Folsom security domain that protects the Find Hub owner key. */
const val FINDER_SECURITY_DOMAIN = "finder_hw"
private val FINDER_DOMAIN_IDS = listOf(FINDER_SECURITY_DOMAIN, "users/me/securitydomains/$FINDER_SECURITY_DOMAIN")

private const val LATEST_OWNER_KEY_VERSION = -1
private const val KEY_RETRIEVAL_START = 1
private const val GCM_IV_LENGTH = 12
private const val GCM_TAG_BITS = 128

sealed class OwnerKeyResult {
    class Success(val keyVersion: Int, val key: ByteArray) : OwnerKeyResult()

    /** The user has to unlock the security domain first, [status] carries the PendingIntent. */
    class NeedsUserAction(val status: Status) : OwnerKeyResult()

    class Failure(val reason: String) : OwnerKeyResult()
}

/**
 * Provides the Find Hub owner key of an account.
 *
 * The server stores the owner key encrypted with the shared key of the "finder_hw" security domain.
 * The shared key is obtained through the existing Folsom key retrieval, including its unlock UI.
 * The decrypted owner key is only kept in memory.
 */
class OwnerKeyRepository private constructor(private val context: Context) {
    private val cache = ConcurrentHashMap<String, OwnerKeyResult.Success>()

    /** True if an owner key was already decrypted in this process. Never touches the network. */
    fun hasCachedOwnerKey(): Boolean = cache.isNotEmpty()

    fun invalidate(accountName: String) {
        cache.remove(accountName)
    }

    suspend fun getOwnerKey(accountName: String): OwnerKeyResult {
        cache[accountName]?.let { return it }
        val sessionId = UUID.randomUUID().toString()

        // The unlock page may store the keys under the plain or the full domain name, accept both.
        val localKeyManager = LocalKeyManager.getInstance(context)
        val sharedKeys = (FINDER_DOMAIN_IDS.firstNotNullOfOrNull { id -> localKeyManager.getKeysForDomain(accountName, id).takeIf { it.isNotEmpty() } }
            ?: localKeyManager.getLocalKeysOrSync(context, accountName, FINDER_SECURITY_DOMAIN, sessionId))
            .mapNotNull { it.keyMaterial?.toByteArray()?.takeIf { material -> material.isNotEmpty() } }
        Log.d(TAG, "Shared keys available for $FINDER_SECURITY_DOMAIN: ${sharedKeys.size}")
        if (sharedKeys.isEmpty()) {
            return OwnerKeyResult.NeedsUserAction(
                context.buildKeyRetrievalStatus(accountName, FINDER_SECURITY_DOMAIN, KEY_RETRIEVAL_START, sessionId, false) {
                    Status(CommonStatusCodes.SIGN_IN_REQUIRED, "Find Hub encryption keys are locked", it)
                }
            )
        }

        val fetched = try {
            fetchEncryptedOwnerKey(accountName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Fetching the encrypted owner key failed: ${e.javaClass.simpleName}: ${e.message}")
            return OwnerKeyResult.Failure("Request failed: ${e.javaClass.simpleName}")
        }
        val (encryptedKey, version) = fetched ?: return OwnerKeyResult.Failure("No owner key on server")
        Log.d(TAG, "Encrypted owner key: ${encryptedKey.size} bytes, version=$version")
        for (sharedKey in sharedKeys) {
            val key = OwnerKeyCrypto.decrypt(encryptedKey, sharedKey) ?: continue
            Log.d(TAG, "Owner key decrypted: ${key.size} bytes")
            return OwnerKeyResult.Success(version, key).also { cache[accountName] = it }
        }
        return OwnerKeyResult.Failure("Owner key could not be decrypted with any of ${sharedKeys.size} shared keys")
    }

    private suspend fun fetchEncryptedOwnerKey(accountName: String): Pair<ByteArray, Int>? = withContext(Dispatchers.IO) {
        val token = context.requestOauthToken(accountName, SPOT_OAUTH_SCOPE)
        val response = createGrpcClient<SpotServiceClient>(SPOT_BASE_URL, token)
            .GetEidInfoForE2eeDevices()
            .executeBlocking(
                GetEidInfoForE2eeDevicesRequest(
                    ownerKeyVersion = LATEST_OWNER_KEY_VERSION,
                    hasOwnerKeyVersion = true
                )
            )
        val metadata = response.encryptedOwnerKeyAndMetadata
        val encryptedKey = metadata?.encryptedOwnerKey?.toByteArray()
        if (encryptedKey == null || encryptedKey.isEmpty()) null
        else encryptedKey to (metadata?.ownerKeyVersion ?: 0)
    }

    companion object {
        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: OwnerKeyRepository? = null

        fun getInstance(context: Context): OwnerKeyRepository = instance ?: synchronized(this) {
            instance ?: OwnerKeyRepository(context.applicationContext).also { instance = it }
        }
    }
}

object OwnerKeyCrypto {
    /** Decrypts AES-GCM data laid out as IV (12 bytes) || ciphertext || tag (16 bytes). Returns null if it does not authenticate. */
    fun decrypt(data: ByteArray, key: ByteArray): ByteArray? {
        if (key.size !in intArrayOf(16, 24, 32)) return null
        if (data.size <= GCM_IV_LENGTH + GCM_TAG_BITS / 8) return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, data, 0, GCM_IV_LENGTH))
            cipher.doFinal(data, GCM_IV_LENGTH, data.size - GCM_IV_LENGTH)
        }.getOrNull()
    }
}
