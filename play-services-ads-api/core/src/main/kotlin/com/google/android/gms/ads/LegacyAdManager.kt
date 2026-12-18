/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package com.google.android.gms.ads

import android.content.Context
import android.util.Log
import android.widget.FrameLayout
import com.google.android.gms.ads.internal.AdRequestParcel
import com.google.android.gms.ads.internal.appopen.client.IAppOpenAdLoadCallback
import com.google.android.gms.ads.internal.client.AdSizeParcel
import com.google.android.gms.ads.internal.client.IAdClickListener
import com.google.android.gms.ads.internal.client.IAdListener
import com.google.android.gms.ads.internal.client.IAdLoadCallback
import com.google.android.gms.ads.internal.client.IAdManager
import com.google.android.gms.ads.internal.client.IAppEventListener
import com.google.android.gms.ads.internal.client.IFullScreenContentCallback
import com.google.android.gms.ads.internal.client.IOnPaidEventListener
import com.google.android.gms.ads.internal.client.IVideoController
import com.google.android.gms.dynamic.IObjectWrapper
import com.google.android.gms.dynamic.ObjectWrapper

private const val TAG = "LegacyAdManager"

/**
 * Minimal [IAdManager] returned by [AdManagerCreatorImpl] for the banner/interstitial path.
 *
 * It is a non-null ad manager so the AdMob SDK keeps using microG's remote result. No ad is served:
 * [getView] returns an empty container, [loadAd] reports "no fill", [getAdSize]/[setAdSize] retain
 * the requested [AdSizeParcel], and the remaining listeners/getters are accepted but inert.
 */
internal class LegacyAdManager(
    private val context: Context?,
    @Volatile private var adSize: AdSizeParcel? = null,
) : IAdManager.Stub() {
    private val adView: FrameLayout? by lazy { context?.let { FrameLayout(it) } }
    private var adListener: IAdListener? = null
    private var appOpenAdLoadCallback: IAppOpenAdLoadCallback? = null

    override fun getView(): IObjectWrapper = ObjectWrapper.wrap(adView)
    override fun destroy() = Unit
    override fun loadAd(request: AdRequestParcel?): Boolean {
        Log.d(TAG, "loadAd")
        postNoFill(TAG) {
            appOpenAdLoadCallback?.onAdFailedToLoadWithAdError(it)
            appOpenAdLoadCallback?.onAdFailedToLoad(it.code)
        }
        postNoFill(TAG) { adListener?.onAdFailedToLoadWithAdError(it) }
        return false
    }
    override fun pause() = Unit
    override fun resume() = Unit
    override fun setAdListener(listener: IAdListener?) {
        adListener = listener
    }
    override fun setAppEventListener(listener: IAppEventListener?) = Unit
    override fun getAdSize(): AdSizeParcel? = adSize
    override fun setAdSize(adSize: AdSizeParcel?) {
        this.adSize = adSize
    }
    override fun setAdClickListener(listener: IAdClickListener?) = Unit
    override fun setManualImpressionFlag(flag: Int) = Unit
    override fun getVideoController(): IVideoController? = null
    override fun setManualImpressionsEnabled(enabled: Boolean) = Unit
    override fun setAppOpenAdLoadCallback(callback: IAppOpenAdLoadCallback?) {
        Log.d(TAG, "setAppOpenAdLoadCallback: callback=${callback != null}")
        appOpenAdLoadCallback = callback
    }
    override fun setOnPaidEventListener(listener: IOnPaidEventListener?) = Unit
    override fun loadAdWithCallback(request: AdRequestParcel?, callback: IAdLoadCallback?) {
        Log.d(TAG, "loadAdWithCallback: callback=${callback != null}")
        postNoFill(TAG) { error -> callback?.onAdFailedToLoad(error) }
    }
    override fun showInterstitial(activityWrapper: IObjectWrapper?) = Unit
    override fun setFullScreenContentCallback(callback: IFullScreenContentCallback?) = Unit
    override fun setStartTimestampMillis(timestampMillis: Long) = Unit
}
