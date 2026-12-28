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

package io.github.joulook.ctphi.replay.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.syntax.api.PropertyFile;
import io.github.joulook.ctphi.syntax.api.PropertyReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests of the comparison of a certificate with the files that it is replayed against. */
class CertificateStepTest {

    private static final String ONE = "1".repeat(64);
    private static final String TWO = "2".repeat(64);
    private static final DiagnosticSink QUIET = diagnostic -> { };

    @TempDir
    Path directory;
    private PropertyFile property;

    @BeforeEach
    void readProperty() throws IOException {
        property = property("check c0 { sd(a, b, 0, 5); }\ncheck c1 { sd(a, b, 0, 5); }\n");
    }

    private PropertyFile property(String text) throws IOException {
        Path file = directory.resolve("p.ctp");
        Files.writeString(file, text);
        return PropertyReader.readCtp(file, Budget.unlimited(), QUIET);
    }

    /** A certificate for model files with the given digests. */
    private static CertificateFile certificate(String propertyDigest, String check, String... modelDigests) {
        List<String> lines = new ArrayList<>(CertificateText.LINES);
        lines.set(4, "check " + check);
        lines.set(3, "property " + propertyDigest);
        lines.remove(2);
        lines.addAll(2, Arrays.stream(modelDigests).map(digest -> "model " + digest).toList());
        return CertificateText.read(CertificateText.text(lines), new ArrayList<>());
    }

    /** The number of the check, or the one diagnostic. */
    private String check(CertificateFile certificate, String... modelDigests) {
        List<String> paths = new ArrayList<>();
        for (int i = 1; i <= modelDigests.length; i++) {
            paths.add("dir/m" + i + ".ctm");
        }
        List<Diagnostic> diagnostics = new ArrayList<>();
        OptionalInt number = CertificateStep.check(certificate, paths, List.of(modelDigests), property,
                Budget.unlimited(), diagnostics::add);
        assertEquals(number.isPresent() ? 0 : 1, diagnostics.size());
        if (number.isPresent()) {
            return "check " + number.getAsInt();
        }
        Diagnostic diagnostic = diagnostics.get(0);
        assertEquals("t.ctc", diagnostic.file());
        assertEquals(Diagnostic.Severity.ERROR, diagnostic.severity());
        return diagnostic.code() + " " + diagnostic.line() + ":" + diagnostic.column() + " " + diagnostic.message();
    }

    @Test
    void findsTheCheckInFileOrder() {
        assertEquals("check 1", check(certificate(property.sha256(), "c1", ONE), ONE));
        assertEquals("check 0", check(certificate(property.sha256(), "c0", ONE, TWO), ONE, TWO));
    }

    @Test
    void refusesAnotherNumberOfModelFiles() {
        assertEquals("E-CTC-INPUTS 3:1 the certificate is for 1 model files, but 2 are given",
                check(certificate(property.sha256(), "c1", ONE), ONE, TWO));
        assertEquals("E-CTC-INPUTS 3:1 the certificate is for 2 model files, but 1 are given",
                check(certificate(property.sha256(), "c1", ONE, TWO), ONE));
        assertEquals("E-CTC-INPUTS 3:1 the certificate is for 1 model files, but 0 are given",
                check(certificate(property.sha256(), "c1", ONE)));
    }

    @Test
    void refusesAnotherContentOrOrderOfTheModelFiles() {
        String message = " the certificate was made for another content of this model file: 'dir/m";
        assertEquals("E-CTC-INPUTS 3:7" + message + "1.ctm'", check(certificate(property.sha256(), "c1", ONE), TWO));
        assertEquals("E-CTC-INPUTS 3:7" + message + "1.ctm'",
                check(certificate(property.sha256(), "c1", ONE, TWO), TWO, ONE));
        assertEquals("E-CTC-INPUTS 4:7" + message + "2.ctm'",
                check(certificate(property.sha256(), "c1", ONE, ONE), ONE, TWO));
    }

    @Test
    void refusesAnotherContentOfThePropertyFile() {
        String message = " the certificate was made for another content of the property file";
        assertEquals("E-CTC-INPUTS 4:10" + message, check(certificate(TWO, "c1", ONE), ONE));
        assertEquals("E-CTC-INPUTS 5:10" + message, check(certificate(TWO, "c1", ONE, TWO), ONE, TWO));
    }

    @Test
    void refusesAnUnknownCheck() {
        assertEquals("E-CTC-CHECK 5:7 no check named 'c2' in the property file",
                check(certificate(property.sha256(), "c2", ONE), ONE));
        assertEquals("E-CTC-CHECK 6:7 no check named 'c2' in the property file",
                check(certificate(property.sha256(), "c2", ONE, TWO), ONE, TWO));
    }

    @Test
    void reportsTheFirstDifferenceOnly() {
        assertEquals("E-CTC-INPUTS 3:1", check(certificate(TWO, "c2", ONE), TWO, TWO).substring(0, 16));
        assertEquals("E-CTC-INPUTS 3:7", check(certificate(TWO, "c2", ONE), TWO).substring(0, 16));
        assertEquals("E-CTC-INPUTS 4:10", check(certificate(TWO, "c2", ONE), ONE).substring(0, 17));
    }

    @Test
    void checksItsArguments() throws IOException {
        CertificateFile certificate = certificate(property.sha256(), "c1", ONE);
        Budget budget = Budget.unlimited();
        List<String> one = List.of("x");
        assertEquals("certificate", assertThrows(NullPointerException.class,
                () -> CertificateStep.check(null, null, null, null, null, null)).getMessage());
        assertEquals("modelPaths", assertThrows(NullPointerException.class,
                () -> CertificateStep.check(certificate, null, null, null, null, null)).getMessage());
        assertEquals("modelPaths[1]", assertThrows(NullPointerException.class, () -> CertificateStep.check(certificate,
                Arrays.asList("x", null), null, null, null, null)).getMessage());
        assertEquals("modelDigests", assertThrows(NullPointerException.class,
                () -> CertificateStep.check(certificate, one, null, null, null, null)).getMessage());
        assertEquals("property", assertThrows(NullPointerException.class,
                () -> CertificateStep.check(certificate, one, one, null, null, null)).getMessage());
        assertEquals("budget", assertThrows(NullPointerException.class,
                () -> CertificateStep.check(certificate, one, one, property, null, null)).getMessage());
        assertEquals("sink", assertThrows(NullPointerException.class,
                () -> CertificateStep.check(certificate, one, one, property, budget, null)).getMessage());
        assertEquals("1 paths of model files, but 0 digests", assertThrows(IllegalArgumentException.class,
                () -> CertificateStep.check(certificate, one, List.of(), property, budget, QUIET)).getMessage());
        CertificateFile failed = CertificateText.read("", new ArrayList<>());
        assertThrows(IllegalStateException.class,
                () -> CertificateStep.check(failed, one, one, property, budget, QUIET));
        PropertyFile notParsed = property("check");
        assertThrows(IllegalStateException.class,
                () -> CertificateStep.check(certificate, one, one, notParsed, budget, QUIET));
    }

    @Test
    void refusesAClosedCertificateOrPropertyFile() {
        CertificateFile certificate = certificate(property.sha256(), "c1", ONE);
        CertificateFile closed = certificate(property.sha256(), "c1", ONE);
        closed.close();
        assertEquals("check 1", check(certificate, ONE));
        assertEquals("the certificate is closed",
                assertThrows(IllegalStateException.class, () -> check(closed, ONE)).getMessage());
        property.close();
        assertEquals("the property file is closed",
                assertThrows(IllegalStateException.class, () -> check(certificate, ONE)).getMessage());
    }

    @Test
    void aLimitOrAnInterruptEndsALongComparison() throws IOException {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 4000; i++) {
            text.append("check d").append(i).append(" { sd(a, b, 0, 5); }\n");
        }
        PropertyFile checks = property(text.toString());
        CertificateFile last = certificate(checks.sha256(), "d3999", ONE);
        Sweeps.everyPoll(budget -> CertificateStep.check(last, List.of("m"), List.of(ONE), checks, budget, QUIET));
        String[] digests = new String[4000];
        Arrays.fill(digests, ONE);
        CertificateFile many = certificate(property.sha256(), "c1", digests);
        List<String> given = List.of(digests);
        Sweeps.everyPoll(budget -> CertificateStep.check(many, given, given, property, budget, QUIET));
    }
}
