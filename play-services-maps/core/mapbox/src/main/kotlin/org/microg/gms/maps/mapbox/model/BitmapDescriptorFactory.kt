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

package org.microg.gms.maps.mapbox.model

import android.content.res.Resources
import android.graphics.*
import android.os.Parcel
import android.util.DisplayMetrics
import android.util.Log
import com.google.android.gms.dynamic.IObjectWrapper
import com.google.android.gms.dynamic.ObjectWrapper
import com.google.android.gms.maps.model.internal.IBitmapDescriptorFactoryDelegate
import com.mapbox.mapboxsdk.maps.MapboxMap
import com.mapbox.mapboxsdk.maps.Style
import org.microg.gms.maps.mapbox.R
import org.microg.gms.maps.mapbox.runOnMainLooper
import org.microg.gms.utils.toHexString
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest

private class DeferredBitmapDescriptor(create: () -> BitmapDescriptorImpl?) {
    val descriptor by lazy(create)
}

internal fun IObjectWrapper?.unwrapBitmapDescriptor(): BitmapDescriptorImpl? =
    when (val value = ObjectWrapper.unwrap(this)) {
        is BitmapDescriptorImpl -> value
        is DeferredBitmapDescriptor -> value.descriptor
        else -> null
    }

object BitmapDescriptorFactoryImpl : IBitmapDescriptorFactoryDelegate.Stub() {
    private val TAG = "GmsMapBitmap"
    private var resources: Resources? = null
    private var mapResources: Resources? = null
    private val maps = hashSetOf<MapboxMap>()
    private val bitmaps = hashMapOf<String, Bitmap>()
    private val refCount = hashMapOf<String, Int>()

    fun initialize(mapResources: Resources?, resources: Resources?) {
        BitmapDescriptorFactoryImpl.mapResources = mapResources ?: resources
        if (resources != null) BitmapDescriptorFactoryImpl.resources = resources
    }

    fun registerMap(map: MapboxMap) {
        Log.d(TAG, "registerMap")
        map.getStyle {
            synchronized(bitmaps) {
                it.addImages(bitmaps)
            }
        }
        maps.add(map)
    }

    fun unregisterMap(map: MapboxMap?) {
        maps.remove(map)
    }

    fun put(style: Style.Builder) {
        synchronized(bitmaps) {
            for (bitmap in bitmaps) {
                style.withImage(bitmap.key, bitmap.value)
            }
        }
    }

    fun bitmapSize(id: String): FloatArray =
        bitmaps[id]?.let { floatArrayOf(it.width.toFloat(), it.height.toFloat()) }
            ?: floatArrayOf(0f, 0f)

    fun disposeDescriptor(id: String) {
        synchronized(refCount) {
            if (refCount.containsKey(id)) {
                val old = refCount[id]!!
                if (old > 1) {
                    refCount[id] = old - 1;
                    return
                }
            }
        }
        unregisterBitmap(id)
    }

    private fun unregisterBitmap(id: String) {
        synchronized(bitmaps) {
            if (!bitmaps.containsKey(id)) return
            bitmaps.remove(id)
        }

        for (map in maps) {
            map.getStyle {
                runOnMainLooper {
                    try {
                        it.removeImage(id)
                    } catch (e: Exception) {
                        Log.w(TAG, e)
                    }
                }
            }
        }

        refCount.remove(id)
    }

    private fun registerBitmap(
        id: String,
        descriptorCreator: (id: String, size: FloatArray) -> BitmapDescriptorImpl = ::BitmapDescriptorImpl,
        needsAppResources: Boolean = false,
        bitmapCreator: () -> Bitmap?
    ): IObjectWrapper {
        fun createDescriptor(): BitmapDescriptorImpl {
            registerImage(id, bitmapCreator)
            return descriptorCreator(id, bitmapSize(id))
        }

        if (!needsAppResources || resources != null) return ObjectWrapper.wrap(createDescriptor())

        // Defer loading until the map provides the app's resources
        return ObjectWrapper.wrap(DeferredBitmapDescriptor {
            try {
                createDescriptor()
            } catch (e: IOException) {
                logBitmapFailure(id, e)
                null
            }
        })
    }

    private fun logBitmapFailure(id: String, cause: IOException? = null) {
        Log.w(TAG, "Failed to register bitmap $id", cause)
    }

    private fun registerImage(id: String, bitmapCreator: () -> Bitmap?) {
        val bitmap: Bitmap? = synchronized(bitmaps) {
            if (bitmaps.contains(id)) return@synchronized null
            val bitmap = bitmapCreator()?.ensureMapboxDensity(id)
            if (bitmap == null) {
                logBitmapFailure(id)
                return@synchronized null
            }
            bitmaps[id] = bitmap
            bitmap
        }

        if (bitmap != null) {
            for (map in maps) {
                map.getStyle {
                    runOnMainLooper {
                        it.addImage(id, bitmap)
                    }
                }
            }
        }

        synchronized(refCount) {
            refCount[id] = (refCount[id] ?: 0) + 1
        }
    }

    private fun Bitmap.ensureMapboxDensity(id: String): Bitmap {
        if (density > 0) return this

        val densityDpi = resources?.displayMetrics?.densityDpi
            ?: mapResources?.displayMetrics?.densityDpi
            ?: DisplayMetrics.DENSITY_DEFAULT

        Log.w(TAG, "Bitmap $id has density=$density; using densityDpi=$densityDpi for Mapbox")

        return try {
            copy(config ?: Bitmap.Config.ARGB_8888, false).also {
                it.density = densityDpi
            }
        } catch (e: Throwable) {
            this.also {
                it.density = densityDpi
            }
        }
    }

    override fun fromResource(resourceId: Int): IObjectWrapper = registerBitmap("resource-$resourceId", needsAppResources = true) {
        val bitmap = BitmapFactory.decodeResource(resources, resourceId)
        if (bitmap == null) {
            try {
                Log.d(TAG, "Resource $resourceId not found in $resources (${resources?.getResourceName(resourceId)})")
            } catch (e: Resources.NotFoundException) {
                Log.d(TAG, "Resource $resourceId not found in $resources")
            }
        }
        bitmap
    }

    override fun fromAsset(assetName: String): IObjectWrapper = registerBitmap("asset-$assetName", needsAppResources = true) {
        resources?.assets?.open(assetName)?.use { BitmapFactory.decodeStream(it) }
    }

    override fun fromFile(fileName: String): IObjectWrapper = registerBitmap("file-$fileName") {
        BitmapFactory.decodeFile(fileName)
    }

    override fun defaultMarker(): IObjectWrapper = registerBitmap("marker") {
        BitmapFactory.decodeResource(mapResources, R.drawable.maps_default_marker)
    }

    private fun adjustHue(cm: ColorMatrix, value: Float) {
        var value = value
        value = cleanValue(value, 180f) / 180f * Math.PI.toFloat()
        if (value == 0f) {
            return
        }
        val cosVal = Math.cos(value.toDouble()).toFloat()
        val sinVal = Math.sin(value.toDouble()).toFloat()
        val lumR = 0.213f
        val lumG = 0.715f
        val lumB = 0.072f
        val mat = floatArrayOf(lumR + cosVal * (1 - lumR) + sinVal * -lumR, lumG + cosVal * -lumG + sinVal * -lumG, lumB + cosVal * -lumB + sinVal * (1 - lumB), 0f, 0f, lumR + cosVal * -lumR + sinVal * 0.143f, lumG + cosVal * (1 - lumG) + sinVal * 0.140f, lumB + cosVal * -lumB + sinVal * -0.283f, 0f, 0f, lumR + cosVal * -lumR + sinVal * -(1 - lumR), lumG + cosVal * -lumG + sinVal * lumG, lumB + cosVal * (1 - lumB) + sinVal * lumB, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f)
        cm.postConcat(ColorMatrix(mat))
    }

    private fun cleanValue(p_val: Float, p_limit: Float): Float {
        return Math.min(p_limit, Math.max(-p_limit, p_val))
    }

    override fun defaultMarkerWithHue(hue: Float): IObjectWrapper? {
        return registerBitmap("marker-${hue.toInt()}", { id, size -> ColorBitmapDescriptorImpl(id, size, hue) }) {
            val bitmap = BitmapFactory.decodeResource(mapResources, R.drawable.maps_default_marker).copy(Bitmap.Config.ARGB_8888, true)
            val paint = Paint()
            val matrix = ColorMatrix()
            val huex = hue % 360f
            adjustHue(matrix, if (huex > 180f) huex - 360f else huex)
            paint.setColorFilter(ColorMatrixColorFilter(matrix))

            val canvas = Canvas(bitmap)
            canvas.drawBitmap(bitmap, 0f, 0f, paint)
            bitmap
        }
    }

    private fun Bitmap.sha256(): String {
        val bytes = ByteArray(rowBytes * height)
        copyPixelsToBuffer(ByteBuffer.wrap(bytes))
        return MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
    }

    override fun fromBitmap(bitmap: Bitmap): IObjectWrapper = registerBitmap("bitmap-${bitmap.sha256()}") { bitmap }

    override fun fromPath(absolutePath: String): IObjectWrapper = registerBitmap("path-$absolutePath") { BitmapFactory.decodeFile(absolutePath) }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        if (super.onTransact(code, data, reply, flags)) {
            true
        } else {
            Log.d(TAG, "onTransact [unknown]: $code, $data, $flags"); false
        }
}
