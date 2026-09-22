# Usage warnings

Introduced in app 0.1.24 / broker 0.1.15; dismissal behavior updated in app 0.1.25.

## Dismiss notices after reading

Closing the notice dialog, pressing Back, or tapping outside dismisses the notices shown there from the session banner. The overview still provides access to all currently available notices, including session-specific ones. Acknowledgement survives session changes, reconnection, and app restarts. At most 256 SHA-256 identifiers are stored, not warning text.

New notices still appear. For limit warnings, decreasing values within the same threshold count as the same notice. Crossing from 10% to 5%, exhausting the limit, or entering a new reset window creates a new notice. The former action that completely removed read Codex messages is no longer present. General warnings themselves remain in memory only for the current connection. Broker 0.1.15 needs no change for this dismissal behavior.

## Event handling and polling

The broker forwards explicitly permitted account-wide `account/rateLimits/updated` and `warning` notifications. These are notifications only, not server requests. Other global events and unrelated sessions remain filtered. The implementation follows app-server schemas and the [app-server documentation](https://learn.chatgpt.com/docs/app-server).

The app reads the existing limits on connection and every 60 seconds. A rate-limit event triggers another complete snapshot, so sparse events do not replace complete values. No model calls are made for this polling. Usage settings and the model catalog remain available.

## Limit banners

Overview and session banners report remaining allowance at 10%, 5%, and 0%. Opening a banner shows the notices in full. Current warnings remain available in the overview even when acknowledged in a session. Primary and secondary windows are separate, with readable names and backend-provided reset times. Reaching a reset time is not assumed to guarantee renewed access. Invalid or unknown values do not produce invented warnings, and repeated polling does not stack duplicates.

`rateLimitResetCredits.availableCount` is forwarded separately as `usage.availableResets`. It is neither a monetary credit balance nor the length of a potentially truncated detail list. A positive value points to `/usage` in the CLI; settings also show zero when known. Opening a notice never redeems a reset, and no reset is applied automatically. No new writable `/usage` command is added.

## General warnings

General Codex warnings are displayed as received, with at most 20 retained in memory and 16,000 characters per notice; truncation is explicitly marked. Session-specific warnings appear only in the matching conversation. Disconnecting removes old notices; reconnecting reads limits again. Earlier general warnings are not reconstructed from history. This feature adds neither Android system notifications nor another background connection.

## Verification

Tests cover 10/5/0-percent thresholds, recovery, both windows, repeats, invalid/unknown values, reset counts independent of detail rows, and account/session event filtering. Read-only daemon verification does not consume model usage or redeem resets. Complete device acceptance of banner behavior remains outstanding.
