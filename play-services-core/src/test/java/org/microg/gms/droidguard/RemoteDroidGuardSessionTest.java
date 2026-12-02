/*

SPDX-FileCopyrightText: 2026 microG Project Team
SPDX-License-Identifier: Apache-2.0
*/

package org.microg.gms.droidguard;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Unit tests for multi-step remote DroidGuard (issue #2851). No network, no Android APIs. */
public class RemoteDroidGuardSessionTest {

private static final class FakeTransport implements RemoteDroidGuardSession.Transport {
    final List<RemoteDroidGuardSession.StepResult> scripted = new ArrayList<>();
    final List<byte[]> requests = new ArrayList<>();
    final List<String> sessionIds = new ArrayList<>();

    @Override
    public RemoteDroidGuardSession.StepResult executeStep(byte[] request, String sessionId) {
        requests.add(request);
        sessionIds.add(sessionId);
        if (scripted.isEmpty()) throw new AssertionError("unexpected extra transport call");
        return scripted.remove(0);
    }
}

@Test
public void singleStepReturnsPayloadDirectly() throws IOException {
    FakeTransport transport = new FakeTransport();
    transport.scripted.add(RemoteDroidGuardSession.StepResult.terminal(new byte[]{1, 2}, null));
    RemoteDroidGuardSession session = new RemoteDroidGuardSession(transport);

    assertArrayEquals(new byte[]{1, 2}, session.execute(new byte[]{9}));
    assertEquals(1, transport.requests.size());
    assertArrayEquals(new byte[]{9}, transport.requests.get(0));
}

@Test
public void serverDrivenMultiStepLoopsUntilTerminal() throws IOException {
    FakeTransport transport = new FakeTransport();
    transport.scripted.add(RemoteDroidGuardSession.StepResult.moreSteps(new byte[]{10}, "s-1"));
    transport.scripted.add(RemoteDroidGuardSession.StepResult.moreSteps(new byte[]{20}, "s-1"));
    transport.scripted.add(RemoteDroidGuardSession.StepResult.terminal(new byte[]{30}, "s-1"));
    RemoteDroidGuardSession session = new RemoteDroidGuardSession(transport);

    assertArrayEquals(new byte[]{30}, session.execute(new byte[]{1}));
    assertEquals(3, transport.requests.size());
    // Each intermediate payload is fed back as the next request.
    assertArrayEquals(new byte[]{10}, transport.requests.get(1));
    assertArrayEquals(new byte[]{20}, transport.requests.get(2));
    // The session id is propagated to every step.
    assertTrue(transport.sessionIds.subList(1, 3).stream().allMatch("s-1"::equals));
    assertEquals("s-1", session.getSessionId());
}

@Test
public void sessionPreservedAcrossSeparateExecuteCalls() throws IOException {
    // Play Integrity's client-driven flow: several execute() calls on
    // the same instance must resume the same server session.
    FakeTransport transport = new FakeTransport();
    transport.scripted.add(RemoteDroidGuardSession.StepResult.terminal(new byte[]{1}, "s-42"));
    transport.scripted.add(RemoteDroidGuardSession.StepResult.terminal(new byte[]{2}, "s-42"));
    RemoteDroidGuardSession session = new RemoteDroidGuardSession(transport);

    session.execute(new byte[]{1});
    assertArrayEquals(new byte[]{2}, session.execute(new byte[]{3}));
    assertEquals(Arrays.asList(null, "s-42"), transport.sessionIds);
}

@Test
public void nonTerminatingServerIsBounded() {
    FakeTransport transport = new FakeTransport();
    for (int i = 0; i < RemoteDroidGuardSession.MAX_STEPS + 5; i++) {
        transport.scripted.add(RemoteDroidGuardSession.StepResult.moreSteps(new byte[]{(byte) i}, "s"));
    }
    RemoteDroidGuardSession session = new RemoteDroidGuardSession(transport);
    try {
        session.execute(new byte[]{0});
        fail("expected IOException after MAX_STEPS");
    } catch (IOException expected) {
        assertTrue(expected.getMessage().contains(String.valueOf(RemoteDroidGuardSession.MAX_STEPS)));
    }
    assertEquals(RemoteDroidGuardSession.MAX_STEPS, transport.requests.size());
}

@Test
public void closedSessionRejectsFurtherCalls() throws IOException {
    FakeTransport transport = new FakeTransport();
    transport.scripted.add(RemoteDroidGuardSession.StepResult.terminal(new byte[]{1}, null));
    RemoteDroidGuardSession session = new RemoteDroidGuardSession(transport);
    session.execute(new byte[]{1});
    session.close();
    try {
        session.execute(new byte[]{1});
        fail("expected IllegalStateException");
    } catch (IllegalStateException expected) {
        // expected
    }
}

}