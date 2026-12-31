/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

@file:RequiresApi(Build.VERSION_CODES.LOLLIPOP_MR1)

package org.microg.gms.constellation.core.verification

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.microg.gms.constellation.core.proto.ChallengeResponse
import org.microg.gms.constellation.core.proto.MOChallengeResponseData
import org.microg.gms.constellation.core.proto.MoChallenge
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlin.coroutines.resume

private const val TAG = "MoSmsVerifier"
private const val ACTION_MO_SMS_SENT = "org.microg.gms.constellation.core.MO_SMS_SENT"
private const val DEFAULT_MO_POLLING_INTERVALS_MILLIS =
    "4000,1000,1000,3000,5000,5000,5000,5000,30000,30000,30000,240000,600000,300000"

data class MoSmsSession(
    val challengeId: String,
    val subId: Int,
    val response: ChallengeResponse,
    private val pollingIntervalsMillis: List<Long>,
    private var nextPollingIndex: Int = 0
) {
    fun matches(challengeId: String, subId: Int): Boolean =
        this.challengeId == challengeId && this.subId == subId

    fun nextPollingDelayMillis(remainingMillis: Long?): Long {
        val configured = pollingIntervalsMillis.getOrNull(nextPollingIndex)
        if (configured != null) {
            nextPollingIndex += 1
        }
        val delayMillis = configured ?: remainingMillis ?: 0L
        return if (remainingMillis != null) {
            delayMillis.coerceAtMost(remainingMillis.coerceAtLeast(0L))
        } else {
            delayMillis.coerceAtLeast(0L)
        }
    }
}

suspend fun MoChallenge.startSession(
    context: Context,
    challengeId: String,
    subId: Int
): MoSmsSession {
    return MoSmsSession(
        challengeId = challengeId,
        subId = subId,
        response = sendOnce(context, subId),
        pollingIntervalsMillis = parseMoPollingIntervals(polling_intervals)
    )
}

internal fun parseMoPollingIntervals(raw: String): List<Long> {
    val parsed = raw.split(',')
        .mapNotNull { it.trim().toLongOrNull() }
        .filter { it > 0L }
    return parsed.ifEmpty {
        DEFAULT_MO_POLLING_INTERVALS_MILLIS.split(',').map { it.toLong() }
    }
}

private suspend fun MoChallenge.sendOnce(context: Context, subId: Int): ChallengeResponse {
    val bodyText = sms.ifEmpty { sms_without_persisting }
    if (proxy_number.isEmpty() || bodyText.isEmpty()) {
        return failedMoResponse()
    }
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) !=
        PackageManager.PERMISSION_GRANTED
    ) {
        Log.w(TAG, "SEND_SMS permission not granted")
        return failedMoResponse()
    }

    if (subId != -1 && !isActiveSubscription(context, subId)) {
        return ChallengeResponse(
            mo_response = MOChallengeResponseData(
                status = MOChallengeResponseData.Status.NO_ACTIVE_SUBSCRIPTION
            )
        )
    }

    val smsManager = resolveSmsManager(context, subId) ?: return ChallengeResponse(
        mo_response = MOChallengeResponseData(
            status = MOChallengeResponseData.Status.NO_SMS_MANAGER
        )
    )

    val port = data_sms_info?.destination_port ?: 0
    val messageId = UUID.randomUUID().toString()
    val sentIntent = Intent(ACTION_MO_SMS_SENT).apply {
        `package` = context.packageName
        putExtra("message_id", messageId)
    }
    val flags = PendingIntent.FLAG_ONE_SHOT or
        (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
    val pendingIntent = PendingIntent.getBroadcast(context, messageId.hashCode(), sentIntent, flags)

    val response = withTimeoutOrNull(30_000L) {
        suspendCancellableCoroutine<ChallengeResponse> { continuation ->
            val receiver = MoSmsSentReceiver(ACTION_MO_SMS_SENT, messageId, continuation)
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(ACTION_MO_SMS_SENT),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            continuation.invokeOnCancellation {
                runCatching { context.unregisterReceiver(receiver) }
            }

            try {
                if (port > 0) {
                    smsManager.sendDataMessage(
                        proxy_number,
                        null,
                        port.toShort(),
                        bodyText.toByteArray(StandardCharsets.UTF_8),
                        pendingIntent,
                        null
                    )
                } else {
                    smsManager.sendTextMessage(
                        proxy_number,
                        null,
                        bodyText,
                        pendingIntent,
                        null
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to dispatch MO SMS", e)
                runCatching { context.unregisterReceiver(receiver) }
                if (continuation.isActive) {
                    continuation.resume(failedMoResponse())
                }
            }
        }
    }
    return response ?: failedMoResponse()
}

private class MoSmsSentReceiver(
    private val expectedAction: String,
    private val expectedMessageId: String,
    private val continuation: CancellableContinuation<ChallengeResponse>
) : BroadcastReceiver() {
    override fun onReceive(receiverContext: Context, intent: Intent) {
        if (intent.action != expectedAction) return
        if (intent.getStringExtra("message_id") != expectedMessageId) return

        val smsResultCode = resultCode
        val smsErrorCode = intent.getIntExtra("errorCode", -1)
        runCatching { receiverContext.unregisterReceiver(this) }
        if (!continuation.isActive) return

        continuation.resume(
            ChallengeResponse(
                mo_response = MOChallengeResponseData(
                    status = if (smsResultCode == Activity.RESULT_OK) {
                        MOChallengeResponseData.Status.COMPLETED
                    } else {
                        MOChallengeResponseData.Status.FAILED_TO_SEND_MO
                    },
                    sms_result_code = smsResultCode.toLong(),
                    sms_error_code = smsErrorCode.toLong()
                )
            )
        )
    }
}

private fun failedMoResponse(): ChallengeResponse = ChallengeResponse(
    mo_response = MOChallengeResponseData(
        status = MOChallengeResponseData.Status.FAILED_TO_SEND_MO
    )
)

@Suppress("MissingPermission")
private fun isActiveSubscription(context: Context, subId: Int): Boolean {
    if (subId == -1) return true
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) !=
        PackageManager.PERMISSION_GRANTED
    ) {
        return false
    }
    return try {
        val subManager = context.getSystemService<SubscriptionManager>() ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            subManager.isActiveSubscriptionId(subId)
        } else {
            subManager.getActiveSubscriptionInfo(subId) != null
        }
    } catch (_: Exception) {
        false
    }
}

@Suppress("DEPRECATION")
private fun resolveSmsManager(context: Context, subId: Int): SmsManager? {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val base = context.getSystemService<SmsManager>()
            if (subId != -1) base?.createForSubscriptionId(subId) else base
        } else {
            if (subId != -1) SmsManager.getSmsManagerForSubscriptionId(subId) else SmsManager.getDefault()
        }
    } catch (_: Exception) {
        null
    }
}
