/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.phone

import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Process
import androidx.core.os.bundleOf

data class VerificationToken(val timestampMillis: Long, val sender: String) {
    fun toBundle() = bundleOf("timestamp" to timestampMillis, "sender" to sender)

    companion object {
        fun fromBundle(bundle: Bundle?): VerificationToken? {
            val timestamp = bundle?.getLong("timestamp") ?: return null
            val sender = bundle.getString("sender") ?: return null
            return if (timestamp > 0) VerificationToken(timestamp, sender) else null
        }
    }
}

class SmsConsent(val requestId: Int, val messageBody: String)

class SmsConsentStore {
    private val pending = mutableMapOf<Pair<VerificationToken, String>, SmsConsent>()
    private var lastTimestamp = 0L

    @Synchronized
    fun newToken(senderPhoneNumber: String?, now: Long = System.currentTimeMillis()): VerificationToken {
        // Do not reuse an issued token if the clock moves backwards or two SMS arrive in one millisecond.
        lastTimestamp = maxOf(now, lastTimestamp + 1)
        return VerificationToken(lastTimestamp, senderPhoneNumber?.takeUnless { it.isBlank() }.orEmpty())
    }

    @Synchronized
    fun register(token: VerificationToken, packageName: String, requestId: Int, messageBody: String) {
        pending[token to packageName] = SmsConsent(requestId, messageBody)
    }

    @Synchronized
    fun claim(token: VerificationToken, packageName: String): SmsConsent? =
        pending.remove(token to packageName)

    @Synchronized
    fun discard(requestId: Int) {
        pending.values.removeAll { it.requestId == requestId }
    }

    @Synchronized
    fun clear() = pending.clear()
}

// Check the Binder caller before the message is queued. handleMessage runs on our own main thread.
class SmsConsentHandler(private val receive: (Message) -> Unit) : Handler(Looper.getMainLooper()) {
    override fun sendMessageAtTime(msg: Message, uptimeMillis: Long): Boolean {
        if (Binder.getCallingUid() != Process.myUid()) return false
        return super.sendMessageAtTime(msg, uptimeMillis)
    }

    override fun handleMessage(msg: Message) = receive(msg)
}
