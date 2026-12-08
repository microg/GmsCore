/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.util.Log
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import org.microg.gms.constellation.core.proto.ProtoTimestamp
import org.microg.gms.constellation.core.proto.VerificationToken
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

private const val TAG = "ConstellationStorage"

data class CachedVerifiedNumber(
    val phoneNumber: String,
    val verificationTimeMillis: Long,
    val simSlot: Int,
    val methodValue: Int,
    val verificationToken: String? = null
)

class ConstellationStorage(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun getOrCreateKeyPair(): KeyPair {
        val pubEncoded = prefs.getString(KEY_PUBLIC, null)
        val privEncoded = prefs.getString(KEY_PRIVATE, null)
        if (!pubEncoded.isNullOrEmpty() && !privEncoded.isNullOrEmpty()) {
            try {
                val factory = KeyFactory.getInstance("EC")
                val pub = factory.generatePublic(X509EncodedKeySpec(Base64.decode(pubEncoded, Base64.NO_WRAP)))
                val priv = factory.generatePrivate(PKCS8EncodedKeySpec(Base64.decode(privEncoded, Base64.NO_WRAP)))
                return KeyPair(pub, priv)
            } catch (e: Exception) {
                Log.w(TAG, "Stored EC keypair could not be decoded; regenerating", e)
            }
        }
        return rotateKeyPair()
    }

    @Synchronized
    fun rotateKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val pair = generator.generateKeyPair()
        val pubB64 = Base64.encodeToString(pair.public.encoded, Base64.NO_WRAP)
        val privB64 = Base64.encodeToString(pair.private.encoded, Base64.NO_WRAP)
        // Always reset acknowledgement when generating or rotating the client keypair.
        prefs.edit()
            .putString(KEY_PUBLIC, pubB64)
            .putString(KEY_PRIVATE, privB64)
            .putBoolean(KEY_PUBLIC_ACKNOWLEDGED, false)
            .apply()
        return pair
    }

    @Synchronized
    fun isPublicKeyAcknowledged(): Boolean = prefs.getBoolean(KEY_PUBLIC_ACKNOWLEDGED, false)

    @Synchronized
    fun setPublicKeyAcknowledged(acknowledged: Boolean) {
        prefs.edit().putBoolean(KEY_PUBLIC_ACKNOWLEDGED, acknowledged).apply()
    }

    @Synchronized
    fun getDroidGuardToken(nowMillis: Long = System.currentTimeMillis()): String? {
        val token = prefs.getString(KEY_DG_TOKEN, null) ?: return null
        val expiryMillis = prefs.getLong(KEY_DG_TOKEN_EXPIRY, 0L)
        if (expiryMillis > 0L && nowMillis >= expiryMillis) {
            return null
        }
        return token
    }

    @Synchronized
    fun saveDroidGuardToken(token: String?, ttlMillis: Long) {
        if (token.isNullOrEmpty()) return
        prefs.edit()
            .putString(KEY_DG_TOKEN, token)
            .putLong(KEY_DG_TOKEN_EXPIRY, ttlMillis)
            .apply()
    }

    @Synchronized
    fun getVerificationTokens(nowMillis: Long = System.currentTimeMillis()): List<VerificationToken> {
        val raw = prefs.getString(KEY_VERIFICATION_TOKENS, null) ?: return emptyList()
        val result = mutableListOf<VerificationToken>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val tokenB64 = item.optString("token", "")
                val expSeconds = item.optLong("exp_s", 0L)
                val expNanos = item.optInt("exp_n", 0)
                if (tokenB64.isEmpty()) continue
                if (expSeconds > 0L && expSeconds * 1000L <= nowMillis) continue
                val bytes = Base64.decode(tokenB64, Base64.NO_WRAP)
                result.add(
                    VerificationToken(
                        token = bytes.toByteString(),
                        expiration_time = if (expSeconds > 0L) ProtoTimestamp(expSeconds, expNanos) else null
                    )
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read stored verification tokens", e)
        }
        return result
    }

    @Synchronized
    fun saveVerificationTokens(tokens: List<VerificationToken>, nowMillis: Long = System.currentTimeMillis()) {
        if (tokens.isEmpty()) return
        val existing = getVerificationTokens(nowMillis).toMutableList()
        val mergedByToken = LinkedHashMap<String, VerificationToken>()
        for (tok in existing + tokens) {
            if (tok.token.size == 0) continue
            val exp = tok.expiration_time?.seconds ?: 0L
            if (exp > 0L && exp * 1000L <= nowMillis) continue
            mergedByToken[tok.token.base64()] = tok
        }
        val array = JSONArray()
        for (tok in mergedByToken.values) {
            array.put(
                JSONObject().apply {
                    put("token", Base64.encodeToString(tok.token.toByteArray(), Base64.NO_WRAP))
                    put("exp_s", tok.expiration_time?.seconds ?: 0L)
                    put("exp_n", tok.expiration_time?.nanos ?: 0)
                }
            )
        }
        prefs.edit().putString(KEY_VERIFICATION_TOKENS, array.toString()).apply()
    }

    @Synchronized
    fun saveVerifiedNumbers(records: List<CachedVerifiedNumber>) {
        val array = JSONArray()
        for (record in records) {
            array.put(
                JSONObject().apply {
                    put("number", record.phoneNumber)
                    put("time", record.verificationTimeMillis)
                    put("slot", record.simSlot)
                    put("method", record.methodValue)
                    if (record.verificationToken != null) {
                        put("token", record.verificationToken)
                    }
                }
            )
        }
        prefs.edit().putString(KEY_VERIFIED_NUMBERS, array.toString()).apply()
    }

    @Synchronized
    fun getVerifiedNumbers(): List<CachedVerifiedNumber> {
        val raw = prefs.getString(KEY_VERIFIED_NUMBERS, null) ?: return emptyList()
        val list = mutableListOf<CachedVerifiedNumber>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val number = obj.optString("number", "")
                if (number.isEmpty()) continue
                list.add(
                    CachedVerifiedNumber(
                        phoneNumber = number,
                        verificationTimeMillis = obj.optLong("time", 0L),
                        simSlot = obj.optInt("slot", -1),
                        methodValue = obj.optInt("method", 0),
                        verificationToken = if (obj.has("token")) obj.optString("token", null) else null
                    )
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse cached verified phone numbers", e)
        }
        return list
    }

    @Synchronized
    fun saveNextSyncTimeMillis(millis: Long) {
        if (millis > 0L) {
            prefs.edit().putLong(KEY_NEXT_SYNC_TIME, millis).apply()
        }
    }

    @Synchronized
    fun getNextSyncTimeMillis(): Long = prefs.getLong(KEY_NEXT_SYNC_TIME, 0L)

    @Synchronized
    fun clearVerificationCache() {
        prefs.edit()
            .remove(KEY_VERIFIED_NUMBERS)
            .remove(KEY_VERIFICATION_TOKENS)
            .remove(KEY_NEXT_SYNC_TIME)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "constellation_storage"
        private const val KEY_PUBLIC = "ec_public_key"
        private const val KEY_PRIVATE = "ec_private_key"
        private const val KEY_PUBLIC_ACKNOWLEDGED = "ec_public_key_acked"
        private const val KEY_DG_TOKEN = "dg_token"
        private const val KEY_DG_TOKEN_EXPIRY = "dg_token_expiry"
        private const val KEY_VERIFICATION_TOKENS = "verification_tokens"
        private const val KEY_VERIFIED_NUMBERS = "verified_numbers"
        private const val KEY_NEXT_SYNC_TIME = "next_sync_time"
    }
}
