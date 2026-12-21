#!/usr/bin/env python3
"""Print signer certificate SHA-256 digest(s) from APK Signing Block v2/v3.

The calling release script MUST first verify the APK with Android apksigner.
This script only reads DER fingerprints and is not a signature verifier.
"""
import hashlib
from pathlib import Path
import struct
import sys

SCHEMES = {0x7109871A, 0xF05368C0, 0x1B93AD61}

def u32(buf, at):
    return struct.unpack_from("<I", buf, at)[0]

def u64(buf, at):
    return struct.unpack_from("<Q", buf, at)[0]

def lp(buf, at=0):
    end = at + 4 + u32(buf, at)
    if end > len(buf):
        raise ValueError("invalid length-prefixed signing data")
    return buf[at + 4:end], end

def fingerprints(raw):
    eocd = next((i for i in range(len(raw) - 22, max(-1, len(raw) - 65558), -1)
                 if raw[i:i+4] == b"PK\x05\x06" and
                 i + 22 + struct.unpack_from("<H", raw, i + 20)[0] == len(raw)), -1)
    if eocd < 0:
        raise ValueError("ZIP end-of-directory not found")
    central = u32(raw, eocd + 16)
    if not 24 <= central <= eocd or raw[central - 16:central] != b"APK Sig Block 42":
        raise ValueError("APK signing block missing")
    block_size = u64(raw, central - 24)
    start = central - block_size - 8
    if start < 0 or block_size < 24 or u64(raw, start) != block_size:
        raise ValueError("invalid APK signing block")
    at, stop = start + 8, central - 24
    result = set()
    while at < stop:
        size = u64(raw, at)
        end = at + 8 + size
        if size < 4 or end > stop:
            raise ValueError("invalid APK signing pair")
        scheme = u32(raw, at + 8)
        if scheme in SCHEMES:
            signers, _ = lp(raw[at + 12:end])
            pos = 0
            while pos < len(signers):
                signer, pos = lp(signers, pos)
                signed, _ = lp(signer)
                _, cert_at = lp(signed)  # skip digest sequence
                certs, _ = lp(signed, cert_at)
                leaf, _ = lp(certs)
                if not leaf or leaf[0] != 0x30:
                    raise ValueError("missing X.509 leaf")
                result.add(hashlib.sha256(leaf).hexdigest())
        at = end
    if not result:
        raise ValueError("no APK v2/v3 signer certificates found")
    return result

if __name__ == "__main__":
    try:
        print("\n".join(sorted(fingerprints(Path(sys.argv[1]).read_bytes()))))
    except (ValueError, OSError, struct.error) as exc:
        print(f"Unable to read APK signer certificate: {exc}", file=sys.stderr)
        sys.exit(1)
