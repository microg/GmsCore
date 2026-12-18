/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.connection;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public final class ShareFrame {
    public static final int MAX_FRAME_BYTES = 5 * 1024 * 1024;

    private ShareFrame() {
    }

    public static void writeFrame(OutputStream out, byte[] data) throws IOException {
        if (data == null) data = new byte[0];
        if (data.length > MAX_FRAME_BYTES) throw new IOException("frame too large");
        int n = data.length;
        out.write((n >>> 24) & 0xFF);
        out.write((n >>> 16) & 0xFF);
        out.write((n >>> 8) & 0xFF);
        out.write(n & 0xFF);
        out.write(data);
        out.flush();
    }

    public static byte[] readFrame(InputStream in) throws IOException {
        int b1 = in.read();
        int b2 = in.read();
        int b3 = in.read();
        int b4 = in.read();
        if ((b1 | b2 | b3 | b4) < 0) throw new EOFException();
        int n = (b1 << 24) | (b2 << 16) | (b3 << 8) | b4;
        if (n < 0 || n > MAX_FRAME_BYTES) throw new IOException("bad frame");
        byte[] data = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(data, off, n - off);
            if (r < 0) throw new EOFException();
            off += r;
        }
        return data;
    }
}
