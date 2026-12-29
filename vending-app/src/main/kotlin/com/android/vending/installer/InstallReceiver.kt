package com.android.vending.installer

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.PendingIntentCompat
import com.google.android.finsky.splitinstallservice.SPLIT_INSTALL_TAG

private const val ACTION_SPLIT_INSTALL_DISMISS = "com.android.vending.ACTION_SPLIT_INSTALL_DISMISS"

@RequiresApi(21)
private fun Context.splitInstallDismissIntent(splitSessionId: Int, nativeId: Int, attempt: String, flags: Int): PendingIntent? {
    val intent = Intent(this, InstallReceiver::class.java).setAction(ACTION_SPLIT_INSTALL_DISMISS)
        .setData(splitInstallCallbackData(ACTION_SPLIT_INSTALL_DISMISS, splitSessionId, attempt))
        .putExtra(SessionResultReceiver.KEY_SPLIT_SESSION_ID, splitSessionId)
        .putExtra(SessionResultReceiver.KEY_SPLIT_ATTEMPT, attempt)
        .putExtra(SESSION_ID, nativeId)
    return PendingIntentCompat.getBroadcast(this, nativeId, intent, flags, false)
}

@RequiresApi(21)
internal fun Context.createSplitInstallDismissIntent(splitSessionId: Int, nativeId: Int, attempt: String): PendingIntent =
    checkNotNull(splitInstallDismissIntent(splitSessionId, nativeId, attempt, PendingIntent.FLAG_UPDATE_CURRENT))

@RequiresApi(21)
internal fun Context.cancelSplitInstallDismissIntent(splitSessionId: Int, nativeId: Int, attempt: String) {
    splitInstallDismissIntent(splitSessionId, nativeId, attempt, PendingIntent.FLAG_NO_CREATE)?.cancel()
}

@RequiresApi(21)
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_SPLIT_INSTALL_DISMISS) {
            val splitSessionId = intent.getIntExtra(SessionResultReceiver.KEY_SPLIT_SESSION_ID, -1)
            val nativeId = intent.getIntExtra(SESSION_ID, -1)
            val attempt = intent.getStringExtra(SessionResultReceiver.KEY_SPLIT_ATTEMPT) ?: run {
                Log.d(SPLIT_INSTALL_TAG, "Split confirmation dismissal ignored: session=$splitSessionId, nativeId=$nativeId, missing attempt")
                return
            }
            if (splitSessionId > 0 && nativeId >= 0 && intent.data == splitInstallCallbackData(ACTION_SPLIT_INSTALL_DISMISS, splitSessionId, attempt)) {
                handleSplitInstallCallback(context) { cancelNativeSession(splitSessionId, nativeId, attempt) }
            } else {
                Log.d(SPLIT_INSTALL_TAG, "Split confirmation dismissal ignored: session=$splitSessionId, nativeId=$nativeId, callback identity mismatch")
            }
            return
        }
        Log.d(TAG, "onReceive: " + intent.action)
        val sessionId = intent.getIntExtra(SESSION_ID, -1)
        Log.d(TAG, "onReceive sessionId: $sessionId")
        if (intent.action == VENDING_INSTALL_ACTION) {
            if (sessionId != -1) {
                val packageInstaller = context.packageManager.packageInstaller
                var session: PackageInstaller.Session? = null
                session = packageInstaller.openSession(sessionId)
                Log.d(TAG, "onReceive: $session")
                val pendingIntent = intent.getParcelableExtra<PendingIntent>(SESSION_RESULT_RECEIVER_INTENT)
                if (pendingIntent != null) {
                    session.commit(pendingIntent.intentSender)
                }
            }
        } else if (intent.action == VENDING_INSTALL_DELETE_ACTION) {
            if (sessionId != -1) {
                val packageInstaller = context.packageManager.packageInstaller
                val session = packageInstaller.openSession(sessionId)
                session.abandon()
            }
        }
    }
}
