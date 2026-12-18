/*

SPDX-FileCopyrightText: 2026 microG Project Team
SPDX-License-Identifier: Apache-2.0
*/

package org.microg.gms.droidguard;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**

HTTP transport for {@link RemoteDroidGuardSession}.

<p>Protocol (backward compatible with single-step servers):

<ul>

<li>Request: {@code POST <serverUrl>} with the DroidGuard bytes as

<li>Response: HTTP 200 with the reply bytes as body.

</ul>

<p>Servers must implement the session/continue side of this protocol

for Play Integrity; see {@code docs/remote-droidguard-play-integrity.md}.

This client alone cannot make a single-step-only server pass Play

Integrity.
*/
public final class HttpRemoteDroidGuardTransport implements RemoteDroidGuardSession.Transport {

public static final String SESSION_HEADER = "X-DroidGuard-Session";
public static final String CONTINUE_HEADER = "X-DroidGuard-Continue";
public static final String MORE_STEPS_HEADER = "X-DroidGuard-More-Steps";

private static final int DEFAULT_CONNECT_TIMEOUT_MILLIS = 15_000;
private static final int DEFAULT_READ_TIMEOUT_MILLIS = 30_000;

private final String serverUrl;
private final int connectTimeoutMillis;
private final int readTimeoutMillis;

public HttpRemoteDroidGuardTransport(String serverUrl) {
this(serverUrl, DEFAULT_CONNECT_TIMEOUT_MILLIS, DEFAULT_READ_TIMEOUT_MILLIS);
}

public HttpRemoteDroidGuardTransport(String serverUrl, int connectTimeoutMillis, int readTimeoutMillis) {
if (serverUrl == null || serverUrl.isEmpty()) {
throw new IllegalArgumentException("serverUrl must not be empty");
}
this.serverUrl = serverUrl;
this.connectTimeoutMillis = connectTimeoutMillis;
this.readTimeoutMillis = readTimeoutMillis;
}

@Override
public RemoteDroidGuardSession.StepResult executeStep(byte[] request, String sessionId) throws IOException {
HttpURLConnection connection = (HttpURLConnection) new URL(serverUrl).openConnection();
try {
connection.setConnectTimeout(connectTimeoutMillis);
connection.setReadTimeout(readTimeoutMillis);
connection.setDoOutput(true);
connection.setRequestMethod("POST");
connection.setRequestProperty("Content-Type", "application/octet-stream");
if (sessionId != null && !sessionId.isEmpty()) {
connection.setRequestProperty(SESSION_HEADER, sessionId);
}
try (OutputStream out = connection.getOutputStream()) {
out.write(request);
}
int status = connection.getResponseCode();
if (status != HttpURLConnection.HTTP_OK) {
throw new IOException("Remote DroidGuard server returned HTTP " + status);
}
String nextSessionId = connection.getHeaderField(SESSION_HEADER);
boolean hasMoreSteps = isTrue(connection.getHeaderField(CONTINUE_HEADER))
|| isTrue(connection.getHeaderField(MORE_STEPS_HEADER));
byte[] payload;
try (InputStream in = connection.getInputStream()) {
payload = readAll(in);
}
return new RemoteDroidGuardSession.StepResult(payload, nextSessionId, hasMoreSteps);
} finally {
connection.disconnect();
}
}

private static boolean isTrue(String value) {
return value != null
&& ("true".equalsIgnoreCase(value.trim())
|| "1".equals(value.trim())
|| "yes".equalsIgnoreCase(value.trim()));
}

private static byte[] readAll(InputStream in) throws IOException {
ByteArrayOutputStream out = new ByteArrayOutputStream();
byte[] buffer = new byte[8192];
int read;
while ((read = in.read(buffer)) != -1) {
out.write(buffer, 0, read);
}
return out.toByteArray();
}
}