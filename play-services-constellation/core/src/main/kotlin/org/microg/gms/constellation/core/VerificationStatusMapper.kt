/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import org.microg.gms.constellation.core.proto.ProtoTimestamp
import org.microg.gms.constellation.core.proto.UnverifiedInfo
import org.microg.gms.constellation.core.proto.Verification
import org.microg.gms.constellation.core.proto.VerificationMethod

object VerificationStatusMapper {
    const val CLIENT_STATUS_UNKNOWN = 0
    const val CLIENT_STATUS_VERIFIED = 1
    const val CLIENT_STATUS_FAILED = 2
    const val CLIENT_STATUS_THROTTLED = 3
    const val CLIENT_STATUS_SKIPPED = 4
    const val CLIENT_STATUS_NOT_REQUIRED = 5
    const val CLIENT_STATUS_PENDING = 6
    const val CLIENT_STATUS_PHONE_NUMBER_ENTRY_REQUIRED = 7
    const val CLIENT_STATUS_INELIGIBLE = 8
    const val CLIENT_STATUS_DENIED = 9
    const val CLIENT_STATUS_NOT_IN_SERVICE = 10

    const val CLIENT_METHOD_UNKNOWN = 0
    const val CLIENT_METHOD_TS43 = 9

    fun toClientMethod(method: VerificationMethod?): Int = when (method) {
        null, VerificationMethod.UNKNOWN -> CLIENT_METHOD_UNKNOWN
        VerificationMethod.TS43 -> CLIENT_METHOD_TS43
        else -> method.value
    }

    fun fromClientMethod(clientMethod: Int): VerificationMethod = when (clientMethod) {
        CLIENT_METHOD_TS43 -> VerificationMethod.TS43
        else -> VerificationMethod.fromValue(clientMethod) ?: VerificationMethod.UNKNOWN
    }

    fun toClientStatus(status: Verification.Status?): Int = when (status) {
        null, Verification.Status.STATUS_UNKNOWN, Verification.Status.STATUS_NONE -> CLIENT_STATUS_UNKNOWN
        Verification.Status.STATUS_VERIFIED -> CLIENT_STATUS_VERIFIED
        Verification.Status.STATUS_FAILED -> CLIENT_STATUS_FAILED
        Verification.Status.STATUS_THROTTLED -> CLIENT_STATUS_THROTTLED
        Verification.Status.STATUS_SKIPPED -> CLIENT_STATUS_SKIPPED
        Verification.Status.STATUS_NOT_REQUIRED -> CLIENT_STATUS_NOT_REQUIRED
        Verification.Status.STATUS_PENDING -> CLIENT_STATUS_PENDING
        Verification.Status.STATUS_PHONE_NUMBER_ENTRY_REQUIRED -> CLIENT_STATUS_PHONE_NUMBER_ENTRY_REQUIRED
        Verification.Status.STATUS_INELIGIBLE -> CLIENT_STATUS_INELIGIBLE
        Verification.Status.STATUS_DENIED -> CLIENT_STATUS_DENIED
        Verification.Status.STATUS_NOT_IN_SERVICE -> CLIENT_STATUS_NOT_IN_SERVICE
    }

    fun fromUnverifiedReason(reason: UnverifiedInfo.Reason?): Int = when (reason) {
        null, UnverifiedInfo.Reason.UNKNOWN_REASON -> CLIENT_STATUS_UNKNOWN
        UnverifiedInfo.Reason.THROTTLED -> CLIENT_STATUS_THROTTLED
        UnverifiedInfo.Reason.FAILED -> CLIENT_STATUS_FAILED
        UnverifiedInfo.Reason.SKIPPED -> CLIENT_STATUS_SKIPPED
        UnverifiedInfo.Reason.NOT_REQUIRED -> CLIENT_STATUS_NOT_REQUIRED
        UnverifiedInfo.Reason.PHONE_NUMBER_ENTRY_REQUIRED -> CLIENT_STATUS_PHONE_NUMBER_ENTRY_REQUIRED
        UnverifiedInfo.Reason.INELIGIBLE -> CLIENT_STATUS_INELIGIBLE
        UnverifiedInfo.Reason.DENIED -> CLIENT_STATUS_DENIED
        UnverifiedInfo.Reason.NOT_IN_SERVICE -> CLIENT_STATUS_NOT_IN_SERVICE
    }

    fun timestampFromMillis(epochMillis: Long): ProtoTimestamp {
        val seconds = epochMillis / 1000L - if (epochMillis < 0L && epochMillis % 1000L != 0L) 1L else 0L
        val nanos = ((epochMillis - seconds * 1000L) * 1_000_000L).toInt()
        return ProtoTimestamp(seconds = seconds, nanos = nanos)
    }

    fun timestampToMillis(timestamp: ProtoTimestamp?): Long {
        if (timestamp == null) return 0L
        return timestamp.seconds * 1000L + (timestamp.nanos / 1_000_000L)
    }
}
