/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.accountsettings.ui

import android.util.Log
import java.net.URI
import java.net.URISyntaxException

/** SMS-capable devices use desktop mode from verification until returning to an earlier signup step. */
internal class SignupDesktopMode(
    originalUserAgent: String?,
    initialUrl: String? = null,
    isTablet: Boolean = false,
    private val supportsSms: Boolean
) {
    private val TAG = "SignupDesktopMode"
    val chromeVersion: String? = CHROME_VERSION.find(originalUserAgent.orEmpty())?.groupValues?.get(1)
    val mobileUserAgent: String? = originalUserAgent?.let { ua ->
        Log.w(TAG, "supportsSms: $supportsSms  isTablet:$isTablet")
        if (supportsSms && isTablet && chromeVersion != null &&
            SIGNUP_ENTRY_PAGES.any { matches(initialUrl, "accounts.google.com", it) } &&
            !MOBILE_SAFARI.containsMatchIn(ua)
        ) {
            ua.replaceFirst(" Safari/", " Mobile Safari/")
        } else {
            ua
        }
    }

    var isEnabled: Boolean = false
        private set

    val userAgent: String?
        get() = chromeVersion?.let {
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/$it Safari/537.36"
        }

    fun enableForPage(url: String?): Boolean {
        if (!canEnableForPage(url)) return false
        isEnabled = true
        return true
    }

    fun canEnableForPage(url: String?): Boolean =
        supportsSms && !isEnabled && chromeVersion != null && matches(url, "accounts.google.com", VERIFICATION_PAGE)

    fun disableForPage(url: String?): Boolean {
        if (!canDisableForPage(url)) return false
        isEnabled = false
        return true
    }

    fun canDisableForPage(url: String?): Boolean =
        isEnabled && MOBILE_SIGNUP_PAGES.any { matches(url, "accounts.google.com", it) }

    fun isVerificationLinkAllowed(url: String?): Boolean =
        isEnabled && matches(url, "accounts.link.google", VERIFICATION_LINK)

    private companion object {
        val CHROME_VERSION = Regex("""\bChrome/([0-9]+(?:\.[0-9]+){3})\b""")
        val MOBILE_SAFARI = Regex("""\bMobile(?:/\S+)?\s+Safari/""")
        val SIGNUP_ENTRY_PAGES = listOf("/signup", "/lifecycle/flows/signup")
        const val VERIFICATION_PAGE = "/lifecycle/steps/signup/crossflowverification/samedevice"
        const val VERIFICATION_LINK = "/signin/devicephoneverification/begin"
        val MOBILE_SIGNUP_PAGES = listOf(
            "/signup",
            "/lifecycle/steps/signup/name",
            "/lifecycle/steps/signup/birthdaygender",
            "/lifecycle/steps/signup/username",
            "/lifecycle/steps/signup/password"
        )

        fun matches(url: String?, host: String, path: String): Boolean {
            if (url == null) return false
            return try {
                val uri = URI(url)
                "https".equals(uri.scheme, ignoreCase = true) &&
                        host.equals(uri.host, ignoreCase = true) &&
                        uri.rawUserInfo == null &&
                        (uri.port == -1 || uri.port == 443) &&
                        path == uri.rawPath
            } catch (invalid: URISyntaxException) {
                false
            }
        }
    }
}
