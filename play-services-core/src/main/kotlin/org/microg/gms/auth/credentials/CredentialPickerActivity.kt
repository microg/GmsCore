/*
 * SPDX-FileCopyrightText: 2022 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.credentials

import android.accounts.Account
import android.accounts.AccountManager
import android.content.Intent
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable
import android.util.Log
import android.widget.Button
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.R
import com.google.android.gms.auth.api.credentials.Credential
import com.google.android.gms.auth.api.credentials.CredentialPickerConfig.Prompt
import com.google.android.gms.auth.api.credentials.HintRequest
import com.google.android.gms.auth.api.credentials.IdToken
import com.google.android.gms.auth.api.credentials.IdentityProviders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.microg.gms.auth.AuthConstants.DEFAULT_ACCOUNT
import org.microg.gms.auth.AuthConstants.DEFAULT_ACCOUNT_TYPE
import org.microg.gms.auth.signin.createAccountPicker
import org.microg.gms.people.PeopleManager

private const val TAG = "GmsCredentialPicker"
private const val EXTRA_HINT_REQUEST = "com.google.android.gms.credentials.HintRequest"
private const val GOOGLE_PROVIDER = "https://accounts.google.com"
private const val RESULT_ADD_ACCOUNT = 1000
private const val RESULT_OTHER_ACCOUNT = 1001
private const val RESULT_NO_HINTS_AVAILABLE = 1002

fun <T> Parcelable.Creator<T>.createFromBytes(bytes: ByteArray): T {
    val parcel = Parcel.obtain()
    try {
        parcel.unmarshall(bytes, 0, bytes.size)
        parcel.setDataPosition(0)
        return createFromParcel(parcel)
    } finally {
        parcel.recycle()
    }
}

class CredentialPickerActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        val caller = callingActivity?.packageName ?: return finish()
        val request = try {
            val extras = intent.extras ?: return finish()
            val claimed = extras.get("claimedCallingPackage")
            if (claimed != null && claimed != caller) return finish()
            if (extras.get("credentialRequest") != null) return finish()
            when (val hint = extras.get(EXTRA_HINT_REQUEST)) {
                is ByteArray -> HintRequest.CREATOR.createFromBytes(hint)
                is HintRequest -> hint
                else -> null
            }
        } catch (_: RuntimeException) {
            Log.w(TAG, "Invalid hint request")
            null
        } ?: return finish()

        val google = request.accountTypes.orEmpty().any { it == GOOGLE_PROVIDER || it == IdentityProviders.GOOGLE }
        if (!google && !request.isEmailAddressIdentifierSupported) return finish()
        lifecycleScope.launch {
            try {
                val accounts = withContext(Dispatchers.IO) {
                    AccountManager.get(this@CredentialPickerActivity).getAccountsByType(DEFAULT_ACCOUNT_TYPE)
                        .filter { it.name != DEFAULT_ACCOUNT }.toTypedArray()
                }
                if (accounts.isEmpty()) return@launch complete(RESULT_NO_HINTS_AVAILABLE)
                showHints(caller, request, accounts, google)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Cannot load hints: ${e.javaClass.simpleName}")
                finish()
            }
        }
    }

    private fun showHints(caller: String, request: HintRequest, accounts: Array<Account>, google: Boolean) {
        val config = request.hintPickerConfig
        val items = if (config?.shouldShowAddAccountButton() == true) {
            accounts + Account(DEFAULT_ACCOUNT, DEFAULT_ACCOUNT_TYPE)
        } else accounts
        val binding = createAccountPicker(caller, items)
        when (config?.prompt) {
            Prompt.SIGN_IN -> binding.pickerTitle.setText(R.string.hint_picker_sign_in)
            Prompt.SIGN_UP -> binding.pickerTitle.setText(R.string.hint_picker_sign_up)
        }
        val list = binding.pickerList
        list.filterTouchesWhenObscured = true
        if (config?.shouldShowCancelButton() != false) {
            val other = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
                setText(R.string.hint_picker_other)
                setOnClickListener { if (list.isEnabled) complete(RESULT_OTHER_ACCOUNT) }
            }
            list.addFooterView(other, null, false)
        }
        list.setOnItemClickListener { _, _, position, _ ->
            if (!list.isEnabled) return@setOnItemClickListener
            val account = items.getOrNull(position) ?: return@setOnItemClickListener
            if (account.name == DEFAULT_ACCOUNT) return@setOnItemClickListener complete(RESULT_ADD_ACCOUNT)
            list.isEnabled = false
            binding.listProgressSpinner = true
            lifecycleScope.launch {
                try {
                    val credential = withContext(Dispatchers.IO) {
                        buildHint(caller, account, request, google)
                    }
                    if (credential == null) complete(RESULT_NO_HINTS_AVAILABLE)
                    else complete(RESULT_OK, Intent().putExtra(Credential.EXTRA_KEY, credential))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Cannot return hint: ${e.javaClass.simpleName}")
                    complete(RESULT_NO_HINTS_AVAILABLE)
                }
            }
        }
        setContentView(binding.root)
    }

    private fun buildHint(caller: String, account: Account, request: HintRequest, google: Boolean): Credential? {
        if (account !in AccountManager.get(this).getAccountsByType(DEFAULT_ACCOUNT_TYPE)) return null
        val builder = Credential.Builder(account.name).setName(PeopleManager.getDisplayName(this, account.name))
        if (google) builder.setAccountType(GOOGLE_PROVIDER)
        if (request.isIdTokenRequested) {
            val token = requestHintIdToken(account, caller, request.serverClientId, request.idTokenNonce)
            // A federated-only client may interpret a tokenless result as password registration.
            if (google && token == null && !request.isEmailAddressIdentifierSupported) return null
            if (token != null) builder.tokens = listOf(IdToken(GOOGLE_PROVIDER, token))
        }
        return builder.build()
    }

    private fun complete(code: Int, data: Intent? = null) {
        if (isFinishing || isDestroyed) return
        Log.d(TAG, "Hint result=$code")
        setResult(code, data)
        finish()
    }
}
