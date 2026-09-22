# Android client and secure device pairing

Original design baseline: September 16, 2026. An initial implementation exists, but this document is not a security certification. See [Implementation status](IMPLEMENTATION-STATUS.md) for current limitations. Sections labelled proposed describe design requirements; implementation details and later changes are distinguished below.

## Requirements

- Provide a dedicated Android remote client.
- Use QR codes for convenient pairing backed by strong cryptographic authentication.
- Treat the local network as untrusted. Design the interface as if it could be exposed to active Internet attacks.
- Before pairing and authentication succeed, expose no Codex access, session lists, metadata, history, tools, or management functions. Unpaired clients can access only the bounded pairing procedure.
- This security goal does not imply that the broker is approved for Internet exposure.

## Proposed pairing procedure

Exact message formats, cryptographic parameters, libraries, and state transitions must be specified and reviewed. The original design requires:

1. Pairing can be opened only locally at the Windows broker. New pairing is closed by default.
2. The broker creates a cryptographically random one-time invitation containing a 256-bit secret with a short lifetime, initially proposed as two minutes. The QR code contains the broker address, cryptographic identity, and invitation, not a permanent device credential or private key.
3. Android scans the code and checks the anchored broker identity when establishing encryption. It sends the invitation only to that authenticated broker. A TLS connection with certificate verification disabled is insufficient.
4. Android creates its own key pair. The private key stays on the device in protected operating-system storage. Hardware requirements and behavior on unsupported devices must be explicit.
5. The app proves possession of both the invitation and device private key. Fresh challenges and binding to the broker identity, invitation, and device key protect against replay.
6. Both sides show a comparison code derived from the pairing exchange. The user compares it and confirms the particular device locally at the broker. A chosen device name alone is not identity proof.
7. Only then is the device authorized. Invitation consumption is atomic; expiry and cancellation invalidate it. Concurrent attempts cannot register multiple devices or transfer confirmation to another key.

Scanning alone grants no Codex access. The QR code is sensitive until expiry or consumption and must not enter logs, telemetry, or version control. Reservation, failed-attempt, cancellation, and denial-of-pairing behavior require explicit rules.

## Proposed authentication after pairing

- TLS 1.3 with mutual certificate authentication for normal client access.
- A separate private key per client. Only registered, valid, non-revoked devices are accepted; a copied public certificate is insufficient.
- No permanent shared password or bearer secret as the sole device authenticator.
- No TLS 0-RTT control actions, to avoid their replay risk.
- Per-device revocation must close existing connections and remain effective for new connections, resumed sessions, and later actions.
- Certificate issuance, expiry, renewal, broker key replacement, lost devices, app reinstallation, and recovery need defined workflows. Rotation must not silently fall back to unverified identities.
- Use established cryptography and TLS libraries. The custom diagnostic WebSocket probe is not a production implementation.

A first-time client has no client certificate. Pairing therefore needs a tightly limited, server-authenticated entry point that grants no regular access. The implementation must separate this from mTLS application access, whether through routes, listeners, ports, or equivalent controls.

## Access states

| State | Permitted access |
| --- | --- |
| Unknown device, pairing closed | No application functions; requests rejected |
| Unknown device, pairing open | Bounded pairing procedure only |
| Pairing awaiting local confirmation | No Codex functions |
| Paired device, current connection not authenticated | No regular functions |
| Paired and authenticated device | Explicitly allowed actions on permitted sessions only |
| Revoked device | No access; existing connections closed |

TLS handshakes and generic rejections remain observable, but must reveal no session or system details. Each new connection authenticates the device again; prior pairing does not replace connection verification.

## Interface protection

- Central default-deny access control. No unauthenticated network diagnostics, status, version, or management endpoints.
- An explicit action allowlist, not a general Codex RPC proxy. Validate device, permission, session binding, and parameters for every action.
- Authenticate before normal WebSocket access and maintain authorization/revocation checks throughout long-lived connections.
- Bound message sizes, time, connections, and resources. Rate-limit pairing and protect against replay, malformed requests, and resource exhaustion. Account for distributed load rather than relying solely on per-IP limits.
- Do not log secrets or conversation contents. Security events should remain diagnosable without those contents.
- Protect local management from unauthorized local processes. A loopback address alone is not permission.
- Any future browser client needs its own HTTPS trust/login model, strict origin checks, and cross-site protections. Android QR pairing does not bypass browser certificate requirements.

A compromised Windows host or authorized client is a separate threat that transport cryptography cannot resolve. Operating-system key protection, limited privileges, and safe updates are part of the broader design. A single broker cannot guarantee availability against arbitrary volumetric attacks.

## Security acceptance

The [acceptance plan](SECURITY-ACCEPTANCE.md) assigns stable IDs and expected results. It is not fully completed. Functional tests and strong cryptography alone do not establish security of the whole application.

Required cases include incorrect broker identities; expired/reused invitations; concurrent redemption; proof of private-key possession; altered comparison codes; missing local confirmation; revoked devices on existing, new, and resumed connections; unauthorized actions; malformed/oversized messages; and resource exhaustion. An independent security review remains outstanding.

References:

- [TLS 1.3, RFC 8446](https://www.rfc-editor.org/rfc/rfc8446.html): transport, certificate authentication, and 0-RTT risks.
- [OWASP WebSocket Security](https://cheatsheetseries.owasp.org/cheatsheets/WebSocket_Security_Cheat_Sheet.html): authentication, authorization, origins, limits, and logging.
- [W3C WebAuthn](https://www.w3.org/TR/webauthn-3/): a possible future browser approach, not the current Android implementation.

## Implemented pairing baseline

A shared TLS 1.3 listener on TCP 9741 permits only `POST /pair` without a client certificate. Before upgrading `/v1/channel` to WebSocket, the broker requires a valid, registered, non-revoked certificate. Offered unknown certificates are rejected during the TLS handshake. There is no network management endpoint. Browser origins and query parameters are rejected.

Invitations contain a 256-bit random secret and last two minutes. The P-256 device key signs SHA-256 of the defined transcript, including the broker SPKI pin, invitation ID, secret, public key, and device name. The first valid request atomically binds the invitation to that key. The local comparison code contains 48 bits of the transcript hash. Only explicit local confirmation registers the device.

After confirmation, repeating the same signed request before expiry may retrieve only the already issued **public** certificate; it cannot register another device. This replay is deliberately idempotent. Interpret PAIR-01, PAIR-03, and PAIR-06 in terms of registration rather than repeated certificate retrieval. A new invitation provides a new challenge.

Before sending the invitation secret, Android verifies the QR-provided SHA-256 SPKI pin and broker certificate validity. This targeted trust binding replaces public-CA trust for the self-signed broker identity; there is no trust-all fallback. The device key is hardware-backed in Android Keystore. Windows persists broker identity and device registrations atomically using DPAPI under the current user. Decryption failure does not create a replacement identity.

## Resource limits and later changes

The original baseline limited connections to 64 TCP connections and 16 active WebSockets, with two per device. Broker 0.1.15 increases the per-device WebSocket limit to twelve while retaining the global limit of 16, and removes connections after 90 seconds without a response, including before reconnection.

Other baseline limits include 64 registered device keys, 120 pairing requests per minute globally, 16 concurrent pairing requests, and a 4,096-byte pairing body. The original command body limit was 64 KiB, with 120 commands per minute per connection and a ten-second write timeout. Attachment support increases the WebSocket message allowance as described below. These limits reduce resource abuse but do not guarantee availability under arbitrary load; current source code is authoritative.

## Attachments

The existing mTLS channel accepts up to three Base64 attachments totaling 6 MiB of raw data, with a WebSocket message ceiling of 8 MiB plus 128 KiB. Uploads belong to `send`/`steer` for the selected thread and use the same write deduplication.

Validation precedes storage. PNG, JPEG, and GIF images up to 40 megapixels are forwarded as `localImage`; other files are referenced as text paths. Filenames cannot choose destination paths. An embedded Python program receives JSON only through standard input and creates private random directories outside the repository.

The upload store has a 256 MiB quota and a process lock. Data remains until the operator manually removes unnecessary uploads. Files are not automatically executed. WSL permissions do not provide encryption or isolation against the same Windows/WSL user. Android grants access only to selected documents, not general storage access.

## Public edition updates

In-app updates are disabled and no original signing trust anchor is included. See [Builds and updates](UPDATES.md) before developing a separate update channel. Disabling updates is not a substitute for maintaining dependencies and installing reviewed releases.
