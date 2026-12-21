package com.z2846852.mydev;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** QA only: generate one disposable fixture from the exact My Plan production emitter. */
public final class EmitMyPlanSigningFixture {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Expected a private temporary folder");
        Path temp = Path.of(args[0]);
        try (TodoSigningBundle bundle = TodoSigningBundle.generate()) {
            byte[] payload = bundle.githubPayload();
            try {
                Files.write(temp.resolve("synthetic-bundle.json"), payload);
                Files.writeString(temp.resolve("public-pin.txt"), bundle.fingerprint(), StandardCharsets.US_ASCII);
            } finally {
                Arrays.fill(payload, (byte) 0);
            }
        }
    }
}
