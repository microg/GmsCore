/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.credentials

import android.accounts.Account
import android.content.Context
import android.util.Base64
import org.microg.gms.auth.AuthManager
import org.microg.gms.auth.credentials.proto.HintIdTokenResponse
import org.microg.gms.common.Constants
import org.microg.gms.utils.digest
import org.microg.gms.utils.getCertificates
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import androidx.core.net.toUri

private const val CREDENTIALS_URL = "https://www.googleapis.com/credentials/v1/idToken"
private const val CREDENTIALS_SCOPE = "oauth2:https://www.googleapis.com/auth/login_manager"
private const val TIMEOUT_MS = 10_000

/** Only called after the user selects an account. Never expose the service's access token. */
internal fun Context.requestHintIdToken(
    account: Account,
    caller: String,
    serverClientId: String?,
    nonce: String?
): String? {
    val certificate = packageManager.getCertificates(caller).firstOrNull() ?: return null
    val hash = Base64.encodeToString(certificate.digest("SHA-512"), Base64.URL_SAFE or Base64.NO_WRAP)
    val sha1 = Base64.encodeToString(certificate.digest("SHA-1"), Base64.NO_WRAP)
    // Without an explicit audience Smart Lock binds the ID token to the calling APK.
    val uri = CREDENTIALS_URL.toUri().buildUpon()
        .appendQueryParameter("alt", "proto")
        .appendQueryParameter("header.playServicesVersion", Constants.GMS_VERSION_CODE.toString())
        .appendQueryParameter("header.certificateSha1", sha1)
        .appendQueryParameter("header.packageName", caller)
        .appendQueryParameter("url", "android://$hash@$caller")
        .appendQueryParameter("email", account.name)
    if (nonce != null) uri.appendQueryParameter("nonce", nonce)
    if (serverClientId != null) uri.appendQueryParameter("audience", serverClientId)

    val auth = AuthManager(this, account.name, Constants.GMS_PACKAGE_NAME, CREDENTIALS_SCOPE)
    val accessToken = auth.requestAuth(false).auth?.takeIf { it.isNotBlank() } ?: return null
    val connection = URL(uri.build().toString()).openConnection() as HttpsURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        if (connection.responseCode != HttpsURLConnection.HTTP_OK) return null
        return connection.inputStream.use {
            HintIdTokenResponse.ADAPTER.decode(it).idToken?.takeIf { token -> token.isNotBlank() }
        }
    } finally {
        connection.disconnect()
    }
}
