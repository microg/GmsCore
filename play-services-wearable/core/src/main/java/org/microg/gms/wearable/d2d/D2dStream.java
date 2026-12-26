/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.wearable.d2d;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.util.Arrays;

/** Length framing and packet mode used by smartdevice direct-transfer pipes. */
public final class D2dStream implements AutoCloseable {
    private final DataInputStream input;
    private final DataOutputStream output;
    private D2dConnection connection;
    private int packetSize;
    private int sendId;
    private int receiveId;
    private boolean closed;

    public D2dStream(InputStream input, OutputStream output) {
        this.input = new DataInputStream(input);
        this.output = new DataOutputStream(output);
    }

    /** Negotiates UKEY2 only. Peer authentication must be performed by the caller. */
    public Ukey2Server negotiateSource() throws IOException, GeneralSecurityException {
        writeRecord(new byte[]{8});
        if (!Arrays.equals(readRecord(), new byte[]{8})) throw new GeneralSecurityException("UKEY2 required");
        Ukey2Server server = new Ukey2Server();
        writeRecord(server.acceptClientInit(readRecord()));
        server.acceptClientFinished(readRecord());
        writeRecord(new byte[]{1, 1, 2, 3, 5, 8});
        return server;
    }

    /** Caller supplies a connection only after authenticating the handshake. */
    public void setVerifiedConnection(D2dConnection connection) {
        if (this.connection != null || connection == null) throw new IllegalStateException("Connection already set or absent");
        this.connection = connection;
    }

    /** Enable only after exchanging unpacketized bootstrap options/configurations. */
    public void enablePacketMode(int maximumPacketSize) throws IOException {
        if (maximumPacketSize <= 0 || maximumPacketSize > D2dConnection.MAX_RECORD_LENGTH) throw new IOException("Invalid packet size");
        packetSize = maximumPacketSize;
    }

    public byte[] receive() throws IOException, GeneralSecurityException {
        requireConnection();
        if (packetSize == 0) return connection.decode(readRecord());
        byte[] assembled = null;
        int offset = 0, index = 0, id = 0;
        do {
            Proto packet = Proto.parse(readRecord(), D2dConnection.MAX_RECORD_LENGTH + 64);
            long messageId = packet.number(1), packetIndex = packet.number(2), length = packet.number(3);
            byte[] data = packet.bytes(4);
            if (assembled == null) {
                if (messageId <= receiveId || messageId > Integer.MAX_VALUE || length <= 0 || length > D2dConnection.MAX_RECORD_LENGTH)
                    throw new IOException("Invalid packet message");
                assembled = new byte[(int) length];
                id = (int) messageId;
            }
            if (messageId != id || packetIndex != index++ || length != assembled.length || data.length == 0 || data.length > packetSize || data.length > assembled.length - offset)
                throw new IOException("Invalid packet sequence");
            System.arraycopy(data, 0, assembled, offset, data.length);
            offset += data.length;
        } while (offset < assembled.length);
        byte[] payload = connection.decode(assembled);
        receiveId = id;
        return payload;
    }

    public synchronized void send(byte[] payload) throws IOException, GeneralSecurityException {
        requireConnection();
        byte[] record = connection.encode(payload);
        if (packetSize == 0) { writeRecord(record); return; }
        if (sendId == Integer.MAX_VALUE) throw new IOException("Packet identifiers exhausted");
        int id = ++sendId;
        for (int offset = 0, index = 0; offset < record.length; index++) {
            int end = Math.min(offset + packetSize, record.length);
            writeRecord(Proto.message().number(1, id).number(2, index).number(3, record.length)
                    .bytes(4, Arrays.copyOfRange(record, offset, end)).encode());
            offset = end;
        }
    }

    private void requireConnection() throws IOException {
        if (closed || connection == null) throw new IOException("No authenticated connection");
    }

    private byte[] readRecord() throws IOException {
        int length = input.readInt();
        if (length <= 0 || length > D2dConnection.MAX_RECORD_LENGTH + 64) throw new IOException("Invalid direct-transfer record length");
        byte[] record = new byte[length];
        input.readFully(record);
        return record;
    }

    private void writeRecord(byte[] record) throws IOException {
        output.writeInt(record.length);
        output.write(record);
        output.flush();
    }

    @Override public void close() throws IOException {
        closed = true;
        if (connection != null) connection.close();
        try { input.close(); } finally { output.close(); }
    }
}
