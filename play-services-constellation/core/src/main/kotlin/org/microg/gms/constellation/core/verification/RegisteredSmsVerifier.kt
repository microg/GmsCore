/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

@file:RequiresApi(Build.VERSION_CODES.LOLLIPOP_MR1)

package org.microg.gms.constellation.core.verification

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import okio.ByteString.Companion.toByteString
import org.microg.gms.constellation.core.ConstellationPhenotypes
import org.microg.gms.constellation.core.proto.ChallengeResponse
import org.microg.gms.constellation.core.proto.RegisteredSmsChallenge
import org.microg.gms.constellation.core.proto.RegisteredSmsChallengeResponse
import org.microg.gms.constellation.core.proto.RegisteredSmsChallengeResponseItem
import org.microg.gms.constellation.core.proto.RegisteredSmsChallengeResponsePayload
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private const val TAG = "RegisteredSmsVerifier"

fun RegisteredSmsChallenge.verify(context: Context, subId: Int): ChallengeResponse {
    val expectedPayloads = verified_senders
        .map { it.phone_number_id.toByteArray() }
        .filter { it.isNotEmpty() }
    if (expectedPayloads.isEmpty()) {
        return ChallengeResponse(registered_sms_response = RegisteredSmsChallengeResponse(items = emptyList()))
    }

    val localNumbers = getLocalNumbers(context, subId)
    if (localNumbers.isEmpty()) {
        return ChallengeResponse(registered_sms_response = RegisteredSmsChallengeResponse(items = emptyList()))
    }

    val historyStart = System.currentTimeMillis() -
        TimeUnit.HOURS.toMillis(ConstellationPhenotypes.A2P_HISTORY_WINDOW_HOURS)
    val bucketSizeMillis = (TimeUnit.HOURS.toMillis(
        ConstellationPhenotypes.A2P_SMS_SIGNAL_GRANULARITY_HRS
    ) / 2).coerceAtLeast(1L)

    val matchedItems = mutableListOf<RegisteredSmsChallengeResponseItem>()

    try {
        val cursor = context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf("date", "address", "body", "sub_id"),
            "date > ?",
            arrayOf(historyStart.toString()),
            "date DESC"
        ) ?: return ChallengeResponse(
            registered_sms_response = RegisteredSmsChallengeResponse(items = emptyList())
        )

        cursor.use {
            while (it.moveToNext()) {
                val date = it.getLong(it.getColumnIndexOrThrow("date"))
                val sender = it.getString(it.getColumnIndexOrThrow("address")) ?: continue
                val body = it.getString(it.getColumnIndexOrThrow("body")) ?: continue
                val messageSubId = runCatching {
                    it.getInt(it.getColumnIndexOrThrow("sub_id"))
                }.getOrDefault(-1)

                val candidateNumbers = when {
                    subId != -1 && messageSubId == subId -> localNumbers
                    messageSubId == -1 -> localNumbers
                    else -> getLocalNumbers(context, messageSubId).ifEmpty { localNumbers }
                }

                val bucketStart = date - (date % bucketSizeMillis)
                for (localNumber in candidateNumbers) {
                    val payload = computeRegisteredSmsPayload(bucketStart, localNumber, sender, body)
                    if (expectedPayloads.any { expected -> expected.contentEquals(payload) }) {
                        matchedItems += RegisteredSmsChallengeResponseItem(
                            payload = RegisteredSmsChallengeResponsePayload(payload = payload.toByteString())
                        )
                    }
                }
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "Registered SMS verification failed", e)
        return ChallengeResponse(registered_sms_response = RegisteredSmsChallengeResponse(items = emptyList()))
    }

    return ChallengeResponse(
        registered_sms_response = RegisteredSmsChallengeResponse(items = matchedItems.distinct())
    )
}

internal fun computeRegisteredSmsPayload(
    bucketStartMillis: Long,
    localNumber: String,
    sender: String,
    body: String
): ByteArray {
    val digest = MessageDigest.getInstance("SHA-512")
    digest.update(bucketStartMillis.toString().toByteArray(StandardCharsets.UTF_8))
    digest.update(sha512Utf8(localNumber))
    digest.update(sha512Utf8(sender))
    digest.update(body.toByteArray(StandardCharsets.UTF_8))
    return digest.digest()
}

private fun sha512Utf8(value: String): ByteArray =
    MessageDigest.getInstance("SHA-512").digest(value.toByteArray(StandardCharsets.UTF_8))

@SuppressLint("HardwareIds", "MissingPermission")
@Suppress("DEPRECATION")
private fun getLocalNumbers(context: Context, targetSubId: Int): List<String> {
    val numbers = linkedSetOf<String>()
    val sm = context.getSystemService<SubscriptionManager>() ?: return emptyList()
    val telephonyManager = context.getSystemService<TelephonyManager>()

    val hasState = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.READ_PHONE_STATE
    ) == PackageManager.PERMISSION_GRANTED
    val hasNumbers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_NUMBERS
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        hasState
    }

    if (telephonyManager?.hasCarrierPrivileges() != true && (!hasState || !hasNumbers)) {
        return emptyList()
    }

    try {
        sm.activeSubscriptionInfoList.orEmpty().forEach { info ->
            if (targetSubId != -1 && info.subscriptionId != targetSubId) return@forEach
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching {
                    numbers += sm.getPhoneNumber(
                        info.subscriptionId,
                        SubscriptionManager.PHONE_NUMBER_SOURCE_CARRIER
                    )
                    numbers += sm.getPhoneNumber(
                        info.subscriptionId,
                        SubscriptionManager.PHONE_NUMBER_SOURCE_UICC
                    )
                    numbers += sm.getPhoneNumber(
                        info.subscriptionId,
                        SubscriptionManager.PHONE_NUMBER_SOURCE_IMS
                    )
                }
            }
            val targetTm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                telephonyManager?.createForSubscriptionId(info.subscriptionId)
            } else {
                telephonyManager
            }
            numbers += runCatching { targetTm?.line1Number }.getOrNull().orEmpty()
            numbers += info.number.orEmpty()
        }
    } catch (e: Exception) {
        Log.w(TAG, "Unable to read local phone numbers", e)
    }

    return numbers.filter { it.isNotBlank() }.distinct()
}
