import base64
import io

import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

import todo_signing_binding as binding


PIN = "35" * 32
SLOT = "A3" * 32
PASS = "aB_-" * 12
FIXTURE = b"synthetic only"
BASE64 = base64.b64encode(FIXTURE).decode()
PAYLOAD = json.dumps({"v": 2, "keystore": BASE64, "password": PASS})


def env(**overrides):
    return {
        "MYTODO_REPO": "z2846852/mytodo",
        "MYTODO_REPO_ID": "1505253177",
        "MYTODO_REF": "refs/heads/main",
        "MYTODO_LEGACY_KEY_PRESENT": "false",
        "MYTODO_LEGACY_PASSWORD_PRESENT": "false",
        **overrides,
    }


def v2(**overrides):
    return env(**{"MYTODO_SIGNING_SLOT_V2": f"v2:1505253177:{SLOT}:{PIN}", **overrides})


class SelectorTest(unittest.TestCase):
    def test_v2_validates_exact_variables_and_derives_only_prefix(self):
        self.assertEqual(binding.select(v2()), {"mode": "v2", "slot_secret": "MYTODO_SIGNING_V2_" + SLOT, "pin": PIN})

    def test_existing_legacy_path_stays_usable(self):
        d = env(MYTODO_LEGACY_KEY_PRESENT="True", MYTODO_LEGACY_PASSWORD_PRESENT="TRUE",
                MYTODO_LEGACY_CERT_PIN=":".join(["35"] * 32))
        self.assertEqual(binding.select(d), {"mode": "legacy", "slot_secret": "", "pin": PIN})

    def test_absent_partial_or_mixed_settings_never_select(self):
        for d in [
            env(), env(MYTODO_LEGACY_KEY_PRESENT="true"), env(MYTODO_LEGACY_PASSWORD_PRESENT="true"),
            env(MYTODO_LEGACY_CERT_PIN=PIN),
            env(MYTODO_LEGACY_KEY_PRESENT="true", MYTODO_LEGACY_PASSWORD_PRESENT="true"),
            v2(MYTODO_LEGACY_CERT_PIN=PIN), v2(MYTODO_LEGACY_KEY_PRESENT="true"),
            v2(MYTODO_LEGACY_PASSWORD_PRESENT="true"),
            v2(MYTODO_LEGACY_KEY_PRESENT="true", MYTODO_LEGACY_PASSWORD_PRESENT="true", MYTODO_LEGACY_CERT_PIN=PIN),
        ]:
            with self.subTest(d=d), self.assertRaises(binding.SigningError):
                binding.select(d)

    def test_cannot_target_another_repo_branch_or_secret_name(self):
        for d in [
            v2(MYTODO_REPO="z2846852/mythink"), v2(MYTODO_REPO_ID="7"), v2(MYTODO_REF="refs/heads/qa/mytodo-split"),
            v2(MYTODO_SIGNING_SLOT_V2=f"v2:123:{SLOT}:{PIN}"),
            v2(MYTODO_SIGNING_SLOT_V2=f"v2:1505253177:MYTODO_KEY_PASSWORD:{PIN}"),
            v2(MYTODO_SIGNING_SLOT_V2=f"v2:1505253177:{SLOT.lower()}:{PIN}"),
            v2(MYTODO_SIGNING_SLOT_V2=f"v2:1505253177:{SLOT}:{'AB' * 32}"),
            v2(MYTODO_SIGNING_SLOT_V2=f"v2:1505253177:{SLOT}:{PIN}\n"),
            v2(MYTODO_LEGACY_KEY_PRESENT="null"),
        ]:
            with self.subTest(d=d), self.assertRaises(binding.SigningError):
                binding.select(d)

    def test_output_contains_mode_name_and_public_pin_only(self):
        with tempfile.TemporaryDirectory() as td:
            result = Path(td) / "outputs"
            p = subprocess.run(
                [sys.executable, binding.__file__, "select"],
                env={**os.environ, **v2(GITHUB_OUTPUT=str(result), MYTODO_SLOT_BUNDLE=PAYLOAD)},
                capture_output=True, text=True, check=True,
            )
            self.assertEqual(p.stdout + p.stderr, "")
            self.assertEqual(result.read_text(), f"mode=v2\nslot_secret=MYTODO_SIGNING_V2_{SLOT}\npin={PIN}\n")


class RunnerMaskTest(unittest.TestCase):
    def test_components_are_masked_before_worker_only_on_github_runner(self):
        ordinary = io.StringIO()
        binding.mask_runner_password(env(MYTODO_KEY_PASSWORD="not-a-real-sensitive-value"), ordinary)
        self.assertEqual(ordinary.getvalue(), "")
        runner = io.StringIO()
        binding.mask_runner_password(env(GITHUB_ACTIONS="true", MYTODO_KEY_PASSWORD="test%\r\n::literal"), runner)
        self.assertEqual(runner.getvalue(), "::add-mask::test%25%0D%0A::literal\n")


class BundleTest(unittest.TestCase):
    def test_producer_round_trip_and_boundary(self):
        self.assertEqual(binding.v2_bundle(PAYLOAD), (FIXTURE, PASS))
        big = b"x" * 12_000
        canonical = base64.b64encode(big).decode()
        self.assertEqual(binding.v2_bundle(json.dumps({"v": 2, "keystore": canonical, "password": PASS})), (big, PASS))

    def test_extra_duplicate_fields_bad_schema_and_wrong_password_are_rejected(self):
        for raw in [
            PAYLOAD[:-1] + ',"v":2}', PAYLOAD[:-1] + ',"annotation":"safe"}',
            PAYLOAD.replace('"v": 2','"v": 2.0'), json.dumps([2,BASE64,PASS]),
            PAYLOAD.replace(PASS, PASS + "="), PAYLOAD.replace(PASS, PASS[:-1]), PAYLOAD.replace(PASS, ("密" * 48)),
            "", "[", PAYLOAD.replace(BASE64, "not a key"),
        ]:
            with self.subTest(raw=raw), self.assertRaises(binding.SigningError):
                binding.v2_bundle(raw)

    def test_oversize_bad_padding_and_noncanonical_base64_are_rejected(self):
        for bad in [
            base64.b64encode(b"x" * 12_001).decode(), "Zg=", "Zh==", "Zg=\n=", "Zg===",
        ]:
            with self.subTest(bad=bad[:20]), self.assertRaises(binding.SigningError):
                binding.v2_bundle(json.dumps({"v": 2, "keystore": bad, "password": PASS}))

    def test_legacy_supports_existing_line_wrapped_base64_password(self):
        parts = BASE64[:4] + "\n" + BASE64[4:]
        self.assertEqual(binding.legacy_bundle(parts, "old password"), (FIXTURE, "old password"))

    def test_stage_transfers_only_decoded_password_and_private_file_to_child(self):
        with tempfile.NamedTemporaryFile() as temp:
            d = env(MYTODO_SIGN_MODE="v2", MYTODO_EXPECTED_PIN=PIN,
                    MYTODO_SELECTED_SLOT="MYTODO_SIGNING_V2_" + SLOT, MYTODO_SLOT_BUNDLE=PAYLOAD, MYTODO_KEYSTORE=temp.name)
            child = binding.execution(d)
            self.assertEqual(Path(temp.name).read_bytes(), FIXTURE)
            self.assertEqual(os.stat(temp.name).st_mode & 0o777, 0o600)
            self.assertEqual(child["MYTODO_KEY_PASSWORD"], PASS)
            for name in ["MYTODO_SLOT_BUNDLE", "MYTODO_SELECTED_SLOT", "MYTODO_LEGACY_PASSWORD", "MYTODO_LEGACY_KEYSTORE"]:
                self.assertNotIn(name, child)
            with self.assertRaises(binding.SigningError):
                binding.execution({**d, "MYTODO_LEGACY_PASSWORD": "old"})
            with self.assertRaises(binding.SigningError):
                binding.execution({**d, "MYTODO_SLOT_BUNDLE": ""})

    def test_staging_refuses_nonprivate_or_symlink_targets_without_writes(self):
        with tempfile.TemporaryDirectory() as td:
            path = Path(td) / "not-private"
            path.write_bytes(b"previous")
            path.chmod(0o644)
            with self.assertRaises(binding.SigningError):
                binding.write_private(path, FIXTURE)
            self.assertEqual(path.read_bytes(), b"previous")
            link = Path(td) / "link"
            link.symlink_to(path)
            with self.assertRaises(OSError):
                binding.write_private(link, FIXTURE)
            self.assertEqual(path.read_bytes(), b"previous")

    def test_failed_payload_never_appears_in_error_output(self):
        with tempfile.NamedTemporaryFile() as temp:
            bad = PAYLOAD.replace(BASE64, "INVALID-KEY-1337")
            d = env(MYTODO_SIGN_MODE="v2", MYTODO_EXPECTED_PIN=PIN,
                    MYTODO_SELECTED_SLOT="MYTODO_SIGNING_V2_" + SLOT, MYTODO_SLOT_BUNDLE=bad, MYTODO_KEYSTORE=temp.name)
            p = subprocess.run(
                [sys.executable, binding.__file__, "exec-release"],
                env={**os.environ, **d},capture_output=True,text=True,
            )
            self.assertEqual(p.returncode, 1)
            self.assertEqual(p.stdout, "")
            for sensitive in (PASS, bad, "INVALID-KEY-1337"):
                self.assertNotIn(sensitive, p.stderr)


if __name__ == "__main__":
    unittest.main()
