/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.asterism.core

import android.accounts.Account
import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import com.google.android.gms.asterism.SetAsterismConsentRequest
import com.google.android.gms.asterism.SetAsterismConsentRequestStatus
import com.google.android.gms.asterism.consent
import com.google.android.gms.asterism.status
import org.microg.gms.constellation.core.proto.Consent
import org.microg.gms.constellation.core.proto.GaiaToken
import org.microg.gms.constellation.core.proto.OnDemandConsent

private const val TAG = "OnDemandConsent"
private const val NUMBERER_OAUTH_SCOPE = "oauth2:https://www.googleapis.com/auth/numberer"

@SuppressLint("MissingPermission")
internal fun buildOnDemandConsent(
    context: Context,
    request: SetAsterismConsentRequest
): OnDemandConsent? {
    if (request.status != SetAsterismConsentRequestStatus.ON_DEMAND) return null

    val consentVariant = request.consentVariant
    val consentTrigger = request.consentTrigger
    val accountName = request.accountName
    if (accountName.isNullOrBlank() || consentVariant.isNullOrBlank() || consentTrigger.isNullOrBlank()) {
        Log.w(TAG, "On-demand consent missing required fields")
        return null
    }

    val gaiaAccessToken = try {
        val account = Account(accountName, "com.google")
        @Suppress("DEPRECATION")
        val future = AccountManager.get(context).getAuthToken(
            account,
            NUMBERER_OAUTH_SCOPE,
            null,
            false,
            null,
            null
        )
        future.result?.getString(AccountManager.KEY_AUTHTOKEN)
    } catch (e: Exception) {
        Log.w(TAG, "Failed to retrieve numberer OAuth token for on-demand consent", e)
        null
    }

    if (gaiaAccessToken.isNullOrBlank()) {
        Log.w(TAG, "On-demand consent missing Gaia access token")
        return null
    }

    val consentValue = if (request.consent == Consent.CONSENTED) {
        Consent.CONSENTED
    } else {
        Consent.NO_CONSENT
    }

    return OnDemandConsent(
        consent = consentValue,
        gaia_token = GaiaToken(token = gaiaAccessToken),
        consent_variant = consentVariant,
        trigger = consentTrigger
    )
}
