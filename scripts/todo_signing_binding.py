#!/usr/bin/env python3
"""Resolve legacy or v2 signing settings without logging any credential."""
import base64
import binascii
import json
import os
import re
import stat
import sys

REPO = "z2846852/mytodo"
REPO_ID = "1505253177"
MAIN_REF = "refs/heads/main"
SLOT_PREFIX = "MYTODO_SIGNING_V2_"
MAX_KEY_BYTES = 12_000
MAX_KEY_B64 = 16_000
BINDING = re.compile(r"v2:1505253177:([0-9A-F]{64}):([0-9a-f]{64})")
PIN = re.compile(r"[0-9a-f]{64}")
SLOT = re.compile(r"MYTODO_SIGNING_V2_[0-9A-F]{64}")
PASSWORD = re.compile(r"[A-Za-z0-9_-]{48}")


class SigningError(ValueError):
    """Contains only safe, constant descriptions, never a supplied input."""


def trusted(env):
    if (env.get("MYTODO_REPO"), env.get("MYTODO_REPO_ID"), env.get("MYTODO_REF")) != (REPO, REPO_ID, MAIN_REF):
        raise SigningError("Signing is limited to the registered My Todo main branch")


def flag(env, name):
    value = env.get(name, "").lower()
    if value not in {"true", "false"}:
        raise SigningError("Invalid legacy signing presence flags")
    return value == "true"


def select(env):
    trusted(env)
    binding = env.get("MYTODO_SIGNING_SLOT_V2", "")
    old_pin = env.get("MYTODO_LEGACY_CERT_PIN", "")
    old_key = flag(env, "MYTODO_LEGACY_KEY_PRESENT")
    old_password = flag(env, "MYTODO_LEGACY_PASSWORD_PRESENT")
    old_any = old_key or old_password or bool(old_pin)
    if binding:
        if old_any:
            raise SigningError("Both legacy and v2 signing are configured; choose exactly one")
        m = BINDING.fullmatch(binding)
        if not m:
            raise SigningError("Invalid My Todo v2 signing binding")
        slot, pin = m.groups()
        return {"mode": "v2", "slot_secret": SLOT_PREFIX + slot, "pin": pin}
    if not old_any:
        raise SigningError("My Todo production signing is not configured")
    if not (old_key and old_password and old_pin):
        raise SigningError("Incomplete My Todo legacy signing settings")
    pin = re.sub(r"[\s:]", "", old_pin).lower()
    if not PIN.fullmatch(pin):
        raise SigningError("Invalid My Todo legacy signing certificate fingerprint")
    return {"mode": "legacy", "slot_secret": "", "pin": pin}


def unique(pairs):
    result = {}
    for name, value in pairs:
        if name in result:
            raise SigningError("Duplicate fields in My Todo signing payload")
        result[name] = value
    return result


def v2_bundle(raw):
    if not raw or len(raw) > MAX_KEY_B64 + 256:
        raise SigningError("Missing or oversized My Todo v2 signing payload")
    try:
        value = json.loads(raw, object_pairs_hook=unique)
    except (json.JSONDecodeError, UnicodeError, RecursionError):
        raise SigningError("Invalid JSON in My Todo signing payload") from None
    if not isinstance(value, dict) or value.keys() != {"v", "keystore", "password"}:
        raise SigningError("Invalid fields in My Todo signing payload")
    key, password = value["keystore"], value["password"]
    if (
        type(value["v"]) is not int or value["v"] != 2
        or not isinstance(key, str) or not 1 <= len(key) <= MAX_KEY_B64
        or not isinstance(password, str) or not PASSWORD.fullmatch(password)
    ):
        raise SigningError("Invalid My Todo v2 signing payload")
    try:
        decoded = base64.b64decode(key, validate=True)
    except (binascii.Error, ValueError):
        raise SigningError("Invalid My Todo PKCS12 encoding") from None
    if not 1 <= len(decoded) <= MAX_KEY_BYTES or base64.b64encode(decoded).decode("ascii") != key:
        raise SigningError("Noncanonical or oversized My Todo PKCS12 encoding")
    return decoded, password


def legacy_bundle(encoded, password):
    if not encoded or not password or len(encoded) > 48 * 1024:
        raise SigningError("Missing or oversized My Todo legacy signing secret")
    try:
        decoded = base64.b64decode(encoded.replace("\n", ""), validate=True)
    except (binascii.Error, ValueError):
        raise SigningError("Invalid My Todo legacy PKCS12 encoding") from None
    if not decoded:
        raise SigningError("Empty My Todo legacy PKCS12")
    return decoded, password


def write_private(path, content):
    fd = os.open(path, os.O_WRONLY | os.O_NOFOLLOW)
    try:
        info = os.fstat(fd)
        if not stat.S_ISREG(info.st_mode) or info.st_mode & 0o077 or info.st_nlink != 1:
            raise SigningError("My Todo signing staging file is not private")
        os.ftruncate(fd, 0)
        with os.fdopen(fd, "wb", closefd=False) as out:
            out.write(content)
    finally:
        os.close(fd)


def execution(env):
    trusted(env)
    mode, pin, slot = (env.get(k, "") for k in ("MYTODO_SIGN_MODE", "MYTODO_EXPECTED_PIN", "MYTODO_SELECTED_SLOT"))
    if not PIN.fullmatch(pin):
        raise SigningError("Invalid resolved My Todo certificate fingerprint")
    if mode == "legacy" and not slot and not env.get("MYTODO_SLOT_BUNDLE"):
        raw_key, password = legacy_bundle(env.get("MYTODO_LEGACY_KEYSTORE", ""), env.get("MYTODO_LEGACY_PASSWORD", ""))
    elif mode == "v2" and SLOT.fullmatch(slot) and not (env.get("MYTODO_LEGACY_KEYSTORE") or env.get("MYTODO_LEGACY_PASSWORD")):
        raw_key, password = v2_bundle(env.get("MYTODO_SLOT_BUNDLE", ""))
    else:
        raise SigningError("Invalid resolved My Todo signing mode or secret binding")
    path = env.get("MYTODO_KEYSTORE", "")
    if not path:
        raise SigningError("My Todo signing staging file is missing")
    write_private(path, raw_key)
    child = env.copy()
    for key in ("MYTODO_LEGACY_KEYSTORE", "MYTODO_LEGACY_PASSWORD", "MYTODO_SLOT_BUNDLE", "MYTODO_SELECTED_SLOT"):
        child.pop(key, None)
    child["MYTODO_KEY_PASSWORD"] = password
    return child


def mask_runner_password(env, out):
    if env.get("GITHUB_ACTIONS") != "true":
        return
    # The runner consumes this control record, not a log message. The dynamic
    # JSON secret's original masking does not mask its independently used fields.
    password = env["MYTODO_KEY_PASSWORD"].replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
    print("::add-mask::" + password, file=out, flush=True)


def main():
    try:
        if sys.argv[1:] == ["select"]:
            resolved = select(os.environ)
            with open(os.environ["GITHUB_OUTPUT"], "a", encoding="ascii") as out:
                for key, value in resolved.items():
                    out.write(f"{key}={value}\n")
        elif sys.argv[1:] == ["exec-release"]:
            child = execution(dict(os.environ))
            mask_runner_password(child, sys.stdout)
            os.execvpe("bash", ["bash", "scripts/build_todo_release.sh"], child)
        else:
            raise SigningError("Invalid My Todo signing operation")
        return 0
    except SigningError as error:
        print(str(error), file=sys.stderr)
        return 1
    except (OSError, KeyError):
        print("Unable to access private My Todo release staging", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
