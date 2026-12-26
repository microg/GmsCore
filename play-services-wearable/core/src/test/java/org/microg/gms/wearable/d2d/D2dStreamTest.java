/* SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0 */
package org.microg.gms.wearable.d2d;

import org.junit.Test;
import java.io.*;
import static org.junit.Assert.*;

public class D2dStreamTest {
    private D2dConnection[] peers() throws Exception {
        Ukey2Client client = new Ukey2Client();
        Ukey2Server server = new Ukey2Server();
        byte[] init = client.createClientInit();
        byte[] reply = server.acceptClientInit(init);
        server.acceptClientFinished(client.acceptServerInit(reply));
        assertArrayEquals(client.getVerificationString(32), server.getVerificationString(32));
        return new D2dConnection[]{client.completeVerifiedHandshake(), server.completeVerifiedHandshake()};
    }

    @Test public void fragmentedPacketRoundTrip() throws Exception {
        D2dConnection[] peers = peers();
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        D2dStream sender = new D2dStream(new ByteArrayInputStream(new byte[0]), wire);
        sender.setVerifiedConnection(peers[0]); sender.enablePacketMode(17);
        byte[] message = new byte[513];
        for (int i=0;i<message.length;i++) message[i]=(byte)i;
        sender.send(message);
        D2dStream receiver = new D2dStream(new ByteArrayInputStream(wire.toByteArray()), new ByteArrayOutputStream());
        receiver.setVerifiedConnection(peers[1]); receiver.enablePacketMode(17);
        assertArrayEquals(message, receiver.receive());
    }

    @Test public void unpacketizedRoundTrip() throws Exception {
        D2dConnection[] peers = peers();
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        D2dStream sender = new D2dStream(new ByteArrayInputStream(new byte[0]), wire);
        sender.setVerifiedConnection(peers[0]); sender.send(new byte[]{1,2,3});
        D2dStream receiver = new D2dStream(new ByteArrayInputStream(wire.toByteArray()), new ByteArrayOutputStream());
        receiver.setVerifiedConnection(peers[1]);
        assertArrayEquals(new byte[]{1,2,3}, receiver.receive());
    }

    @Test public void refusesUnauthenticatedSend() throws Exception {
        D2dStream stream = new D2dStream(new ByteArrayInputStream(new byte[0]), new ByteArrayOutputStream());
        try { stream.send(new byte[]{1}); fail(); } catch(IOException expected) { }
    }

    @Test public void rejectsOversizedLengthBeforeAllocation() throws Exception {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        new DataOutputStream(wire).writeInt(Integer.MAX_VALUE);
        D2dStream stream = new D2dStream(new ByteArrayInputStream(wire.toByteArray()), new ByteArrayOutputStream());
        stream.setVerifiedConnection(peers()[1]);
        try { stream.receive(); fail(); } catch(IOException expected) { }
    }
}
