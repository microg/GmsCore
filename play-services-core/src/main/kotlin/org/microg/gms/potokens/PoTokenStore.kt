/*
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.potokens

import android.content.Context
import android.content.SharedPreferences
import com.google.android.gms.BuildConfig
import androidx.core.content.edit

private const val KEY_PO_TOKEN_WINDOW_STATE_VERSION = "po_token_window_state_version"
private const val KEY_LAST_INTERVAL_TRIGGER_TIME = "po_token_last_interval_trigger_time"
private const val PO_TOKEN_EXPIRATION_TIME = 7 * 24 * 60 * 60 * 1000L // 7 days

class PoTokenStore(private val context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("com.google.android.gms.potokens", Context.MODE_PRIVATE)

    @Volatile
    private var intervalFlag = false

    init {
        val storedVersion = sp.getInt(KEY_PO_TOKEN_WINDOW_STATE_VERSION, 0)
        if (storedVersion < BuildConfig.VERSION_CODE || sp.contains(KEY_PO_TOKEN_INTERVAL_FLAG)) {
            sp.edit {
                remove(KEY_PO_TOKEN_INTERVAL_FLAG)
                if (storedVersion < BuildConfig.VERSION_CODE) {
                    remove(KEY_PO_TOKEN_ACCESSED_TIME)
                    putInt(KEY_PO_TOKEN_WINDOW_STATE_VERSION, BuildConfig.VERSION_CODE)
                }
            }
        }
        // Restore intervalFlag from SharedPreferences if not migrating version
        if (storedVersion >= BuildConfig.VERSION_CODE && !sp.contains(KEY_PO_TOKEN_INTERVAL_FLAG)) {
            intervalFlag = sp.getBoolean(KEY_PO_TOKEN_INTERVAL_FLAG, false)
        }
    }

    fun getString(key: String, defValue: String?): String? {
        return sp.getString(key, defValue)
    }

    fun getInt(key: String, defValue: Int): Int {
        return sp.getInt(key, defValue)
    }

    fun saveUsedTokenInfo(info: IntegrityTokenInfo) {
        sp.edit().putString(KEY_USED_INTEGRITY_TOKEN_INFO, info.toJsonStr()).apply()
    }

    fun loadUsedIntegrityTokenInfo(): IntegrityTokenInfo? {
        var tokenDesc = getString(KEY_DESC, "")
        var tokenBackup = getString(KEY_BACKUP, "")
        var keySetStr = getString(KEY_SET_STR, "")
        return if (tokenDesc.isNullOrEmpty() || tokenBackup.isNullOrEmpty() || keySetStr.isNullOrEmpty()) {
            val json = sp.getString(KEY_USED_INTEGRITY_TOKEN_INFO, null) ?: return null
            parseToIntegrityTokenInfo(json)
        } else{
            IntegrityTokenInfo(keySetStr, tokenDesc, tokenBackup, System.currentTimeMillis())
        }
    }

    fun loadUsedIntegrityTokenInfoWithMigration(): IntegrityTokenInfo? {
        // Try encrypted store first (new path)
        val encrypted = loadUsedIntegrityTokenInfoEncrypted()
        if (encrypted != null) {
            return encrypted
        }
        // Fallback to plaintext (legacy migration)
        val legacy = loadUsedIntegrityTokenInfo()
        if (legacy != null) {
            // Migrate legacy plaintext to encrypted store
            saveUsedTokenInfoEncrypted(legacy)
        }
        return legacy
    }

    fun updateLastUpdateTime() {
        sp.edit().putLong(KEY_PO_TOKEN_ACCESSED_TIME, System.currentTimeMillis()).apply()
    }

    fun getLastUpdateTime(): Long {
        return sp.getLong(KEY_PO_TOKEN_ACCESSED_TIME, 0)
    }

    fun updateIntervalFlag(flag: Boolean) {
        intervalFlag = flag
        sp.edit().putBoolean(KEY_PO_TOKEN_INTERVAL_FLAG, flag).apply()
    }

    fun getIntervalFlag(): Boolean {
        return intervalFlag
    }

    fun saveLastIntervalTriggerTime(time: Long?) {
        sp.edit().putLong(KEY_LAST_INTERVAL_TRIGGER_TIME, time ?: -1).apply()
    }

    fun getLastIntervalTriggerTime(): Long? {
        val time = sp.getLong(KEY_LAST_INTERVAL_TRIGGER_TIME, -1L)
        return if (time == -1L) null else time
    }

    fun saveUsedTokenInfoEncrypted(info: IntegrityTokenInfo) {
        // Store only in encrypted storage; plaintext path is deprecated
        PoTokenCrypto.putEncryptedString(context, KEY_USED_INTEGRITY_TOKEN_INFO_ENCRYPTED, info.toJsonStr())
    }

    fun loadUsedIntegrityTokenInfoEncrypted(): IntegrityTokenInfo? {
        val encryptedJson = PoTokenCrypto.getEncryptedString(context, KEY_USED_INTEGRITY_TOKEN_INFO_ENCRYPTED)
        if (encryptedJson != null) {
            return parseToIntegrityTokenInfo(encryptedJson)
        }
        return null
    }

    fun clearExpiredTokens() {
        val updateTime = getLastUpdateTime()
        if (updateTime > 0 && System.currentTimeMillis() - updateTime > PO_TOKEN_EXPIRATION_TIME) {
            sp.edit().clear().apply()
            PoTokenCrypto.removeEncryptedKey(context, KEY_USED_INTEGRITY_TOKEN_INFO_ENCRYPTED)
            intervalFlag = false
        }
    }

    fun clearOldTokenInfo() {
        if (!sp.contains(KEY_DESC)) {
            return
        }
        val edit = sp.edit()
        edit.remove(KEY_DESC).apply()
        edit.remove(KEY_BACKUP).apply()
        edit.remove(KEY_SET_STR).apply()
    }
}
