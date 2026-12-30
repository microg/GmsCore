/*
 * SPDX-FileCopyrightText: 2025 e foundation
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.vending.delivery

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build.VERSION.SDK_INT
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import com.android.vending.buildRequestHeaders
import com.google.android.finsky.BulkGrant
import com.google.android.finsky.BulkRequest
import com.google.android.finsky.BulkRequestWrapper
import com.google.android.finsky.BulkResponseWrapper
import com.google.android.finsky.splitinstallservice.PackageComponent
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.microg.vending.billing.core.AuthData
import org.microg.vending.billing.core.GooglePlayApi
import org.microg.vending.billing.core.GooglePlayApi.Companion.URL_DELIVERY
import org.microg.vending.billing.core.HttpClient
import org.microg.vending.billing.proto.GoogleApiResponse
import org.microg.vending.delivery.proto.DeliveryStatus
import org.microg.vending.splitinstall.SPLIT_LANGUAGE_TAG
import org.microg.vending.splitinstall.SplitInstallDatabase
import org.microg.vending.splitinstall.SplitSnapshot
import java.io.IOException

private const val TAG = "GmsVendingDelivery"

internal class DeliveryException(val status: DeliveryStatus) : Exception()

/**
 * Call the FDFE delivery endpoint to retrieve download URLs for the
 * desired components. If specific split install packages are requested,
 * only those will be contained in the result.
 */
suspend fun HttpClient.requestDownloadUrls(
        context: Context,
        packageName: String,
        versionCode: Long,
        auth: AuthData,
        requestSplitPackages: List<String>? = null,
        deliveryToken: String? = null,
        requestedLanguages: List<String>? = null,
): List<PackageComponent> {

    val requestUrl = StringBuilder("$URL_DELIVERY?doc=$packageName&ot=1&vc=$versionCode")

    requestSplitPackages?.apply {
        requestUrl.append(
            "&bvc=$versionCode&pf=1&pf=2&pf=3&pf=4&pf=5&pf=7&pf=8&pf=9&pf=10&bda=4&bf=4&fdcf=1&fdcf=2&ch="
        )
        forEach { requestUrl.append("&mn=").append(it) }
    }

    deliveryToken?.let {
        requestUrl.append("&dtok=$it")
    }

    Log.v(TAG, "requestDownloadUrls start")
    val languages = requestedLanguages?.takeIf { it.isNotEmpty() } ?: requestSplitPackages?.filter { it.startsWith(SPLIT_LANGUAGE_TAG) }?.map {
        it.replace(SPLIT_LANGUAGE_TAG, "")
    }
    Log.d(TAG, "requestDownloadUrls languages: $languages")

    val androidId = auth.gsfId.toLong(16)
    val headers = buildRequestHeaders(
        auth = auth.authToken,
        androidId = androidId,
        languages
    ).minus(
        // TODO: understand behavior. According to tests, these headers break split install queries but may be needed for normal ones
        (if (requestSplitPackages != null) listOf("X-DFE-Encoded-Targets", "X-DFE-Phenotype", "X-DFE-Device-Id", "X-DFE-Client-Id") else emptyList()).toSet()
    )

    kotlin.runCatching {
        //Authorize the account to prevent the inability to obtain split information
        post(
                url = GooglePlayApi.URL_BULK,
                headers = headers,
                payload = BulkRequestWrapper.build {
                    request(BulkRequest.build {
                        packageName(packageName)
                        grant(BulkGrant.build { grantLevel = 1 })
                    })
                },
                adapter = BulkResponseWrapper.ADAPTER
        )
    }
    if (requestSplitPackages != null) currentCoroutineContext().ensureActive()

    val response = get(
        url = requestUrl.toString(),
        headers = headers,
        adapter = GoogleApiResponse.ADAPTER
    )
    val deliveryResponse = response.payload?.deliveryResponse
    if (requestSplitPackages == null) {
        Log.d(TAG, "requestDownloadUrls end response -> $response")
    } else {
        when (deliveryResponse?.status) {
            DeliveryStatus.NOT_PURCHASED -> throw DeliveryException(DeliveryStatus.NOT_PURCHASED)
            DeliveryStatus.NOT_SUPPORTED, DeliveryStatus.APP_REMOVED, DeliveryStatus.APP_NOT_SUPPORTED -> return emptyList()
            else -> Unit
        }
    }
    val deliveryData = deliveryResponse?.deliveryData ?: throw IOException("Missing package delivery data")

    val basePackage = deliveryData.let {
        if (it.baseUrl != null && it.baseBytes != null) {
            PackageComponent(packageName, "base", it.baseUrl, it.baseBytes.toLong())
        } else null
    }
    val splitComponents = deliveryData.splitPackages.mapNotNull { component ->
        val name = component.splitPackageName
        if (name.isNullOrEmpty()) return@mapNotNull null

        val url = component.downloadUrl
        val size = component.size
        if (requestSplitPackages != null) {
            if (requestSplitPackages.none { name == it || name.startsWith("$it.config.") }) return@mapNotNull null
            if (url.isNullOrBlank() || size == null || size <= 0) throw IOException("Invalid split download data")
        }
        if (url.isNullOrEmpty() || size == null) return@mapNotNull null
        PackageComponent(packageName, name, url, size.toLong())
    }

    val components = if (requestSplitPackages != null) {
        splitComponents
    } else {
        val removed = if (SDK_INT >= 21) SplitInstallDatabase.existing(context)?.let { database ->
            val info = try {
                context.packageManager.getPackageInfo(packageName, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
            info?.let {
                val snapshot = SplitSnapshot(packageName, PackageInfoCompat.getLongVersionCode(it), it.firstInstallTime)
                database.transaction { markers(snapshot).map { marker -> marker.name } }
            }
        }.orEmpty() else emptyList()
        listOf(basePackage) + splitComponents.filterNot { component ->
            removed.any { component.componentName == it || component.componentName.startsWith("$it.config.") }
        }
    }.filterNotNull()

    if (requestSplitPackages == null) Log.d(TAG, "requestDownloadUrls end -> $components")

    return components
}
