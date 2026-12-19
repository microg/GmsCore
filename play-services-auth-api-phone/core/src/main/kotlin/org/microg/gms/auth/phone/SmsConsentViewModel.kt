/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.phone

import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.util.Log
import androidx.core.os.bundleOf
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel

private const val TAG = "UserConsentPrompt"

// Retain both an in-flight claim and its reply across rotation. A new launch gets a separate ViewModel.
class SmsConsentViewModel : ViewModel() {
    val result = MutableLiveData<SmsConsent?>()
    private var requested = false

    fun requestOnce(service: Messenger, token: VerificationToken, packageName: String) {
        if (requested) return
        requested = true
        val reply = Messenger(SmsConsentHandler { msg ->
            if (msg.what == MSG_REQUEST_MESSAGE_BODY) {
                result.value = msg.data.getString(EXTRA_MESSAGE_BODY)?.let { SmsConsent(msg.arg1, it) }
            }
        })
        try {
            service.send(Message.obtain().apply {
                what = MSG_REQUEST_MESSAGE_BODY
                data = bundleOf(EXTRA_VERIFICATION_TOKEN to token.toBundle(), EXTRA_CALLING_PACKAGE to packageName)
                replyTo = reply
            })
        } catch (e: RemoteException) {
            Log.w(TAG, "Consent service unavailable", e)
            result.value = null
        }
    }
}
