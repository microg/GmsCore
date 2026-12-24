/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.vision.face;

import java.nio.ByteBuffer;

final class YuvPlane {
    private final ByteBuffer buffer;
    private final int rowStride;
    private final int pixelStride;

    YuvPlane(ByteBuffer buffer, int rowStride, int pixelStride) {
        // The caller may read the same frame again after detection.
        this.buffer = buffer.slice();
        this.rowStride = rowStride;
        this.pixelStride = pixelStride;
    }

    static byte[] toNv21(int width, int height, YuvPlane y, YuvPlane u, YuvPlane v) {
        if (width <= 0 || height <= 0 || width % 2 != 0 || height % 2 != 0) return null;
        int chromaWidth = width / 2;
        int chromaHeight = height / 2;
        long pixels = (long) width * height;
        if (pixels + pixels / 2 > Integer.MAX_VALUE || !y.fits(width, height)
                || !u.fits(chromaWidth, chromaHeight) || !v.fits(chromaWidth, chromaHeight)) {
            return null;
        }

        byte[] nv21 = new byte[(int) (pixels + pixels / 2)];
        y.copyTo(nv21, 0, 1, width, height);
        v.copyTo(nv21, (int) pixels, 2, chromaWidth, chromaHeight);
        u.copyTo(nv21, (int) pixels + 1, 2, chromaWidth, chromaHeight);
        return nv21;
    }

    private boolean fits(int width, int height) {
        long rowBytes = (long) (width - 1) * pixelStride + 1;
        return pixelStride > 0 && rowStride >= rowBytes
                && (long) (height - 1) * rowStride + rowBytes <= buffer.limit();
    }

    private void copyTo(byte[] output, int offset, int step, int width, int height) {
        for (int row = 0; row < height; row++) {
            int start = row * rowStride;
            if (pixelStride == 1 && step == 1) {
                buffer.position(start);
                buffer.get(output, offset, width);
                offset += width;
            } else {
                for (int col = 0; col < width; col++) {
                    output[offset] = buffer.get(start + col * pixelStride);
                    offset += step;
                }
            }
        }
    }
}
