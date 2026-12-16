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
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.core.os.bundleOf
import androidx.lifecycle.ViewModelProvider
import com.google.android.gms.auth.api.phone.SmsRetriever
import org.microg.gms.ui.buildAlertDialog
import org.microg.gms.utils.getApplicationLabel

private const val TAG = "UserConsentPrompt"

class UserConsentPromptActivity : AppCompatActivity() {
    private var consentDialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val callingPackage = callingActivity?.packageName ?: return finish()
        val token = VerificationToken.fromBundle(intent.getBundleExtra(EXTRA_VERIFICATION_TOKEN)) ?: return finish()
        val messenger = IntentCompat.getParcelableExtra(intent, EXTRA_MESSENGER, Messenger::class.java) ?: return finish()
        val model = ViewModelProvider(this)[SmsConsentViewModel::class.java]
        model.result.observe(this) { consent ->
            if (isFinishing || isDestroyed || consentDialog != null) return@observe
            if (consent == null) {
                Log.d(TAG, "No pending SMS consent for this caller and token")
                finish()
            } else {
                showConsentDialog(callingPackage, consent, messenger)
            }
        }
        model.requestOnce(messenger, token, callingPackage)
    }

    override fun onDestroy() {
        consentDialog?.dismiss()
        consentDialog = null
        super.onDestroy()
    }

    @TargetApi(16)
    private fun showConsentDialog(callingPackage: String, consent: SmsConsent, service: Messenger) {
        val view = layoutInflater.inflate(R.layout.dialog_sms_user_consent, null)
        val dialog = buildAlertDialog()
            .setCancelable(false)
            .setView(view)
            .create()
        consentDialog = dialog
        val appName = packageManager.getApplicationLabel(callingPackage)

        view.findViewById<TextView>(android.R.id.title).text = Html.fromHtml(getString(R.string.sms_user_consent_title, Html.escapeHtml(appName)))
        view.findViewById<TextView>(android.R.id.text1).text = consent.messageBody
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
                putExtra(SmsRetriever.EXTRA_SMS_MESSAGE, consent.messageBody)
            })
            try {
                service.send(Message.obtain().apply {
                    what = MSG_CONSUME_MESSAGE
                    arg1 = consent.requestId
                    data = bundleOf(EXTRA_CALLING_PACKAGE to callingPackage)
                })
            } catch (e: RemoteException) {
                Log.w(TAG, "Could not finish SMS request", e)
            }
            finish()
        }
        dialog.window?.setGravity(Gravity.BOTTOM)
        dialog.window?.setLayout(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        dialog.show()
    }
}
