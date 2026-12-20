/*
 * SPDX-FileCopyrightText: 2026 microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */
package org.microg.gms.wearable.d2d;

import org.junit.Test;

import java.security.GeneralSecurityException;

import static org.junit.Assert.*;

public class D2dEnvelopeTest {
    @Test
    public void rejectsAuthenticatedInvalidIvCiphertextAndAssociatedData() throws Exception {
        for (byte[] record : new byte[][] {
                signed(header(new byte[15],0),new byte[16]),
                signed(header(new byte[16],0),new byte[15]),
                signed(header(new byte[16],0),new byte[0]),
                signed(header(new byte[16],1),new byte[16])
        }) {
            assertThrows(GeneralSecurityException.class, () -> new D2dConnection(new byte[32],new byte[32]).decode(record));
        }
    }

    @Test
    public void preservesEmptyAndMaximumLengthPayloads() throws Exception {
        D2dConnection sender = new D2dConnection(new byte[32],new byte[32]);
        D2dConnection receiver = new D2dConnection(new byte[32],new byte[32]);
        assertArrayEquals(new byte[0],receiver.decode(sender.encode(new byte[0])));
        byte[] maximum = new byte[D2dConnection.MAX_PAYLOAD_LENGTH];
        maximum[0]=7;
        maximum[maximum.length-1]=9;
        assertArrayEquals(maximum,receiver.decode(sender.encode(maximum)));
        sender.close();
        receiver.close();
        assertThrows(IllegalStateException.class, () -> sender.encode(new byte[0]));
        assertThrows(IllegalStateException.class, () -> receiver.decode(new byte[0]));
    }

    @Test
    public void rejectsNegativeAndOversizedPublicCoordinates() throws Exception {
        for (byte[] coordinate : new byte[][] {new byte[0],new byte[]{(byte)0xff},new byte[34]}) {
            byte[] encoded = Proto.message().number(1,1).bytes(2,Proto.message()
                    .bytes(1,coordinate).bytes(2,new byte[]{1}).encode()).encode();
            assertThrows(GeneralSecurityException.class, () -> D2dCrypto.parsePublicKey(encoded));
        }
    }

    private static byte[] header(byte[] iv,int associatedLength) {
        return Proto.message().number(1,1).number(2,2).bytes(5,iv)
                .bytes(6,Proto.message().number(1,13).number(2,1).encode())
                .number(7,associatedLength).encode();
    }

    private static byte[] signed(byte[] header,byte[] ciphertext) throws Exception {
        byte[] signed = Proto.message().bytes(1,header).bytes(2,ciphertext).encode();
        return Proto.message().bytes(1,signed).bytes(2,D2dCrypto.hmac(D2dCrypto.messageKey(new byte[32],"SIG:1"),signed)).encode();
    }
}
