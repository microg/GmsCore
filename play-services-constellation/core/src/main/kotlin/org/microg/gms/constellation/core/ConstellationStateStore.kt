/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import com.squareup.wire.Instant
import okio.ByteString.Companion.decodeBase64
import org.microg.gms.constellation.core.proto.AsterismClient
import org.microg.gms.constellation.core.proto.AsterismConsent.DeviceConsentVersion
import org.microg.gms.constellation.core.proto.Consent
import org.microg.gms.constellation.core.proto.ConsentSource
import org.microg.gms.constellation.core.proto.ConsentVersion
import org.microg.gms.constellation.core.proto.DroidguardToken
import org.microg.gms.constellation.core.proto.GetConsentResponse
import org.microg.gms.constellation.core.proto.ProceedResponse
import org.microg.gms.constellation.core.proto.ServerTimestamp
import org.microg.gms.constellation.core.proto.SyncResponse
import org.microg.gms.constellation.core.proto.VerificationToken
import org.microg.gms.settings.SettingsContract
import org.microg.gms.settings.SettingsContract.Constellation

private const val STATE_PREFS_NAME = "constellation_prefs"
private const val TOKEN_PREFS_NAME = "com.google.android.gms.constellation"
private const val KEY_VERIFICATION_TOKENS = "verification_tokens_v1"
private const val KEY_DROIDGUARD_TOKEN = "droidguard_token"
private const val KEY_DROIDGUARD_TOKEN_TTL = "droidguard_token_ttl"
private const val KEY_NEXT_SYNC_TIMESTAMP_MS = "next_sync_timestamp_in_millis"
private const val KEY_PUBLIC_KEY_ACKED = "is_public_key_acked"
private const val KEY_PNVR_NOTICE_CONSENT = "pnvr_notice_consent"
private const val KEY_PNVR_NOTICE_SOURCE = "pnvr_notice_source"
private const val KEY_PNVR_NOTICE_VERSION = "pnvr_notice_version"
private const val KEY_PNVR_NOTICE_UPDATED_AT_MS = "pnvr_notice_updated_at_ms"
private const val KEY_CACHED_CONSENT_PREFIX = "asterism_consent_state_"
private const val KEY_CACHED_CONSENT_VERSION_PREFIX = "asterism_consent_version_"

data class PhoneNumberVerificationRecord(
    val packageName: String,
    val usedAtMillis: Long,
    val successful: Boolean
)

data class CachedAsterismConsent(
    val consent: Consent,
    val consentVersion: ConsentVersion
)

/**
 * Persistence store for Constellation verification tokens, DroidGuard cache, Asterism consent,
 * and cross-process microG settings. Settings and preference methods are API-19 safe so UI
 * fragments can invoke them without API-level restrictions.
 */
object ConstellationStateStore {

    @RequiresApi(Build.VERSION_CODES.O)
    fun loadVerificationTokens(context: Context, nowMillis: Long = System.currentTimeMillis()): List<VerificationToken> {
        val serialized = tokenPrefs(context).getString(KEY_VERIFICATION_TOKENS, null) ?: return emptyList()
        return serialized.split(",").mapNotNull { entry ->
            val parts = entry.split("|", limit = 2)
            if (parts.size != 2) return@mapNotNull null
            val tokenBytes = parts[0].decodeBase64() ?: return@mapNotNull null
            val expirationMillis = parts[1].toLongOrNull() ?: return@mapNotNull null
            if (expirationMillis <= nowMillis) return@mapNotNull null
            VerificationToken(
                token = tokenBytes,
                expiration_time = Instant.ofEpochMilli(expirationMillis)
            )
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun storeSyncResponse(context: Context, response: SyncResponse) {
        storeVerificationTokens(context, response.verification_tokens)
        storeDroidGuardToken(context, response.droidguard_token)
        storeNextSyncTime(context, response.next_sync_time)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun storeProceedResponse(context: Context, response: ProceedResponse) {
        storeDroidGuardToken(context, response.droidguard_token)
        storeNextSyncTime(context, response.next_sync_time)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    fun storeGetConsentResponse(context: Context, client: AsterismClient, response: GetConsentResponse) {
        storeDroidGuardToken(context, response.droidguard_token)
        storeNextSyncTime(context, response.next_check_time)
        val matched = response.gaia_consents.find { it.asterism_client == client }
        val rcsConsent = response.rcs_consent
        if (matched != null) {
            storeCachedAsterismConsent(context, client, matched.consent, matched.consent_version)
        } else if (client == AsterismClient.RCS && rcsConsent != null) {
            storeCachedAsterismConsent(
                context,
                client,
                rcsConsent.consent,
                rcsConsent.consent_version
            )
        }
    }

    fun storeCachedAsterismConsent(
        context: Context,
        client: AsterismClient,
        consent: Consent,
        version: ConsentVersion
    ) {
        statePrefs(context).edit {
            putInt("$KEY_CACHED_CONSENT_PREFIX${client.value}", consent.value)
            putInt("$KEY_CACHED_CONSENT_VERSION_PREFIX${client.value}", version.value)
        }
    }

    fun loadCachedAsterismConsent(context: Context, client: AsterismClient): CachedAsterismConsent? {
        val prefs = statePrefs(context)
        val stateKey = "$KEY_CACHED_CONSENT_PREFIX${client.value}"
        if (!prefs.contains(stateKey)) return null
        val consent = Consent.fromValue(prefs.getInt(stateKey, Consent.CONSENT_UNKNOWN.value))
            ?: Consent.CONSENT_UNKNOWN
        val version = ConsentVersion.fromValue(
            prefs.getInt(
                "$KEY_CACHED_CONSENT_VERSION_PREFIX${client.value}",
                ConsentVersion.CONSENT_VERSION_UNSPECIFIED.value
            )
        ) ?: ConsentVersion.CONSENT_VERSION_UNSPECIFIED
        return CachedAsterismConsent(consent, version)
    }

    fun loadDroidGuardToken(context: Context, nowMillis: Long = System.currentTimeMillis()): String? {
        val prefs = statePrefs(context)
        var token = prefs.getString(KEY_DROIDGUARD_TOKEN, null)
        var expiration = prefs.getLong(KEY_DROIDGUARD_TOKEN_TTL, 0L)

        if (token.isNullOrBlank() || expiration == 0L) {
            val legacyPrefs = tokenPrefs(context)
            val legacyToken = legacyPrefs.getString(KEY_DROIDGUARD_TOKEN, null)
            val legacyExpiration = legacyPrefs.getLong(KEY_DROIDGUARD_TOKEN_TTL, 0L)
            if (!legacyToken.isNullOrBlank() && legacyExpiration > 0L) {
                prefs.edit {
                    putString(KEY_DROIDGUARD_TOKEN, legacyToken)
                    putLong(KEY_DROIDGUARD_TOKEN_TTL, legacyExpiration)
                }
                token = legacyToken
                expiration = legacyExpiration
            }
        }

        if (!token.isNullOrBlank() && expiration > nowMillis) {
            return token
        }
        if (!token.isNullOrBlank() || expiration > 0L) {
            clearDroidGuardToken(context)
        }
        return null
    }

    fun storeDroidGuardTokenRaw(context: Context, tokenValue: String, expirationMillis: Long) {
        if (tokenValue.isBlank() || expirationMillis <= System.currentTimeMillis()) return
        statePrefs(context).edit {
            putString(KEY_DROIDGUARD_TOKEN, tokenValue)
            putLong(KEY_DROIDGUARD_TOKEN_TTL, expirationMillis)
        }
    }

    fun clearDroidGuardToken(context: Context) {
        statePrefs(context).edit {
            remove(KEY_DROIDGUARD_TOKEN)
            remove(KEY_DROIDGUARD_TOKEN_TTL)
        }
        tokenPrefs(context).edit {
            remove(KEY_DROIDGUARD_TOKEN)
            remove(KEY_DROIDGUARD_TOKEN_TTL)
        }
    }

    fun isPublicKeyAcked(context: Context): Boolean =
        statePrefs(context).getBoolean(KEY_PUBLIC_KEY_ACKED, false)

    fun setPublicKeyAcked(context: Context, acked: Boolean) {
        statePrefs(context).edit { putBoolean(KEY_PUBLIC_KEY_ACKED, acked) }
    }

    fun loadPnvrNoticeConsent(context: Context): Consent {
        val raw = statePrefs(context).getInt(KEY_PNVR_NOTICE_CONSENT, Consent.CONSENT_UNKNOWN.value)
        return Consent.fromValue(raw) ?: Consent.CONSENT_UNKNOWN
    }

    fun storePnvrNotice(
        context: Context,
        consent: Consent,
        source: ConsentSource,
        version: DeviceConsentVersion
    ) {
        statePrefs(context).edit {
            putInt(KEY_PNVR_NOTICE_CONSENT, consent.value)
            putInt(KEY_PNVR_NOTICE_SOURCE, source.value)
            putInt(KEY_PNVR_NOTICE_VERSION, version.value)
            putLong(KEY_PNVR_NOTICE_UPDATED_AT_MS, System.currentTimeMillis())
        }
    }

    fun isPhoneNumberVerificationEnabled(context: Context): Boolean {
        return try {
            SettingsContract.getSettings(
                context,
                Constellation.getContentUri(context),
                arrayOf(Constellation.PHONE_NUMBER_VERIFICATION_ENABLED)
            ) { it.getInt(0) != 0 }
        } catch (_: Exception) {
            statePrefs(context).getBoolean(Constellation.PHONE_NUMBER_VERIFICATION_ENABLED, true)
        }
    }

    fun setPhoneNumberVerificationEnabled(context: Context, enabled: Boolean) {
        statePrefs(context).edit { putBoolean(Constellation.PHONE_NUMBER_VERIFICATION_ENABLED, enabled) }
        try {
            SettingsContract.setSettings(context, Constellation.getContentUri(context)) {
                put(Constellation.PHONE_NUMBER_VERIFICATION_ENABLED, enabled)
            }
        } catch (_: Exception) {
            // Fallback stored in local preferences when SettingsProvider is unavailable in unit tests
        }
    }

    fun recordPhoneNumberVerification(context: Context, packageName: String, successful: Boolean) {
        val now = System.currentTimeMillis()
        statePrefs(context).edit {
            putString(Constellation.PHONE_NUMBER_VERIFICATION_LAST_PACKAGE, packageName)
            putLong(Constellation.PHONE_NUMBER_VERIFICATION_LAST_USED_AT_MS, now)
            putBoolean(Constellation.PHONE_NUMBER_VERIFICATION_LAST_SUCCESSFUL, successful)
        }
        try {
            SettingsContract.setSettings(context, Constellation.getContentUri(context)) {
                put(Constellation.PHONE_NUMBER_VERIFICATION_LAST_PACKAGE, packageName)
                put(Constellation.PHONE_NUMBER_VERIFICATION_LAST_USED_AT_MS, now)
                put(Constellation.PHONE_NUMBER_VERIFICATION_LAST_SUCCESSFUL, successful)
            }
        } catch (_: Exception) {
            // Fallback stored in local preferences when SettingsProvider is unavailable in unit tests
        }
    }

    fun loadLastPhoneNumberVerification(context: Context): PhoneNumberVerificationRecord? {
        return try {
            SettingsContract.getSettings(
                context,
                Constellation.getContentUri(context),
                Constellation.PROJECTION
            ) { cursor ->
                cursor.getString(1)?.takeIf { it.isNotBlank() }?.let { pkg ->
                    PhoneNumberVerificationRecord(
                        packageName = pkg,
                        usedAtMillis = cursor.getLong(2),
                        successful = cursor.getInt(3) != 0
                    )
                }
            }
        } catch (_: Exception) {
            val prefs = statePrefs(context)
            val pkg = prefs.getString(Constellation.PHONE_NUMBER_VERIFICATION_LAST_PACKAGE, null)
                ?.takeIf { it.isNotBlank() } ?: return null
            PhoneNumberVerificationRecord(
                packageName = pkg,
                usedAtMillis = prefs.getLong(Constellation.PHONE_NUMBER_VERIFICATION_LAST_USED_AT_MS, 0L),
                successful = prefs.getBoolean(Constellation.PHONE_NUMBER_VERIFICATION_LAST_SUCCESSFUL, false)
            )
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun storeVerificationTokens(context: Context, tokens: List<VerificationToken>) {
        if (tokens.isEmpty()) return
        val now = System.currentTimeMillis()
        val valid = tokens.filter { (it.expiration_time?.toEpochMilli() ?: 0L) > now }
        if (valid.isEmpty()) return

        val serialized = valid.joinToString(",") { token ->
            val encoded = token.token.base64()
            val expiration = token.expiration_time?.toEpochMilli() ?: 0L
            "$encoded|$expiration"
        }
        tokenPrefs(context).edit { putString(KEY_VERIFICATION_TOKENS, serialized) }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun storeDroidGuardToken(context: Context, token: DroidguardToken?) {
        val tokenValue = token?.token?.takeIf { it.isNotBlank() } ?: return
        val expiration = token.ttl?.toEpochMilli() ?: return
        storeDroidGuardTokenRaw(context, tokenValue, expiration)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun storeNextSyncTime(context: Context, timestamp: ServerTimestamp?) {
        val serverMillis = timestamp?.timestamp?.toEpochMilli() ?: return
        val localMillis = timestamp.now?.toEpochMilli() ?: return
        statePrefs(context).edit {
            putLong(
                KEY_NEXT_SYNC_TIMESTAMP_MS,
                System.currentTimeMillis() + (serverMillis - localMillis)
            )
        }
    }

    private fun statePrefs(context: Context) =
        (context.applicationContext ?: context).getSharedPreferences(STATE_PREFS_NAME, Context.MODE_PRIVATE)

    private fun tokenPrefs(context: Context) =
        (context.applicationContext ?: context).getSharedPreferences(TOKEN_PREFS_NAME, Context.MODE_PRIVATE)
}
