/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.wearable;

import org.junit.Test;
import org.microg.wearable.proto.Connect;
import org.microg.wearable.proto.MessagePiece;
import org.microg.wearable.proto.RootMessage;
import okio.ByteString;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import static org.junit.Assert.*;

public class WearableConnectionTest {
    private static final WearableConnection.Listener LISTENER = new WearableConnection.Listener() {
        public void onConnected(WearableConnection connection) {}
        public void onMessage(WearableConnection connection, RootMessage message) {}
        public void onDisconnected() {}
    };

    @Test public void handlesFragmentedInputAndConsecutiveRecords() throws Exception {
        RootMessage message = new RootMessage.Builder().connect(new Connect.Builder().id("watch").build()).build();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        StreamWearableConnection writer = new StreamWearableConnection(new ByteArrayInputStream(new byte[0]), output, LISTENER);
        writer.writeMessage(message);
        writer.writeMessage(message);
        ByteArrayInputStream input = new ByteArrayInputStream(output.toByteArray()) {
            @Override public synchronized int read(byte[] bytes, int offset, int length) {
                return super.read(bytes, offset, Math.min(1, length));
            }
        };
        StreamWearableConnection reader = new StreamWearableConnection(input, new ByteArrayOutputStream(), LISTENER);
        assertEquals(message, reader.readMessage());
        assertEquals(message, reader.readMessage());
    }

    @Test public void rejectsNegativeAndOversizedLengths() throws Exception {
        for (int length : new int[]{-1, 0, 20 * 1024 * 1024 + 1}) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            new DataOutputStream(bytes).writeInt(length);
            StreamWearableConnection reader = new StreamWearableConnection(new ByteArrayInputStream(bytes.toByteArray()), new ByteArrayOutputStream(), LISTENER);
            assertThrows(IOException.class, reader::readMessage);
        }
    }

    @Test public void rejectsIncorrectDigest() throws Exception {
        RootMessage message = new RootMessage.Builder().connect(new Connect.Builder().id("watch").build()).build();
        MessagePiece piece = new MessagePiece.Builder().data(ByteString.of(message.encode())).digest("incorrect").thisPiece(1).totalPieces(1).build();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(piece.encode().length);
        out.write(piece.encode());
        StreamWearableConnection reader = new StreamWearableConnection(new ByteArrayInputStream(bytes.toByteArray()), new ByteArrayOutputStream(), LISTENER);
        assertThrows(IOException.class, reader::readMessage);
    }

    @Test public void closesTransportAndNotifiesDisconnectOnEof() {
        boolean[] disconnected = {false};
        boolean[] closed = {false};
        StreamWearableConnection connection = new StreamWearableConnection(new ByteArrayInputStream(new byte[0]), new ByteArrayOutputStream(), new WearableConnection.Listener() {
            public void onConnected(WearableConnection connection) {}
            public void onMessage(WearableConnection connection, RootMessage message) { fail("Unexpected message"); }
            public void onDisconnected() { disconnected[0] = true; }
        }, () -> closed[0] = true);
        connection.run();
        assertTrue(closed[0]);
        assertTrue(disconnected[0]);
    }
}
