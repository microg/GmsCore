/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.finsky.securedatatransfer

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import android.security.keystore.WrappedKeyEntry
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import java.security.Key
import java.security.KeyPairGenerator
import java.security.KeyStore
import javax.crypto.spec.SecretKeySpec

private const val TAG = "AntiTamperKeyCache"
private const val BASE64_NO_WRAP = Base64.NO_WRAP

internal interface ProtectionKeyStore {
    fun wrappingKeySpki(): ByteArray?
    fun importWrapped(alias: String, secureKeyWrapper: ByteArray)
    fun importUnwrapped(alias: String, rawKey: ByteArray)
    fun key(alias: String): Key?
    fun delete(alias: String)
}

internal class AndroidProtectionKeyStore(private val context: Context) : ProtectionKeyStore {
    private val keyStore: KeyStore by lazy { KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) } }

    @Synchronized
    override fun wrappingKeySpki(): ByteArray? {
        if (Build.VERSION.SDK_INT < 28) return null
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_HARDWARE_KEYSTORE, 40)) return null
        if (!keyStore.containsAlias(WRAPPING_KEY_ALIAS)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, ANDROID_KEY_STORE).apply {
                initialize(
                    KeyGenParameterSpec.Builder(WRAPPING_KEY_ALIAS, KeyProperties.PURPOSE_WRAP_KEY)
                        .setKeySize(2048)
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                        .setBlockModes(KeyProperties.BLOCK_MODE_ECB)
                        .build()
                )
            }.generateKeyPair()
        }
        return keyStore.getCertificate(WRAPPING_KEY_ALIAS)?.publicKey?.encoded
    }

    override fun importWrapped(alias: String, secureKeyWrapper: ByteArray) {
        if (Build.VERSION.SDK_INT < 28) throw UnsupportedOperationException("WrappedKeyEntry requires API 28")
        val wrappingSpec = KeyGenParameterSpec.Builder(WRAPPING_KEY_ALIAS, KeyProperties.PURPOSE_WRAP_KEY)
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build()
        keyStore.setEntry(alias, WrappedKeyEntry(secureKeyWrapper, WRAPPING_KEY_ALIAS, "RSA/ECB/OAEPPadding", wrappingSpec), null)
    }

    override fun importUnwrapped(alias: String, rawKey: ByteArray) {
        if (Build.VERSION.SDK_INT < 23) throw UnsupportedOperationException("KeyProtection requires API 23")
        keyStore.setEntry(
            alias,
            KeyStore.SecretKeyEntry(SecretKeySpec(rawKey, KeyProperties.KEY_ALGORITHM_AES)),
            KeyProtection.Builder(KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build(),
        )
    }

    override fun key(alias: String): Key? = keyStore.getKey(alias, null)

    override fun delete(alias: String) {
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }

    companion object {
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val WRAPPING_KEY_ALIAS = "secure_data_transfer_wrapping_key"
    }
}

internal data class AntiTamperKey(val bytes: ByteArray, val wrapped: Boolean)

internal class AntiTamperKeyCache(private val prefs: SharedPreferences, private val keyStore: ProtectionKeyStore) {

    fun load(packageName: String, versionCode: Int): AntiTamperKey? {
        val stored = prefs.getString(entryKey(packageName, versionCode), null) ?: return null
        return try {
            val mode = stored.substringBefore(':', "")
            val payload = decodeStandardBase64(stored.substringAfter(':'))
            val protectionKey = keyStore.key(alias(packageName, versionCode)) ?: error("Protection key missing")
            AntiTamperKey(
                bytes = SecureDataTransferClient.decryptKeyPayload(payload, protectionKey),
                wrapped = mode == MODE_WRAPPED,
            )
        } catch (e: Exception) {
            Log.w(TAG, "Dropping cached anti-tamper key for $packageName:$versionCode (${e.javaClass.simpleName})")
            evict(packageName, versionCode)
            null
        }
    }

    fun store(packageName: String, versionCode: Int, keyData: AntiTamperEncryptionKeyData): AntiTamperKey {
        require(keyData.status == SecureDataTransferClient.STATUS_SUCCESS) { "Not a key: status ${keyData.status}" }
        val payload = keyData.encrypted_key_payload?.toByteArray() ?: error("No encrypted key payload")
        val alias = alias(packageName, versionCode)
        val wrapped = keyData.wrapped_protection_key
        val unwrapped = keyData.unwrapped_protection_key
        val mode: String
        val key = when {
            wrapped != null -> {
                mode = MODE_WRAPPED
                try {
                    keyStore.importWrapped(alias, wrapped.toByteArray())
                    SecureDataTransferClient.decryptKeyPayload(payload, keyStore.key(alias) ?: error("Wrapped key not imported"))
                } catch (e: Exception) {
                    runCatching { keyStore.delete(alias) }
                    throw e
                }
            }
            unwrapped != null -> {
                mode = MODE_UNWRAPPED
                val rawProtectionKey = unwrapped.toByteArray()
                try {
                    keyStore.importUnwrapped(alias, rawProtectionKey)
                    SecureDataTransferClient.decryptKeyPayload(payload, keyStore.key(alias) ?: error("Key not imported"))
                } catch (e: Exception) {
                    Log.w(TAG, "Could not keep protection key for $packageName:$versionCode (${e.javaClass.simpleName})")
                    runCatching { keyStore.delete(alias) }
                    return AntiTamperKey(
                        bytes = SecureDataTransferClient.decryptKeyPayload(payload, SecretKeySpec(rawProtectionKey, "AES")),
                        wrapped = false,
                    )
                }
            }
            else -> error("No protection key")
        }
        val stale = prefs.all.keys.filter { it.startsWith("$packageName:") && it != entryKey(packageName, versionCode) }
        prefs.edit {
            stale.forEach { remove(it) }
            putString(entryKey(packageName, versionCode), "$mode:${encodeStandardBase64(payload)}")
        }
        for (entry in stale) {
            entry.substringAfter(':').toIntOrNull()?.let { runCatching { keyStore.delete(alias(packageName, it)) } }
        }
        return AntiTamperKey(bytes = key, wrapped = mode == MODE_WRAPPED)
    }

    fun evict(packageName: String, versionCode: Int) {
        prefs.edit { remove(entryKey(packageName, versionCode)) }
        runCatching { keyStore.delete(alias(packageName, versionCode)) }
    }

    companion object {
        const val PREFERENCES = "anti_tamper_keys"
        private const val MODE_WRAPPED = "wrapped"
        private const val MODE_UNWRAPPED = "unwrapped"

        fun alias(packageName: String, versionCode: Int) = "anti_tamper_protection_key_${packageName}_$versionCode"
        private fun entryKey(packageName: String, versionCode: Int) = "$packageName:$versionCode"

        internal fun encodeStandardBase64(bytes: ByteArray): String =
            runCatching { Base64.encodeToString(bytes, BASE64_NO_WRAP) }
                .getOrNull()
                ?: java.util.Base64.getEncoder().encodeToString(bytes)

        internal fun decodeStandardBase64(encoded: String): ByteArray =
            runCatching { Base64.decode(encoded, BASE64_NO_WRAP) }
                .getOrNull()
                ?: java.util.Base64.getDecoder().decode(encoded)
    }
}
