/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.credentials.provider

import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest

/**
 * Ignores Credential Manager requests originating from microG itself, so microG's own provider
 * entries do not appear in (or recurse into) the picker opened for an incoming hybrid request.
 */
internal object CredentialProviderSelfCallGuard {
    fun isSelfGet(request: BeginGetCredentialRequest, packageName: String): Boolean =
        request.callingAppInfo?.packageName == packageName

    fun isSelfCreate(request: BeginCreateCredentialRequest, packageName: String): Boolean =
        request.callingAppInfo?.packageName == packageName
}
