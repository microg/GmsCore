/*
 * Copyright (C) 2019 microG Project Team
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.microg.gms.maps.mapbox.utils

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import com.mapbox.mapboxsdk.LibraryLoader
import org.microg.gms.maps.mapbox.R
import java.io.File
import java.io.FileNotFoundException
import java.util.zip.ZipFile

class MultiArchLoader(private val mapContext: Context, private val appContext: Context) : LibraryLoader() {
    @SuppressLint("UnsafeDynamicallyLoadedCode")
    override fun load(name: String) {
        try {
            val otherAppInfo = mapContext.packageManager.getApplicationInfo(appContext.packageName, 0)
            var primaryCpuAbi = ApplicationInfo::class.java.getField("primaryCpuAbi").get(otherAppInfo) as String?
            if (primaryCpuAbi == "armeabi") {
                primaryCpuAbi = "armeabi-v7a"
            }
            if (primaryCpuAbi != null) {
                val path = "lib/$primaryCpuAbi/lib$name.so"
                val cacheFile = File("${appContext.cacheDir.absolutePath}/.gmscore/$path")
                cacheFile.parentFile?.mkdirs()
                val cacheFileStamp = File("${appContext.cacheDir.absolutePath}/.gmscore/$path.stamp")
                val cacheVersion = kotlin.runCatching { cacheFileStamp.readText() }.getOrNull()
                val modulePackage = mapContext.resources.getResourcePackageName(R.drawable.maps_default_marker)
                val module = mapContext.packageManager.getPackageInfo(modulePackage, 0)
                val apkFile = File(module.applicationInfo!!.sourceDir)
                val mapVersion = "$modulePackage/${module.versionName}"
                if (!cacheFile.exists() || cacheVersion != mapVersion) {
                    cacheFile.delete()
                    extractLibrary(apkFile, path, cacheFile)
                    cacheFileStamp.writeText(mapVersion)
                }
                cacheFile.setReadOnly()
                Log.d(TAG, "Loading $name from ${cacheFile.getPath()}")
                System.load(cacheFile.absolutePath)
                return
            }
        } catch (e: Exception) {
            Log.w(TAG, e)
        }
        Log.d(TAG, "Loading native $name")
        System.loadLibrary(name)
    }

    private fun extractLibrary(apkFile: File, path: String, cacheFile: File) {
        ZipFile(apkFile).use { zip ->
            val entry = zip.getEntry(path) ?: throw FileNotFoundException("$path does not exist in $apkFile")
            zip.getInputStream(entry).use { input ->
                cacheFile.outputStream().use { input.copyTo(it) }
            }
        }
    }

    companion object {
        private val TAG = "GmsMultiArchLoader"
    }

}
