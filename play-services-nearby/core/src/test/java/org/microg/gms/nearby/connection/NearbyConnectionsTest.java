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
import java.util.UUID;

public class NearbyConnectionsTest extends TestCase {

    public void testStrategies() {
        Assert.assertNotNull(Strategy.P2P_CLUSTER);
        Assert.assertNotNull(Strategy.P2P_STAR);
        Assert.assertNotNull(Strategy.P2P_POINT_TO_POINT);
    }

    public void testOptions() {
        AdvertisingOptions adv = new AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build();
        Assert.assertEquals(Strategy.P2P_CLUSTER, adv.getStrategy());
        DiscoveryOptions disc = new DiscoveryOptions.Builder().setStrategy(Strategy.P2P_POINT_TO_POINT).build();
        Assert.assertEquals(Strategy.P2P_POINT_TO_POINT, disc.getStrategy());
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

    public void testMdnsName() {
        String name = ConnectionUtils.mdnsServiceName("Pixel 8", "svc");
        Assert.assertTrue(name.endsWith(ConnectionUtils.MDNS_SERVICE_TYPE));
    }
}
