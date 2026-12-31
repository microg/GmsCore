/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.constellation

import com.google.android.gms.constellation.GetPnvCapabilitiesResponse.VerificationCapability
import org.microg.gms.constellation.core.proto.VerificationMethod

enum class VerificationStatus(val value: Int) {
    SUPPORTED(1),
    UNSUPPORTED_CARRIER(2),
    UNSUPPORTED_API_VERSION(3),
    UNSUPPORTED_SIM_NOT_READY(4);

    companion object {
        fun fromInt(value: Int): VerificationStatus = when (value) {
            2 -> UNSUPPORTED_CARRIER
            3 -> UNSUPPORTED_API_VERSION
            4 -> UNSUPPORTED_SIM_NOT_READY
            else -> SUPPORTED
        }
    }
}

fun verificationCapability(
    verificationMethod: Int,
    status: VerificationStatus
): VerificationCapability = VerificationCapability(verificationMethod, status.value)

val VerificationCapability.status: VerificationStatus
    get() = VerificationStatus.fromInt(statusValue)

val VerifyPhoneNumberRequest.verificationMethods: List<VerificationMethod>
    get() = verificationMethodsValues.mapNotNull { raw ->
        when (raw) {
            9 -> VerificationMethod.TS43
            else -> VerificationMethod.fromValue(raw)
        }
    }
