#!/usr/bin/env python3
"""Use the actual reader and official signer against a disposable My Plan fixture on QA."""
import hashlib
import os
from pathlib import Path
import secrets
import subprocess
import sys

from todo_signing_binding import execution, select, SigningError


def main():
    if len(sys.argv) != 4:
        raise SigningError("Expected sandbox, SDK build tools, and isolated QA APK paths")
    folder, tools, apk = map(Path, sys.argv[1:])
    if os.environ.get("GITHUB_REF") != "refs/heads/qa/mytodo-signing-slot":
        raise SigningError("Synthetic My Plan interop is allowed only on the isolated QA branch")
    if apk.name != "MyTodo-QA-ONLY.apk":
        raise SigningError("Synthetic interop must not sign a production APK")
    pin = (folder / "public-pin.txt").read_text("ascii")
    exposed = subprocess.check_output([str(tools / "aapt"), "dump", "badging", str(apk)], text=True)
    if "package: name='com.z2846852.mytodo.qa'" not in exposed:
        raise SigningError("Synthetic interop must not sign a production package")
    target = folder / "consumed-store.p12"
    target.touch(mode=0o600, exist_ok=False)
    # Exercise the same repository binding resolver and decoded-secret path.
    # This map is a local fixture and never changes real Actions variables.
    ctx = {
        "MYTODO_REPO": "z2846852/mytodo", "MYTODO_REPO_ID": "1505253177",
        "MYTODO_REF": "refs/heads/main", "MYTODO_LEGACY_KEY_PRESENT": "false",
        "MYTODO_LEGACY_PASSWORD_PRESENT": "false",
        "MYTODO_SIGNING_SLOT_V2": f"v2:1505253177:{secrets.token_hex(32).upper()}:{pin}",
    }
    resolved = select(ctx)
    minimal_env = {k: os.environ[k] for k in ("PATH", "JAVA_HOME", "HOME", "TMPDIR") if k in os.environ}
    child = execution({
        **minimal_env, **ctx, "MYTODO_SIGN_MODE": resolved["mode"],
        "MYTODO_SELECTED_SLOT": resolved["slot_secret"], "MYTODO_EXPECTED_PIN": resolved["pin"],
        "MYTODO_SLOT_BUNDLE": (folder / "synthetic-bundle.json").read_text("ascii"),
        "MYTODO_KEYSTORE": str(target),
    })
    with subprocess.Popen(
        ["keytool", "-exportcert", "-storetype", "PKCS12", "-keystore", str(target), "-alias", "mytodo",
         "-storepass:env", "MYTODO_KEY_PASSWORD"],
        env=child, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
    ) as p:
        leaf = p.communicate()[0]
        if p.returncode != 0 or hashlib.sha256(leaf).hexdigest() != pin:
            raise SigningError("The independently extracted synthetic PKCS12 pin differs")
    copy = folder / "signed-consumed-qa.apk"
    # Never grant the consumer a GitHub token; the only output is a temp QA APK.
    subprocess.run(
        [str(tools / "apksigner"), "sign", "--ks", str(target), "--ks-type", "PKCS12", "--ks-key-alias", "mytodo",
         "--ks-pass", "env:MYTODO_KEY_PASSWORD", "--key-pass", "env:MYTODO_KEY_PASSWORD",
         "--v4-signing-enabled", "false", "--out", str(copy), str(apk)],
        env=child, check=True, capture_output=True,
    )
    verify = ["java", "--class-path", str(tools / "lib/apksigner.jar"), "scripts/VerifyTodoApk.java"]
    subprocess.run([*verify, pin, str(copy)], check=True)
    wrong = subprocess.run([*verify, "0" * 64, str(copy)], text=True, capture_output=True)
    if wrong.returncode != 1 or wrong.stderr.strip() != "APK signing certificate does not match the configured My Todo signer":
        raise SigningError("Signed QA APK did not reject the incorrect pin")
    result = subprocess.check_output([str(tools / "aapt"), "dump", "badging", str(copy)], text=True)
    if "package: name='com.z2846852.mytodo.qa'" not in result or "application-label:'My Todo QA'" not in result:
        raise SigningError("The synthetic app identity was not preserved")
    print("Hosted proof: exact My Plan payload consumed; PKCS12 and signed QA APK match pin; wrong pin rejected")


if __name__ == "__main__":
    try:
        main()
    except (SigningError, OSError, subprocess.CalledProcessError) as error:
        print(str(error) if isinstance(error, SigningError) else "Unable to complete synthetic signer proof", file=sys.stderr)
        sys.exit(1)
