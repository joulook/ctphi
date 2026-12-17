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

package io.github.joulook.ctphi.cli.internal.report;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Checks that the identifiers a report can name are exactly those of the schema document, with the
 * same pending marks, places and descriptions, in the same order.
 */
class GuaranteeSchemaDocumentTest {

    private static final Path DOCUMENT = Path.of(System.getProperty("ctphi.repository"), "docs", "schema",
            "ctphi-report-1.md");
    private static final Pattern ROW = Pattern.compile("\\| `([a-z0-9-]+)` \\| (yes|no) \\| ([a-z ,]+) \\| (.*) \\|");

    @Test
    void identifierTableMatchesTheEnum() throws IOException {
        String text = Files.readString(DOCUMENT, StandardCharsets.UTF_8);
        String section = text.substring(text.indexOf("## 7. Identifiers"), text.indexOf("## 8. Vocabulary"));
        List<String> documented = new ArrayList<>();
        for (String line : section.split("\n")) {
            Matcher row = ROW.matcher(line);
            if (row.matches()) {
                documented.add(row.group(1) + " | " + row.group(2) + " | " + row.group(3) + " | " + row.group(4));
            }
        }
        List<String> defined = new ArrayList<>();
        for (Guarantee guarantee : Guarantee.values()) {
            List<String> places = new ArrayList<>();
            String[] names = {"basis", "dense basis", "evidence", "caveat"};
            Guarantee.Place[] values = {Guarantee.Place.BASIS, Guarantee.Place.DENSE_BASIS, Guarantee.Place.EVIDENCE,
                Guarantee.Place.CAVEAT};
            for (int i = 0; i < values.length; i++) {
                if (guarantee.allowedIn(values[i])) {
                    places.add(names[i]);
                }
            }
            defined.add(guarantee.id() + " | " + (guarantee.pending() ? "yes" : "no") + " | "
                    + (places.isEmpty() ? "none" : String.join(", ", places)) + " | " + guarantee.description());
        }
        assertEquals(defined, documented);
    }
}
