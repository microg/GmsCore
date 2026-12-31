/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.fido.core.transport.credentialmanager

import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialInterruptedException
import androidx.credentials.exceptions.CreateCredentialNoCreateOptionException
import androidx.credentials.exceptions.CreateCredentialProviderConfigurationException
import androidx.credentials.exceptions.CreateCredentialUnsupportedException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.gms.fido.fido2.api.common.ErrorCode
import org.microg.gms.fido.core.RequestHandlingException

internal object CredentialManagerErrorMapper {
    fun toRequestHandlingException(e: Exception): RequestHandlingException {
        val errorCode = when (e) {
            is SecurityException -> ErrorCode.SECURITY_ERR
            is GetCredentialCancellationException,
            is CreateCredentialCancellationException,
            is GetCredentialInterruptedException,
            is CreateCredentialInterruptedException -> ErrorCode.ABORT_ERR
            is NoCredentialException -> ErrorCode.NOT_ALLOWED_ERR
            is GetCredentialUnsupportedException,
            is CreateCredentialUnsupportedException,
            is CreateCredentialNoCreateOptionException,
            is GetCredentialProviderConfigurationException,
            is CreateCredentialProviderConfigurationException -> ErrorCode.NOT_SUPPORTED_ERR
            else -> ErrorCode.UNKNOWN_ERR
        }
        val message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        return RequestHandlingException(errorCode, message)
    }
}
