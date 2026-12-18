/*

SPDX-FileCopyrightText: 2026 microG Project Team
SPDX-License-Identifier: Apache-2.0
*/

package org.microg.gms.droidguard;

import java.io.IOException;

/**

Session-aware client for a remote DroidGuard server.

<p>Root cause of issue #2851 (client side): Play Integrity does not use

DroidGuard as a single request/response. It runs a multi-step process:

either one logical call drives several server round-trips, or it calls

DroidGuard several times in sequence and each call depends on the state

established by the previous one. The previous remote implementation

treated every call as an independent, stateless, single-step request, so

the server-side VM/session state was lost between steps and Play

Integrity could never complete.

<p>This class fixes both shapes of the problem:

<ul>

<li>Server-driven steps: {@link #execute(byte[])} loops while the

<li>Client-driven steps: the session id returned by the server is

the fix.</li>

</ul>

<p>The class is transport-agnostic and uses no Android APIs, so it can

be unit-tested on the JVM. {@link HttpRemoteDroidGuardTransport} is the

HTTP transport for a real server.
*/
public final class RemoteDroidGuardSession {

/**

Maximum server-driven steps followed inside a single
{@link #execute(byte[])} call. This bounds a misbehaving or
looping server instead of retrying forever.
*/
public static final int MAX_STEPS = 10;

/** One round-trip to the remote DroidGuard server. /
public interface Transport {
/*
* @param request bytes to send for this step; never null.
* @param sessionId session id from a previous step, or null for
* the first step of a new session.
* @return the server's reply for this step; never null.
*/
StepResult executeStep(byte[] request, String sessionId) throws IOException;
}

/** Immutable reply for one step. /
public static final class StepResult {
/* Payload for this step. Terminal payload for the last step. /
public final byte[] payload;
/* Session id to send on the next step, or null if unchanged. /
public final String sessionId;
/* True if the server requires at least one more step. */
public final boolean hasMoreSteps;

public StepResult(byte[] payload, String sessionId, boolean hasMoreSteps) {
    this.payload = payload;
    this.sessionId = sessionId;
    this.hasMoreSteps = hasMoreSteps;
}

public static StepResult terminal(byte[] payload, String sessionId) {
    return new StepResult(payload, sessionId, false);
}

public static StepResult moreSteps(byte[] nextRequest, String sessionId) {
    return new StepResult(nextRequest, sessionId, true);
}

}

private final Transport transport;
private String sessionId;
private boolean closed;

public RemoteDroidGuardSession(Transport transport) {
if (transport == null) throw new IllegalArgumentException("transport must not be null");
this.transport = transport;
}

/**

Runs one logical DroidGuard call, following every server-driven
step until the server returns a terminal payload.
@throws IOException if the server does not terminate within
{@link #MAX_STEPS} steps or the transport fails.

*/
public synchronized byte[] execute(byte[] input) throws IOException {
checkOpen();
if (input == null) throw new IllegalArgumentException("input must not be null");
byte[] request = input;
for (int step = 0; step < MAX_STEPS; step++) {
StepResult result = transport.executeStep(request, sessionId);
if (result == null) throw new IOException("Remote DroidGuard returned no result");
updateSessionId(result.sessionId);
if (!result.hasMoreSteps) {
return result.payload == null ? new byte[0] : result.payload;
}
request = result.payload == null ? new byte[0] : result.payload;
}
throw new IOException("Remote DroidGuard did not terminate after " + MAX_STEPS + " steps");
}

/**

Runs exactly one step and returns its raw result, preserving the
session for the next call. Use this when the caller (Play
Integrity) drives the multi-step flow itself; use
{@link #execute(byte[])} when the server drives it.
*/
public synchronized StepResult step(byte[] input) throws IOException {
checkOpen();
if (input == null) throw new IllegalArgumentException("input must not be null");
StepResult result = transport.executeStep(input, sessionId);
if (result == null) throw new IOException("Remote DroidGuard returned no result");
updateSessionId(result.sessionId);
return result;
}

/** Session id established so far, or null if no step has run yet. */
public synchronized String getSessionId() {
return sessionId;
}

public synchronized boolean isClosed() {
return closed;
}

/** Ends the session. Further calls throw {@link IllegalStateException}. */
public synchronized void close() {
closed = true;
sessionId = null;
}

private void updateSessionId(String newSessionId) {
if (newSessionId != null && !newSessionId.isEmpty()) {
sessionId = newSessionId;
}
}

private void checkOpen() {
if (closed) throw new IllegalStateException("RemoteDroidGuardSession is closed");
}
}