# Security acceptance plan

Original baseline: September 16, 2026, derived from the [security design](SECURITY-DESIGN.md). **This is a target acceptance plan, not a list of passed tests. Only a subset has automated coverage; see [Implementation status](IMPLEMENTATION-STATUS.md) for results and limitations.** A successful Windows/WSL connection test does not replace these checks.

Keep IDs stable to connect automated tests, issue reports, and reviews. Reconcile design changes with this plan. Historical requirements must be read alongside the implemented pairing semantics, particularly idempotent retrieval of an already issued public certificate.

## Test setup and evidence

- An isolated broker with two authorized test devices A/B, an unknown device U, and a revoked device R.
- A controllable test clock and a Codex test adapter that counts calls and supplies synthetic data only. Do not run attack tests against production sessions.
- Real TLS/WebSocket integration tests in addition to isolated state and permission tests. Verify Android key protection and operating-system integration on supported device classes.
- For rejected access, verify both the network response and **zero forwarded Codex actions and zero disclosed session data**. An HTTP error alone is insufficient.
- Record commit, environment, parameters, expected/actual behavior, and sanitized diagnostics per run. Generate temporary test keys at runtime; never retain private keys, invitation codes, or raw conversations as test artifacts.
- Specify concrete limits and acceptable response times, then measure them against the actual implementation.

## Access control

| ID | Attempt | Expected result |
| --- | --- | --- |
| ACCESS-01 | U requests every registered network route while pairing is closed | No application function, including session, version, status, or management data |
| ACCESS-02 | U requests normal routes while pairing is open | Pairing procedure only; no Codex calls |
| ACCESS-03 | An unconfirmed device requests session access | Rejected until local confirmation completes |
| ACCESS-04 | U requests a normal WebSocket upgrade or immediately sends RPC data | No regular channel or forwarding to Codex |
| ACCESS-05 | A sends a Codex method outside the allowlist | Rejected despite valid device authentication |
| ACCESS-06 | A alters a session ID or requests an unauthorized session | Per-action access control; no unauthorized contents or side effects |
| ACCESS-07 | Alternative path spellings, HTTP methods, or newly added routes | Central access control remains effective; new routes protected by default |
| ACCESS-08 | An unauthorized local process tries to open or confirm pairing | Loopback origin alone grants no permission |

## QR pairing

| ID | Attempt | Expected result |
| --- | --- | --- |
| PAIR-01 | Valid invitation, correct broker identity and device key, local comparison and confirmation | Exactly one registration; invitation cannot register another device |
| PAIR-02 | Valid QR code but a peer with the wrong cryptographic identity | App stops before sending the one-time secret; no trust-anyway fallback |
| PAIR-03 | Wrong, expired, cancelled, or consumed invitation | No new registration or Codex access; only the documented idempotent certificate retrieval is permitted |
| PAIR-04 | Two devices redeem the same invitation concurrently | At most one registration; confirmation cannot switch to the competing key |
| PAIR-05 | Attacker substitutes the device key, broker ID, or pairing context | Proof or comparison fails; no registration |
| PAIR-06 | Replay of recorded proof of possession | Cannot authorize a new registration; repeated public-certificate retrieval follows the explicitly bound idempotent path only |
| PAIR-07 | Scan succeeds but local confirmation is absent, denied, or late | No registration or provisional session access |
| PAIR-08 | Invitation is cancelled or expires during verification | Atomic final check prevents late authorization |
| PAIR-09 | Broker restarts during open or incomplete pairing | Discard outstanding invitations; no partially authorized device |
| PAIR-10 | Many invalid invitations and deliberately stalled pairings | Defined time/resource limits; no unbounded queues or confirmation dialogs |

## Device authentication and revocation

| ID | Attempt | Expected result |
| --- | --- | --- |
| AUTH-01 | A connects with its registered certificate and corresponding private key | Normal access requires valid proof of possession |
| AUTH-02 | U copies a public certificate without the private key | Authentication fails |
| AUTH-03 | Unknown, invalid, or expired certificate | No regular connection or weaker fallback |
| AUTH-04 | A is revoked while connected | Connection closes within the specified deadline; no newly authorized actions or output afterwards |
| AUTH-05 | R opens a new connection or resumes a TLS session | Revocation remains effective, including with an earlier valid session ticket |
| AUTH-06 | A is revoked while B remains authorized | A loses access; B remains usable within its permissions |
| AUTH-07 | Broker restarts after revocation | Revocation persists; corrupted authorization storage does not fail open |
| AUTH-08 | TLS downgrade or 0-RTT control data | No operation below TLS 1.3 and no processing of 0-RTT actions |
| AUTH-09 | A revoked device attempts certificate renewal or recovery | No revocation bypass; specify the workflow before implementation |

Distinguish Codex work accepted before revocation from new actions. Explicitly decide whether accepted work continues; revocation must not accidentally terminate shared sessions.

## Robustness and confidentiality

| ID | Attempt | Expected result |
| --- | --- | --- |
| ROBUST-01 | Oversized, fragmented, compressed, or malformed messages | Limits before uncontrolled allocation, including after decompression; no process crash |
| ROBUST-02 | Slow handshakes, idle connections, and slow readers | Timeouts and bounded output buffers; healthy connections remain usable |
| ROBUST-03 | Load from one or multiple source addresses | Global and appropriate additional limits; not solely IP-based protection |
| ROBUST-04 | Same control request repeated after disconnection | At most one intended execution under the specified request-ID/deduplication rules |
| ROBUST-05 | Codex connection fails and recovers | No device-verification bypass or unintended write replay |
| SECRET-01 | Errors, pairing, revocation, and protocol failures with synthetic sensitive markers | Markers absent from logs, telemetry, URLs, and persistent diagnostics |
| SECRET-02 | Android key handling on each supported device class | Required protection demonstrated; missing hardware follows an explicit decision, never silent fallback |
| SECRET-03 | Modified QR code, excessive fields, or unexpected schema | Strict validation; no arbitrary file, intent, or command execution |

## Specifications to maintain

1. Pairing protocol, context binding, comparison code, atomic transitions, and local management permissions.
2. TLS/certificate libraries, broker trust anchor, device identity, and rotation/recovery.
3. Separation of pairing and normal mTLS access, with a complete route/action inventory.
4. Device/session authorization, including already accepted work at revocation.
5. Size, time, concurrency, rate, and retry limits, plus measurement procedures.

## Release criteria

Passing functional tests alone is insufficient for a security release. Relevant cases must pass against the actual implementation, exceptions must be assessed, dependency/update review must be included, and an independent security review must be completed. This plan is a starting point, not proof of coverage against every attack.
