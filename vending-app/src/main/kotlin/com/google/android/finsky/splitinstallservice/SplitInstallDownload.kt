/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.google.android.finsky.splitinstallservice

import android.accounts.AccountManager
import android.accounts.AuthenticatorException
import android.accounts.OperationCanceledException
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.pm.PackageInfoCompat
import com.google.android.finsky.syncDeviceInfo
import io.ktor.client.plugins.ResponseException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.microg.vending.billing.AuthManager
import org.microg.vending.billing.DEFAULT_ACCOUNT_TYPE
import org.microg.vending.billing.core.HttpClient
import org.microg.vending.delivery.DeliveryException
import org.microg.vending.delivery.requestDownloadUrls
import org.microg.vending.splitinstall.SplitSession
import org.microg.vending.splitinstall.SplitTargetKind
import java.io.File
import java.io.IOException

private const val DOWNLOAD_ATTEMPTS = 3
private const val DELIVERY_TIMEOUT = 120_000L
private const val ACCOUNT_DELIVERY_TIMEOUT = 60_000L
private val splitName = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]*")

@RequiresApi(21)
internal suspend fun downloadSplitApks(
    context: Context, session: SplitSession, directory: File, onProgress: (bytes: Long, total: Long) -> Unit
): List<File> = withContext(Dispatchers.IO) {
    fun fail(error: Int, reason: String): Nothing {
        Log.d(SPLIT_INSTALL_TAG, "$reason: session=${session.id}, error=$error")
        throw SplitInstallException(error)
    }

    val snapshot = session.snapshot
    val info = context.getInstalledPackageInfoOrNull(snapshot.packageName) ?: fail(ERROR_SESSION_NOT_FOUND, "Split download target is missing")
    if (PackageInfoCompat.getLongVersionCode(info) != snapshot.version || info.firstInstallTime != snapshot.firstInstallTime) {
        fail(ERROR_SESSION_NOT_FOUND, "Split download target installation changed")
    }
    val installed = info.splitNames.orEmpty().toSet()
    val requested = session.addSplits.distinct().filterNot { it in installed }
    if (requested.isEmpty()) return@withContext emptyList()
    if (requested.any { !splitName.matches(it) || it == "base" }) fail(ERROR_INVALID_REQUEST, "Invalid split download request")

    val httpClient = HttpClient()
    val offered = withTimeoutOrNull(DELIVERY_TIMEOUT) {
        httpClient.resolveSplitComponents(context, session, requested)
    } ?: fail(ERROR_NETWORK, "Split delivery timed out")
    val components = offered.filterNot { it.componentName in installed }.distinctBy { it.componentName }
    if (components.any { !splitName.matches(it.componentName) || it.size <= 0 }) {
        fail(ERROR_MODULE_UNAVAILABLE, "Invalid split delivery metadata")
    }
    if (!directory.isDirectory && !directory.mkdirs()) fail(ERROR_INSUFFICIENT_STORAGE, "Unable to create split cache directory")

    val files = components.map { File(directory, "${it.componentName}.apk") }
    val cached = files.mapIndexed { index, file ->
        val partial = File(directory, "${file.name}.part")
        if (partial.exists() && !partial.delete()) fail(ERROR_INSUFFICIENT_STORAGE, "Unable to remove partial split APK")
        val complete = file.isFile && file.length() == components[index].size
        if (!complete && file.exists() && !file.delete()) fail(ERROR_INSUFFICIENT_STORAGE, "Unable to remove invalid cached split APK")
        complete
    }
    val total = components.fold(0L) { bytes, component ->
        if (component.size > Long.MAX_VALUE - bytes) fail(ERROR_MODULE_UNAVAILABLE, "Split download size exceeds supported range")
        bytes + component.size
    }
    var downloaded = components.indices.filter { cached[it] }.sumOf { components[it].size }
    if (total - downloaded > directory.usableSpace) fail(ERROR_INSUFFICIENT_STORAGE, "Not enough storage for split download")
    var reported = downloaded
    var lastUpdate = SystemClock.elapsedRealtime()
    onProgress(downloaded, total)

    components.forEachIndexed { index, component ->
        ensureActive()
        if (cached[index]) return@forEachIndexed
        val file = files[index]
        httpClient.downloadSplitApk(component, file, session.id) { bytes ->
            val now = SystemClock.elapsedRealtime()
            val progress = downloaded + bytes
            if (progress > reported && now - lastUpdate >= 250L) {
                reported = progress
                lastUpdate = now
                onProgress(progress, total)
            }
        }
        downloaded += component.size
    }
    if (reported != total) onProgress(total, total)
    files
}

private suspend fun HttpClient.resolveSplitComponents(
    context: Context, session: SplitSession, requested: List<String>
): List<PackageComponent> {
    val snapshot = session.snapshot
    val languages = session.targets.filter { it.kind == SplitTargetKind.LANGUAGE }.map { it.name }
    var unavailable = false
    var networkFailed = false
    for (account in AccountManager.get(context).getAccountsByType(DEFAULT_ACCOUNT_TYPE)) {
        currentCoroutineContext().ensureActive()
        val auth = try {
            runInterruptible { AuthManager.getAuthData(context, account) }
        } catch (_: AuthenticatorException) {
            Log.d(SPLIT_INSTALL_TAG, "Split delivery account authentication failed: session=${session.id}")
            continue
        } catch (_: OperationCanceledException) {
            currentCoroutineContext().ensureActive()
            Log.d(SPLIT_INSTALL_TAG, "Split delivery account authentication canceled: session=${session.id}")
            continue
        } catch (e: IOException) {
            Log.d(SPLIT_INSTALL_TAG, "Split delivery account I/O failed: session=${session.id}, exception=${e.javaClass.simpleName}")
            networkFailed = true
            continue
        }
        if (auth == null || auth.authToken.isEmpty()) {
            Log.d(SPLIT_INSTALL_TAG, "Split delivery account has no usable authentication: session=${session.id}")
            continue
        }
        try {
            val components = withTimeoutOrNull(ACCOUNT_DELIVERY_TIMEOUT) {
                try {
                    syncDeviceInfo(context, account, auth.authToken, auth.gsfId.toLong(16))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(SPLIT_INSTALL_TAG, "Split device sync failed for ${snapshot.packageName} (${e.javaClass.simpleName})")
                }
                ensureActive()
                requestDownloadUrls(
                    context, snapshot.packageName, snapshot.version, auth, requested, requestedLanguages = languages
                )
            }
            if (components == null) {
                Log.d(SPLIT_INSTALL_TAG, "Split delivery account request timed out: session=${session.id}")
                networkFailed = true
                continue
            }
            val offered = components.mapTo(HashSet()) { it.componentName }
            if (offered.containsAll(requested)) return components
            Log.d(SPLIT_INSTALL_TAG, "Split delivery response omitted requested components: session=${session.id}, requested=${requested.size}, offered=${offered.size}")
            unavailable = true
        } catch (e: DeliveryException) {
            Log.d(SPLIT_INSTALL_TAG, "Split delivery account request rejected: session=${session.id}, status=${e.status.name}")
            continue
        } catch (e: ResponseException) {
            val status = e.response.status
            Log.d(SPLIT_INSTALL_TAG, "Split delivery HTTP request failed: session=${session.id}, status=${status.value}")
            when (status) {
                HttpStatusCode.BadRequest, HttpStatusCode.NotFound, HttpStatusCode.Gone -> unavailable = true
                HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden -> Unit
                else -> networkFailed = true
            }
        } catch (e: IOException) {
            Log.d(SPLIT_INSTALL_TAG, "Split delivery request I/O failed: session=${session.id}, exception=${e.javaClass.simpleName}")
            networkFailed = true
        }
    }
    currentCoroutineContext().ensureActive()
    val error = when {
        networkFailed -> ERROR_NETWORK
        unavailable -> ERROR_MODULE_UNAVAILABLE
        else -> ERROR_APP_NOT_OWNED
    }
    Log.d(SPLIT_INSTALL_TAG, "Unable to resolve split delivery: session=${session.id}, error=$error, requested=${requested.size}")
    throw SplitInstallException(error)
}

private suspend fun HttpClient.downloadSplitApk(
    component: PackageComponent, file: File, sessionId: Int, onProgress: (Long) -> Unit
) {
    val directory = checkNotNull(file.parentFile)
    val partial = File(directory, "${file.name}.part")
    for (attempt in 1..DOWNLOAD_ATTEMPTS) {
        currentCoroutineContext().ensureActive()
        val attemptContext = "session=$sessionId, split=${component.componentName}, attempt=$attempt/$DOWNLOAD_ATTEMPTS"
        try {
            partial.outputStream().use { output ->
                download(component.url, output) { bytes ->
                    if (bytes > component.size) {
                        Log.d(SPLIT_INSTALL_TAG, "Split APK exceeded expected size: $attemptContext, bytes=$bytes, expectedBytes=${component.size}")
                        throw IOException("Split APK exceeds its expected size")
                    }
                    onProgress(bytes)
                }
            }
            currentCoroutineContext().ensureActive()
            val bytes = partial.length()
            if (bytes != component.size) {
                Log.d(SPLIT_INSTALL_TAG, "Incomplete split APK: $attemptContext, bytes=$bytes, expectedBytes=${component.size}")
                throw IOException("Incomplete split APK")
            }
            if (!partial.renameTo(file)) {
                Log.d(SPLIT_INSTALL_TAG, "Unable to move split APK into cache: $attemptContext, error=$ERROR_INSUFFICIENT_STORAGE")
                throw SplitInstallException(ERROR_INSUFFICIENT_STORAGE)
            }
            return
        } catch (e: ResponseException) {
            val status = e.response.status
            val error = when (status) {
                HttpStatusCode.NotFound, HttpStatusCode.Gone -> ERROR_MODULE_UNAVAILABLE
                else -> ERROR_NETWORK
            }
            val retry = attempt < DOWNLOAD_ATTEMPTS && (status == HttpStatusCode.RequestTimeout || status == HttpStatusCode.TooManyRequests || status.value in 500..599)
            Log.d(SPLIT_INSTALL_TAG, "Split APK HTTP request failed: $attemptContext, status=${status.value}, error=$error, retry=$retry")
            if (!retry) throw SplitInstallException(error)
        } catch (e: IOException) {
            val bytes = partial.length()
            val remaining = component.size - bytes
            val available = directory.usableSpace
            if (remaining > available) {
                Log.d(SPLIT_INSTALL_TAG, "Not enough storage for split APK: $attemptContext, remainingBytes=$remaining, availableBytes=$available, error=$ERROR_INSUFFICIENT_STORAGE")
                throw SplitInstallException(ERROR_INSUFFICIENT_STORAGE)
            }
            val retry = attempt < DOWNLOAD_ATTEMPTS
            Log.w(
                SPLIT_INSTALL_TAG, "Split APK download failed: $attemptContext, bytes=$bytes, expectedBytes=${component.size}, exception=${e.javaClass.simpleName}, error=$ERROR_NETWORK, retry=$retry"
            )
            if (!retry) throw SplitInstallException(ERROR_NETWORK)
        } finally {
            partial.delete()
        }
    }
}
