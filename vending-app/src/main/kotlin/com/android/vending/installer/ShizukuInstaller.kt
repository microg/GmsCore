/*
 * SPDX-FileCopyrightText: 2025 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.vending.installer

import android.Manifest
import android.content.Context
import android.content.pm.PackageInstaller.SessionParams
import android.content.pm.PackageManager
import android.os.Build.VERSION.SDK_INT
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.RemoteException
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import org.microg.vending.enterprise.CommitingSession
import org.microg.vending.enterprise.InstallComplete
import org.microg.vending.enterprise.InstallError
import org.microg.vending.enterprise.InstallProgress
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val BINDER_WAIT_TIMEOUT_MS = 500L
private const val COMMAND_TIMEOUT_MS = 10 * 60_000L
private const val USER_UID_RANGE = 100_000
private val SESSION_ID_REGEX = Regex("""\[(\d+)]""")

internal sealed class ShizukuInstallAttempt {
    object Completed : ShizukuInstallAttempt()
    object Unavailable : ShizukuInstallAttempt()
}

@RequiresApi(24)
internal suspend fun Context.canInstallWithShizuku(): Boolean {
    if (!awaitShizukuBinder()) return false
    return try {
        !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED &&
            Shizuku.checkRemotePermission(Manifest.permission.INSTALL_PACKAGES) == PackageManager.PERMISSION_GRANTED &&
            IShizukuService.Stub.asInterface(Shizuku.getBinder()) != null
    } catch (e: Throwable) {
        Log.w(TAG, "Unable to query Shizuku permission state", e)
        false
    }
}

@RequiresApi(24)
internal suspend fun Context.tryInstallPackagesWithShizuku(
    targetPackageName: String,
    componentNames: List<String>,
    componentSizes: Map<String, Long>,
    mode: Int,
    splitInstall: Boolean,
    notifyId: Int,
    emitProgress: (notifyId: Int, InstallProgress) -> Unit,
    writeComponent: suspend (downloadedBytes: Long, notifyId: Int, componentName: String, to: OutputStream) -> Unit
): ShizukuInstallAttempt {
    if (!canInstallWithShizuku()) return ShizukuInstallAttempt.Unavailable
    val service = IShizukuService.Stub.asInterface(Shizuku.getBinder())
        ?: return ShizukuInstallAttempt.Unavailable

    val userId = Process.myUid() / USER_UID_RANGE
    val verifyArchivePackageLocally = mode != SessionParams.MODE_INHERIT_EXISTING && SDK_INT < 28
    val createCmd = buildList {
        add("pm")
        add("install-create")
        add("-r")
        add("-i")
        add(packageName)
        add("--user")
        add(userId.toString())
        if (mode == SessionParams.MODE_INHERIT_EXISTING) {
            add("-p")
            add(targetPackageName)
            add("--dont-kill")
        } else {
            if (SDK_INT >= 28) {
                add("--pkg")
                add(targetPackageName)
            }
            add("--install-location")
            add("1")
            if (splitInstall) add("--dont-kill")
        }
    }

    val sessionId = try {
        val createOutput = executeShizukuCommand(service, createCmd)
        if (!createOutput.contains("Success", ignoreCase = true)) {
            throw IOException("pm install-create failed: $createOutput")
        }
        SESSION_ID_REGEX.find(createOutput)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw IOException("Unable to parse session ID from pm output: $createOutput")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Shizuku session creation failed for $targetPackageName, falling back to PackageInstaller", e)
        return ShizukuInstallAttempt.Unavailable
    }

    Log.d(TAG, "installPackagesWithShizuku sessionId: $sessionId target: $targetPackageName")
    var committed = false
    var verifiedBasePackage = false
    try {
        for (component in componentNames) {
            val knownSize = componentSizes[component] ?: -1L
            if (knownSize > 0L && !verifyArchivePackageLocally) {
                val writeCmd = listOf(
                    "pm", "install-write", "-S", knownSize.toString(),
                    sessionId.toString(), component, "-"
                )
                val writeOutput = try {
                    executeShizukuCommand(service, writeCmd) { outputStream ->
                        writeComponent(0L, notifyId, component, outputStream)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Error streaming component $component via Shizuku for notifyId $notifyId", e)
                    emitProgress(notifyId, InstallError("Download Error"))
                    throw e
                }
                if (!writeOutput.contains("Success", ignoreCase = true)) {
                    throw IOException("pm install-write failed for $component: $writeOutput")
                }
            } else {
                val tempFile = File.createTempFile("shizuku_component_", ".apk", cacheDir)
                try {
                    try {
                        tempFile.outputStream().use { outputStream ->
                            writeComponent(0L, notifyId, component, outputStream)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Error downloading component $component for notifyId $notifyId", e)
                        emitProgress(notifyId, InstallError("Download Error"))
                        throw e
                    }
                    if (verifyArchivePackageLocally) {
                        val archivePackage = getArchivePackageName(tempFile)
                        if (archivePackage != null) {
                            if (archivePackage != targetPackageName) {
                                throw SecurityException(
                                    "Package name mismatch for $component: expected $targetPackageName, got $archivePackage"
                                )
                            }
                            verifiedBasePackage = true
                        }
                    }
                    val size = tempFile.length()
                    val writeCmd = listOf(
                        "pm", "install-write", "-S", size.toString(),
                        sessionId.toString(), component, "-"
                    )
                    val writeOutput = executeShizukuCommand(service, writeCmd) { outputStream ->
                        tempFile.inputStream().use { it.copyTo(outputStream) }
                    }
                    if (!writeOutput.contains("Success", ignoreCase = true)) {
                        throw IOException("pm install-write failed for $component: $writeOutput")
                    }
                } finally {
                    tempFile.delete()
                }
            }
        }

        if (verifyArchivePackageLocally && !verifiedBasePackage) {
            throw SecurityException("Unable to verify package name $targetPackageName for full install session")
        }

        emitProgress(notifyId, CommitingSession)
        val commitOutput = executeShizukuCommand(
            service,
            listOf("pm", "install-commit", sessionId.toString())
        )
        if (!commitOutput.contains("Success", ignoreCase = true)) {
            throw IOException("pm install-commit failed: $commitOutput")
        }
        committed = true
        emitProgress(notifyId, InstallComplete)
        Log.d(TAG, "installPackagesWithShizuku session $sessionId committed for $targetPackageName")
        return ShizukuInstallAttempt.Completed
    } catch (e: CancellationException) {
        if (!committed) {
            abandonShizukuSession(service, sessionId)
        }
        throw e
    } catch (e: Exception) {
        if (!committed) {
            abandonShizukuSession(service, sessionId)
        }
        Log.w(TAG, "Error installing $targetPackageName via Shizuku", e)
        emitProgress(notifyId, InstallError(e.message ?: "UNKNOWN"))
        throw e
    }
}

@RequiresApi(24)
private suspend fun abandonShizukuSession(service: IShizukuService, sessionId: Int) {
    withContext(NonCancellable) {
        runCatching {
            executeShizukuCommand(service, listOf("pm", "install-abandon", sessionId.toString()))
        }.onFailure { error ->
            Log.w(TAG, "Failed to abandon Shizuku install session $sessionId", error)
        }
    }
}

@Suppress("DEPRECATION")
private fun Context.getArchivePackageName(apkFile: File): String? =
    packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)?.packageName

@RequiresApi(24)
internal suspend fun Context.tryUninstallPackageWithShizuku(targetPackageName: String): Boolean {
    if (!canInstallWithShizuku()) return false
    val service = IShizukuService.Stub.asInterface(Shizuku.getBinder()) ?: return false
    val userId = Process.myUid() / USER_UID_RANGE
    val output = try {
        executeShizukuCommand(
            service,
            listOf("pm", "uninstall", "--user", userId.toString(), targetPackageName)
        )
    } catch (e: RemoteException) {
        Log.w(TAG, "Shizuku binder failed during uninstall of $targetPackageName, falling back to PackageInstaller", e)
        return false
    }
    if (!output.contains("Success", ignoreCase = true)) {
        throw IOException("pm uninstall failed for $targetPackageName: $output")
    }
    return true
}

@RequiresApi(24)
private suspend fun Context.awaitShizukuBinder(): Boolean {
    if (Shizuku.pingBinder()) return true
    val hasProvider = runCatching {
        packageManager.getPermissionInfo(ShizukuProvider.PERMISSION, 0)
    }.isSuccess
    if (!hasProvider) return false

    val ready = CompletableDeferred<Unit>()
    val listener = Shizuku.OnBinderReceivedListener { ready.complete(Unit) }
    Shizuku.addBinderReceivedListenerSticky(listener)
    try {
        if (Shizuku.pingBinder()) return true
        withTimeoutOrNull(BINDER_WAIT_TIMEOUT_MS) { ready.await() }
    } finally {
        Shizuku.removeBinderReceivedListener(listener)
    }
    return Shizuku.pingBinder()
}

@RequiresApi(24)
private suspend fun executeShizukuCommand(
    service: IShizukuService,
    command: List<String>,
    writeStdin: (suspend (OutputStream) -> Unit)? = null
): String {
    return withTimeoutOrNull(COMMAND_TIMEOUT_MS) {
        coroutineScope {
            var processRef: IRemoteProcess? = null
            var stdinPfd: ParcelFileDescriptor? = null
            var stdoutPfd: ParcelFileDescriptor? = null
            var stderrPfd: ParcelFileDescriptor? = null

            val terminated = AtomicBoolean(false)
            fun terminateProcessAsync() {
                if (!terminated.compareAndSet(false, true)) return
                runCatching { stdinPfd?.close() }
                runCatching { stdoutPfd?.close() }
                runCatching { stderrPfd?.close() }
                val proc = processRef ?: return
                Thread {
                    runCatching { if (proc.alive()) proc.destroy() }
                }.apply {
                    name = "ShizukuDestroy"
                    isDaemon = true
                    start()
                }
            }

            val completionHandle = coroutineContext.job.invokeOnCompletion { cause ->
                if (cause != null) {
                    terminateProcessAsync()
                }
            }

            try {
                val process = withContext(Dispatchers.IO) {
                    val created = service.newProcess(command.toTypedArray(), null, null)
                        ?: throw IOException("Failed to start Shizuku remote process")
                    processRef = created
                    stdinPfd = created.outputStream
                    stdoutPfd = created.inputStream
                    stderrPfd = created.errorStream
                    created
                }

                val stdoutStream = stdoutPfd
                val stderrStream = stderrPfd
                val stdoutDeferred = async(Dispatchers.IO) {
                    if (stdoutStream == null) return@async ""
                    ParcelFileDescriptor.AutoCloseInputStream(stdoutStream)
                        .bufferedReader()
                        .use { it.readText().trim() }
                }
                val stderrDeferred = async(Dispatchers.IO) {
                    if (stderrStream == null) return@async ""
                    ParcelFileDescriptor.AutoCloseInputStream(stderrStream)
                        .bufferedReader()
                        .use { it.readText().trim() }
                }

                if (writeStdin != null) {
                    val stdinStream = stdinPfd ?: throw IOException("Missing Shizuku process stdin stream")
                    withContext(Dispatchers.IO) {
                        ParcelFileDescriptor.AutoCloseOutputStream(stdinStream).use { output ->
                            writeStdin(output)
                        }
                    }
                } else {
                    runCatching { stdinPfd?.close() }
                }

                val exitCode = awaitRemoteProcessExit(process, ::terminateProcessAsync)
                val stdout = stdoutDeferred.await()
                val stderr = stderrDeferred.await()

                if (exitCode != 0) {
                    val detail = stderr.ifEmpty { stdout.ifEmpty { "exit code $exitCode" } }
                    throw IOException("Shizuku command failed: $detail")
                }
                stdout.ifEmpty { stderr }
            } finally {
                completionHandle.dispose()
                if (terminated.compareAndSet(false, true)) {
                    runCatching { stdinPfd?.close() }
                    runCatching { stdoutPfd?.close() }
                    runCatching { stderrPfd?.close() }
                    val proc = processRef
                    if (proc != null) {
                        withContext(NonCancellable + Dispatchers.IO) {
                            runCatching { if (proc.alive()) proc.destroy() }
                        }
                    }
                }
            }
        }
    } ?: throw IOException("Shizuku command timed out: ${command.firstOrNull()}")
}

@RequiresApi(24)
private suspend fun awaitRemoteProcessExit(
    process: IRemoteProcess,
    onCancel: () -> Unit
): Int = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation {
        onCancel()
    }
    Thread {
        try {
            val exitCode = process.waitFor()
            if (continuation.isActive) {
                continuation.resume(exitCode)
            }
        } catch (e: Throwable) {
            if (continuation.isActive) {
                continuation.resumeWithException(e)
            }
        }
    }.apply {
        name = "ShizukuWaitFor"
        isDaemon = true
        start()
    }
}
