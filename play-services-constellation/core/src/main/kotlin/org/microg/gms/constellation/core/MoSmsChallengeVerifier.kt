/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.microg.gms.constellation.core.proto.MOChallengeResponseData
import org.microg.gms.constellation.core.proto.MoChallenge
import java.util.UUID

private const val TAG = "MoSmsVerifier"

class MoSmsChallengeVerifier(private val context: Context) {

    @SuppressLint("MissingPermission")
    suspend fun execute(
        challenge: MoChallenge,
        sim: SimDescriptor?,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MS
    ): MOChallengeResponseData {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "SEND_SMS permission not granted; cannot send MO-SMS challenge")
            return MOChallengeResponseData(status = MOChallengeResponseData.Status.FAILED_TO_SEND_MO)
        }
        if (sim == null) {
            return MOChallengeResponseData(status = MOChallengeResponseData.Status.NO_ACTIVE_SUBSCRIPTION)
        }
        val destination = challenge.proxy_number
        val body = challenge.sms_without_persisting.ifBlank { challenge.sms }
        if (destination.isBlank() || body.isBlank()) {
            return MOChallengeResponseData(status = MOChallengeResponseData.Status.FAILED_TO_SEND_MO)
        }

        val smsManager = resolveSmsManager(sim.subscriptionId)
            ?: return MOChallengeResponseData(status = MOChallengeResponseData.Status.NO_SMS_MANAGER)

        val action = "org.microg.gms.constellation.SMS_SENT.${UUID.randomUUID()}"
        val sentResult = CompletableDeferred<Pair<Int, Int>>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val errorCode = intent?.getIntExtra("errorCode", 0) ?: 0
                sentResult.complete(resultCode to errorCode)
            }
        }

        val appContext = context.applicationContext
        ContextCompat.registerReceiver(appContext, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        return try {
            val flags = PendingIntent.FLAG_ONE_SHOT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val sentIntent = PendingIntent.getBroadcast(
                appContext,
                0,
                Intent(action).setPackage(appContext.packageName),
                flags
            )

            val dataPort = challenge.data_sms_info?.destination_port ?: 0
            if (dataPort > 0) {
                smsManager.sendDataMessage(
                    destination,
                    null,
                    dataPort.toShort(),
                    body.toByteArray(Charsets.UTF_8),
                    sentIntent,
                    null
                )
            } else {
                smsManager.sendTextMessage(destination, null, body, sentIntent, null)
            }

            val outcome = withTimeoutOrNull(timeoutMillis) { sentResult.await() }
            if (outcome == null) {
                MOChallengeResponseData(status = MOChallengeResponseData.Status.FAILED_TO_SEND_MO)
            } else if (outcome.first == Activity.RESULT_OK) {
                MOChallengeResponseData(
                    status = MOChallengeResponseData.Status.COMPLETED,
                    sms_result_code = outcome.first.toLong(),
                    sms_error_code = outcome.second.toLong()
                )
            } else {
                MOChallengeResponseData(
                    status = MOChallengeResponseData.Status.FAILED_TO_SEND_MO,
                    sms_result_code = outcome.first.toLong(),
                    sms_error_code = outcome.second.toLong()
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to dispatch MO-SMS challenge: ${e.javaClass.simpleName}")
            MOChallengeResponseData(status = MOChallengeResponseData.Status.FAILED_TO_SEND_MO)
        } finally {
            runCatching { appContext.unregisterReceiver(receiver) }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveSmsManager(subscriptionId: Int): SmsManager? {
        return try {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    val base = context.getSystemService(SmsManager::class.java)
                    if (subscriptionId > 0) base?.createForSubscriptionId(subscriptionId) else base
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && subscriptionId > 0 -> {
                    SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
                }
                else -> SmsManager.getDefault()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to obtain SmsManager: ${e.javaClass.simpleName}")
            null
        }
    }

    companion object {
        private const val DEFAULT_TIMEOUT_MS = 30_000L
    }
}
