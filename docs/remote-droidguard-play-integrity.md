
Play Integrity over remote DroidGuard

Status: client-side multi-step support is implemented in this repository
(see below). The server and a full end-to-end setup have not been
verified in this repository — see "What is not solved here".

Why this exists

Play Integrity does not use DroidGuard as a single request/response.
It runs a multi-step process: either one logical call drives several
server round-trips, or it calls DroidGuard several times in sequence,
each step depending on state established by the previous one. The old
remote DroidGuard client treated every call as an independent,
stateless, single-step request, so server-side state was lost between
steps and Play Integrity could never complete over a remote server,
even though most other DroidGuard users (single-step) worked.

What changed in the client
RemoteDroidGuardSession (play-services-core/.../droidguard/):
transport-agnostic session. execute() loops while the server
reports more steps (bounded by MAX_STEPS = 10) and retains the
server session id across separate execute() / step() calls.
HttpRemoteDroidGuardTransport: HTTP transport for that session.
POST <serverUrl>, body = DroidGuard bytes,
Content-Type: application/octet-stream. Session:
X-DroidGuard-Session request/response header. Continuation:
X-DroidGuard-Continue: true (alias X-DroidGuard-More-Steps).
Servers sending neither header behave as before (single-step).
MultiStepRemoteDroidGuard: convenience client. Create one
instance per Play Integrity request and reuse it for every step of
that request, then close it. Creating a new instance per step
reproduces the original bug. The DroidGuard / Play Integrity service
should construct one instance per integrity request and pass it
through all of that request's steps.
Unit tests: RemoteDroidGuardSessionTest — single step, server-driven
multi-step chaining, session preserved across separate calls,
non-terminating server bounded at MAX_STEPS, closed-session guard.
No network and no Android APIs are used by the tests.
Client/server protocol
Direction	Contents
Request	POST DroidGuard bytes, X-DroidGuard-Session if established
Response (200)	Reply bytes; X-DroidGuard-Session if the session changed; X-DroidGuard-Continue: true if another step is required
Setting up a phone as a DroidGuard server (guide)

This is a guide, not a turnkey server in this repository. A server
implementation is needed on the server phone, e.g. the external
kaduvert/PlayIntegrityServer project (not in this repo, not verified
here). Do not expose the server to the public internet.

Server phone: use a spare phone that itself passes Play
Integrity. In practice that currently means a device with microG
or GApps, a root solution (Magisk / KernelSU or similar), and the
integrity tooling that keeps it passing (e.g. PlayIntegrityFix /
TrickyStore or similar, or a Zygisk module such as AlwaysStrong).
This repository does not manage or update that tooling for you.
Keeping the server phone passing is still required — the remote
setup only moves that work off the phone you carry daily.
Install the server software on the server phone and start it.
It must listen on a port, implement the protocol above (session +
continue), and forward DroidGuard requests to the attestation
flow on that phone.
Network: put both phones on the same trusted network, or use a
VPN / WireGuard / SSH tunnel. Do not port-forward the DroidGuard
port to the internet without authentication: anyone who can reach
it can request attestation through your server phone.
Client phone (microG): in microG settings enable remote
DroidGuard and enter the server URL, e.g.
http://<server-phone-ip>:<port>/ (exact path depends on the
server you run). Use the same URL for every step of one request —
the client keeps one session per request.
Test: request a Play Integrity token from an app that uses it
(e.g. the app that previously failed). If it fails, check, in
order: server reachable, server phone itself still passes
integrity, server logs show more than one step / a session id,
and the client is not creating a new remote client per step.
Troubleshooting
Only the first step reaches the server / token fails immediately:
the server is single-step-only, or the client is not reusing one
MultiStepRemoteDroidGuard per request.
Endless steps / timeouts: the server is looping; the client stops
after 10 steps per call and reports an error instead of hanging.
Token is for the wrong app / device: integrity tokens are scoped.
The server must attest for the requesting app/device environment;
a generic unprivileged app or Termux process is not a substitute
for the attestation flow on the server phone.
What is not solved here
No DroidGuard server is shipped in this repository. The external
server project mentioned above is not verified end-to-end here.
No management of Magisk / KernelSU / PlayIntegrityFix /
TrickyStore / AlwaysStrong on the server phone, and no claim that
a stock (unrooted, locked-bootloader) phone can act as a server.
PR #3471 was reported as possibly solving the multi-step client
issue but was not verified; this change is an independent,
test-covered implementation of the same client-side requirement.