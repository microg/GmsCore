/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.ads.signals

import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.os.RemoteException
import android.util.Log
import android.webkit.WebView
import com.google.android.gms.ads.internal.query.IUpdateUrlsCallback
import com.google.android.gms.ads.internal.signals.ISignalCallback
import com.google.android.gms.ads.internal.signals.ISignalGenerator
import com.google.android.gms.ads.internal.signals.ReportingInfoParcel
import com.google.android.gms.ads.internal.signals.SignalConfigurationParcel
import com.google.android.gms.dynamic.IObjectWrapper
import com.google.android.gms.dynamic.ObjectWrapper
import org.microg.gms.utils.warnOnTransactionIssues
import java.util.Collections
import java.util.WeakHashMap

private const val TAG = "AdsSignalGenerator"

internal class SignalGeneratorImpl : ISignalGenerator.Stub() {
    override fun generateSignals(context: IObjectWrapper?, configuration: SignalConfigurationParcel?, callback: ISignalCallback?) {
        Log.d(TAG, "generateSignals: format=${configuration?.adFormat}")
        try {
            callback?.onFailure(SIGNALS_UNSUPPORTED)
        } catch (e: RemoteException) {
            Log.w(TAG, "generateSignals: callback failed", e)
        }
    }

    override fun reportTouchEvent(motionEvent: IObjectWrapper?) = Unit

    override fun updateImpressionUrls(urls: List<Uri>?, adView: IObjectWrapper?, callback: IUpdateUrlsCallback?) =
        returnUrlsUnchanged("updateImpressionUrls", urls, callback)

    override fun updateClickUrl(urls: List<Uri>?, adView: IObjectWrapper?, callback: IUpdateUrlsCallback?) =
        returnUrlsUnchanged("updateClickUrl", urls, callback)

    override fun setReportingInfo(reportingInfo: ReportingInfoParcel?) = Unit

    override fun recordImpression(urls: List<Uri>?, adView: IObjectWrapper?, callback: IUpdateUrlsCallback?) =
        returnUrlsUnchanged("recordImpression", urls, callback)

    override fun recordClick(urls: List<Uri>?, adView: IObjectWrapper?, callback: IUpdateUrlsCallback?) =
        returnUrlsUnchanged("recordClick", urls, callback)

    override fun registerCustomTabsSession(context: IObjectWrapper?, client: IObjectWrapper?, origin: String?, callback: IObjectWrapper?): IObjectWrapper? = null

    private fun returnUrlsUnchanged(method: String, urls: List<Uri>?, callback: IUpdateUrlsCallback?) {
        try {
            if (urls == null) callback?.onFailure("Internal error.") else callback?.onSuccess(urls)
        } catch (e: RemoteException) {
            Log.w(TAG, "$method: callback failed", e)
        }
    }

    override fun registerWebView(webView: IObjectWrapper?) {
        val view = runCatching { ObjectWrapper.unwrap(webView) as? WebView }.getOrNull()
        if (view == null) {
            Log.w(TAG, "registerWebView: not a WebView")
            return
        }
        val looper = if (Build.VERSION.SDK_INT >= 28) view.webViewLooper else Looper.getMainLooper()
        if (Looper.myLooper() == looper) registerOnViewThread(view)
        else Handler(looper).post { registerOnViewThread(view) }
    }

    private fun registerOnViewThread(view: WebView) {
        synchronized(registeredViews) {
            if (view in registeredViews) return
            try {
                view.addJavascriptInterface(TaggingLibraryJsInterface(view), "gmaSdk")
                registeredViews.add(view)
            } catch (e: RuntimeException) {
                Log.w(TAG, "registerWebView: WebView rejected the interface", e)
            }
        }
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        warnOnTransactionIssues(code, reply, flags, TAG) { super.onTransact(code, data, reply, flags) }

    companion object {
        private val registeredViews: MutableSet<WebView> = Collections.newSetFromMap(WeakHashMap())
    }
}
