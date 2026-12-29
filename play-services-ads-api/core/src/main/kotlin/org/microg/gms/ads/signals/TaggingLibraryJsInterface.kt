/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.ads.signals

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.annotation.Keep
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.UUID

private const val TAG = "AdsTaggingLibrary"
internal const val SIGNALS_UNSUPPORTED = "Signal generation is not supported."

@Keep
internal class TaggingLibraryJsInterface(view: WebView) {
    private val viewRef = WeakReference(view)
    private val handler = Handler(checkNotNull(Looper.myLooper()))

    @JavascriptInterface
    fun getQueryInfo(): String {
        val id = UUID.randomUUID().toString()
        val message = JSONObject().put("paw_id", id).put("error", SIGNALS_UNSUPPORTED)
        handler.post {
            try {
                viewRef.get()?.evaluateJavascript("window.postMessage($message, '*');", null)
            } catch (e: RuntimeException) {
                Log.w(TAG, "getQueryInfo: WebView rejected the result", e)
            }
        }
        return id
    }

    @JavascriptInterface
    fun getClickSignals(input: String?): String = ""

    @JavascriptInterface
    fun getClickSignalsWithTimeout(input: String?, timeoutMillis: Int): String = ""

    @JavascriptInterface
    fun getViewSignals(): String = ""

    @JavascriptInterface
    fun getViewSignalsWithTimeout(timeoutMillis: Int): String = ""

    @JavascriptInterface
    fun recordClick(input: String?) = Unit

    @JavascriptInterface
    fun reportTouchEvent(input: String?) = Unit
}
