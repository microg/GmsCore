/*
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.potokens

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import java.security.KeyStore

private const val MASTER_KEY_ALIAS = "master_key_potokens"

object PoTokenCrypto {

    @Volatile
    private lateinit var encryptedPreferences: android.content.SharedPreferences

    private fun getEncryptedPreferences(context: Context): android.content.SharedPreferences {
        if (!::encryptedPreferences.isInitialized) {
            synchronized(this) {
                if (!::encryptedPreferences.isInitialized) {
                    val masterKeyAlias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
                    encryptedPreferences = EncryptedSharedPreferences.create(
                        "microg_potokens_encrypted_prefs",
                        masterKeyAlias,
                        context,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                    )
                }
            }
        }
        return encryptedPreferences
    }

    fun putEncryptedString(context: Context, key: String, value: String?) {
        if (value == null) {
            removeEncryptedKey(context, key)
            return
        }
        getEncryptedPreferences(context).edit().putString(key, value).apply()
    }

    fun getEncryptedString(context: Context, key: String): String? {
        return getEncryptedPreferences(context).getString(key, null)
    }

    fun removeEncryptedKey(context: Context, key: String) {
        getEncryptedPreferences(context).edit().remove(key).apply()
    }

    private fun generateAesKey(context: Context) {
        val keyGenerator = KeyStore.getInstance("AndroidKeyStore")
        keyGenerator.load(null)
        if (!keyGenerator.containsAlias(MASTER_KEY_ALIAS)) {
            val spec = KeyGenParameterSpec.Builder(
                MASTER_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).apply {
                setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                setKeySize(256)
            }.build()
            val generator = javax.crypto.KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
            )
            generator.init(spec)
            generator.generateKey()
        }
    }
}