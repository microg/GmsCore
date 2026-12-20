/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.wearable;

import java.nio.ByteBuffer;
import okio.ByteString;
import org.junit.Test;
import org.microg.wearable.proto.ChannelControlRequest;
import org.microg.wearable.proto.ChannelDataRequest;

import static org.junit.Assert.*;

public class ChannelEncodingTest {
    @Test public void decodesOpenWithLittleEndianFixed64ChannelId() throws Exception {
        // Synthetic identifier 0x0102030405060708 and path /test/channel.
        byte[] bytes = ByteString.decodeHex(
                "08011108070605040302011801320d2f746573742f6368616e6e656c4001").toByteArray();
        ChannelControlRequest control = ChannelControlRequest.ADAPTER.decode(bytes);
        assertEquals(Long.valueOf(0x0102030405060708L), control.channelId);
        assertEquals("/test/channel", control.path);
        assertEquals(Boolean.TRUE, control.supportsHalfClose);
        assertEquals(Integer.valueOf(1), control.type);
        assertArrayEquals(bytes, control.encode());
    }

    @Test public void preservesExplicitSequenceZeroAndLengthPrefixedData() throws Exception {
        // Independently assembled protobuf fields with a four-byte payload and record length.
        byte[] bytes = ByteString.decodeHex(
                "0a0d09080706050403020110011800120800000004010203041800").toByteArray();
        ChannelDataRequest data = ChannelDataRequest.ADAPTER.decode(bytes);
        assertEquals(Long.valueOf(0x0102030405060708L), data.header.channelId);
        assertEquals(Long.valueOf(0), data.header.requestId);
        assertEquals(Boolean.FALSE, data.finalMessage);
        ByteBuffer payload = data.payload.asByteBuffer();
        assertEquals(4, payload.getInt());
        byte[] content = new byte[payload.remaining()];
        payload.get(content);
        assertArrayEquals(new byte[]{1, 2, 3, 4}, content);
        assertArrayEquals(bytes, data.encode());
    }
}
