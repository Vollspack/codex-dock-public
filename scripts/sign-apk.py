#!/usr/bin/env python3
"""Internal subprocess for dock-release.exe. Secret material travels only in pipes.
Never invoke init directly in a terminal: its stdout is the encrypted-vault input.
"""
import base64
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile


def run():
    mode, java_home, signer, *paths = sys.argv[1:]
    with tempfile.TemporaryDirectory(prefix="codex-dock-sign-") as directory:
        os.chmod(directory, 0o700)
        keyfile = Path(directory) / "release.p12"
        env = os.environ.copy()
        if mode == "init":
            password = secrets.token_urlsafe(48)
            env["DOCK_SIGN_PASSWORD"] = password
            subprocess.run([
                str(Path(java_home) / "bin/keytool"), "-genkeypair", "-noprompt",
                "-keystore", str(keyfile), "-storetype", "PKCS12", "-alias", "codex-dock",
                "-storepass:env", "DOCK_SIGN_PASSWORD", "-keypass:env", "DOCK_SIGN_PASSWORD",
                "-keyalg", "RSA", "-keysize", "3072", "-validity", "10000",
                "-dname", "CN=Codex Dock Release",
            ], check=True, env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            json.dump({"keystore": base64.b64encode(keyfile.read_bytes()).decode(), "password": password}, sys.stdout)
        elif mode == "sign" and len(paths) == 2:
            data = json.loads(sys.stdin.buffer.read(65536))
            keyfile.write_bytes(base64.b64decode(data["keystore"], validate=True))
            os.chmod(keyfile, 0o600)
            env["DOCK_SIGN_PASSWORD"] = data["password"]
            subprocess.run([
                str(Path(java_home) / "bin/java"), "-jar", signer, "sign",
                "--ks", str(keyfile), "--ks-key-alias", "codex-dock",
                "--ks-pass", "env:DOCK_SIGN_PASSWORD", "--key-pass", "env:DOCK_SIGN_PASSWORD",
                "--out", paths[1], paths[0],
            ], check=True, env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        else:
            raise ValueError("invalid signing invocation")


if __name__ == "__main__":
    try:
        run()
    except Exception:
        print("APK signing operation failed", file=sys.stderr)
        sys.exit(1)
