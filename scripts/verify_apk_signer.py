#!/usr/bin/env python3
"""Verify a known APK signer using Android's apksigner, not unsigned APK metadata."""
import argparse
import os
import re
import subprocess
import sys


NUMBERED = r"Signer #(?P<number>[1-9][0-9]*)"
BY_SDK = (
    r"Signer \(minSdkVersion=[0-9]+(?: \(dev release=true\))?, "
    r"maxSdkVersion=[0-9]+\)"
)
METRIC = " certificate SHA-256 digest:"
APKSIGNER_CERT = re.compile(rf"(?:{NUMBERED}|{BY_SDK}){METRIC}[ \t]*(?P<value>.*)")
CONTIGUOUS = re.compile(r"[0-9a-fA-F]{64}")
COLON_SEPARATED = re.compile(r"(?:[0-9a-fA-F]{2}:){31}[0-9a-fA-F]{2}")


def normalize_pin(value):
    value = value.strip()
    if not (CONTIGUOUS.fullmatch(value) or COLON_SEPARATED.fullmatch(value)):
        raise ValueError("Invalid SHA-256 certificate fingerprint")
    return value.replace(":", "").lower()


def parse_verified_signer(output):
    found = set()
    numbers = set()
    by_sdk = False
    for line in output.splitlines():
        if not line.startswith("Signer ") or METRIC not in line:
            # Ignore source stamps, public-key fingerprints, and other diagnostics.
            continue
        match = APKSIGNER_CERT.fullmatch(line)
        if not match:
            raise ValueError("Unrecognized APK signer certificate line")
        found.add(normalize_pin(match.group("value")))
        if match.group("number") is not None:
            numbers.add(match.group("number"))
        else:
            by_sdk = True

    if len(found) != 1 or (numbers and (numbers != {"1"} or by_sdk)):
        raise ValueError("Expected exactly one unique APK signing certificate")
    return found.pop()


def verify(apksigner, apk, expected):
    expected = normalize_pin(expected)
    result = subprocess.run(
        [apksigner, "verify", "--print-certs", apk],
        env={**os.environ, "LC_ALL": "C"},
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        encoding="utf-8",
        errors="replace",
        check=True,
    )
    # Never parse success-like text from a command that returned a failing exit status.
    if parse_verified_signer(result.stdout) != expected:
        raise ValueError("APK signing certificate does not match the configured My Todo signer")


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--apksigner", required=True, help="Path to the Android SDK apksigner executable")
    p.add_argument("--expected", required=True, help="Pinned SHA-256 of the intended signing certificate")
    p.add_argument("apk", help="APK to verify")
    args = p.parse_args()
    try:
        verify(args.apksigner, args.apk, args.expected)
    except subprocess.CalledProcessError as error:
        print(f"Android apksigner rejected the APK (exit {error.returncode})", file=sys.stderr)
        return 1
    except (OSError, ValueError) as error:
        print(str(error), file=sys.stderr)
        return 1
    print("Android APK signature and pinned certificate verified")
    return 0


if __name__ == "__main__":
    sys.exit(main())
