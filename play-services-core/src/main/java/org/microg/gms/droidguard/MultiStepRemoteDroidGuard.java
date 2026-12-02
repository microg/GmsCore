/*

SPDX-FileCopyrightText: 2026 microG Project Team
SPDX-License-Identifier: Apache-2.0
*/

package org.microg.gms.droidguard;

import java.io.Closeable;
import java.io.IOException;

/**

Drop-in remote DroidGuard client for Play Integrity.

<p>Usage (important): create <em>one</em> instance per Play Integrity

request and reuse it for every DroidGuard step of that request, then

{@link #close()} it. Creating a new instance per step starts a new

server session each time and reproduces the original bug.

<pre>

MultiStepRemoteDroidGuard guard =

try {

} finally {

}

</pre>

<p>Wiring point: the DroidGuard / Play Integrity service that

previously constructed a fresh single-step remote client per call

should construct one {@code MultiStepRemoteDroidGuard} per integrity

request and pass it through all of that request's steps.
*/
public final class MultiStepRemoteDroidGuard implements Closeable {

private final RemoteDroidGuardSession session;

public MultiStepRemoteDroidGuard(String serverUrl) {
this(new HttpRemoteDroidGuardTransport(serverUrl));
}

public MultiStepRemoteDroidGuard(RemoteDroidGuardSession.Transport transport) {
this.session = new RemoteDroidGuardSession(transport);
}

/** One logical DroidGuard call, following all server-driven steps. */
public byte[] run(byte[] input) throws IOException {
return session.execute(input);
}

/** Exactly one step, for callers that drive the steps themselves. */
public RemoteDroidGuardSession.StepResult step(byte[] input) throws IOException {
return session.step(input);
}

public String getSessionId() {
return session.getSessionId();
}

@Override
public void close() {
session.close();
}
}