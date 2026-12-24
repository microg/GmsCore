/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.vision.face;

import org.junit.Test;

import java.nio.ByteBuffer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class YuvPlaneTest {
    @Test
    public void interleavesPlanarChromaInVuOrder() {
        YuvPlane y = new YuvPlane(ByteBuffer.wrap(new byte[]{1, 2, 3, 4, 5, 6, 7, 8}), 4, 1);
        YuvPlane u = new YuvPlane(ByteBuffer.wrap(new byte[]{9, 10}), 2, 1);
        YuvPlane v = new YuvPlane(ByteBuffer.wrap(new byte[]{11, 12}), 2, 1);

        assertArrayEquals(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 11, 9, 12, 10},
                YuvPlane.toNv21(4, 2, y, u, v));
    }

    @Test
    public void preservesCallerBuffersAcrossRepeatedReadsOfPaddedFrame() {
        ByteBuffer y = ByteBuffer.wrap(new byte[]{
                0, 1, 2, 3, 4, 0, 0, 5, 6, 7, 8, 0, 0,
                9, 10, 11, 12, 0, 0, 13, 14, 15, 16
        }).asReadOnlyBuffer();
        y.position(1);
        ByteBuffer uv = ByteBuffer.allocateDirect(10);
        uv.put(new byte[]{17, 18, 19, 20, 0, 0, 21, 22, 23, 24});
        uv.flip();
        ByteBuffer u = uv.duplicate();
        u.limit(9);
        ByteBuffer v = uv.duplicate();
        v.position(1);

        for (int i = 0; i < 2; i++) {
            byte[] frame = YuvPlane.toNv21(4, 4,
                    new YuvPlane(y, 6, 1), new YuvPlane(u, 6, 2), new YuvPlane(v, 6, 2));

            assertArrayEquals(new byte[]{
                    1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16,
                    18, 17, 20, 19, 22, 21, 24, 23
            }, frame);
            assertEquals(1, y.position());
            assertEquals(0, u.position());
            assertEquals(1, v.position());
            assertEquals(9, u.limit());
        }
    }

    @Test
    public void rejectsTruncatedPlaneWithoutConsumingInput() {
        ByteBuffer y = ByteBuffer.allocate(8);
        YuvPlane u = new YuvPlane(ByteBuffer.allocate(2), 2, 1);
        YuvPlane v = new YuvPlane(ByteBuffer.allocate(1), 2, 1);

        assertNull(YuvPlane.toNv21(4, 2, new YuvPlane(y, 4, 1), u, v));
        assertEquals(0, y.position());
    }
}
