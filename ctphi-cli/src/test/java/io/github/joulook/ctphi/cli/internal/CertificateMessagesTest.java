/*
 * Copyright 2026 The ctphi Authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.joulook.ctphi.cli.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.replay.api.CertificateFile;
import io.github.joulook.ctphi.replay.api.CertificateReader;
import io.github.joulook.ctphi.replay.api.CertificateStep;
import io.github.joulook.ctphi.syntax.api.PropertyFile;
import io.github.joulook.ctphi.syntax.api.PropertyReader;
import io.github.joulook.ctphi.syntax.internal.accounting.MessageNames;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Checks that the messages about certificates quote names as the other readers do and paths as the
 * command line does. The checker's module writes both rules itself.
 */
class CertificateMessagesTest {

    private static final String DIGEST = "0".repeat(64);

    @TempDir
    Path directory;

    /** The message of the comparison of a certificate with one model file and an empty property file. */
    private String message(String check, String path, String modelDigest) throws IOException {
        Path file = directory.resolve("p.ctp");
        Files.writeString(file, "");
        List<Diagnostic> diagnostics = new ArrayList<>();
        Budget budget = Budget.unlimited();
        try (PropertyFile property = PropertyReader.readCtp(file, budget, diagnostics::add);
                CertificateFile certificate = CertificateReader.readCtc(new ByteArrayInputStream(("ctphi-certificate-1\n"
                        + "tool 1\nmodel " + DIGEST + "\nproperty " + property.sha256() + "\ncheck " + check
                        + "\njob j\nwitness target-missing\nstart q\nnode 1 step q 1 1\npart 1\ntrigger 0\ndecided 0\n"
                        + "loop 0\nend\n").getBytes(StandardCharsets.US_ASCII)), "c.ctc", budget, diagnostics::add)) {
            CertificateStep.check(certificate, List.of(path), List.of(modelDigest), property, budget, diagnostics::add);
        }
        assertEquals(1, diagnostics.size());
        return diagnostics.get(0).message();
    }

    @Test
    void cutsTheNameOfACheckAsTheReadersDo() throws IOException {
        for (int length : new int[] {1, 31, 32, 33, 1_000_000}) {
            String check = "abcdefghijklmnopqrstuvwxyz_".repeat(length / 27 + 1).substring(0, length);
            assertEquals("no check named '" + MessageNames.cut(check) + "' in the property file",
                    message(check, "m.ctm", DIGEST));
        }
    }

    @Test
    void quotesAPathAsTheCommandLineDoes() throws IOException {
        String wide = new String(Character.toChars(0x1F600));
        for (String path : List.of("", "dir/a b.ctm", "it's", "a\\b", "a\nb\r\t\u0000\u007F\u0085", "a\u202Eb\u200B",
                "x\uD800y", "\uDC00", wide, "\uE000\u2028\u2029\uFFFF\u0378", "\u00E9\u4E2D", "p".repeat(5000))) {
            assertEquals("the certificate was made for another content of this model file: "
                    + Diagnostics.quotePath(path), message("c", path, "1".repeat(64)));
        }
    }
}
