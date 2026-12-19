#!/usr/bin/env python3
"""Sign a locally built release. Private signing material stays in .keys/, outside source control."""
from pathlib import Path
import os
import secrets
import re
import shutil
import subprocess

root = Path(__file__).resolve().parents[1]
apk = root / "app/build/outputs/apk/release/app-release-unsigned.apk"
if not apk.exists():
    raise SystemExit("Build the release first: ./gradlew assembleRelease")
sdk = Path(os.environ.get("ANDROID_HOME", os.environ.get("ANDROID_SDK_ROOT", str(Path.home() / "Android/Sdk"))))
versions = sorted((sdk / "build-tools").iterdir(), key=lambda p: tuple(int(x) for x in p.name.split(".") if x.isdigit()))
signer = versions[-1] / "apksigner"
java_home = os.environ.get("JAVA_HOME")
keytool = str(Path(java_home) / "bin/keytool") if java_home else shutil.which("keytool")
if not keytool or not signer.exists():
    raise SystemExit("Set JAVA_HOME and ANDROID_HOME to a JDK and Android SDK installation.")
keys = Path(os.environ.get("RIVU_KEYS_DIR", root / ".keys"))
keys.mkdir(mode=0o700, exist_ok=True)
keys.chmod(0o700)
password_file = keys / "release-password.txt"
keystore = keys / "rivu-release.p12"
if not password_file.exists():
    if keystore.exists():
        raise SystemExit("Existing keystore has no password file. Restore its password before signing.")
    fd = os.open(password_file, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(secrets.token_urlsafe(36))
env = dict(os.environ, RIVU_SIGN_PASSWORD=password_file.read_text().strip())
if java_home:
    env["PATH"] = str(Path(java_home) / "bin") + os.pathsep + env.get("PATH", "")
if not keystore.exists():
    subprocess.run([keytool, "-genkeypair", "-keystore", str(keystore), "-storetype", "PKCS12", "-alias", "rivu",
                    "-keyalg", "RSA", "-keysize", "3072", "-sigalg", "SHA256withRSA", "-validity", "10000",
                    "-dname", "CN=Rivu local builds", "-storepass:env", "RIVU_SIGN_PASSWORD", "-keypass:env", "RIVU_SIGN_PASSWORD"], check=True, env=env)
    keystore.chmod(0o600)
version = re.search(r'versionName = "([^\"]+)"', (root / "app/build.gradle.kts").read_text()).group(1)
out = root / f"dist/rivu-{version}.apk"
out.parent.mkdir(exist_ok=True)
subprocess.run([str(signer), "sign", "--ks", str(keystore), "--ks-key-alias", "rivu", "--ks-pass", "env:RIVU_SIGN_PASSWORD",
                "--key-pass", "env:RIVU_SIGN_PASSWORD", "--out", str(out), str(apk)], env=env, check=True)
subprocess.run([str(signer), "verify", "--verbose", str(out)], env=env, check=True)
print(f"Signed APK: {out}")
print(f"Signing material is stored in {keys}; retain it to sign future updates.")
