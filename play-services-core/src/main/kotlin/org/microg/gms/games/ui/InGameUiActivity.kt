/**
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.games.ui

import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.R
import org.microg.gms.auth.AuthConstants
import org.microg.gms.games.EXTRA_ACCOUNT_KEY
import org.microg.gms.games.EXTRA_GAME_PACKAGE_NAME

private const val TAG = "InGameUiActivity"

class InGameUiActivity : AppCompatActivity() {
    @SuppressLint("CommitTransaction")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(R.style.ThemeTranslucentCommon)
        val callingPackageName = callingActivity?.packageName
        val clientPackageName = intent?.extras?.getString(EXTRA_GAME_PACKAGE_NAME)
        val accountKey = intent?.extras?.getString(EXTRA_ACCOUNT_KEY)
        val account = AccountManager.get(this).getAccountsByType(AuthConstants.DEFAULT_ACCOUNT_TYPE)
            .firstOrNull { Integer.toHexString(it.name.hashCode()) == accountKey }
        Log.d(TAG, "InGameUiActivity onCreate: callingPackageName:$callingPackageName clientPackageName:$clientPackageName")
        if (callingPackageName == null || clientPackageName == null || account == null || (callingPackageName != packageName && callingPackageName != clientPackageName)) {
            Log.d(TAG, "InGameUiActivity finishResult: params invalid")
            finish()
            return
        }

        val fragment = supportFragmentManager.findFragmentByTag(GamesUiFragment.TAG)
        if (fragment == null) {
            Log.d(TAG, "supportFragmentManager show")
            val gamesUiFragment = GamesUiFragment.newInstance(clientPackageName, account, intent)
            supportFragmentManager.beginTransaction()
                .add(gamesUiFragment, GamesUiFragment.TAG)
                .commitAllowingStateLoss()
        }
    }

}