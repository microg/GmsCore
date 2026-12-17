/*
 * SPDX-FileCopyrightText: 2023 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.accountsettings.ui

import android.content.Context.TELEPHONY_SERVICE
import android.content.Intent
import android.content.Intent.URI_INTENT_SCHEME
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build.VERSION.SDK_INT
import android.provider.Settings
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebResourceErrorCompat
import androidx.webkit.WebViewClientCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.microg.gms.auth.AuthConstants
import org.microg.gms.auth.AuthManager
import org.microg.gms.auth.login.LoginActivity
import org.microg.gms.common.Constants.GMS_PACKAGE_NAME
import org.microg.gms.common.PackageUtils
import android.telephony.TelephonyManager
import java.net.URLEncoder
import java.util.Locale
import androidx.core.net.toUri

private const val TAG = "AccountSettingsWebView"

class WebViewHelper(private val activity: MainActivity, private val webView: WebView, private val allowedPrefixes: Set<String> = emptySet<String>()) {
    private var saveUserAvatar = false
    private lateinit var signupDesktopMode: SignupDesktopMode
    fun openWebView(url: String?, accountName: String?, callingPackage: String? = null) {
        prepareWebViewSettings(webView.settings, callingPackage)
        // Keep the complete prepared UA, including its account-settings suffix.
        val originalUserAgent = webView.settings.userAgentString
        signupDesktopMode = SignupDesktopMode(
            originalUserAgent,
            url,
            activity.resources.configuration.smallestScreenWidthDp >= 600,
            supportsSms = supportsSignupSms()
        )
        if (signupDesktopMode.mobileUserAgent != originalUserAgent) {
            // This must precede the first signup request, not reload a later step.
            webView.settings.userAgentString = signupDesktopMode.mobileUserAgent
            Log.i(TAG, "Signup tablet phone user agent enabled")
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                return activity.showFileChooser(fileChooserParams, filePathCallback)
            }
        }
        webView.webViewClient = object : WebViewClientCompat() {
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceErrorCompat) {
                Log.w(TAG, "Error loading: $error")
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (updateSignupUserAgent(url)) return
                webView.visibility = View.VISIBLE
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (!signupDesktopMode.canEnableForPage(url) && !signupDesktopMode.canDisableForPage(url)) return
                // History-only transitions need not produce onPageFinished.
                webView.evaluateJavascript(
                    "document.readyState === 'complete' && location.href === ${JSONObject.quote(url)}"
                ) { ready ->
                    if (ready == "true") updateSignupUserAgent(url)
                }
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (SDK_INT >= 21) {
                    val requestUrl = request?.url?.toString() ?: return super.shouldInterceptRequest(view, request)
                    try {
                        if (saveUserAvatar && isGoogleAvatarUrl(requestUrl)) {
                            activity.updateLocalAccountAvatar(requestUrl, accountName)
                            saveUserAvatar = false
                        }
                        val overrideUri = requestUrl.toUri()
                        if (overrideUri.getQueryParameter("source-path") == "/profile-picture/updating") {
                            saveUserAvatar = true
                        }
                    } catch (e: Exception) {
                        Log.d(TAG, "shouldInterceptRequest: error", e)
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                Log.d(TAG, "Navigating to $url")
                if (url.startsWith("intent:")) {
                    try {
                        val intent = Intent.parseUri(url, URI_INTENT_SCHEME)
                        if (intent.`package` == GMS_PACKAGE_NAME || PackageUtils.isGooglePackage(activity, intent.`package`)) {
                            // Only allow to start Google packages
                            activity.startActivity(intent)
                            return true
                        } else {
                            Log.w(TAG, "Ignoring request to start non-Google app")
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Error invoking intent", e)
                    }
                    return false
                }
                if (url.startsWith("sms:")) {
                    try {
                        val fixedUrl = url.replaceFirst("sms://", "sms:")
                        val intent = Intent(Intent.ACTION_VIEW, fixedUrl.toUri())
                        activity.startActivity(intent)
                        return true
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to open SMS", e)
                    }
                    return false
                }
                val overrideUri = url.toUri()
                if (overrideUri.path?.endsWith("/signin/identifier") == true) {
                    val intent = Intent(activity, LoginActivity::class.java).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    activity.startActivity(intent)
                    return true
                }
                if (overrideUri.path?.endsWith("/Logout") == true) {
                    val intent = Intent(Settings.ACTION_SYNC_SETTINGS).apply { putExtra(Settings.EXTRA_ACCOUNT_TYPES, arrayOf(AuthConstants.DEFAULT_ACCOUNT_TYPE)) }
                    activity.startActivity(intent)
                    return true
                }
                if (overrideUri.getQueryParameter(QUERY_GNOTS_ACTION) == ACTION_CLOSE || overrideUri.getQueryParameter(QUERY_WC_ACTION) == ACTION_CLOSE) {
                    accountName?.let { activity.updateVerifyNotification(it) }
                    activity.finishActivity()
                    return true
                }
                if (allowedPrefixes.isNotEmpty() && allowedPrefixes.none { url.startsWith(it) } && !signupDesktopMode.isVerificationLinkAllowed(url)) {
                    try {
                        // noinspection UnsafeImplicitIntentLaunch
                        val intent = Intent(Intent.ACTION_VIEW, overrideUri).apply { addCategory(Intent.CATEGORY_BROWSABLE) }
                        if (callingPackage?.let { PackageUtils.isGooglePackage(activity, it) } == true) {
                            try {
                                intent.`package` = GMS_PACKAGE_NAME
                                activity.startActivity(intent)
                            } catch (e: Exception) {
                                Log.w(TAG, "Error forwarding to GMS ", e)
                                intent.`package` = null
                                activity.startActivity(intent)
                            }
                        } else activity.startActivity(intent)
                    } catch (e: Exception) {
                        Log.w(TAG, "Error forwarding to browser", e)
                    }
                    activity.finishActivity()
                    return true
                }
                if (overrideUri.getQueryParameter("hl").isNullOrEmpty()) {
                    val urlWithLanguage = addLanguageParam(url)
                    if (urlWithLanguage != null) {
                        view.loadUrl(urlWithLanguage)
                        return true
                    }
                }
                return false
            }
        }

        val urlWithLanguage: String? = addLanguageParam(url)
        if (accountName != null) {
            activity.lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    openWebWithAccount(accountName, urlWithLanguage)
                }
            }
        } else {
            loadWebViewUrl(urlWithLanguage)
        }
    }

    private fun loadWebViewUrl(url: String?) {
        if (url != null) {
            webView.loadUrl(url)
        } else {
            activity.finishActivity()
        }
    }

    private fun supportsSignupSms(): Boolean {
        if (!activity.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) return false
        // The device-level SMS capability API is not available before API 21.
        if (SDK_INT < 21) return true
        val telephony = activity.getSystemService(TELEPHONY_SERVICE) as? TelephonyManager ?: return false
        return if (SDK_INT >= 35) {
            telephony.isDeviceSmsCapable
        } else {
            @Suppress("DEPRECATION")
            telephony.isSmsCapable
        }
    }

    private fun updateSignupUserAgent(url: String?): Boolean {
        Log.w(TAG, "updateSignupUserAgent: $url")
        if (url != webView.url) return false

        if (signupDesktopMode.disableForPage(url)) {
            webView.settings.userAgentString = signupDesktopMode.mobileUserAgent
            Log.w(TAG, "Signup mobile user agent restored")
            // Preserve a completed/back-navigation form without explicit reload.
            return false
        }
        if (!signupDesktopMode.enableForPage(url)) return false

        // Record activation before reloading so completion cannot loop.
        webView.settings.userAgentString = signupDesktopMode.userAgent
        Log.w(TAG, "Signup verification desktop user agent enabled")
        webView.reload()
        return true
    }

    private fun addLanguageParam(url: String?): String? {
        val language = Locale.getDefault().language
        return if (language.isNotEmpty()) {
            url?.toUri()?.buildUpon()?.appendQueryParameter("hl", language)?.toString()
        } else {
            url
        }
    }

    private fun openWebWithAccount(accountName: String, url: String?) {
        try {
            val service = "weblogin:continue=" + URLEncoder.encode(url, "utf-8")
            val authManager = AuthManager(activity, accountName, GMS_PACKAGE_NAME, service)
            val authUrl = authManager.requestAuthWithForegroundResolution(false)?.auth
            if (authUrl?.contains("WILL_NOT_SIGN_IN") == true) {
                throw RuntimeException("Would not sign in")
            }
            Log.d(TAG, "Opening $authUrl")
            webView.post {
                if (SDK_INT >= 21) {
                    CookieManager.getInstance().removeAllCookies {
                        loadWebViewUrl(authUrl)
                    }
                } else {
                    CookieManager.getInstance().removeAllCookie()
                    loadWebViewUrl(authUrl)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to get weblogin auth.", e)
            activity.finishActivity()
        }
    }

    private fun prepareWebViewSettings(settings: WebSettings, callingPackage:String?) {
        settings.javaScriptEnabled = true
        settings.setSupportMultipleWindows(false)
        settings.allowFileAccess = false
        settings.databaseEnabled = false
        settings.setNeedInitialFocus(false)
        settings.useWideViewPort = false
        settings.setSupportZoom(false)
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.userAgentString = "${settings.userAgentString} ${
            String.format(Locale.getDefault(), "OcIdWebView (%s)", JSONObject().apply {
                put("os", "Android")
                put("osVersion", SDK_INT)
                put("app", GMS_PACKAGE_NAME)
                put("callingAppId", callingPackage ?: "")
                put("isDarkTheme", activity.isNightMode())
            }.toString())
        }"
    }
}
