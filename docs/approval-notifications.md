# Phone approval notifications

Introduced in app 0.1.19; question notifications were added in app 0.1.20.

Enable background approval notifications in settings and grant Android notification permission. The option is off by default. When a session opens, a foreground service maintains a separate TLS connection with broker identity pinning for that session. Android Auto is not required. Only the most recently selected session is monitored, not every saved conversation. A quiet persistent status notification indicates that the connection is active.

When the app is in the background, command and file approval requests appear in the approval notification channel. Notifications contain only the session name and a generic indication, not commands or file contents, and are private on the lock screen. Tapping one opens the matching session, where the request is reviewed and answered. There are no approval buttons in the notification itself. Answers remain bound to the original socket and subscription epoch. A healthy connection is not unnecessarily reconnected by `onStart`. Phone and Android Auto services use independent runtime instances and may follow different sessions.

Updates do not duplicate notifications. Completed requests, session changes, returning to the app, disabling the feature, and removing pairing clear notifications. Leaving the app again reminds the user of still-pending approvals. Stop the service in settings or through its persistent notification. Manually disconnecting the phone connection also disables approval notifications.

The service starts while the app is visible, not in `onStop`, and does not bypass Android background-start restrictions. There is no boot start, `START_STICKY`, or automatic replay of unconfirmed decisions. The network, VPN if used, and broker must remain reachable. The service reconnects after connection loss, but missed approval events are not replayed as a persistent broker queue. After process loss, saved request IDs cannot execute old approvals. Android power management may also affect delivery; offline push delivery is not guaranteed.

## Verification

Automated coverage includes subscription epochs, single-use decisions, notification deduplication, resolution, multiple requests, thread changes, foreground/background transitions, and stopping.

Device checks still include permission denial and grant, screen off, requesting an approval from the computer, tapping the notification, checking the matching session and approval controls, allowing/rejecting, resolving on another client, network loss, stopping the service, and restarting the app. Do not use real user approvals as unattended test actions.

Questions use the same option and retain its existing value. See [Questions and new sessions](questions-and-new-sessions.md) for the differences between pending RPC questions and asynchronous questions.
