/*
 * SPDX-FileCopyrightText: 2023 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.phone

import android.annotation.TargetApi
import android.content.Intent
import android.os.*
import android.text.Html
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup.LayoutParams
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.bundleOf
import com.google.android.gms.auth.api.phone.SmsRetriever
import org.microg.gms.common.IIntentMessenger
import org.microg.gms.common.InternalIntentMessenger
import org.microg.gms.ui.buildAlertDialog
import org.microg.gms.utils.getApplicationLabel

private const val TAG = "UserConsentPrompt"

class UserConsentPromptActivity : AppCompatActivity() {
    private val messenger: IIntentMessenger?
        get() = try {
            intent.extras?.getBinder(EXTRA_MESSENGER)?.let { IIntentMessenger.Stub.asInterface(it) }
        } catch (e: Exception) {
            null
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val callingPackage = callingActivity?.packageName ?: return finish()
        val messenger = messenger ?: return finish()
        val replyTo = InternalIntentMessenger { reply ->
            val message = reply.getStringExtra(EXTRA_MESSAGE_BODY) ?: return@InternalIntentMessenger
            runOnUiThread { if (!isFinishing) showConsentDialog(callingPackage, message) }
        }
        try {
            messenger.sendIntent(Intent(ACTION_REQUEST_MESSAGE_BODY).putExtras(bundleOf(EXTRA_REPLY_TO to replyTo)))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to request message body", e)
            finish()
        }
    }

    @TargetApi(16)
    private fun showConsentDialog(callingPackage: String, message: String) {
        val view = layoutInflater.inflate(R.layout.dialog_sms_user_consent, null)
        val dialog = buildAlertDialog()
            .setCancelable(false)
            .setView(view)
            .create()
        val appName = packageManager.getApplicationLabel(callingPackage)

        view.findViewById<TextView>(android.R.id.title).text = Html.fromHtml(getString(R.string.sms_user_consent_title, Html.escapeHtml(appName)))
        view.findViewById<TextView>(android.R.id.text1).text = message
        view.findViewById<Button>(android.R.id.button2).setOnClickListener {
            dialog.cancel()
        }
        dialog.setOnCancelListener {
            setResult(RESULT_CANCELED)
            finish()
        }
        view.findViewById<Button>(android.R.id.button1).setOnClickListener {
            dialog.dismiss()
            setResult(RESULT_OK, Intent().apply {
                putExtra(SmsRetriever.EXTRA_SMS_MESSAGE, message)
            })
            try {
                messenger?.sendIntent(Intent(ACTION_CONSUME_MESSAGE))
            } catch (e: Exception) {
                Log.w(TAG, "Failed to consume message", e)
            }
            finish()
        }
        if (!dialog.isShowing) {
            dialog.window?.setGravity(Gravity.BOTTOM)
            dialog.window?.setLayout(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            dialog.show()
        }
    }
}