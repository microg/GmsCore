/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.smartdevice

import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.net.Uri
import java.util.concurrent.atomic.AtomicBoolean
import androidx.webkit.ProcessGlobalConfig
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Non-exported consent and Google fallback UI. Never treats a session ID as authorization. */
class SourceTransferActivity : Activity() {
    companion object {
        private var profileConfigured = false

        @Synchronized
        private fun configureProfile(context: android.content.Context): Boolean {
            if (profileConfigured) return true
            if (!WebViewFeature.isStartupFeatureSupported(context, WebViewFeature.STARTUP_FEATURE_SET_DATA_DIRECTORY_SUFFIX)) return false
            // Must precede all WebView APIs; this activity alone runs in :wear_transfer.
            // https://developer.android.com/reference/androidx/webkit/ProcessGlobalConfig
            ProcessGlobalConfig.apply(ProcessGlobalConfig().setDataDirectorySuffix(context, "wear_transfer"))
            profileConfigured = true
            return true
        }
    }

    private var receiver: ResultReceiver? = null
    private var web: WebView? = null
    private val completed = AtomicBoolean()
    private var initialPageLoaded = false
    private var credentialPending = false
    private var destroyed = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        intent.setExtrasClassLoader(SourceDeviceService::class.java.classLoader)
        receiver = intent.getParcelableExtra("receiver")
        if (receiver == null) { finish(); return }
        val cancellation = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(code: Int, data: Bundle?) {
                if (!destroyed && code == RESULT_CANCELED) cancel()
            }
        }
        receiver?.send(1000, Bundle().apply { putParcelable("cancellationReceiver", cancellation) })
        // A recreated challenge must not inherit partial browser authorization state.
        // Cancel rather than replaying consent, clearing live cookies, or losing keyguard state.
        if (state != null) { cancel(); return }
        val fallback = intent.getStringExtra("url")
        if (fallback != null) { openFallback(fallback); return }
        AlertDialog.Builder(this)
            .setTitle("Copy Google account to watch?")
            .setMessage("Allow the connected watch to receive the selected account? This encrypted connection has not independently verified the watch's identity.\n\n" + intent.getStringArrayListExtra("accounts").orEmpty().joinToString("\n"))
            .setPositiveButton("Continue") { _, _ -> confirmCredential() }
            .setNegativeButton("Cancel") { _, _ -> cancel() }
            .setOnCancelListener { cancel() }.show()
    }

    private fun confirmCredential() {
        val keyguard = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        if (!keyguard.isDeviceSecure) { complete(Bundle().apply { putBoolean("verified", false) }); return }
        val confirm = keyguard.createConfirmDeviceCredentialIntent("Confirm account transfer", "Unlock to authorize copying your account to the watch")
        if (confirm == null) { cancel(); return }
        credentialPending = true
        startActivityForResult(confirm, 1)
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request != 1 || !credentialPending) { cancel(); return }
        credentialPending = false
        if (result == RESULT_OK) complete(Bundle().apply { putBoolean("verified", true) }) else cancel()
    }

    private fun trusted(url: String): Boolean {
        val uri = Uri.parse(url)
        return uri.scheme == "https" && uri.host == "accounts.google.com" && uri.userInfo == null && (uri.port == -1 || uri.port == 443)
    }

    private fun challengeUrl(url: String): Boolean {
        if (!trusted(url)) return false
        val uri = Uri.parse(url)
        return uri.path == "/v3/signin/continue" &&
            uri.getQueryParameters("flowName").let { it.isNotEmpty() && it.all { name -> name == "SecondDeviceFallbackAndroid" } }
    }

    private fun openFallback(url: String) {
        val modern = intent.getBooleanExtra("modern", false)
        val valid = if (modern) challengeUrl(url) else trusted(url) && Uri.parse(url).path == "/BootstrapFallback"
        if (!valid || Uri.parse(url).getQueryParameters("wv_action").isNotEmpty()) { cancel(); return }
        if (!configureProfile(this)) { cancel(); return }
        val view = WebView(this)
        web = view
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        if (modern && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addWebMessageListener(view, "microgTransfer", setOf("https://accounts.google.com")) { _, message, origin, mainFrame, _ ->
                if (mainFrame && origin.toString() == "https://accounts.google.com" && initialPageLoaded && message.data == "finishChallenge") complete(Bundle())
            }
            WebViewCompat.addDocumentStartJavaScript(view,
                "if(window===window.top){window.mm={finishChallenge:function(){microgTransfer.postMessage('finishChallenge');}};}",
                setOf("https://accounts.google.com"))
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                return navigate(request.url.toString())
            }
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = navigate(url)
            override fun onPageFinished(view: WebView, url: String) {
                if (!trusted(url)) { cancel(); return }
                if (!initialPageLoaded) {
                    // Google redirects the modern start URL straight to its challenge page (e.g. /v3/signin/challenge/pwd),
                    // so the first finished page may be any accounts.google.com page; only the legacy flow has a fixed path.
                    val expected = modern || Uri.parse(url).path == "/BootstrapFallback"
                    if (!expected || Uri.parse(url).getQueryParameters("wv_action").isNotEmpty()) { cancel(); return }
                    initialPageLoaded = true
                }
                if (!intent.getBooleanExtra("modern", false)) {
                    val checkpoint = CookieManager.getInstance().getCookie(url)?.split(';')
                        ?.map { it.trim() }?.firstOrNull { it.startsWith("GASC=") }?.substringAfter('=')
                    if (!checkpoint.isNullOrEmpty()) {
                        CookieManager.getInstance().setCookie(url, "GASC=; Max-Age=0; Path=/; Secure")
                        complete(Bundle().apply { putString("checkpoint", checkpoint) })
                    }
                }
            }
        }
        setContentView(view)
        CookieManager.getInstance().removeAllCookies { if (!destroyed && !isFinishing && !completed.get()) view.loadUrl(url) }
    }

    private fun navigate(url: String): Boolean {
        if (!trusted(url)) { cancel(); return true }
        val uri = Uri.parse(url)
        if (uri.getQueryParameters("wv_action").isNotEmpty()) {
            // Stock completes on wv_action=close at any accounts.google.com URL, but only after the challenge page loaded.
            if (!initialPageLoaded || uri.getQueryParameters("wv_action") != listOf("close") ||
                !intent.getBooleanExtra("modern", false)) { cancel(); return true }
            complete(Bundle()); return true
        }
        return false
    }

    private fun complete(data: Bundle) {
        if (completed.compareAndSet(false, true)) receiver?.send(RESULT_OK, data)
        finish()
    }
    private fun cancel() {
        if (credentialPending) {
            credentialPending = false
            finishActivity(1)
        }
        if (completed.compareAndSet(false, true)) receiver?.send(RESULT_CANCELED, Bundle())
        finish()
    }
    override fun onBackPressed() = cancel()
    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putBoolean("challengeActive", true)
    }
    override fun onDestroy() {
        destroyed = true
        web?.apply { stopLoading(); destroy() }
        // Recreation ends this session; its replacement will also fail closed.
        if (isChangingConfigurations && completed.compareAndSet(false, true)) receiver?.send(RESULT_CANCELED, Bundle())
        if (isFinishing && !completed.get()) cancel()
        super.onDestroy()
    }
}
