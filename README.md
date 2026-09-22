# Codex Dock Public

> **AI-GENERATED PROJECT:** This project was developed with OpenAI Codex and generative AI, including its source code, tests, and documentation. It may contain mistakes. An independent security review and complete device acceptance testing are still outstanding. Review the code and assess its suitability for your environment before use.

**Disclaimer:** This is an independent, unofficial project. It is not affiliated with, authorized by, or endorsed by OpenAI, Microsoft, or Google. Product and company names are trademarks or registered trademarks of their respective owners. Their use does not imply endorsement or partnership.

**Use at your own risk:** Source code, locally built binaries, documentation, and installation instructions are provided "as is", without warranty. You are responsible for verifying, configuring, and operating your installation safely. The terms of the [Eclipse Public License 2.0](LICENSE) apply.

## What is Codex Dock?

Codex Dock connects an Android app to a Windows broker so you can interact with Codex sessions running in WSL. The local CLI remains usable; disconnecting the app does not stop an ongoing Codex task.

- Loaded and saved sessions, live responses, and conversation history.
- Messages, attachments, voice input, questions, and approval requests.
- New sessions, working directories, Git worktrees, and archiving without deleting project files.
- Model and reasoning selection, plus available usage information.
- QR pairing with local code comparison, TLS 1.3, client certificates, and device revocation.

This edition contains source code and documentation. There is no preconfigured download server, active update channel, or bundled release signing key. Build and install updates manually. Android package ID: `org.example.codexdock`.

The documentation is in English. The current app and broker still contain German interface text; this publication does not translate the application UI. Control names below are described in English by their function.

## Requirements

- Windows with WSL, a Linux distribution, Python 3, and a configured Codex installation.
- Android 10 or later with a hardware-backed Android Keystore.
- Build tools: Go 1.27.1, JDK 21, Android SDK 35, and Build Tools 35.0.0.
- The Gradle wrapper downloads its build tools and dependencies on the first build.

The original Windows/WSL connection path was exercised with Codex CLI 0.153.4. Other versions require verification; the app-server protocol may change.

## Quick start: build from source

Run in WSL from the project directory:

```bash
export JAVA_HOME=/path/to/jdk-21
export ANDROID_HOME=/path/to/android-sdk
export GO=/path/to/go
./scripts/build.sh
```

The script runs Go tests, Android JVM tests, and lint. Outputs in `artifacts/`:

- `codex-dock-windows-amd64.exe`: Windows broker.
- `codex-dock-0.1.25-debug.apk`: Android development build.
- `dock-release.exe`: local Windows signing tool.

Debug APKs are for development. To build your own signed release APK, see [Builds and releases](UPDATES.md). An installation with a different package ID or signing key cannot be updated by this build.

## Start the Windows broker

Copy the executable to a permanent Windows directory. First check the connection in PowerShell:

```powershell
.\codex-dock-windows-amd64.exe --check --distro Ubuntu
```

Then start the broker, replacing the placeholder with your Windows machine's LAN address:

```powershell
.\codex-dock-windows-amd64.exe --distro Ubuntu --address <WINDOWS_LAN_IP>
```

`--user` selects the WSL user; `--codex` specifies an absolute Codex executable path. Without these options, WSL defaults and automatic path discovery apply. One broker serves one distribution and one user.

The broker starts the existing Codex daemon. Start the local Codex CLI in WSL afterwards. Independently started sessions may not be attached. `--check` also starts the daemon and leaves it running.

For phone access, allow TCP port 9741 specifically for the broker executable and the local subnet in the private Windows Firewall profile. The build does not create firewall rules. Keep the broker console open; a Windows service is not included.

## Pair Android

1. Install your locally built APK on the Android device.
2. Enter `pair` in the broker console and select the broker pairing control in the app.
3. Scan the QR code and compare the code shown on both devices.
4. If the codes match, enter the comparison code in the broker console.
5. Select a session. Disconnecting only closes the app connection.

`cancel` discards the invitation, `devices` lists paired devices, and `revoke DEVICE-ID` revokes a device. `quit` stops the broker; the Codex daemon remains running.

**Permissions and limitations:** Paired devices can access loaded and saved sessions belonging to the configured WSL user. There are no separate access roles. Screenshot protection is currently disabled. Android Auto support is an experimental prototype; device acceptance testing and an independent security review are incomplete.

## Documentation

- [Implementation status and limitations](IMPLEMENTATION-STATUS.md)
- [Builds, signing, and manual updates](UPDATES.md)
- [Security design](SECURITY-DESIGN.md) and [acceptance plan](SECURITY-ACCEPTANCE.md)
- [Protocol and limitations](docs/protocol.md)
- [Working directories and archiving](docs/workspaces-and-archive.md)
- [Questions and new sessions](docs/questions-and-new-sessions.md)
- [Approval notifications](docs/approval-notifications.md)
- [Usage warnings](docs/usage-warnings.md)
- [Android Auto prototype](docs/android-auto.md)

## License

Project source code and documentation are licensed under the **Eclipse Public License 2.0 (EPL-2.0)**; see [LICENSE](LICENSE). Bundled third-party components and dependencies retain their own licenses. Preserve existing notices, including those for Gradle and commonmark-java.
