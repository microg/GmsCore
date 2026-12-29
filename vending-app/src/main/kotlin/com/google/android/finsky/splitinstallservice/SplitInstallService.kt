/**
 * SPDX-FileCopyrightText: 2024 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.finsky.splitinstallservice

import android.content.Context
import android.content.Intent
import android.os.Build.VERSION.SDK_INT
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.android.vending.VendingPreferences
import com.google.android.play.core.splitinstall.protocol.ISplitInstallService
import com.google.android.play.core.splitinstall.protocol.ISplitInstallServiceCallback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.microg.gms.common.PackageUtils
import org.microg.gms.profile.ProfileManager
import org.microg.vending.splitinstall.SplitInstallJobService

class SplitInstallService : LifecycleService() {

    private lateinit var splitInstallManager: SplitInstallManager

    override fun onCreate() {
        super.onCreate()
        ProfileManager.ensureInitialized(this)
        splitInstallManager = SplitInstallManager(this)
        if (SDK_INT >= 21) SplitInstallJobService.schedule(this)
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return SplitInstallServiceImpl(splitInstallManager, this, lifecycle).asBinder()
    }
}

private class SplitInstallServiceImpl(private val installManager: SplitInstallManager, private val context: Context, override val lifecycle: Lifecycle) : ISplitInstallService.Stub(), LifecycleOwner {

    private fun requireSplits(splits: List<Bundle?>?): List<Bundle> = splits?.map { it ?: throw SplitInstallException(ERROR_INVALID_REQUEST) } ?: throw SplitInstallException(ERROR_INVALID_REQUEST)

    override fun startInstall(targetPackage: String?, splits: List<Bundle?>?, bundle0: Bundle?, callback: ISplitInstallServiceCallback?) =
        runWithSplitInstallCallback("startInstall", targetPackage, callback) { packageName ->
            var requestedId = 0
            installManager.startInstall(packageName, requireSplits(splits)) { sessionId ->
                requestedId = sessionId
                dispatchCallback("onStartInstall", sessionId) { onStartInstall(sessionId, Bundle()) }
            }
            if (requestedId != 0 && SDK_INT >= 21) lifecycleScope.launch(Dispatchers.IO) {
                try {
                    installManager.runRequested(requestedId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(SPLIT_INSTALL_TAG, "On-demand split install worker stopped (${e.javaClass.simpleName})")
                }
            }
        }

    override fun completeInstalls(targetPackage: String?, sessionId: Int, bundle0: Bundle?, callback: ISplitInstallServiceCallback?) =
        runWithSplitInstallCallback("completeInstalls", targetPackage, callback, sessionId) { packageName ->
            val state = installManager.getSessionState(packageName, sessionId)
            dispatchCallback("onInstallCompleted", sessionId) { onInstallCompleted(sessionId, state) }
        }

    override fun cancelInstall(targetPackage: String?, sessionId: Int, bundle0: Bundle?, callback: ISplitInstallServiceCallback?) =
        runWithSplitInstallCallback("cancelInstall", targetPackage, callback, sessionId) { packageName ->
            installManager.cancelInstall(packageName, sessionId)
            dispatchCallback("onCancelInstall", sessionId) { onCancelInstall(sessionId, Bundle()) }
        }

    override fun getSessionState(targetPackage: String?, sessionId: Int, callback: ISplitInstallServiceCallback?) =
        runWithSplitInstallCallback("getSessionState", targetPackage, callback, sessionId) { packageName ->
            val state = installManager.getSessionState(packageName, sessionId)
            dispatchCallback("onGetSessionState", sessionId) { onGetSessionState(sessionId, state) }
        }

    override fun getSessionStates(targetPackage: String?, callback: ISplitInstallServiceCallback?) = runWithSplitInstallCallback("getSessionStates", targetPackage, callback) { packageName ->
        val states = installManager.getSessionStates(packageName)
        dispatchCallback("onGetSessionStates") { onGetSessionStates(states) }
    }

    override fun splitRemoval(targetPackage: String?, splits: List<Bundle?>?, bundle0: Bundle?, callback: ISplitInstallServiceCallback?) =
        runWithSplitInstallCallback("splitRemoval", targetPackage, callback) { packageName ->
            installManager.deferredUninstall(packageName, requireSplits(splits), languages = false)
            dispatchCallback("onDeferredUninstall") { onDeferredUninstall(Bundle()) }
        }

    override fun splitDeferred(targetPackage: String?, splits: List<Bundle?>?, bundle0: Bundle?, callback: ISplitInstallServiceCallback?) =
        runWithSplitInstallCallback("splitDeferred", targetPackage, callback) { packageName ->
            installManager.deferredInstall(packageName, requireSplits(splits))
            dispatchCallback("onDeferredInstall") { onDeferredInstall(Bundle()) }
        }

    override fun getSessionState2(targetPackage: String?, sessionId: Int, bundle0: Bundle?, callback: ISplitInstallServiceCallback?) = getSessionState(targetPackage, sessionId, callback)

    override fun getSessionStates2(targetPackage: String?, bundle0: Bundle?, callback: ISplitInstallServiceCallback?) = getSessionStates(targetPackage, callback)

    override fun getSplitsAppUpdate(targetPackage: String?, bundle0: Bundle?, callback: ISplitInstallServiceCallback?) =
        runWithSplitInstallCallback("getSplitsAppUpdate", targetPackage, callback) { sendError(this, ERROR_API_NOT_AVAILABLE) }

    override fun completeInstallAppUpdate(targetPackage: String?, bundle0: Bundle?, callback: ISplitInstallServiceCallback?) =
        runWithSplitInstallCallback("completeInstallAppUpdate", targetPackage, callback) { sendError(this, ERROR_API_NOT_AVAILABLE) }

    override fun languageSplitInstall(targetPackage: String?, splits: List<Bundle?>?, bundle0: Bundle?, callback: ISplitInstallServiceCallback?) =
        runWithSplitInstallCallback("languageSplitInstall", targetPackage, callback) { packageName ->
            installManager.deferredInstall(packageName, requireSplits(splits), languages = true)
            dispatchCallback("onDeferredLanguageInstall") { onDeferredLanguageInstall(Bundle()) }
        }

    override fun languageSplitUninstall(targetPackage: String?, splits: List<Bundle?>?, bundle0: Bundle?, callback: ISplitInstallServiceCallback?) =
        runWithSplitInstallCallback("languageSplitUninstall", targetPackage, callback) { packageName ->
            installManager.deferredUninstall(packageName, requireSplits(splits), languages = true)
            dispatchCallback("onDeferredLanguageUninstall") { onDeferredLanguageUninstall(Bundle()) }
        }

    private fun runWithSplitInstallCallback(
        method: String, targetPackage: String?, callback: ISplitInstallServiceCallback?, sessionId: Int? = null, block: suspend ISplitInstallServiceCallback.(String) -> Unit
    ) {
        if (callback == null) {
            Log.d(SPLIT_INSTALL_TAG, "Split request ignored: method=$method, missing callback")
            return
        }
        val packageName = try {
            targetPackage?.let { PackageUtils.getAndCheckCallingPackage(context, it) }
        } catch (e: SecurityException) {
            null
        }
        if (packageName == null) {
            Log.d(SPLIT_INSTALL_TAG, "Split request rejected: method=$method, caller package mismatch or missing")
            sendError(callback, ERROR_ACCESS_DENIED)
            return
        }
        if (SDK_INT < 21) {
            Log.d(SPLIT_INSTALL_TAG, "Split request unavailable: method=$method, sdk=$SDK_INT")
            sendError(callback, ERROR_API_NOT_AVAILABLE)
            return
        }
        if (!VendingPreferences.isSplitInstallEnabled(context)) {
            Log.w(SPLIT_INSTALL_TAG, "$method rejected for $packageName, service is disabled")
            sendError(callback, ERROR_API_NOT_AVAILABLE)
            return
        }
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                callback.block(packageName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SplitInstallException) {
                Log.d(SPLIT_INSTALL_TAG, "Split request failed: method=$method, session=$sessionId, error=${e.errorCode}")
                sendError(callback, e.errorCode)
            } catch (e: Exception) {
                Log.w(SPLIT_INSTALL_TAG, "$method failed for $packageName (${e.javaClass.simpleName})")
                sendError(callback, ERROR_INTERNAL)
            }
        }
    }

    private inline fun dispatchCallback(operation: String, sessionId: Int? = null, block: () -> Unit) {
        runCatching(block).onFailure { error ->
            Log.d(SPLIT_INSTALL_TAG, "Split callback failed: operation=$operation, session=$sessionId, exception=${error.javaClass.simpleName}")
        }
    }

    private fun sendError(callback: ISplitInstallServiceCallback, code: Int) {
        dispatchCallback("onError($code)") { callback.onError(Bundle().apply { putInt("error_code", code) }) }
    }
}
