/*
 * SPDX-FileCopyrightText: 2025, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing.ui

import android.graphics.Bitmap
import android.graphics.Color
import org.microg.gms.nearby.sharing.protocol.QrMatrixGenerator

object QrCodeBitmapRenderer {
    fun render(content: String, targetSizePx: Int = 640, quietZoneModules: Int = 4): Bitmap {
        val matrix = QrMatrixGenerator.encode(content)
        val moduleCount = matrix.size
        val totalModules = moduleCount + quietZoneModules * 2
        val scale = (targetSizePx / totalModules).coerceAtLeast(4)
        val bitmapSize = totalModules * scale

        val pixels = IntArray(bitmapSize * bitmapSize) { Color.WHITE }
        for (y in 0 until moduleCount) {
            for (x in 0 until moduleCount) {
                if (!matrix[y][x]) continue
                val startX = (x + quietZoneModules) * scale
                val startY = (y + quietZoneModules) * scale
                for (dy in 0 until scale) {
                    val rowOffset = (startY + dy) * bitmapSize
                    for (dx in 0 until scale) {
                        pixels[rowOffset + startX + dx] = Color.BLACK
                    }
                }
            }
        }
        return Bitmap.createBitmap(pixels, bitmapSize, bitmapSize, Bitmap.Config.ARGB_8888)
    }
}
