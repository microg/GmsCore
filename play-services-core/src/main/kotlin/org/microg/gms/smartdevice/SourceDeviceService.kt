/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.smartdevice

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.app.PendingIntent
import android.content.Intent
import android.os.*
import android.provider.Settings
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import com.google.android.gms.smartdevice.d2d.*
import com.google.android.gms.smartdevice.d2d.internal.*
import org.microg.gms.BaseService
import org.microg.gms.common.GmsService
import org.microg.gms.smartdevice.fido.SourceAccountAuthenticator
import org.microg.gms.smartdevice.fido.TransferAccountPreparation
import org.microg.gms.cryptauth.sendDeviceScreenlockState
import kotlinx.coroutines.runBlocking
import org.microg.gms.wearable.d2d.D2dStream
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.*
import android.util.Base64

class SourceDeviceService : BaseService("SourceDevice", GmsService.SMARTDEVICE_D2D_SOURCE_DEVICE, GmsService.SMARTDEVICE_SOURCE_DIRECT_TRANSFER) {
    private val executor = Executors.newSingleThreadExecutor()
    private var active: Transfer? = null
    override fun handleServiceRequest(callback: IGmsCallbacks, request: GetServiceRequest, service: GmsService) {
        if (Build.VERSION.SDK_INT < 24) {
            if (service == GmsService.SMARTDEVICE_SOURCE_DIRECT_TRANSFER) {
                callback.onPostInitCompleteWithConnectionInfo(CommonStatusCodes.ERROR, null, com.google.android.gms.common.internal.ConnectionInfo())
            } else callback.onPostInitComplete(CommonStatusCodes.ERROR, null, Bundle())
            return
        }
        val ownerUid = android.os.Binder.getCallingUid()
        val packageName = org.microg.gms.common.PackageUtils.getAndCheckCallingPackage(this, request.packageName)
        SourceTransferCallers.assertAllowed(this, service, packageName)
        val legacy = object : ISourceDeviceService.Stub() {
            override fun getBootstrappableAccounts(call: ISourceDeviceCallbacks) {
                if (android.os.Binder.getCallingUid() != ownerUid) throw SecurityException("SourceDevice caller changed")
                call.onBootstrappableAccountsResult(Status.SUCCESS, AccountManager.get(this@SourceDeviceService).getAccountsByType("com.google").map { BootstrapAccount(it.name, it.type) })
            }
            override fun abortDirectTransfer(call: ISourceDeviceCallbacks) {
                if (android.os.Binder.getCallingUid() != ownerUid) throw SecurityException("SourceDevice caller changed")
                val transfer = synchronized(this@SourceDeviceService) {
                    if (active != null && active?.ownerUid != ownerUid) throw SecurityException("Transfer belongs to another caller")
                    active.also { active = null }
                }
                transfer?.close()
                call.onAbortDirectTransferResult(Status(if (transfer == null) 10565 else 0))
            }
            override fun startDirectTransfer(call: ISourceDeviceCallbacks, config: BootstrapConfigurations, pipes: Array<ParcelFileDescriptor>, listener: IDirectTransferListener) {
                val accounts = config.bootstrapAccounts.orEmpty().map { Account(it.name, it.type) }
                if (android.os.Binder.getCallingUid() != ownerUid) throw SecurityException("SourceDevice caller changed")
                val available = AccountManager.get(this@SourceDeviceService).getAccountsByType("com.google").toSet()
                if (pipes.size != 2 || accounts.isEmpty() || !available.containsAll(accounts)) {
                    pipes.forEach { it.close() }; call.onStartDirectTransferResult(Status(10)); return
                }
                val transfer = Transfer(ownerUid, accounts, pipes, listener)
                synchronized(this@SourceDeviceService) {
                    if (active != null) { transfer.close(); call.onStartDirectTransferResult(Status(10561)); return }
                    active = transfer
                }
                try {
                    call.onStartDirectTransferResult(Status.SUCCESS)
                    executor.execute { transfer.run() }
                } catch (error: Exception) {
                    synchronized(this@SourceDeviceService) { if (active === transfer) active = null }
                    transfer.close()
                    throw error
                }
            }
        }
        if (service == GmsService.SMARTDEVICE_SOURCE_DIRECT_TRANSFER) {
            val modern = object : com.google.android.gms.smartdevice.directtransfer.internal.ISourceDirectTransferService.Stub() {
                override fun start(call: com.google.android.gms.smartdevice.directtransfer.internal.IDirectTransferCallback,
                    config: com.google.android.gms.smartdevice.directtransfer.DirectTransferConfigurations,
                    pipes: Array<ParcelFileDescriptor>, listener: IDirectTransferListener) {
                    if (config.userVerificationPreference != 0 || config.authenticatingUser != null ||
                        config.accountPickerOptions?.kidsOnboardingEnforced == true) {
                        pipes.forEach { it.close() }; call.onResult(Status(10)); return
                    }
                    val selected = config.bootstrapAccounts.orEmpty().ifEmpty {
                        if (config.accountPickerEnabled) AccountManager.get(this@SourceDeviceService).getAccountsByType("com.google").map { BootstrapAccount(it.name, it.type) } else emptyList()
                    }
                    val converted = BootstrapConfigurations().apply { bootstrapAccounts = ArrayList(selected) }
                    legacy.startDirectTransfer(object : org.microg.gms.smartdevice.SourceOperationCallbacks() {
                        override fun onStartDirectTransferResult(status: Status) { call.onResult(status) }
                    }, converted, pipes, listener)
                }
                override fun stop(call: com.google.android.gms.smartdevice.directtransfer.internal.IDirectTransferCallback) {
                    legacy.abortDirectTransfer(object : org.microg.gms.smartdevice.SourceOperationCallbacks() {
                        override fun onAbortDirectTransferResult(status: Status) { call.onResult(status) }
                    })
                }
            }
            callback.onPostInitCompleteWithConnectionInfo(0, modern.asBinder(), com.google.android.gms.common.internal.ConnectionInfo().apply {
                features = arrayOf(com.google.android.gms.common.Feature("source_direct_transfer_api", 1L))
            })
        } else callback.onPostInitComplete(0, legacy.asBinder(), Bundle())
    }
    override fun onDestroy() { synchronized(this) { active?.close(); active = null }; executor.shutdownNow(); super.onDestroy() }

    private inner class Transfer(val ownerUid: Int, val accounts: List<Account>, pipes: Array<ParcelFileDescriptor>, val listener: IDirectTransferListener) {
        private val stream = D2dStream(ParcelFileDescriptor.AutoCloseInputStream(pipes[0]), ParcelFileDescriptor.AutoCloseOutputStream(pipes[1]))
        @Volatile private var closed = false
        @Volatile private var ui: PendingIntent? = null
        @Volatile private var uiResult: CompletableFuture<Bundle>? = null
        @Volatile private var cancellationReceiver: ResultReceiver? = null
        fun close() {
            synchronized(this) { closed = true }
            uiResult?.completeExceptionally(IOException("Transfer canceled"))
            cancellationReceiver?.send(Activity.RESULT_CANCELED, Bundle())
            ui?.cancel()
            stream.close()
        }
        private fun payload() = JSONObject().put("protocolVersion", 3)
        private fun send(value: JSONObject) = stream.send(value.toString().toByteArray(Charsets.UTF_8))
        private fun receive(): JSONObject = TransferPayload.decode(stream.receive())
        private fun show(url: String? = null, modern: Boolean = true): Bundle {
            val result = CompletableFuture<Bundle>()
            val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                override fun onReceiveResult(code: Int, data: Bundle?) {
                    if (code == 1000) {
                        data?.classLoader = SourceTransferActivity::class.java.classLoader
                        cancellationReceiver = data?.getParcelable("cancellationReceiver")
                        if (closed) cancellationReceiver?.send(Activity.RESULT_CANCELED, Bundle())
                        return
                    }
                    if (code == Activity.RESULT_OK) result.complete(data ?: Bundle()) else result.completeExceptionally(IOException("Transfer canceled"))
                }
            }
            val intent = Intent(this@SourceDeviceService, SourceTransferActivity::class.java)
                .putExtra("receiver", receiver).putExtra("modern", modern)
                .putStringArrayListExtra("accounts", ArrayList(accounts.map { it.name }))
            if (url != null) intent.putExtra("url", url)
            val pending = PendingIntent.getActivity(this@SourceDeviceService, System.identityHashCode(this), intent, PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE)
            // Registration and close() share this monitor: either close() sees the UI, or the UI is never published.
            synchronized(this) {
                if (closed) { pending.cancel(); throw IOException("Transfer canceled") }
                uiResult = result
                ui = pending
            }
            listener.onShowUi(pending)
            return try { result.get(5, TimeUnit.MINUTES) } finally {
                cancellationReceiver?.send(Activity.RESULT_CANCELED, Bundle())
                cancellationReceiver = null
                uiResult = null
            }
        }
        fun run() {
            try {
                val handshake = stream.negotiateSource()
                // Explicitly unverified stock-compatible transport, not verified UKEY2.
                stream.setVerifiedConnection(handshake.completeUnverifiedHandshake())
                val options = receive().getJSONObject("bootstrapOptions")
                val config = JSONObject().put("supportsUnencryptedCommunication", false).put("hasUserConfirmed", false)
                    .put("maxPacketSize", 32768).put("optionFlagSetIndicators", 2).put("optionFlags", 0).put("hideSkipAccount", false)
                    .put("deviceDetails", JSONObject().put("gmsVersion", com.google.android.gms.BuildConfig.VERSION_CODE)
                        .put("hasLockscreen", (getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager).isDeviceSecure)
                        .put("useEnrollment2", true).put("hasConnectivity", true).put("isSourceIos", false)
                        .put("deviceFingerprint", Build.FINGERPRINT).put("model", Build.MODEL).put("deviceType", 1)
                        .put("androidId", java.lang.Long.parseUnsignedLong(Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID), 16)))
                send(payload().put("bootstrapConfigurations", config))
                if (options.optBoolean("supportsPacketMode")) stream.enablePacketMode(options.getInt("maxPacketSize"))
                val consent = show()
                val flags = options.optLong("optionFlags")
                val modern = flags and (1L shl 11) != 0L && flags and (1L shl 13) != 0L
                if (modern) {
                    TransferAccountPreparation.prepare(this@SourceDeviceService, accounts) { account ->
                        if (closed) throw IOException("Transfer canceled")
                        runBlocking { sendDeviceScreenlockState(account) }
                    }
                    if (closed) throw IOException("Transfer canceled")
                }
                val authenticator = if (modern) SourceAccountAuthenticator.afterUserConfirmation(this@SourceDeviceService, accounts, consent.getBoolean("verified")) else null
                val legacy = org.microg.gms.smartdevice.legacy.LegacyAccountBootstrap(this@SourceDeviceService)
                if (modern) send(payload().put("bootstrapState", 5).put("secondDeviceAuthPayload", JSONObject().put("bootstrapAccounts", JSONArray(accounts.map { JSONObject().put("name", it.name).put("type", it.type) }))))
                else send(payload().put("accountBootstrapPayload", JSONObject().put("userBootstrapInfos", JSONArray(accounts.map { legacy.bootstrapInfo(it) }))))
                send(payload().put("blockstorePayload", JSONObject()))
                var results: Array<AccountTransferResult>? = null
                while (!closed) {
                    val incoming = receive()
                    val auth = incoming.optJSONObject("secondDeviceAuthPayload")
                    if (auth?.has("fidoMessage") == true) {
                        val reply = (authenticator ?: throw IOException("Unexpected modern authentication")).handle(Base64.decode(auth.getString("fidoMessage"), Base64.DEFAULT))
                        send(payload().put("secondDeviceAuthPayload", JSONObject().put("fidoMessage", Base64.encodeToString(reply, Base64.NO_WRAP))))
                    }
                    val fallback = auth?.optJSONArray("startSessionResponses")
                    if (fallback != null) {
                        val completed = JSONArray()
                        for (i in 0 until fallback.length()) {
                            val item = fallback.getJSONObject(i)
                            if (accounts.none { it.name == item.getString("accountIdentifier") }) throw IOException("Unexpected fallback account")
                            show(item.getString("sourceFallbackUrl"))
                            completed.put(JSONObject().put("accountIdentifier", item.getString("accountIdentifier")).put("targetSessionId", item.getString("targetSessionId")))
                        }
                        send(payload().put("bootstrapState", 6).put("secondDeviceAuthPayload", JSONObject().put("startSessionResponses", completed)))
                    }
                    incoming.optJSONObject("accountBootstrapPayload")?.let { bootstrap ->
                        bootstrap.optJSONArray("challenges")?.let { challenges ->
                            for (i in 0 until challenges.length()) {
                                val challenge = challenges.getJSONObject(i)
                                val account = accounts.singleOrNull { it.name == challenge.getString("accountIdentifier") } ?: throw IOException("Unexpected challenge account")
                                val signals = org.microg.gms.smartdevice.legacy.LegacyAccountBootstrap.SourceSignals(
                                    org.microg.gms.checkin.LastCheckinInfo.read(this@SourceDeviceService).androidId,
                                    Build.DEVICE, Build.MODEL, Build.VERSION.SDK_INT, com.google.android.gms.BuildConfig.VERSION_CODE.toLong(),
                                    (getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager).isDeviceSecure,
                                    true, -1L, -1L, null, "", 0)
                                send(legacy.exchangeAssertions(account, challenge, signals).put("protocolVersion", 3))
                            }
                        }
                        bootstrap.optJSONArray("userCredentials")?.let { credentials ->
                            val checkpoints = JSONArray()
                            for (i in 0 until credentials.length()) {
                                val credential = credentials.getJSONObject(i)
                                val name = credential.getString("accountIdentifier")
                                if (accounts.none { it.name == name }) throw IOException("Unexpected credential account")
                                val fallbackUrl = credential.optString("fallbackUrl")
                                if (fallbackUrl.isNotEmpty()) {
                                    val result = show(fallbackUrl, false)
                                    checkpoints.put(JSONObject().put("accountIdentifier", name).put("sessionCheckpoint", result.getString("checkpoint")))
                                }
                            }
                            if (checkpoints.length() > 0) send(payload().put("accountBootstrapPayload", JSONObject().put("exchangeSessionCheckpointsForUserCredentialsRequest", JSONObject().put("sessionCheckpoints", checkpoints))))
                        }
                    }
                    incoming.optJSONArray("accountTransferResults")?.let { array ->
                        results = Array(array.length()) { i ->
                            val entry = array.getJSONObject(i); val account = entry.getJSONObject("bootstrapAccount")
                            if (accounts.none { it.name == account.getString("name") && it.type == account.getString("type") }) throw IOException("Unexpected transfer result account")
                            AccountTransferResult().apply { this.account = BootstrapAccount(account.getString("name"), account.getString("type")); result = entry.getInt("RESULT") }
                        }
                    }
                    if (incoming.optInt("bootstrapState") == 2) {
                        val actual = results ?: throw IOException("Missing account transfer result")
                        if (actual.size != accounts.size || actual.any { it.result != 1 } || actual.map { it.account.name }.toSet().size != accounts.size) throw IOException("Account transfer did not succeed")
                        send(payload().put("bootstrapState", 2)); listener.onCompleted(actual); return
                    }
                }
            } catch (error: Exception) {
                if (!closed) listener.onError(10564, if (error is TransferAccountPreparation.EnrollmentUnavailableException)
                    "Account transfer enrollment unavailable. Check microG device registration and cloud messaging, then retry."
                    else "Account transfer failed: " + error.javaClass.simpleName)
            } finally {
                close(); synchronized(this@SourceDeviceService) { if (active === this) active = null }
            }
        }
    }
}
