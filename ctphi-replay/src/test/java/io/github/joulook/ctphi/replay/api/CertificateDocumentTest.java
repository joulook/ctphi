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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.OptionalInt;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Checks that the example in the description of the format is right, and that the description lists the
 * witness kinds and reasons of the code.
 */
class CertificateDocumentTest {

    @TempDir
    Path directory;

    /** The lines of the document between two headings, the second one excluded. */
    private static List<String> section(String from, String to) throws IOException {
        List<String> lines = Files.readAllLines(
                Path.of(System.getProperty("ctphi.repository"), "docs", "schema", "ctphi-certificate-1.md"));
        assertTrue(lines.contains(from) && lines.contains(to), from + " and " + to);
        return lines.subList(lines.indexOf(from), lines.indexOf(to));
    }

    /** The text in the first backticks of each line that begins with {@code prefix} and a backtick. */
    private static List<String> quoted(List<String> lines, String prefix) {
        return lines.stream().filter(line -> line.startsWith(prefix + "`"))
                .map(line -> line.substring(prefix.length() + 1, line.indexOf('`', prefix.length() + 1))).toList();
    }

    /** The texts between the lines of backticks, each line with its line feed. */
    private static List<String> blocks(List<String> lines) {
        List<String> blocks = new ArrayList<>();
        StringBuilder block = null;
        for (String line : lines) {
            if (!line.equals("```")) {
                if (block != null) {
                    block.append(line).append('\n');
                }
            } else if (block == null) {
                block = new StringBuilder();
            } else {
                blocks.add(block.toString());
                block = null;
            }
        }
        return blocks;
    }

    private static String sha256(String text) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void theExampleIsConfirmedForTheFilesThatItShows() throws IOException, NoSuchAlgorithmException {
        List<String> files = blocks(section("## An example", "## The text"));
        assertEquals(3, files.size());
        Files.writeString(directory.resolve("model.ctm"), files.get(0));
        Files.writeString(directory.resolve("property.ctp"), files.get(1));
        List<Diagnostic> diagnostics = new ArrayList<>();
        CertificateFile certificate = CertificateText.read(files.get(2), diagnostics);
        assertEquals(List.of(), diagnostics);
        assertEquals(List.of(sha256(files.get(0))), certificate.modelDigests());
        assertEquals(sha256(files.get(1)), certificate.propertyDigest());
        Inputs inputs = Inputs.of(directory);
        assertEquals(OptionalInt.of(0), CertificateStep.check(certificate, List.of("model.ctm"),
                List.of(inputs.model().sha256()), inputs.property(), Budget.unlimited(), diagnostics::add));
        assertEquals("CONFIRMED", inputs.replay(certificate));
    }

    @Test
    void theTablesOfKindsAreThoseOfTheCode() throws IOException {
        List<String> distance = quoted(section("### Kinds for an event distance", "### Kinds for a clause"), "| ");
        List<String> clauses = quoted(section("### Kinds for a clause", "## Reasons"), "| ");
        // One kind belongs to two clauses and has two rows.
        assertEquals(2, clauses.stream().filter("violation-at-trigger"::equals).count());
        List<String> documented = new ArrayList<>(distance);
        documented.addAll(clauses.stream().distinct().toList());
        assertEquals(Stream.of(WitnessKind.values()).map(WitnessKind::publicName).toList(), documented);
        assertEquals(9, distance.size());
        assertEquals(9, clauses.size());
    }

    @Test
    void theListOfReasonsIsThatOfTheCode() throws IOException {
        assertEquals(Stream.of(Reason.values()).map(Reason::text).toList(),
                quoted(section("## Reasons", "## Versions"), "- "));
    }
}
