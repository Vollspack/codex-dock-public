# Implementation status

Source versions: Android app 0.1.25, Windows broker 0.1.15. This public edition uses an independent Git history and a generic Android package ID.

## Included functionality

Windows/WSL broker, Android app, pairing, session access, messages and attachments, approvals, questions, working directories, worktrees, archiving, and usage information. Feature details are in `docs/`.

## Public edition differences

- No internal handover reports, operational logs, personal device reports, or personal filesystem paths.
- No predefined download page, website deployment, or active update channel.
- No release signing keys or original update trust anchor.
- Your own APK signing identity uses a separate Windows DPAPI store.
- Diagnostic WSL user and Codex executable parameters must be supplied explicitly.
- All project documentation is in English; application UI text has not been translated.

## Verification and limitations

`scripts/build.sh` runs Go tests, Android JVM tests, Android lint, and builds. Automated tests do not replace complete device or security acceptance testing. The original Windows/WSL integration was exercised; this public edition must be verified in each target environment.

Outstanding work includes complete Android/LAN lifecycle tests, an independent security review, Android Auto device acceptance, and an operator-specific release and recovery process. Screenshot protection is disabled. All paired devices can access sessions of the same configured WSL user; there is no role-based access model.

The [security acceptance plan](SECURITY-ACCEPTANCE.md) states requirements rather than claiming all checks have passed. The [security design](SECURITY-DESIGN.md) also describes historical design decisions; current source code and tests determine implemented limits.

## Public edition checks on September 22, 2026

- Go tests passed; Windows broker and Windows signing tool built successfully.
- Android debug APK built successfully; 76 JVM tests passed.
- Android lint reported no errors and 28 warnings; existing warnings remain open.
- Shell syntax and local documentation links checked.
- Publication content checked for internal identifiers, personal paths, private network addresses, and common secret patterns.
- Documentation reviewed and translated into English, with personal test observations removed.
- Signed release binaries were neither validated nor published, and device/LAN acceptance was not repeated for this export.
