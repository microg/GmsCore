package com.android.vending.licensing

import android.accounts.Account
import android.accounts.AccountManager
import android.accounts.AuthenticatorException
import android.accounts.OperationCanceledException
import android.content.pm.PackageInfo
import android.os.RemoteException
import android.util.Log
import com.android.vending.AUTH_TOKEN_SCOPE
import com.android.vending.buildRequestHeaders
import com.android.vending.getAuthToken
import io.ktor.client.plugins.ClientRequestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.microg.vending.billing.core.HttpClient
import org.microg.vending.billing.proto.GoogleApiResponse
import java.io.IOException

private const val TAG = "FakeLicenseChecker"
internal const val LICENSE_AUTH_TOKEN_TIMEOUT_MS = 15_000L

/* Possible response codes for checkLicense v1, from
 * https://developer.android.com/google/play/licensing/licensing-reference#server-response-codes and
 * the LVL library.
 */

/**
 * The application is licensed to the user. The user has purchased the application, or is authorized to
 * download and install the alpha or beta version of the application.
 */
const val LICENSED: Int = 0x0

/**
 * The application is not licensed to the user.
 */
const val NOT_LICENSED: Int = 0x1

/**
 * The application is licensed to the user, but there is an updated application version available that is
 * signed with a different key.
 */
const val LICENSED_OLD_KEY: Int = 0x2

/**
 * Server error — the application (package name) was not recognized by Google Play.
 */
const val ERROR_NOT_MARKET_MANAGED: Int = 0x3

/**
 * Server error — the server could not load the application's key pair for licensing.
 */
const val ERROR_SERVER_FAILURE: Int = 0x4
const val ERROR_OVER_QUOTA: Int = 0x5

/**
 * Local error — the Google Play application was not able to reach the licensing server, possibly because
 * of network availability problems.
 */
const val ERROR_CONTACTING_SERVER: Int = 0x101

/**
 * Local error — the application requested a license check for a package that is not installed on the device.
 */
const val ERROR_INVALID_PACKAGE_NAME: Int = 0x102

/**
 * Local error — the application requested a license check for a package whose UID (package, user ID pair)
 * does not match that of the requesting application.
 */
const val ERROR_NON_MATCHING_UID: Int = 0x103


sealed class LicenseRequestParameters
data class V1Parameters(
    val nonce: Long
) : LicenseRequestParameters()
object V2Parameters : LicenseRequestParameters()

sealed class LicenseResponse(
    val result: Int
)
class V1Response(
    result: Int,
    val signedData: String,
    val signature: String
) : LicenseResponse(result)
class V2Response(
    result: Int,
    val jwt: String?
): LicenseResponse(result)
class ErrorResponse(
    result: Int
): LicenseResponse(result)

/**
 * Performs license check including caller UID verification, using a given account, for which
 * an auth token is fetched.
 */
@Throws(RemoteException::class)
suspend fun HttpClient.checkLicense(
    account: Account,
    accountManager: AccountManager,
    androidId: String?,
    packageInfo: PackageInfo,
    packageName: String,
    queryData: LicenseRequestParameters
) : LicenseResponse {

    val auth = try {
        withTimeoutOrNull(LICENSE_AUTH_TOKEN_TIMEOUT_MS) {
            getAuthToken(accountManager, account, AUTH_TOKEN_SCOPE)
                .getString(AccountManager.KEY_AUTHTOKEN)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: AuthenticatorException) {
        Log.e(TAG, "Could not fetch auth token for account $account", e)
        return ErrorResponse(ERROR_CONTACTING_SERVER)
    } catch (e: IOException) {
        Log.e(TAG, "Network error while fetching auth token for account $account", e)
        return ErrorResponse(ERROR_CONTACTING_SERVER)
    } catch (e: OperationCanceledException) {
        Log.e(TAG, "Auth token request canceled for account $account", e)
        return ErrorResponse(ERROR_CONTACTING_SERVER)
    } catch (e: Exception) {
        Log.e(TAG, "Unexpected error fetching auth token for account $account", e)
        return ErrorResponse(ERROR_CONTACTING_SERVER)
    }

    if (auth.isNullOrEmpty()) {
        return ErrorResponse(ERROR_CONTACTING_SERVER)
    }

    val decodedAndroidId = androidId?.toLongOrNull(16) ?: 1L

    return try {
        when (queryData) {
            is V1Parameters -> makeLicenseV1Request(
                packageName, auth, packageInfo.versionCode, queryData.nonce, decodedAndroidId
            ) ?: ErrorResponse(ERROR_CONTACTING_SERVER)
            is V2Parameters -> makeLicenseV2Request(
                packageName, auth, packageInfo.versionCode, decodedAndroidId
            ) ?: ErrorResponse(NOT_LICENSED)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: ClientRequestException) {
        Log.e(TAG, "Encountered HTTP ${e.response.status.value} during license check for $packageName")
        ErrorResponse(ERROR_CONTACTING_SERVER)
    } catch (e: IOException) {
        Log.e(TAG, "Encountered a network error during operation", e)
        ErrorResponse(ERROR_CONTACTING_SERVER)
    } catch (e: OperationCanceledException) {
        ErrorResponse(ERROR_CONTACTING_SERVER)
    } catch (e: Exception) {
        Log.e(TAG, "Encountered an unexpected error during license check", e)
        ErrorResponse(ERROR_CONTACTING_SERVER)
    }
}

internal suspend fun <A> resolveLicenseAcrossAccounts(
    accounts: List<A>,
    purchaseFreeApps: Boolean,
    checkAccount: suspend (A) -> LicenseResponse,
    acquireFreeApp: suspend (A) -> Boolean,
): LicenseResponse {
    var lastResponse: LicenseResponse = ErrorResponse(ERROR_CONTACTING_SERVER)
    var licensedOldKeyResponse: LicenseResponse? = null
    for (account in accounts) {
        lastResponse = try {
            checkAccount(account)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "License check failed for account", e)
            ErrorResponse(ERROR_CONTACTING_SERVER)
        }

        if (lastResponse.result == LICENSED) {
            return lastResponse
        }
        if (lastResponse.result == LICENSED_OLD_KEY && licensedOldKeyResponse == null) {
            licensedOldKeyResponse = lastResponse
        }
    }

    if (licensedOldKeyResponse != null) {
        return licensedOldKeyResponse
    }

    if (purchaseFreeApps) {
        for (account in accounts) {
            val acquired = try {
                acquireFreeApp(account)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Auto-purchase failed for account", e)
                false
            }
            if (acquired) {
                lastResponse = try {
                    checkAccount(account)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Post-purchase license check failed for account", e)
                    ErrorResponse(ERROR_CONTACTING_SERVER)
                }
                if (lastResponse.result == LICENSED || lastResponse.result == LICENSED_OLD_KEY) {
                    return lastResponse
                }
            }
        }
    }

    return lastResponse
}

suspend fun HttpClient.makeLicenseV1Request(
    packageName: String, auth: String, versionCode: Int, nonce: Long, androidId: Long
): V1Response? = get(
    url = "https://play-fe.googleapis.com/fdfe/apps/checkLicense?pkgn=$packageName&vc=$versionCode&nnc=$nonce",
    headers = buildRequestHeaders(auth, androidId),
    adapter = GoogleApiResponse.ADAPTER,
    cache = false
).payload?.licenseV1Response?.let {
    if (it.result != null && it.signedData != null && it.signature != null) {
        V1Response(it.result, it.signedData, it.signature)
    } else null
}

suspend fun HttpClient.makeLicenseV2Request(
    packageName: String,
    auth: String,
    versionCode: Int,
    androidId: Long
): V2Response? = get(
    url = "https://play-fe.googleapis.com/fdfe/apps/checkLicenseServerFallback?pkgn=$packageName&vc=$versionCode",
    headers = buildRequestHeaders(auth, androidId),
    adapter = GoogleApiResponse.ADAPTER,
    cache = false
).payload?.licenseV2Response?.license?.jwt?.takeIf { it.isNotEmpty() }?.let {
    // Field present and non-empty ←→ user has license
    V2Response(LICENSED, it)
}