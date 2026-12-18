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
import org.microg.gms.constellation.core.proto.MTChallenge
import org.microg.gms.constellation.core.proto.MTChallengeResponseData

private const val TAG = "MtSmsVerifier"

class MtSmsChallengeVerifier(private val context: Context) {

    suspend fun execute(challenge: MTChallenge, timeoutMillis: Long = DEFAULT_TIMEOUT_MS): MTChallengeResponseData {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "RECEIVE_SMS permission not granted; cannot intercept MT-SMS challenge")
            return MTChallengeResponseData()
        }

        val deferred = CompletableDeferred<MTChallengeResponseData>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null || intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
                val pdus = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
                val assembled = assembleMultipartMessages(
                    pdus.map { msg -> (msg.originatingAddress.orEmpty()) to (msg.messageBody.orEmpty()) }
                )
                val match = matchChallengeSms(challenge.sms, assembled)
                if (match != null) {
                    deferred.complete(MTChallengeResponseData(sms = match.second, sender = match.first))
                }
            }
        }

        val filter = IntentFilter(Telephony.Sms.Intents.SMS_RECEIVED_ACTION).apply {
            priority = IntentFilter.SYSTEM_HIGH_PRIORITY
        }
        ContextCompat.registerReceiver(context.applicationContext, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        return try {
            withTimeoutOrNull(timeoutMillis) { deferred.await() } ?: MTChallengeResponseData()
        } finally {
            runCatching { context.applicationContext.unregisterReceiver(receiver) }
        }
    }

    companion object {
        private const val DEFAULT_TIMEOUT_MS = 60_000L
        private val CODE_FALLBACK_REGEX = Regex("\\b[A-Za-z0-9]{6,12}\\b")
        private val DIGIT_CODE_REGEX = Regex("\\b\\d{4,8}\\b")

        /**
         * Combines multipart SMS segments belonging to the same sender while preserving order.
         */
        fun assembleMultipartMessages(parts: List<Pair<String, String>>): List<Pair<String, String>> {
            val grouped = LinkedHashMap<String, StringBuilder>()
            for ((sender, body) in parts) {
                grouped.getOrPut(sender) { StringBuilder() }.append(body)
            }
            return grouped.map { (sender, builder) -> sender to builder.toString() }
        }

        /**
         * Matches a reassembled (sender, body) list against an expected server challenge pattern.
         * Supports exact token containment, regex patterns, and verification code fallback matching.
         */
        fun matchChallengeSms(expectedPattern: String?, messages: List<Pair<String, String>>): Pair<String, String>? {
            if (messages.isEmpty()) return null
            val trimmedExpected = expectedPattern?.trim().orEmpty()
            if (trimmedExpected.isEmpty()) {
                return messages.firstOrNull { (_, body) -> DIGIT_CODE_REGEX.containsMatchIn(body) }
                    ?: messages.first()
            }

            // 1. Direct substring match
            for (msg in messages) {
                if (msg.second.contains(trimmedExpected, ignoreCase = true)) {
                    return msg
                }
            }

            // 2. Regex match when server supplies a regex template
            val compiledRegex = runCatching { Regex(trimmedExpected) }.getOrNull()
            if (compiledRegex != null) {
                for (msg in messages) {
                    if (compiledRegex.containsMatchIn(msg.second)) {
                        return msg
                    }
                }
            }

            // 3. Fallback: extract a verification token from the expected template and match body
            val expectedTokens = CODE_FALLBACK_REGEX.findAll(trimmedExpected)
                .map { it.value }
                .filter { it.any(Char::isDigit) }
                .toList()
            if (expectedTokens.isNotEmpty()) {
                for (msg in messages) {
                    if (expectedTokens.any { token -> msg.second.contains(token, ignoreCase = true) }) {
                        return msg
                    }
                }
            }

            // 4. Last resort: match a Google/RCS verification SMS body containing a numeric code
            for (msg in messages) {
                val lower = msg.second.lowercase()
                val looksLikeVerification = lower.contains("google") ||
                    lower.contains("verification") ||
                    lower.contains("rcs") ||
                    lower.contains("code")
                if (looksLikeVerification && DIGIT_CODE_REGEX.containsMatchIn(msg.second)) {
                    return msg
                }
            }

            return null
        }
    }
}
