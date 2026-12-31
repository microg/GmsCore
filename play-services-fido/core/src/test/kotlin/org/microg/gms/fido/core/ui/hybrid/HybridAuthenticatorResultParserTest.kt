/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.fido.core.ui.hybrid

import com.google.android.gms.fido.fido2.api.common.ErrorCode
import org.junit.Assert.assertEquals
import org.junit.Test
import org.microg.gms.fido.core.transport.CtapStatus

class HybridAuthenticatorResultParserTest {
    @Test
    fun mapsAbortAndSecurityToOperationDenied() {
        assertEquals(CtapStatus.CTAP2_ERR_OPERATION_DENIED, HybridAuthenticatorResultParser.toCtapStatus(ErrorCode.ABORT_ERR))
        assertEquals(CtapStatus.CTAP2_ERR_OPERATION_DENIED, HybridAuthenticatorResultParser.toCtapStatus(ErrorCode.SECURITY_ERR))
    }

    @Test
    fun mapsTimeoutToUserActionTimeout() {
        assertEquals(CtapStatus.CTAP2_ERR_USER_ACTION_TIMEOUT, HybridAuthenticatorResultParser.toCtapStatus(ErrorCode.TIMEOUT_ERR))
    }

    @Test
    fun mapsNotAllowedToNoCredentials() {
        assertEquals(CtapStatus.CTAP2_ERR_NO_CREDENTIALS, HybridAuthenticatorResultParser.toCtapStatus(ErrorCode.NOT_ALLOWED_ERR))
    }

    @Test
    fun mapsUnsupportedToUnsupportedOption() {
        assertEquals(CtapStatus.CTAP2_ERR_UNSUPPORTED_OPTION, HybridAuthenticatorResultParser.toCtapStatus(ErrorCode.NOT_SUPPORTED_ERR))
    }

    @Test
    fun mapsDataErrorToInvalidParameter() {
        assertEquals(CtapStatus.CTAP1_ERR_INVALID_PARAMETER, HybridAuthenticatorResultParser.toCtapStatus(ErrorCode.DATA_ERR))
    }

    @Test
    fun mapsUnknownToOther() {
        assertEquals(CtapStatus.CTAP1_ERR_OTHER, HybridAuthenticatorResultParser.toCtapStatus(ErrorCode.UNKNOWN_ERR))
    }
}
