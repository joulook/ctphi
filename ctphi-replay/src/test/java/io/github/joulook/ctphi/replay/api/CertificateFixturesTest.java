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
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.replay.internal.Reason;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Replays the certificates in {@code fixtures/certificates}, whose outcomes were derived by hand. */
class CertificateFixturesTest {

    private static final Path ROOT = Path.of(System.getProperty("ctphi.repository"), "fixtures", "certificates");

    private static Map<String, String> expected() throws IOException {
        Map<String, String> expected = new LinkedHashMap<>();
        for (String line : Files.readAllLines(ROOT.resolve("expected.txt"))) {
            if (!line.startsWith("#")) {
                String[] fields = line.split("\t", -1);
                assertEquals(2, fields.length, line);
                assertEquals(null, expected.put(fields[0], fields[1]), "listed twice: " + line);
            }
        }
        return expected;
    }

    private static CertificateFile read(String file) throws IOException {
        List<Diagnostic> diagnostics = new ArrayList<>();
        CertificateFile certificate = CertificateReader.readCtc(ROOT.resolve(file), file, Budget.unlimited(),
                diagnostics::add);
        assertEquals(List.of(), diagnostics);
        return certificate;
    }

    @Test
    void everyCertificateHasItsExpectedOutcome() throws IOException {
        Map<String, String> actual = new LinkedHashMap<>();
        for (String file : expected().keySet()) {
            try (CertificateFile certificate = read(file)) {
                actual.put(file, Inputs.of(ROOT.resolve(file).getParent()).replay(certificate));
            }
        }
        assertEquals(expected(), actual);
    }

    @Test
    void theListNamesEveryCertificate() throws IOException {
        try (Stream<Path> files = Files.walk(ROOT)) {
            Set<String> found = new TreeSet<>(files.filter(file -> file.toString().endsWith(".ctc"))
                    .map(file -> ROOT.relativize(file).toString().replace('\\', '/')).toList());
            assertEquals(found, new TreeSet<>(expected().keySet()));
        }
    }

    @Test
    void theDigestsAreThoseOfTheFiles() throws IOException {
        List<String> stale = new ArrayList<>();
        for (String file : expected().keySet()) {
            Inputs inputs = Inputs.of(ROOT.resolve(file).getParent());
            try (CertificateFile certificate = read(file)) {
                if (!certificate.modelDigests().equals(List.of(inputs.model().sha256()))
                        || !certificate.propertyDigest().equals(inputs.property().sha256())) {
                    stale.add(file + ": model " + inputs.model().sha256() + ", property "
                            + inputs.property().sha256());
                }
            }
        }
        assertEquals(List.of(), stale, "certificates whose files have changed");
    }

    @Test
    void everyKindIsConfirmedOnceAndEveryReasonOccurs() throws IOException {
        Set<WitnessKind> confirmed = EnumSet.noneOf(WitnessKind.class);
        Set<String> reasons = new TreeSet<>();
        for (Map.Entry<String, String> entry : expected().entrySet()) {
            if (entry.getValue().equals("CONFIRMED")) {
                try (CertificateFile certificate = read(entry.getKey())) {
                    confirmed.add(certificate.witness());
                }
            } else {
                reasons.add(entry.getValue().replaceFirst("^node [0-9]+", "node <n>")
                        .replaceFirst("^part [0-9]+", "part <i>"));
            }
        }
        assertEquals(EnumSet.allOf(WitnessKind.class), confirmed);
        assertEquals(new TreeSet<>(Stream.of(Reason.values()).map(Reason::text).toList()), reasons);
        assertTrue(reasons.size() == 32, "32 reasons");
    }
}
