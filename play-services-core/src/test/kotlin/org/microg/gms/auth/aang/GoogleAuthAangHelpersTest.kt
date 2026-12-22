/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.auth.aang

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Application
import android.content.ContentValues
import android.os.Process
import android.util.Base64
import com.google.android.gms.auth.aang.GetTokenRequest
import com.google.android.gms.auth.aang.GoogleAccount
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
import org.microg.gms.people.DatabaseHelper
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [VisibilityAwareShadowAccountManager::class])
class GoogleAuthAangHelpersTest {

    private lateinit var context: Application
    private lateinit var accountManager: AccountManager

    @Before
    fun setUp() {
        VisibilityAwareShadowAccountManager.resetVisibilities()
        context = RuntimeEnvironment.getApplication()
        accountManager = AccountManager.get(context)
    }

    private fun tokenRequest(
        account: GoogleAccount? = null,
        obfuscatedGaiaId: String? = null,
        oauth2Scopes: List<String>? = null,
        webLoginUrls: List<String>? = null,
        clientLoginScopes: List<String>? = null,
        oauth2TokenIdScopes: List<String>? = null
    ): GetTokenRequest {
        return GetTokenRequest(
            account,
            obfuscatedGaiaId,
            oauth2Scopes,
            webLoginUrls,
            clientLoginScopes,
            oauth2TokenIdScopes,
            0,
            null,
            false,
            null,
            null,
            false,
            null,
            false,
            0
        )
    }

    @Test
    fun resolveGetTokenScopeHandlesAllSupportedTokenTypesAndRejectsAmbiguous() {
        assertEquals(
            "oauth2:openid email",
            resolveGetTokenScope(tokenRequest(oauth2Scopes = listOf("openid", " ", "email")))
        )
        assertEquals(
            AuthConstants.SCOPE_EM_OP_PRO,
            resolveGetTokenScope(tokenRequest(oauth2Scopes = listOf(AuthConstants.SCOPE_OAUTH2)))
        )
        assertEquals(
            "oauth2:email",
            resolveGetTokenScope(
                tokenRequest(
                    oauth2Scopes = listOf(
                        "https://www.googleapis.com/auth/identity.plus.page.impersonation",
                        "email"
                    )
                )
            )
        )
        assertEquals(
            "oauth2:email",
            resolveGetTokenScope(
                tokenRequest(
                    oauth2Scopes = listOf(
                        "email",
                        "https://www.googleapis.com/auth/identity.plus.page.impersonation"
                    )
                )
            )
        )
        assertEquals(
            "oauth2:openid email",
            resolveGetTokenScope(
                tokenRequest(
                    oauth2Scopes = listOf(
                        "openid",
                        "https://www.googleapis.com/auth/identity.plus.page.impersonation",
                        "email"
                    )
                )
            )
        )
        assertEquals(
            AuthConstants.SCOPE_EM_OP_PRO,
            resolveGetTokenScope(
                tokenRequest(
                    oauth2Scopes = listOf("https://www.googleapis.com/auth/identity.plus.page.impersonation")
                )
            )
        )
        assertEquals(
            "weblogin:https://accounts.google.com",
            resolveGetTokenScope(tokenRequest(webLoginUrls = listOf("https://accounts.google.com")))
        )
        assertEquals(
            "ac2dm",
            resolveGetTokenScope(tokenRequest(clientLoginScopes = listOf("ac2dm")))
        )
        assertEquals(
            "audience:server:client_id:server-client-123",
            resolveGetTokenScope(tokenRequest(oauth2TokenIdScopes = listOf("server-client-123")))
        )

        // Zero token types
        assertNull(resolveGetTokenScope(tokenRequest()))
        assertNull(resolveGetTokenScope(tokenRequest(oauth2Scopes = listOf("  "))))

        // Multiple token types
        assertNull(
            resolveGetTokenScope(
                tokenRequest(
                    oauth2Scopes = listOf("openid"),
                    webLoginUrls = listOf("https://accounts.google.com")
                )
            )
        )
        assertNull(
            resolveGetTokenScope(
                tokenRequest(
                    clientLoginScopes = listOf("ac2dm"),
                    oauth2TokenIdScopes = listOf("cid")
                )
            )
        )

        // Multiple entries for single-entry token types
        assertNull(resolveGetTokenScope(tokenRequest(webLoginUrls = listOf("https://a", "https://b"))))
        assertNull(resolveGetTokenScope(tokenRequest(clientLoginScopes = listOf("s1", "s2"))))
        assertNull(resolveGetTokenScope(tokenRequest(oauth2TokenIdScopes = listOf("c1", "c2"))))
    }

    @Test
    fun encodeTokenRequestOptionsUsesUrlSafeNoWrapWithoutNewlines() {
        assertNull(encodeTokenRequestOptions(null))
        assertNull(encodeTokenRequestOptions(ByteArray(0)))

        // >76 base64 characters would wrap with Base64.DEFAULT; NO_WRAP must emit zero newlines.
        val payload = ByteArray(120) { (it * 17 + 3).toByte() }
        val encoded = encodeTokenRequestOptions(payload)
        assertNotNull(encoded)
        assertFalse(encoded!!.contains("\n"))
        assertFalse(encoded.contains("\r"))
        assertEquals(Base64.encodeToString(payload, Base64.URL_SAFE or Base64.NO_WRAP), encoded)
        assertArrayEquals(payload, Base64.decode(encoded, Base64.URL_SAFE))
    }

    @Test
    fun buildGetTokenSuccessResponseHandlesExpiryAndNonOauth2Scopes() {
        val expiredOrUnset = buildGetTokenSuccessResponse("tok-1", 0L, null, "oauth2:openid email")
        assertEquals("tok-1", expiredOrUnset.token)
        assertNull("0L expiry must map to null, not 0L", expiredOrUnset.metadata.expirationTimeSecs)
        assertEquals(listOf("openid", "email"), expiredOrUnset.metadata.scopes)

        val negativeExpiry = buildGetTokenSuccessResponse("tok-neg", -1L, "profile", "oauth2:openid")
        assertNull(negativeExpiry.metadata.expirationTimeSecs)
        assertEquals(listOf("profile"), negativeExpiry.metadata.scopes)

        val positiveExpiry = buildGetTokenSuccessResponse("tok-2", 1735000000L, "openid profile", "oauth2:openid")
        assertEquals(1735000000L, positiveExpiry.metadata.expirationTimeSecs)
        assertEquals(listOf("openid", "profile"), positiveExpiry.metadata.scopes)

        val webLogin = buildGetTokenSuccessResponse("tok-3", 1735000000L, null, "weblogin:https://example.com")
        assertNull(webLogin.metadata.scopes)

        val clientLogin = buildGetTokenSuccessResponse("tok-4", 1735000000L, null, "ac2dm")
        assertNull(clientLogin.metadata.scopes)

        val tokenId = buildGetTokenSuccessResponse("tok-5", 1735000000L, null, "audience:server:client_id:cid")
        assertNull(tokenId.metadata.scopes)
    }

    @Test
    fun buildConsentIntentOmitsExtraFromAccountManagerAndDecodesConsentData() {
        val rawConsent = byteArrayOf(0x0A, 0x05, 0x68, 0x65, 0x6C, 0x6C, 0x6F)
        val encodedConsent = Base64.encodeToString(rawConsent, Base64.URL_SAFE or Base64.NO_WRAP)

        val intent = buildConsentIntent(
            context = context,
            packageName = "com.example.client",
            accountType = AuthConstants.DEFAULT_ACCOUNT_TYPE,
            accountName = "alice@example.com",
            scope = "oauth2:openid",
            callingUid = 12345,
            callingPid = 6789,
            consentDataBase64 = encodedConsent
        )

        assertEquals(AskPermissionActivity::class.java.name, intent.component?.className)
        assertFalse(
            "EXTRA_FROM_ACCOUNT_MANAGER must be omitted completely",
            intent.hasExtra(AskPermissionActivity.EXTRA_FROM_ACCOUNT_MANAGER)
        )
        assertEquals("com.example.client", intent.getStringExtra(AccountManager.KEY_ANDROID_PACKAGE_NAME))
        assertEquals(AuthConstants.DEFAULT_ACCOUNT_TYPE, intent.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE))
        assertEquals("alice@example.com", intent.getStringExtra(AccountManager.KEY_ACCOUNT_NAME))
        assertEquals("oauth2:openid", intent.getStringExtra(AccountManager.KEY_AUTHTOKEN))
        assertEquals(12345, intent.getIntExtra(AccountManager.KEY_CALLER_UID, -1))
        assertEquals(6789, intent.getIntExtra(AccountManager.KEY_CALLER_PID, -1))
        assertArrayEquals(rawConsent, intent.getByteArrayExtra(AskPermissionActivity.EXTRA_CONSENT_DATA))

        val invalidConsentIntent = buildConsentIntent(
            context = context,
            packageName = "com.example.client",
            accountType = AuthConstants.DEFAULT_ACCOUNT_TYPE,
            accountName = "alice@example.com",
            scope = "oauth2:openid",
            callingUid = 12345,
            callingPid = 6789,
            consentDataBase64 = "a"
        )
        assertFalse(invalidConsentIntent.hasExtra(AskPermissionActivity.EXTRA_CONSENT_DATA))
    }

    @Test
    fun resolveObfuscatedGaiaIdUsesUserDataDatabaseAndNonPersistedFallback() {
        val fromUserData = Account("userdata@example.com", AuthConstants.DEFAULT_ACCOUNT_TYPE)
        shadowOf(accountManager).addAccount(fromUserData)
        accountManager.setUserData(fromUserData, AuthConstants.GOOGLE_USER_ID, "gaia-from-userdata")
        assertEquals("gaia-from-userdata", resolveObfuscatedGaiaId(context, accountManager, fromUserData))

        val fromDb = Account("dbowner@example.com", AuthConstants.DEFAULT_ACCOUNT_TYPE)
        shadowOf(accountManager).addAccount(fromDb)
        DatabaseHelper(context).use { db ->
            db.putOwner(ContentValues().apply {
                put("account_name", fromDb.name)
                put("gaia_id", "gaia-from-db-888")
            })
        }
        assertEquals("gaia-from-db-888", resolveObfuscatedGaiaId(context, accountManager, fromDb))
        assertEquals("gaia-from-db-888", accountManager.getUserData(fromDb, AuthConstants.GOOGLE_USER_ID))

        val fallbackAcc = Account("offline@example.com", AuthConstants.DEFAULT_ACCOUNT_TYPE)
        shadowOf(accountManager).addAccount(fallbackAcc)
        val fallback1 = resolveObfuscatedGaiaId(context, accountManager, fallbackAcc)
        val fallback2 = resolveObfuscatedGaiaId(context, accountManager, fallbackAcc)
        assertTrue(fallback1.isNotBlank())
        assertEquals(fallback1, fallback2)
        assertEquals(deriveFallbackGaiaId(fallbackAcc), fallback1)
        assertNull(
            "Fallback ID must not be persisted to GOOGLE_USER_ID",
            accountManager.getUserData(fallbackAcc, AuthConstants.GOOGLE_USER_ID)
        )
    }

    @Test
    fun resolveAccountForGetTokenEnforcesVisibilityForObfuscatedGaiaId() {
        val clientPkg = "com.example.client"
        shadowOf(context.packageManager).setPackagesForUid(Process.myUid(), clientPkg)

        val visibleAcc = Account("visible@example.com", AuthConstants.DEFAULT_ACCOUNT_TYPE)
        val userManagedAcc = Account("managed@example.com", AuthConstants.DEFAULT_ACCOUNT_TYPE)
        val hiddenAcc = Account("hidden@example.com", AuthConstants.DEFAULT_ACCOUNT_TYPE)
        shadowOf(accountManager).addAccount(visibleAcc)
        shadowOf(accountManager).addAccount(userManagedAcc)
        shadowOf(accountManager).addAccount(hiddenAcc)
        accountManager.setUserData(visibleAcc, AuthConstants.GOOGLE_USER_ID, "gaia-visible")
        accountManager.setUserData(userManagedAcc, AuthConstants.GOOGLE_USER_ID, "gaia-managed")
        accountManager.setUserData(hiddenAcc, AuthConstants.GOOGLE_USER_ID, "gaia-hidden")

        accountManager.setAccountVisibility(visibleAcc, clientPkg, AccountManager.VISIBILITY_VISIBLE)
        accountManager.setAccountVisibility(userManagedAcc, clientPkg, AccountManager.VISIBILITY_USER_MANAGED_VISIBLE)
        accountManager.setAccountVisibility(hiddenAcc, clientPkg, AccountManager.VISIBILITY_NOT_VISIBLE)

        assertEquals(
            visibleAcc,
            resolveAccountForGetToken(
                context,
                accountManager,
                tokenRequest(obfuscatedGaiaId = "gaia-visible"),
                clientPkg,
                hasAccountPermission = false
            )
        )
        assertEquals(
            userManagedAcc,
            resolveAccountForGetToken(
                context,
                accountManager,
                tokenRequest(obfuscatedGaiaId = "gaia-managed"),
                clientPkg,
                hasAccountPermission = false
            )
        )
        assertNull(
            "Hidden account must not be resolved via obfuscatedGaiaId without visibility",
            resolveAccountForGetToken(
                context,
                accountManager,
                tokenRequest(obfuscatedGaiaId = "gaia-hidden"),
                clientPkg,
                hasAccountPermission = false
            )
        )
        assertEquals(
            visibleAcc,
            resolveAccountForGetToken(
                context,
                accountManager,
                tokenRequest(account = GoogleAccount("gaia-visible", AuthConstants.DEFAULT_ACCOUNT_TYPE, visibleAcc.name)),
                clientPkg,
                hasAccountPermission = false
            )
        )
        assertEquals(
            userManagedAcc,
            resolveAccountForGetToken(
                context,
                accountManager,
                tokenRequest(account = GoogleAccount("gaia-managed", AuthConstants.DEFAULT_ACCOUNT_TYPE, userManagedAcc.name)),
                clientPkg,
                hasAccountPermission = false
            )
        )
        assertNull(
            "Hidden account must not be resolved via request.account without visibility",
            resolveAccountForGetToken(
                context,
                accountManager,
                tokenRequest(account = GoogleAccount("gaia-hidden", AuthConstants.DEFAULT_ACCOUNT_TYPE, hiddenAcc.name)),
                clientPkg,
                hasAccountPermission = false
            )
        )
    }
}
