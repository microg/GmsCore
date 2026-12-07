/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.sharing

import android.graphics.Bitmap
import android.graphics.Color
import org.microg.gms.nearby.sharing.protocol.QrMatrixEncoder

object QuickShareQrUtils {
    fun renderQrBitmap(content: String, targetSizePx: Int = 512, quietZoneModules: Int = 2): Bitmap {
        val matrix = QrMatrixEncoder.encodeUtf8(content)
        val totalModules = matrix.size + quietZoneModules * 2
        val scale = maxOf(1, targetSizePx / totalModules)
        val dim = totalModules * scale
        val pixels = IntArray(dim * dim) { Color.WHITE }

        for (my in 0 until matrix.size) {
            for (mx in 0 until matrix.size) {
                if (!matrix[mx, my]) continue
                val startX = (mx + quietZoneModules) * scale
                val startY = (my + quietZoneModules) * scale
                for (py in 0 until scale) {
                    val rowOffset = (startY + py) * dim
                    for (px in 0 until scale) {
                        pixels[rowOffset + startX + px] = Color.BLACK
                    }
                }
            }
        }
        return Bitmap.createBitmap(pixels, dim, dim, Bitmap.Config.ARGB_8888)
    }
}
