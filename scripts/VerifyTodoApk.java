import com.android.apksig.ApkVerifier;

import java.io.File;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/** Verifies an APK and compares its actual Android signer identity with a fixed SHA-256. */
public final class VerifyTodoApk {
    private static String normalize(String text) {
        String pin = text.strip();
        if (!(pin.matches("[0-9a-fA-F]{64}") || pin.matches("(?:[0-9a-fA-F]{2}:){31}[0-9a-fA-F]{2}"))) {
            throw new IllegalArgumentException("Invalid SHA-256 signing certificate pin");
        }
        return pin.replace(":", "").toLowerCase(Locale.ROOT);
    }

    private static void checkLeaf(X509Certificate certificate, String expected) throws Exception {
        if (certificate == null) {
            throw new IllegalArgumentException("A verified APK signing scheme has no signer certificate");
        }
        String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()));
        if (!actual.equals(expected)) {
            throw new IllegalArgumentException("APK signing certificate does not match the configured My Todo signer");
        }
    }

    private static void verify(String expected, File apk) throws Exception {
        ApkVerifier.Result verified = new ApkVerifier.Builder(apk).build().verify();
        if (!verified.isVerified()) {
            throw new IllegalArgumentException("Android could not verify the APK signature");
        }
        List<X509Certificate> current = verified.getSignerCertificates();
        if (current.size() != 1) {
            throw new IllegalArgumentException("Expected exactly one current APK signing certificate");
        }
        checkLeaf(current.get(0), expected);
        // The public result selects a current cert on new Android versions. Also bind
        // signer leaf certificates found in older schemes/ranges to the SAME pin.
        // Unlike the source stamp, these are actual APK signer identities.
        for (var signer : verified.getV1SchemeSigners()) {
            checkLeaf(signer.getCertificate(), expected);
        }
        for (var signer : verified.getV2SchemeSigners()) {
            checkLeaf(signer.getCertificate(), expected);
        }
        for (var signer : verified.getV3SchemeSigners()) {
            checkLeaf(signer.getCertificate(), expected);
        }
        for (var signer : verified.getV31SchemeSigners()) {
            checkLeaf(signer.getCertificate(), expected);
        }
    }

    public static void main(String[] args) {
        try {
            if (args.length != 2) {
                throw new IllegalArgumentException("Usage: VerifyTodoApk EXPECTED_SHA256 APK");
            }
            verify(normalize(args[0]), new File(args[1]));
            System.out.println("Android APK signature and pinned certificate verified");
        } catch (Exception error) {
            // Avoid echoing signer subject, archive contents or certificate details.
            System.err.println(error instanceof IllegalArgumentException ? error.getMessage() :
                    "Android APK signature verification failed: " + error.getClass().getSimpleName());
            System.exit(1);
        }
    }
}
