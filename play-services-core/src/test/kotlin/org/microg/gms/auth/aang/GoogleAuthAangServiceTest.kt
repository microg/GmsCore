/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.aang

import android.Manifest
import android.accounts.Account
import android.accounts.AccountManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageInfo
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.util.Base64
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.google.android.gms.auth.aang.AppRestriction
import com.google.android.gms.auth.aang.AppRestrictionState
import com.google.android.gms.auth.aang.ErrorDetails
import com.google.android.gms.auth.aang.FetchAppRestrictionRequest
import com.google.android.gms.auth.aang.GetAccountsRequest
import com.google.android.gms.auth.aang.GetAccountsResponse
import com.google.android.gms.auth.aang.GetTokenRequest
import com.google.android.gms.auth.aang.GetTokenResponse
import com.google.android.gms.auth.aang.GoogleAccount
import com.google.android.gms.auth.aang.HasCapabilitiesRequest
import com.google.android.gms.auth.aang.internal.IGoogleAuthAangCallbacks
import com.google.android.gms.auth.aang.internal.IGoogleAuthAangService
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.api.internal.IStatusCallback
import com.google.android.gms.common.internal.ConnectionInfo
import com.google.android.gms.common.internal.GetServiceRequest
import com.google.android.gms.common.internal.IGmsCallbacks
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.microg.gms.auth.AskPermissionActivity
import org.microg.gms.auth.AuthConstants
import org.microg.gms.auth.AuthManager
import org.microg.gms.auth.AuthResponse
import org.microg.gms.auth.capabilities.HasCapabilitiesResult
import org.microg.gms.auth.capabilities.UserDataKeys
import org.microg.gms.common.GmsService
import org.microg.gms.settings.SettingsContract
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [VisibilityAwareShadowAccountManager::class])
class GoogleAuthAangServiceTest {

    private companion object {
        const val CLIENT_PKG = "com.example.client"
    }

    private lateinit var context: Application
    private lateinit var accountManager: AccountManager
    private lateinit var lifecycleOwner: TestLifecycleOwner
    private lateinit var serviceImpl: GoogleAuthAangServiceImpl

    @Before
    fun setUp() {
        VisibilityAwareShadowAccountManager.resetVisibilities()
        context = RuntimeEnvironment.getApplication()
        accountManager = AccountManager.get(context)

        val uid = Binder.getCallingUid()
        val pkgInfo = PackageInfo().apply {
            packageName = CLIENT_PKG
            applicationInfo = android.content.pm.ApplicationInfo().apply {
                packageName = CLIENT_PKG
                this.uid = uid
            }
        }
        shadowOf(context.packageManager).installPackage(pkgInfo)
        shadowOf(context.packageManager).setPackagesForUid(uid, CLIENT_PKG)

        setAuthVisible(false)

        lifecycleOwner = TestLifecycleOwner()
        lifecycleOwner.registry.currentState = Lifecycle.State.STARTED
        serviceImpl = GoogleAuthAangServiceImpl(context, lifecycleOwner.lifecycle, CLIENT_PKG)
    }

    @After
    fun tearDown() {
        lifecycleOwner.registry.currentState = Lifecycle.State.DESTROYED
    }

    private fun setAuthVisible(visible: Boolean) {
        SettingsContract.setSettings(context, SettingsContract.Auth.getContentUri(context)) {
            put(SettingsContract.Auth.VISIBLE, visible)
        }
    }

    private fun addAccount(
        email: String,
        gaiaId: String? = null,
        visibility: Int = AccountManager.VISIBILITY_VISIBLE
    ): Account {
        val account = Account(email, AuthConstants.DEFAULT_ACCOUNT_TYPE)
        shadowOf(accountManager).addAccount(account)
        if (gaiaId != null) {
            accountManager.setUserData(account, AuthConstants.GOOGLE_USER_ID, gaiaId)
        }
        accountManager.setAccountVisibility(account, CLIENT_PKG, visibility)
        return account
    }

    @Test
    fun handleServiceRequestAdvertisesOnlyGoogleAuthApiFeatureAndReturnsWorkingBinder() {
        val service = Robolectric.buildService(GoogleAuthAangService::class.java).create().get()
        val statusRef = AtomicInteger(-1)
        val binderRef = AtomicReference<IBinder?>()
        val connInfoRef = AtomicReference<ConnectionInfo?>()

        val gmsCallback = object : IGmsCallbacks.Stub() {
            override fun onPostInitComplete(statusCode: Int, binder: IBinder?, params: Bundle?) {
                statusRef.set(statusCode)
                binderRef.set(binder)
            }

            override fun onAccountValidationComplete(statusCode: Int, params: Bundle?) {}

            override fun onPostInitCompleteWithConnectionInfo(
                statusCode: Int,
                binder: IBinder?,
                connectionInfo: ConnectionInfo?
            ) {
                statusRef.set(statusCode)
                binderRef.set(binder)
                connInfoRef.set(connectionInfo)
            }
        }

        val request = GetServiceRequest(GmsService.GOOGLE_AUTH_AANG.SERVICE_ID).apply {
            packageName = CLIENT_PKG
        }
        service.handleServiceRequest(gmsCallback, request, GmsService.GOOGLE_AUTH_AANG)

        assertEquals(CommonStatusCodes.SUCCESS, statusRef.get())
        assertNotNull(binderRef.get())
        val connectionInfo = connInfoRef.get()
        assertNotNull(connectionInfo)
        assertEquals(1, connectionInfo!!.features.size)
        assertEquals("google_auth_api", connectionInfo.features[0].name)
        assertEquals(1L, connectionInfo.features[0].version)

        val iface = IGoogleAuthAangService.Stub.asInterface(binderRef.get())
        assertNotNull(iface)
        val latch = CountDownLatch(1)
        val accountsStatus = AtomicReference<Status>()
        iface.getAccounts(object : IGoogleAuthAangCallbacks.Default() {
            override fun onGetAccounts(status: Status, response: GetAccountsResponse?) {
                accountsStatus.set(status)
                latch.countDown()
            }
        }, GetAccountsRequest(null, null, null, false, false))
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        assertTrue(accountsStatus.get().isSuccess)

        var securityThrown = false
        try {
            service.handleServiceRequest(
                gmsCallback,
                GetServiceRequest(GmsService.GOOGLE_AUTH_AANG.SERVICE_ID).apply { packageName = "com.other.spoofed" },
                GmsService.GOOGLE_AUTH_AANG
            )
        } catch (_: SecurityException) {
            securityThrown = true
        }
        assertTrue("Mismatched GetServiceRequest.packageName must be rejected", securityThrown)
    }

    @Test
    fun getAccountsReturnsNonBlankGaiaIdsEnforcesVisibilityAndIncludeRestricted() {
        val visibleAcc = addAccount("visible@example.com", gaiaId = "gaia-visible", visibility = AccountManager.VISIBILITY_VISIBLE)
        val userManagedAcc = addAccount("managed@example.com", gaiaId = null, visibility = AccountManager.VISIBILITY_USER_MANAGED_VISIBLE)
        val hiddenAcc = addAccount("hidden@example.com", gaiaId = "gaia-hidden", visibility = AccountManager.VISIBILITY_NOT_VISIBLE)

        val resp1 = callGetAccounts(GetAccountsRequest("com.google", null, null, false, false))
        assertTrue(resp1.first.isSuccess)
        val emails1 = resp1.second!!.visibleAccounts.map { it.email }
        assertEquals(setOf(visibleAcc.name, userManagedAcc.name), emails1.toSet())
        assertFalse(emails1.contains(hiddenAcc.name))
        assertTrue(resp1.second!!.visibleAccounts.all { !it.obfuscatedGaiaId.isNullOrBlank() })
        assertTrue(resp1.second!!.accountsWithAppRestrictionState.isEmpty())

        val respRestricted = callGetAccounts(GetAccountsRequest("com.google", null, null, true, false))
        assertTrue(respRestricted.first.isSuccess)
        assertEquals(2, respRestricted.second!!.accountsWithAppRestrictionState.size)
        assertTrue(
            respRestricted.second!!.accountsWithAppRestrictionState.all {
                it.appRestrictionState == AppRestrictionState(false, false)
            }
        )

        // Enabling AuthPrefs.isAuthVisible makes previously hidden accounts visible.
        setAuthVisible(true)
        val respVisibleAll = callGetAccounts(GetAccountsRequest("com.google", null, null, false, false))
        assertTrue(respVisibleAll.first.isSuccess)
        assertEquals(
            setOf(visibleAcc.name, userManagedAcc.name, hiddenAcc.name),
            respVisibleAll.second!!.visibleAccounts.map { it.email }.toSet()
        )

        // Capabilities & features filtering
        accountManager.setUserData(visibleAcc, UserDataKeys.ENABLED_CAPS, "cap_required")
        accountManager.setUserData(userManagedAcc, UserDataKeys.DISABLED_CAPS, "cap_required")
        accountManager.setUserData(hiddenAcc, UserDataKeys.ENABLED_CAPS, "cap_required")
        shadowOf(accountManager).setFeatures(visibleAcc, arrayOf("feat_alpha"))
        shadowOf(accountManager).setFeatures(hiddenAcc, arrayOf("feat_beta"))

        val filteredRes = callGetAccounts(
            GetAccountsRequest("com.google", listOf("cap_required"), listOf("feat_alpha"), false, false)
        )
        assertTrue(filteredRes.first.isSuccess)
        assertEquals(listOf(visibleAcc.name), filteredRes.second!!.visibleAccounts.map { it.email })
    }

    @Test
    fun getTokenCoversSuccessCallbacksAndErrorMapping() {
        val account = addAccount("tokenuser@example.com", gaiaId = "gaia-token-1")
        val hidden = addAccount("hiddentoken@example.com", gaiaId = "gaia-hidden-2", visibility = AccountManager.VISIBILITY_NOT_VISIBLE)

        // Seed stored token using >76 byte options to verify Base64.NO_WRAP key alignment.
        val rawOptions = ByteArray(90) { (it + 1).toByte() }
        val expectedScope = "oauth2:openid email"
        val authManager = AuthManager(context, account.name, CLIENT_PKG, expectedScope).apply {
            accountType = account.type
            setTokenRequestOptions(encodeTokenRequestOptions(rawOptions))
            setPermitted(true)
            setAuthToken("ya29.cached-valid-token")
            setExpiry(System.currentTimeMillis() / 1000L + 3600L)
        }
        assertNotNull(authManager.authToken)

        // clientVersion == 0 -> onGetToken
        val legacyReq = GetTokenRequest(
            null,
            "gaia-token-1",
            listOf("openid", "email"),
            null,
            null,
            null,
            0,
            null,
            false,
            rawOptions,
            CLIENT_PKG,
            false,
            null,
            false,
            0
        )
        val legacyRes = callGetToken(legacyReq)
        assertFalse(legacyRes.usedErrorDetailsCallback)
        assertTrue(legacyRes.status.isSuccess)
        assertEquals("ya29.cached-valid-token", legacyRes.response!!.token)
        assertNotNull(legacyRes.response.metadata.expirationTimeSecs)
        assertEquals(listOf("openid", "email"), legacyRes.response.metadata.scopes)

        // clientVersion > 0 -> onGetTokenWithErrorDetails (null errorDetails on success)
        val modernReq = GetTokenRequest(
            GoogleAccount("gaia-token-1", account.type, account.name),
            null,
            listOf("openid", "email"),
            null,
            null,
            null,
            0,
            null,
            false,
            rawOptions,
            CLIENT_PKG,
            false,
            null,
            true,
            2
        )
        val modernRes = callGetToken(modernReq)
        assertTrue(modernRes.usedErrorDetailsCallback)
        assertTrue(modernRes.status.isSuccess)
        assertNull(modernRes.errorDetails)
        assertEquals("ya29.cached-valid-token", modernRes.response!!.token)

        // Null request -> DEVELOPER_ERROR via onGetToken
        val nullReqRes = callGetToken(null)
        assertFalse(nullReqRes.usedErrorDetailsCallback)
        assertEquals(CommonStatusCodes.DEVELOPER_ERROR, nullReqRes.status.statusCode)

        // Ambiguous scopes with clientVersion > 0 -> DEVELOPER_ERROR + ErrorDetails(!handleNotification, false)
        val badScopeRes = callGetToken(
            GetTokenRequest(
                GoogleAccount("gaia-token-1", account.type, account.name),
                null,
                listOf("openid"),
                listOf("https://accounts.google.com"),
                null,
                null,
                0,
                null,
                false,
                null,
                null,
                false,
                null,
                false,
                1
            )
        )
        assertTrue(badScopeRes.usedErrorDetailsCallback)
        assertEquals(CommonStatusCodes.DEVELOPER_ERROR, badScopeRes.status.statusCode)
        assertNotNull(badScopeRes.errorDetails)
        assertTrue(badScopeRes.errorDetails!!.suppressNotifications)
        assertFalse(badScopeRes.errorDetails.isNotificationPosted)

        // Mismatched androidPackageName -> DEVELOPER_ERROR
        val mismatchedPkgRes = callGetToken(
            GetTokenRequest(
                GoogleAccount("gaia-token-1", account.type, account.name),
                null,
                listOf("openid"),
                null,
                null,
                null,
                0,
                null,
                false,
                null,
                "com.evil.other",
                false,
                null,
                false,
                1
            )
        )
        assertEquals(CommonStatusCodes.DEVELOPER_ERROR, mismatchedPkgRes.status.statusCode)

        // Hidden account via obfuscatedGaiaId -> INVALID_ACCOUNT
        val hiddenRes = callGetToken(
            GetTokenRequest(
                null,
                "gaia-hidden-2",
                listOf("openid"),
                null,
                null,
                null,
                0,
                null,
                false,
                null,
                null,
                false,
                null,
                false,
                1
            )
        )
        assertEquals(CommonStatusCodes.INVALID_ACCOUNT, hiddenRes.status.statusCode)

        // Hidden account via request.account -> INVALID_ACCOUNT
        val hiddenAccountObjRes = callGetToken(
            GetTokenRequest(
                GoogleAccount("gaia-hidden-2", hidden.type, hidden.name),
                null,
                listOf("openid"),
                null,
                null,
                null,
                0,
                null,
                false,
                null,
                null,
                false,
                null,
                false,
                1
            )
        )
        assertEquals(CommonStatusCodes.INVALID_ACCOUNT, hiddenAccountObjRes.status.statusCode)

        // Missing non-existent account -> INVALID_ACCOUNT
        val missingAccRes = callGetToken(
            GetTokenRequest(
                GoogleAccount("gaia-missing", AuthConstants.DEFAULT_ACCOUNT_TYPE, "missing@example.com"),
                null,
                listOf("openid"),
                null,
                null,
                null,
                0,
                null,
                false,
                null,
                null,
                false,
                null,
                false,
                1
            )
        )
        assertEquals(CommonStatusCodes.INVALID_ACCOUNT, missingAccRes.status.statusCode)

        // Corrupted expiry in AccountManager -> NumberFormatException -> INTERNAL_ERROR (8)
        accountManager.setUserData(account, authManager.buildExpireKey(), "not-a-number")
        val corruptExpiryRes = callGetToken(modernReq)
        assertEquals(CommonStatusCodes.INTERNAL_ERROR, corruptExpiryRes.status.statusCode)
    }

    @Test
    fun getTokenAuthManagerFlowCoversConsentPendingIntentExpiryZeroAndIoException() {
        val account = addAccount("flow@example.com", gaiaId = "gaia-flow")
        var scriptedResult: () -> AuthResponse = { AuthResponse() }
        val scriptedService = GoogleAuthAangServiceImpl(context, lifecycleOwner.lifecycle, CLIENT_PKG) { ctx, accName, pkg, scope ->
            object : AuthManager(ctx, accName, pkg, scope) {
                override fun accountExists(): Boolean = true
                override fun requestAuth(legacy: Boolean): AuthResponse = scriptedResult()
            }
        }

        val consentBytes = byteArrayOf(0x11, 0x22, 0x33)
        val consentB64 = Base64.encodeToString(consentBytes, Base64.URL_SAFE or Base64.NO_WRAP)

        // 1) Consent required with handleNotification = false -> SIGN_IN_REQUIRED, no notification, ErrorDetails(true, false)
        scriptedResult = { AuthResponse().apply { auth = null; consentDataBase64 = consentB64 } }
        val consentQuietRes = callGetTokenOn(
            scriptedService,
            GetTokenRequest(
                GoogleAccount("gaia-flow", account.type, account.name),
                null, listOf("openid"), null, null, null, 0, null,
                false, null, CLIENT_PKG, false, null, false, 1
            )
        )
        assertTrue(consentQuietRes.usedErrorDetailsCallback)
        assertEquals(CommonStatusCodes.SIGN_IN_REQUIRED, consentQuietRes.status.statusCode)
        assertEquals("NeedPermission", consentQuietRes.status.statusMessage)
        assertNotNull(consentQuietRes.status.resolution)
        val quietIntent = shadowOf(consentQuietRes.status.resolution!!).savedIntent
        assertEquals(AskPermissionActivity::class.java.name, quietIntent.component?.className)
        assertFalse(quietIntent.hasExtra(AskPermissionActivity.EXTRA_FROM_ACCOUNT_MANAGER))
        assertArrayEquals(consentBytes, quietIntent.getByteArrayExtra(AskPermissionActivity.EXTRA_CONSENT_DATA))
        assertTrue(consentQuietRes.errorDetails!!.suppressNotifications)
        assertFalse(consentQuietRes.errorDetails.isNotificationPosted)

        // 2) Consent required with handleNotification = true & POST_NOTIFICATIONS granted -> notificationPosted = true
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val consentNotifyRes = callGetTokenOn(
            scriptedService,
            GetTokenRequest(
                GoogleAccount("gaia-flow", account.type, account.name),
                null, listOf("openid"), null, null, null, 0, null,
                true, null, CLIENT_PKG, false, null, false, 1
            )
        )
        assertEquals(CommonStatusCodes.SIGN_IN_REQUIRED, consentNotifyRes.status.statusCode)
        assertFalse(consentNotifyRes.errorDetails!!.suppressNotifications)
        assertTrue(consentNotifyRes.errorDetails.isNotificationPosted)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertTrue(shadowOf(nm).allNotifications.isNotEmpty())

        // 3) AuthResponse with expiry = 0L -> expirationTimeSecs == null; expiry > 0L -> preserved; clientVersion 0 vs > 0
        scriptedResult = { AuthResponse().apply { auth = "tok-zero-exp"; expiry = 0L } }
        val zeroExpLegacy = callGetTokenOn(
            scriptedService,
            GetTokenRequest(
                GoogleAccount("gaia-flow", account.type, account.name),
                null, listOf("openid"), null, null, null, 0, null,
                false, null, CLIENT_PKG, false, null, false, 0
            )
        )
        assertFalse(zeroExpLegacy.usedErrorDetailsCallback)
        assertTrue(zeroExpLegacy.status.isSuccess)
        assertEquals("tok-zero-exp", zeroExpLegacy.response!!.token)
        assertNull(zeroExpLegacy.response.metadata.expirationTimeSecs)

        scriptedResult = { AuthResponse().apply { auth = "tok-pos-exp"; expiry = 1735000123L } }
        val posExpModern = callGetTokenOn(
            scriptedService,
            GetTokenRequest(
                GoogleAccount("gaia-flow", account.type, account.name),
                null, listOf("openid"), null, null, null, 0, null,
                false, null, CLIENT_PKG, false, null, false, 2
            )
        )
        assertTrue(posExpModern.usedErrorDetailsCallback)
        assertTrue(posExpModern.status.isSuccess)
        assertNull(posExpModern.errorDetails)
        assertEquals("tok-pos-exp", posExpModern.response!!.token)
        assertEquals(1735000123L, posExpModern.response.metadata.expirationTimeSecs)

        // 4) IOException from requestAuth(false) -> INTERNAL_ERROR (8)
        scriptedResult = { throw IOException("network down") }
        val ioRes = callGetTokenOn(
            scriptedService,
            GetTokenRequest(
                GoogleAccount("gaia-flow", account.type, account.name),
                null, listOf("openid"), null, null, null, 0, null,
                false, null, CLIENT_PKG, false, null, false, 1
            )
        )
        assertTrue(ioRes.usedErrorDetailsCallback)
        assertEquals(CommonStatusCodes.INTERNAL_ERROR, ioRes.status.statusCode)
        assertNotNull(ioRes.errorDetails)
    }

    @Test
    fun clearTokenInvalidatesAuthTokenAndDeliversSuccess() {
        val account = addAccount("clear@example.com", gaiaId = "gaia-clear")
        val tokenType = "oauth2:openid"
        accountManager.setAuthToken(account, tokenType, "ya29.to-invalidate")
        assertEquals("ya29.to-invalidate", accountManager.peekAuthToken(account, tokenType))

        val latch = CountDownLatch(1)
        val statusRef = AtomicReference<Status>()
        serviceImpl.clearToken(object : IStatusCallback.Stub() {
            override fun onResult(status: Status) {
                statusRef.set(status)
                latch.countDown()
            }
        }, "ya29.to-invalidate")

        assertTrue(latch.await(5, TimeUnit.SECONDS))
        assertTrue(statusRef.get().isSuccess)
        assertNull(accountManager.peekAuthToken(account, tokenType))
    }

    @Test
    fun hasCapabilitiesEnforcesVisibilityAndDelegatesToHandler() {
        val visibleAcc = addAccount("capvis@example.com", gaiaId = "gaia-cap-vis", visibility = AccountManager.VISIBILITY_VISIBLE)
        val userManagedAcc = addAccount("capmgr@example.com", gaiaId = "gaia-cap-mgr", visibility = AccountManager.VISIBILITY_USER_MANAGED_VISIBLE)
        val hiddenAcc = addAccount("caphid@example.com", gaiaId = "gaia-cap-hid", visibility = AccountManager.VISIBILITY_NOT_VISIBLE)

        accountManager.setUserData(visibleAcc, UserDataKeys.ENABLED_CAPS, "cap_allowed")
        accountManager.setUserData(visibleAcc, UserDataKeys.DISABLED_CAPS, "cap_denied")
        accountManager.setUserData(userManagedAcc, UserDataKeys.ENABLED_CAPS, "cap_allowed")

        val missingRes = callHasCapabilities(HasCapabilitiesRequest(null, listOf("cap_allowed")))
        assertEquals(CommonStatusCodes.INVALID_ACCOUNT, missingRes.first.statusCode)
        assertEquals(HasCapabilitiesResult.NOT_IN_CACHE, missingRes.second)

        setAuthVisible(true)
        val nonexistentEvenWhenVisibleRes = callHasCapabilities(
            HasCapabilitiesRequest(GoogleAccount("x", AuthConstants.DEFAULT_ACCOUNT_TYPE, "ghost@example.com"), listOf("cap_allowed"))
        )
        assertEquals(CommonStatusCodes.INVALID_ACCOUNT, nonexistentEvenWhenVisibleRes.first.statusCode)
        assertEquals(HasCapabilitiesResult.NOT_IN_CACHE, nonexistentEvenWhenVisibleRes.second)
        setAuthVisible(false)

        val hiddenRes = callHasCapabilities(
            HasCapabilitiesRequest(GoogleAccount("gaia-cap-hid", hiddenAcc.type, hiddenAcc.name), listOf("cap_allowed"))
        )
        assertEquals(CommonStatusCodes.ERROR, hiddenRes.first.statusCode)
        assertEquals(HasCapabilitiesResult.VIS_DENIED, hiddenRes.second)

        val allowedRes = callHasCapabilities(
            HasCapabilitiesRequest(GoogleAccount("gaia-cap-vis", visibleAcc.type, visibleAcc.name), listOf("cap_allowed"))
        )
        assertTrue(allowedRes.first.isSuccess)
        assertEquals(HasCapabilitiesResult.ALLOWED, allowedRes.second)

        val managedRes = callHasCapabilities(
            HasCapabilitiesRequest(GoogleAccount("gaia-cap-mgr", userManagedAcc.type, userManagedAcc.name), listOf("cap_allowed"))
        )
        assertTrue(managedRes.first.isSuccess)
        assertEquals(HasCapabilitiesResult.ALLOWED, managedRes.second)

        val deniedRes = callHasCapabilities(
            HasCapabilitiesRequest(GoogleAccount("gaia-cap-vis", visibleAcc.type, visibleAcc.name), listOf("cap_denied"))
        )
        assertTrue(deniedRes.first.isSuccess)
        assertEquals(HasCapabilitiesResult.DENIED, deniedRes.second)
    }

    @Test
    fun fetchAppRestrictionReturnsUnrestrictedForVisibleAccountAndInvalidAccountOtherwise() {
        val visibleAcc = addAccount("restrvis@example.com", gaiaId = "gaia-r-vis", visibility = AccountManager.VISIBILITY_VISIBLE)
        val hiddenAcc = addAccount("restrhid@example.com", gaiaId = "gaia-r-hid", visibility = AccountManager.VISIBILITY_NOT_VISIBLE)

        val nullRes = callFetchAppRestriction(FetchAppRestrictionRequest(null, "en-US"))
        assertEquals(CommonStatusCodes.INVALID_ACCOUNT, nullRes.first.statusCode)
        assertNull(nullRes.second)

        val nonexistentRes = callFetchAppRestriction(
            FetchAppRestrictionRequest(GoogleAccount("x", AuthConstants.DEFAULT_ACCOUNT_TYPE, "nope@example.com"), "en-US")
        )
        assertEquals(CommonStatusCodes.INVALID_ACCOUNT, nonexistentRes.first.statusCode)
        assertNull(nonexistentRes.second)

        val hiddenRes = callFetchAppRestriction(
            FetchAppRestrictionRequest(GoogleAccount("gaia-r-hid", hiddenAcc.type, hiddenAcc.name), "en-US")
        )
        assertEquals(CommonStatusCodes.INVALID_ACCOUNT, hiddenRes.first.statusCode)
        assertNull(hiddenRes.second)

        val okRes = callFetchAppRestriction(
            FetchAppRestrictionRequest(GoogleAccount("gaia-r-vis", visibleAcc.type, visibleAcc.name), "en-US")
        )
        assertTrue(okRes.first.isSuccess)
        assertNotNull(okRes.second)
        assertEquals(AppRestrictionState(false, false), okRes.second!!.state)
        assertNull(okRes.second!!.info)
    }

    private fun callGetAccounts(request: GetAccountsRequest): Pair<Status, GetAccountsResponse?> {
        val latch = CountDownLatch(1)
        val statusRef = AtomicReference<Status>()
        val respRef = AtomicReference<GetAccountsResponse?>()
        serviceImpl.getAccounts(object : IGoogleAuthAangCallbacks.Default() {
            override fun onGetAccounts(status: Status, response: GetAccountsResponse?) {
                statusRef.set(status)
                respRef.set(response)
                latch.countDown()
            }
        }, request)
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        return statusRef.get() to respRef.get()
    }

    private data class TokenCallResult(
        val usedErrorDetailsCallback: Boolean,
        val status: Status,
        val response: GetTokenResponse?,
        val errorDetails: ErrorDetails?
    )

    private fun callGetToken(request: GetTokenRequest?): TokenCallResult = callGetTokenOn(serviceImpl, request)

    private fun callGetTokenOn(target: GoogleAuthAangServiceImpl, request: GetTokenRequest?): TokenCallResult {
        val latch = CountDownLatch(1)
        val usedErrorDetails = AtomicBoolean(false)
        val statusRef = AtomicReference<Status>()
        val respRef = AtomicReference<GetTokenResponse?>()
        val detailsRef = AtomicReference<ErrorDetails?>()
        target.getToken(object : IGoogleAuthAangCallbacks.Default() {
            override fun onGetToken(status: Status, response: GetTokenResponse?) {
                usedErrorDetails.set(false)
                statusRef.set(status)
                respRef.set(response)
                latch.countDown()
            }

            override fun onGetTokenWithErrorDetails(
                status: Status,
                response: GetTokenResponse?,
                errorDetails: ErrorDetails?
            ) {
                usedErrorDetails.set(true)
                statusRef.set(status)
                respRef.set(response)
                detailsRef.set(errorDetails)
                latch.countDown()
            }
        }, request)
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        return TokenCallResult(usedErrorDetails.get(), statusRef.get(), respRef.get(), detailsRef.get())
    }

    private fun callHasCapabilities(request: HasCapabilitiesRequest): Pair<Status, Int> {
        val latch = CountDownLatch(1)
        val statusRef = AtomicReference<Status>()
        val resultRef = AtomicInteger(-1)
        serviceImpl.hasCapabilities(object : IGoogleAuthAangCallbacks.Default() {
            override fun onHasCapabilities(status: Status, result: Int) {
                statusRef.set(status)
                resultRef.set(result)
                latch.countDown()
            }
        }, request)
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        return statusRef.get() to resultRef.get()
    }

    private fun callFetchAppRestriction(request: FetchAppRestrictionRequest): Pair<Status, AppRestriction?> {
        val latch = CountDownLatch(1)
        val statusRef = AtomicReference<Status>()
        val restrictionRef = AtomicReference<AppRestriction?>()
        serviceImpl.fetchAppRestriction(object : IGoogleAuthAangCallbacks.Default() {
            override fun onFetchAppRestriction(status: Status, restriction: AppRestriction?) {
                statusRef.set(status)
                restrictionRef.set(restriction)
                latch.countDown()
            }
        }, request)
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        return statusRef.get() to restrictionRef.get()
    }

    private class TestLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle
            get() = registry
    }
}
