import subprocess
import unittest
from unittest.mock import patch

from verify_apk_signer import parse_verified_signer, verify


PIN = "1a" * 32
OTHER = "bc" * 32
LABEL = " certificate SHA-256 digest: "


def line(label, value):
    return label + LABEL + value + "\n"


class VerifyApkSignerTests(unittest.TestCase):
    def test_numbered_supports_case_and_colon_normalization(self):
        colon = ":".join(["1A"] * 32)
        report = line("Signer #1", colon)
        self.assertEqual(parse_verified_signer(report), PIN)

    def test_dev_and_standard_sdk_range_deduplicate_same_fixed_signer(self):
        report = (
            line("Signer (minSdkVersion=26, maxSdkVersion=32)", PIN)
            + line("Signer (minSdkVersion=33 (dev release=true), maxSdkVersion=2147483647)", PIN)
        )
        self.assertEqual(parse_verified_signer(report), PIN)

    def test_rejects_old_new_range_certificates_when_they_differ(self):
        report = (
            line("Signer (minSdkVersion=26, maxSdkVersion=32)", PIN)
            + line("Signer (minSdkVersion=33, maxSdkVersion=2147483647)", OTHER)
        )
        with self.assertRaises(ValueError):
            parse_verified_signer(report)

    def test_multiple_numbered_signers_rejected_even_if_text_duplicates_pin(self):
        with self.assertRaises(ValueError):
            parse_verified_signer(line("Signer #1", PIN) + line("Signer #2", PIN))

    def test_stamp_and_public_key_are_not_signer_certificates(self):
        stamp = line("Source Stamp Signer", PIN)
        public_key = "Signer #1 public key SHA-256 digest: " + PIN + "\n"
        self.assertEqual(parse_verified_signer(stamp + public_key + line("Signer #1", OTHER)), OTHER)
        with self.assertRaises(ValueError):
            parse_verified_signer(stamp + public_key)

    def test_refuses_malformed_digest_or_unknown_label_even_with_good_line(self):
        for bad in (
            line("Signer #1", ("1a:" * 31) + "1a:"),
            line("Signer #1", PIN + " unexpected"),
            line("Signer (new format)", PIN),
            line("Signer #01", PIN),
            line("Signer #1", ""),
        ):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                parse_verified_signer(line("Signer #1", PIN) + bad)

    def test_failed_native_verification_always_fails(self):
        error = subprocess.CalledProcessError(1, ["apksigner"], output=line("Signer #1", PIN))
        with patch("verify_apk_signer.subprocess.run", side_effect=error), self.assertRaises(subprocess.CalledProcessError):
            verify("/sdk/apksigner", "sample.apk", PIN)

    @patch("verify_apk_signer.subprocess.run")
    def test_verifier_compares_exact_configured_pin(self, run):
        run.return_value.stdout = line("Signer #1", PIN)
        verify("/sdk/apksigner", "sample.apk", PIN)
        run.assert_called_with(
            ["/sdk/apksigner", "verify", "--print-certs", "sample.apk"],
            **run.call_args.kwargs,
        )
        self.assertTrue(run.call_args.kwargs["check"])
        self.assertEqual(run.call_args.kwargs["env"]["LC_ALL"], "C")
        with self.assertRaises(ValueError):
            verify("/sdk/apksigner", "sample.apk", OTHER)


if __name__ == "__main__":
    unittest.main()
