/*
 * SPDX-FileCopyrightText: 2026, microG Project Team
 * SPDX-License-Identifier: Apache-2.0
 */

package org.microg.gms.nearby.connection;

import junit.framework.TestCase;

import com.google.android.gms.nearby.connection.AdvertisingOptions;
import com.google.android.gms.nearby.connection.DiscoveryOptions;
import com.google.android.gms.nearby.connection.Strategy;

import org.junit.Assert;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.UUID;

public class NearbyConnectionsTest extends TestCase {

    public void testStrategies() {
        Assert.assertNotNull(Strategy.P2P_CLUSTER);
        Assert.assertNotNull(Strategy.P2P_STAR);
        Assert.assertNotNull(Strategy.P2P_POINT_TO_POINT);
        Assert.assertNotSame(Strategy.P2P_CLUSTER, Strategy.P2P_STAR);
        Assert.assertNotSame(Strategy.P2P_STAR, Strategy.P2P_POINT_TO_POINT);
        Assert.assertNotSame(Strategy.P2P_CLUSTER, Strategy.P2P_POINT_TO_POINT);
    }

    public void testOptions() {
        AdvertisingOptions adv = new AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build();
        Assert.assertSame(Strategy.P2P_CLUSTER, adv.getStrategy());
        DiscoveryOptions disc = new DiscoveryOptions.Builder().setStrategy(Strategy.P2P_POINT_TO_POINT).build();
        Assert.assertSame(Strategy.P2P_POINT_TO_POINT, disc.getStrategy());
    }

    public void testServiceUuidStable() {
        UUID a = ConnectionUtils.serviceUuid("test-service");
        UUID b = ConnectionUtils.serviceUuid("test-service");
        Assert.assertEquals(a, b);
        Assert.assertNotEquals(a, ConnectionUtils.serviceUuid("other-service"));
    }

    public void testFrameRoundTrip() throws Exception {
        byte[] payload = "hello nearby".getBytes("UTF-8");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ShareFrame.writeFrame(out, payload);
        byte[] back = ShareFrame.readFrame(new ByteArrayInputStream(out.toByteArray()));
        Assert.assertArrayEquals(payload, back);
    }

    public void testFrameEmpty() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ShareFrame.writeFrame(out, new byte[0]);
        byte[] back = ShareFrame.readFrame(new ByteArrayInputStream(out.toByteArray()));
        Assert.assertEquals(0, back.length);
    }

    public void testFrameTooLarge() throws Exception {
        try {
            ShareFrame.writeFrame(new ByteArrayOutputStream(), new byte[ShareFrame.MAX_FRAME_BYTES + 1]);
            Assert.fail("expected IOException");
        } catch (IOException expected) {
        }
    }

    public void testFrameBadLength() throws Exception {
        try {
            ShareFrame.readFrame(new ByteArrayInputStream(new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF}));
            Assert.fail("expected IOException");
        } catch (IOException expected) {
        }
        try {
            ShareFrame.readFrame(new ByteArrayInputStream(new byte[]{0x00, 0x60, 0x00, 0x00}));
            Assert.fail("expected IOException");
        } catch (IOException expected) {
        }
    }

    public void testFrameTruncated() throws Exception {
        byte[] header = new byte[]{0, 0, 0, 12, 1, 2};
        try {
            ShareFrame.readFrame(new ByteArrayInputStream(header));
            Assert.fail("expected EOFException");
        } catch (EOFException expected) {
        }
    }

    public void testMdnsName() {
        String name = ConnectionUtils.mdnsServiceName("Pixel 8", "svc");
        Assert.assertTrue(name.endsWith(ConnectionUtils.MDNS_SERVICE_TYPE));
        Assert.assertNotEquals(ConnectionUtils.mdnsServiceName("Pixel 8", "svc-a"), ConnectionUtils.mdnsServiceName("Pixel 8", "svc-b"));
    }
}
