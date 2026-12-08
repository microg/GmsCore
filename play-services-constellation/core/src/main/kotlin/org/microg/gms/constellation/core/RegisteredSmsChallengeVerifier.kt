/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.provider.Telephony
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.toByteString
import org.microg.gms.constellation.core.proto.RegisteredSmsChallenge
import org.microg.gms.constellation.core.proto.RegisteredSmsChallengeResponse
import org.microg.gms.constellation.core.proto.RegisteredSmsChallengeResponseItem
import org.microg.gms.constellation.core.proto.RegisteredSmsChallengeResponsePayload
import java.security.MessageDigest

private const val TAG = "RegisteredSmsVerifier"

class RegisteredSmsChallengeVerifier(private val context: Context) {

    suspend fun execute(
        challenge: RegisteredSmsChallenge,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MS
    ): RegisteredSmsChallengeResponse {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "RECEIVE_SMS permission not granted; skipping registered SMS challenge")
            return RegisteredSmsChallengeResponse()
        }

        val expectedSenderHashes = challenge.verified_senders
            .map { it.phone_number_id.toByteArray() }
            .filter { it.isNotEmpty() }

        val deferred = CompletableDeferred<List<RegisteredSmsChallengeResponseItem>>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null || intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
                val pdus = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
                val assembled = MtSmsChallengeVerifier.assembleMultipartMessages(
                    pdus.map { msg -> (msg.originatingAddress.orEmpty()) to (msg.messageBody.orEmpty()) }
                )
                val matched = assembled.filter { (sender, _) ->
                    expectedSenderHashes.isEmpty() || matchesVerifiedSender(sender, expectedSenderHashes)
                }
                if (matched.isNotEmpty()) {
                    val items = matched.map { (_, body) ->
                        RegisteredSmsChallengeResponseItem(
                            payload = RegisteredSmsChallengeResponsePayload(
                                payload = body.toByteArray(Charsets.UTF_8).toByteString()
                            )
                        )
                    }
                    deferred.complete(items)
                }
            }
        }

        val appContext = context.applicationContext
        val filter = IntentFilter(Telephony.Sms.Intents.SMS_RECEIVED_ACTION).apply {
            priority = IntentFilter.SYSTEM_HIGH_PRIORITY
        }
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        return try {
            val items = withTimeoutOrNull(timeoutMillis) { deferred.await() }.orEmpty()
            RegisteredSmsChallengeResponse(items = items)
        } finally {
            runCatching { appContext.unregisterReceiver(receiver) }
        }
    }

    companion object {
        private const val DEFAULT_TIMEOUT_MS = 45_000L

        internal fun matchesVerifiedSender(sender: String, expectedHashes: List<ByteArray>): Boolean {
            if (sender.isBlank()) return false
            val sha256 = MessageDigest.getInstance("SHA-256").digest(sender.toByteArray(Charsets.UTF_8))
            val digitsOnly = sender.filter { it.isDigit() || it == '+' }
            val digitsHash = if (digitsOnly != sender && digitsOnly.isNotEmpty()) {
                MessageDigest.getInstance("SHA-256").digest(digitsOnly.toByteArray(Charsets.UTF_8))
            } else {
                null
            }
            return expectedHashes.any { expected ->
                MessageDigest.isEqual(expected, sha256) ||
                    (digitsHash != null && MessageDigest.isEqual(expected, digitsHash))
            }
        }
    }
}
