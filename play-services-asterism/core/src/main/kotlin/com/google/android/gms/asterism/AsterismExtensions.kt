/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.gms.asterism

import org.microg.gms.constellation.core.proto.AsterismClient
import org.microg.gms.constellation.core.proto.AsterismConsent.DeviceConsentVersion
import org.microg.gms.constellation.core.proto.Consent
import org.microg.gms.constellation.core.proto.ConsentSource
import org.microg.gms.constellation.core.proto.ConsentVersion

enum class SetAsterismConsentRequestStatus(val value: Int) {
    RESOURCE_TOS(0),
    STATIC_STRING(1),
    RCS(2),
    ON_DEMAND(3),
    RESOURCE_TOS_FALLBACK(4);

    companion object {
        fun fromValue(value: Int): SetAsterismConsentRequestStatus =
            entries.find { it.value == value } ?: RESOURCE_TOS_FALLBACK
    }
}

val GetAsterismConsentRequest.asterismClient: AsterismClient
    get() = AsterismClient.fromValue(asterismClientValue) ?: AsterismClient.UNKNOWN_CLIENT

fun buildGetAsterismConsentResponse(
    requestCode: Int,
    consentState: Consent,
    gmscoreIidToken: String?,
    fid: String?,
    consentVersion: ConsentVersion
): GetAsterismConsentResponse {
    val normalizedState =
        if (consentState == Consent.CONSENTED || consentState == Consent.CONSENT_UNKNOWN) {
            consentState.value
        } else {
            Consent.NO_CONSENT.value
        }
    return GetAsterismConsentResponse(
        requestCode,
        normalizedState,
        gmscoreIidToken,
        fid,
        consentVersion.value
    )
}

val SetAsterismConsentRequest.asterismClient: AsterismClient
    get() = AsterismClient.fromValue(asterismClientValue) ?: AsterismClient.UNKNOWN_CLIENT

val SetAsterismConsentRequest.consent: Consent
    get() = Consent.fromValue(consentValue) ?: Consent.CONSENT_UNKNOWN

val SetAsterismConsentRequest.consentVersion: ConsentVersion?
    get() = ConsentVersion.fromValue(consentVersionValue)

val SetAsterismConsentRequest.deviceConsentSource: ConsentSource
    get() = ConsentSource.fromValue(deviceConsentSourceValue) ?: ConsentSource.SOURCE_UNSPECIFIED

val SetAsterismConsentRequest.deviceConsentVersion: DeviceConsentVersion
    get() = DeviceConsentVersion.fromValue(deviceConsentVersionValue).let { parsed ->
        if (parsed == null || parsed == DeviceConsentVersion.UNKNOWN) {
            DeviceConsentVersion.PHONE_VERIFICATION_DEFAULT
        } else {
            parsed
        }
    }

val SetAsterismConsentRequest.status: SetAsterismConsentRequestStatus
    get() = SetAsterismConsentRequestStatus.fromValue(statusValue)

fun SetAsterismConsentRequest.isDevicePnvrFlow(): Boolean =
    asterismClient == AsterismClient.CONSTELLATION &&
        deviceConsentSourceValue > 0 &&
        deviceConsentVersionValue > 0
