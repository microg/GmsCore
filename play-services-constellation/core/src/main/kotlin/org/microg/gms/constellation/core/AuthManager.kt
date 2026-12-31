/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import com.google.android.gms.iid.InstanceID
import com.squareup.wire.Instant
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

val Context.authManager: AuthManager get() = AuthManager.get(this)

class AuthManager private constructor(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val sharedPrefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS_NAME = "constellation_prefs"
        private const val KEY_PRIVATE = "private_key"
        private const val KEY_PUBLIC = "public_key"

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: AuthManager? = null

        fun get(context: Context): AuthManager = instance ?: synchronized(this) {
            instance ?: AuthManager(context).also { instance = it }
        }
    }

    /**
     * Signs `{iidToken}:{epochSeconds}:{nanos}` using the persistent P-256 ECDSA private key.
     */
    fun signIidTokenCompat(iidToken: String, nowMillis: Long = System.currentTimeMillis()): Pair<ByteArray, Long> {
        val epochSecond = nowMillis / 1000L
        val nano = (nowMillis % 1000L) * 1_000_000L
        val content = "$iidToken:$epochSecond:$nano"
        return sign(content) to nowMillis
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun signIidToken(iidToken: String, nowMillis: Long = System.currentTimeMillis()): Pair<ByteArray, Instant> {
        val (bytes, millis) = signIidTokenCompat(iidToken, nowMillis)
        return bytes to Instant.ofEpochMilli(millis)
    }

    fun getIidToken(projectNumber: String? = null): String {
        return try {
            val sender = projectNumber?.takeIf { it.isNotBlank() }
                ?: ConstellationPhenotypes.DEFAULT_PROJECT_NUMBER
            InstanceID.getInstance(appContext).getToken(sender, "GCM")
        } catch (_: Exception) {
            ""
        }
    }

    @Synchronized
    fun getOrCreateKeyPair(): KeyPair {
        val privateKeyStr = sharedPrefs.getString(KEY_PRIVATE, null)
        val publicKeyStr = sharedPrefs.getString(KEY_PUBLIC, null)

        if (!privateKeyStr.isNullOrEmpty() && !publicKeyStr.isNullOrEmpty()) {
            try {
                val privBytes = privateKeyStr.decodeBase64()?.toByteArray()
                val pubBytes = publicKeyStr.decodeBase64()?.toByteArray()
                if (privBytes != null && pubBytes != null) {
                    val keyFactory = KeyFactory.getInstance("EC")
                    val privateKey = keyFactory.generatePrivate(PKCS8EncodedKeySpec(privBytes))
                    val publicKey = keyFactory.generatePublic(X509EncodedKeySpec(pubBytes))
                    return KeyPair(publicKey, privateKey)
                }
            } catch (_: Exception) {
                // Regenerate corrupted key material
            }
        }

        val generator = KeyPairGenerator.getInstance("EC")
        try {
            generator.initialize(ECGenParameterSpec("secp256r1"))
        } catch (_: Exception) {
            generator.initialize(256)
        }
        val keyPair = generator.generateKeyPair()

        sharedPrefs.edit {
            putString(KEY_PRIVATE, keyPair.private.encoded.toByteString().base64())
            putString(KEY_PUBLIC, keyPair.public.encoded.toByteString().base64())
        }
        return keyPair
    }

    fun sign(content: String): ByteArray {
        return try {
            val keyPair = getOrCreateKeyPair()
            Signature.getInstance("SHA256withECDSA").run {
                initSign(keyPair.private)
                update(content.toByteArray(StandardCharsets.UTF_8))
                sign()
            }
        } catch (_: Exception) {
            ByteArray(0)
        }
    }

    fun getFid(): String = try {
        InstanceID.getInstance(appContext).id
    } catch (_: Exception) {
        ""
    }
}
