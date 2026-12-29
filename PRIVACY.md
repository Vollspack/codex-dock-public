# Privacy and data flows

Codex Dock is a local-first client. It does not intentionally add advertising
or analytics telemetry.

- The Android app sends messages, answers, approvals, selected attachments and
  pairing data to the Windows broker chosen by the user.
- The broker forwards permitted session actions to the configured Codex
  app-server in WSL and returns session metadata and responses to paired
  devices.
- Session text, tool output and attachments can therefore leave the phone and
  reach the user's Windows/WSL system and the Codex service configured there.
- Pairing keys remain in Android Keystore; broker identity and device records
  use the Windows user's protected storage. These mechanisms do not protect a
  compromised host or an already-authorized device.
- Local logs, Codex data, broker state and uploaded files are controlled by the
  user's operating-system accounts and Codex configuration. This project does
  not provide a hosted storage service or a promise of automatic deletion.

Before use, review the Codex provider's terms and privacy information and the
local retention of the selected WSL user. Do not connect real personal or
confidential conversations unless the configured environment is approved for
them.

For privacy questions, use the repository's issue tracker without including
personal data; security-sensitive reports belong in `SECURITY.md`.
