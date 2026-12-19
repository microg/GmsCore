/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.vision.face

import java.nio.ByteBuffer

internal class Yuv420Plane(
    buffer: ByteBuffer,
    private val rowStride: Int,
    private val pixelStride: Int
) {
    // Other consumers of the Image can move the original buffer's position.
    private val buffer = buffer.duplicate()

    fun containsSamples(width: Int, height: Int): Boolean {
        if (rowStride <= 0 || pixelStride <= 0) return false
        val lastSample = (height - 1).toLong() * rowStride + (width - 1).toLong() * pixelStride
        return lastSample < buffer.limit()
    }

    fun copyTo(width: Int, height: Int, output: ByteArray, offset: Int, outputStride: Int) {
        val bulkCopy = pixelStride == 1 && outputStride == 1
        val source = if (bulkCopy) buffer.duplicate() else buffer
        val outputRowStride = width * outputStride
        for (row in 0 until height) {
            val sourceRow = row * rowStride
            val outputRow = offset + row * outputRowStride
            if (bulkCopy) {
                source.position(sourceRow)
                source.get(output, outputRow, width)
            } else {
                for (column in 0 until width) {
                    output[outputRow + column * outputStride] = source.get(sourceRow + column * pixelStride)
                }
            }
        }
    }
}

internal fun packYuv420ToNv21(width: Int, height: Int, y: Yuv420Plane, u: Yuv420Plane, v: Yuv420Plane): ByteArray? {
    if (width <= 0 || height <= 0 || width % 2 != 0 || height % 2 != 0) return null
    val lumaSize = width.toLong() * height
    val outputSize = lumaSize + lumaSize / 2
    if (outputSize > Int.MAX_VALUE) return null

    val chromaWidth = width / 2
    val chromaHeight = height / 2
    if (!y.containsSamples(width, height) ||
        !v.containsSamples(chromaWidth, chromaHeight) ||
        !u.containsSamples(chromaWidth, chromaHeight)
    ) return null

    val output = ByteArray(outputSize.toInt())
    val chromaOffset = lumaSize.toInt()
    y.copyTo(width, height, output, 0, 1)
    v.copyTo(chromaWidth, chromaHeight, output, chromaOffset, 2)
    u.copyTo(chromaWidth, chromaHeight, output, chromaOffset + 1, 2)
    return output
}
