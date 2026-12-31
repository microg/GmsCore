/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.constellation.core.verification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Telephony
import android.telephony.SmsMessage
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.microg.gms.constellation.core.proto.ChallengeResponse
import org.microg.gms.constellation.core.proto.MTChallenge
import org.microg.gms.constellation.core.proto.MTChallengeResponseData
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

private const val TAG = "MtSmsVerifier"

suspend fun MTChallenge.verify(
    subId: Int,
    timeoutMillis: Long? = null
): ChallengeResponse? {
    val expectedBody = sms.takeIf { it.isNotEmpty() } ?: return null
    val inbox = MtSmsInboxRegistry.getOrFallback(subId) ?: return null
    val effectiveTimeoutMillis = timeoutMillis?.coerceAtLeast(0L) ?: TimeUnit.MINUTES.toMillis(5)

    val match = withTimeoutOrNull(effectiveTimeoutMillis) {
        inbox.awaitMatch(expectedBody)
    }
    if (match == null) {
        Log.w(TAG, "Timed out waiting for MT SMS challenge")
    }
    val resolved = match ?: ReceivedSms(body = "", sender = "")
    return ChallengeResponse(
        mt_response = MTChallengeResponseData(
            sms = resolved.body,
            sender = resolved.sender
        )
    )
}

internal object MtSmsInboxRegistry {
    private val inboxes = ConcurrentHashMap<Int, MtSmsInbox>()

    fun prepare(context: Context, subIds: Iterable<Int>) {
        dispose()
        val effectiveSubIds = subIds.distinct().ifEmpty { listOf(-1) }
        for (subId in effectiveSubIds) {
            inboxes[subId] = MtSmsInbox(context.applicationContext, subId)
        }
        if (!inboxes.containsKey(-1)) {
            inboxes[-1] = MtSmsInbox(context.applicationContext, -1)
        }
    }

    fun getOrFallback(subId: Int): MtSmsInbox? = inboxes[subId] ?: inboxes[-1]

    fun dispose() {
        val active = inboxes.values.toList()
        inboxes.clear()
        for (inbox in active) {
            inbox.dispose()
        }
    }
}

internal data class ReceivedSms(
    val body: String,
    val sender: String
)

private data class PendingMatch(
    val expectedBody: String,
    val continuation: CancellableContinuation<ReceivedSms?>
)

internal class MtSmsInbox(
    context: Context,
    private val subId: Int
) {
    private val appContext = context.applicationContext
    private val lock = Any()
    private val bufferedMessages = mutableListOf<ReceivedSms>()
    private val pendingMatches = mutableListOf<PendingMatch>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
            val receivedSubId = intent.getIntExtra(
                "android.telephony.extra.SUBSCRIPTION_INDEX",
                intent.getIntExtra("subscription", -1)
            )
            if (subId != -1 && receivedSubId != -1 && receivedSubId != subId) return
            val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
            onMessagesReceived(messages)
        }
    }

    init {
        val filter = IntentFilter(Telephony.Sms.Intents.SMS_RECEIVED_ACTION).apply {
            priority = 1000
        }
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    suspend fun awaitMatch(expectedBody: String): ReceivedSms? {
        return suspendCancellableCoroutine { continuation ->
            synchronized(lock) {
                bufferedMessages.firstOrNull { it.body.contains(expectedBody) }?.let {
                    continuation.resume(it)
                    return@suspendCancellableCoroutine
                }
                val pending = PendingMatch(expectedBody, continuation)
                pendingMatches += pending
                continuation.invokeOnCancellation {
                    synchronized(lock) { pendingMatches.remove(pending) }
                }
            }
        }
    }

    internal fun onMessagesReceived(messages: Array<SmsMessage>) {
        val parsed = messages.mapNotNull { msg ->
            val body = msg.messageBody ?: return@mapNotNull null
            ReceivedSms(body = body, sender = msg.originatingAddress ?: "")
        }
        if (parsed.isEmpty()) return

        synchronized(lock) {
            bufferedMessages += parsed
            for (received in parsed) {
                val iterator = pendingMatches.iterator()
                while (iterator.hasNext()) {
                    val pending = iterator.next()
                    if (received.body.contains(pending.expectedBody)) {
                        iterator.remove()
                        if (pending.continuation.isActive) {
                            pending.continuation.resume(received)
                        }
                    }
                }
            }
        }
    }

    fun dispose() {
        synchronized(lock) {
            pendingMatches.clear()
            bufferedMessages.clear()
        }
        runCatching { appContext.unregisterReceiver(receiver) }
    }
}
