/*
 * SPDX-FileCopyrightText: 2023 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.signin

import android.accounts.Account
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.R
import com.google.android.gms.databinding.SigninPickerBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.microg.gms.auth.AuthConstants.DEFAULT_ACCOUNT
import org.microg.gms.people.PeopleManager
import org.microg.gms.utils.getApplicationLabel

/** Shared presentation only. Sign-in and credential hints have different result contracts. */
internal fun AppCompatActivity.createAccountPicker(packageName: String, accounts: Array<Account>): SigninPickerBinding {
    val binding = SigninPickerBinding.inflate(layoutInflater)
    binding.appName = packageManager.getApplicationLabel(packageName).toString()
    binding.appIcon = packageManager.getApplicationIcon(packageName)
    binding.pickerList.adapter = object : ArrayAdapter<Account>(this, 0, accounts) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView ?: layoutInflater.inflate(R.layout.signin_account_row, parent, false)
            getItem(position)?.let { bindAccountRow(row, it) }
            return row
        }
    }
    return binding
}

internal fun AppCompatActivity.bindAccountRow(root: View, account: Account) {
    val photo = root.findViewById<ImageView>(R.id.account_photo)
    val name = root.findViewById<TextView>(R.id.account_display_name)
    val email = root.findViewById<TextView>(R.id.account_email)
    if (photo.tag == account) return
    photo.tag = account
    email.visibility = View.GONE
    if (account.name == DEFAULT_ACCOUNT) {
        photo.setImageResource(R.drawable.ic_add_account_alt)
        name.setText(R.string.signin_picker_add_account_label)
        return
    }
    photo.setImageResource(R.drawable.ic_generic_man)
    name.text = account.name
    lifecycleScope.launch {
        val displayName = withContext(Dispatchers.IO) {
            PeopleManager.getDisplayName(this@bindAccountRow, account.name)
        }
        if (photo.tag != account) return@launch
        if (!displayName.isNullOrBlank()) {
            name.text = displayName
            email.text = account.name
            email.visibility = View.VISIBLE
        }
        val avatar = withContext(Dispatchers.IO) {
            PeopleManager.getOwnerAvatarBitmap(this@bindAccountRow, account.name, true)
        }
        if (photo.tag == account && avatar != null) photo.setImageBitmap(avatar)
    }
}
