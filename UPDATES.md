# Builds, signing, and manual updates

This edition has no active update or download server. The app does not make update requests. Install and update it manually using APKs you build yourself.

## Development build

Requirements and `scripts/build.sh` are described in the [README](README.md). The build creates the debug APK, broker, and Windows signing tool under `artifacts/`. This directory is excluded from version control.

## Your own release APK

In WSL, with `JAVA_HOME`, `ANDROID_HOME`, and `GO` set:

```bash
./scripts/build.sh
(cd android && ./gradlew :app:assembleRelease)
./scripts/package-release.sh
```

The signing helper runs on Windows. The project and build tools must be accessible from the Windows default WSL distribution. It creates your own APK signing identity and stores it using Windows DPAPI in the current Windows account at `%APPDATA%\CodexDockPublicRelease\apk-signing.dpapi`. No private keys are bundled. Reuse your identity for subsequent versions and increment the version code and name in `android/app/build.gradle.kts`.

The script verifies the APK signature and creates checksums for the APK and broker. It uploads nothing. Optional broker Authenticode signing uses `DOCK_SIGNING_THUMBPRINT` and your own trusted certificate in the Windows certificate store. Without that certificate, the executable has no Authenticode signature.

`sign-apk.py` is an internal pipe helper. Never run its `init` mode directly or log its output: that output contains signing secrets. Use the Windows signing tool instead. Plan recovery of your signing identity before distributing production builds; a DPAPI file alone is not a portable backup.

## Manual updates

Build a new APK using the same package ID and your existing signing key, then install it on Android. Android asks for installation confirmation. An existing app signed with a different key cannot be replaced by a normal update. To replace the broker, stop the old executable and start the new one.

## Optional: your own update channel

The signed update metadata implementation is retained as a starting point, but disabled by `BuildConfig.IN_APP_UPDATES=false`. `updates.example.invalid` is only a nonfunctional placeholder in source code and tests.

To develop your own channel, configure your own HTTPS host and allowed path in `UpdateManifest.kt`, embed your own public DER trust key at `android/app/src/main/assets/update-key.der`, and explicitly enable the build option. The signing tool supports exporting your public key using `--public` and signing a JSON payload using `--payload` and `--out`. Private metadata signing keys remain in the separate DPAPI store of your Windows account.

Metadata requires schema 1, the matching package ID, version, HTTPS APK URL, SHA-256, size, issue time, and expiry time. The app requires HTTP/2, signed metadata, permitted URLs, and a matching APK signature. No ready-made deployment script is included. Before enabling updates, run your own end-to-end tests, including rejected signatures and actual device upgrades.
