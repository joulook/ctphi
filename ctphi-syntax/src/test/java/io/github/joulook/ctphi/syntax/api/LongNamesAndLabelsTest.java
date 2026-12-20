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

package io.github.joulook.ctphi.syntax.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests that a message quotes a long name cut to 32 code points, through the readers and the step
 * across inputs, and that the readers refuse a file label longer than 4096 characters before they
 * open the file.
 */
class LongNamesAndLabelsTest {

    @TempDir
    Path directory;

    private final List<Diagnostic> found = new ArrayList<>();

    private Path write(String name, String text) throws IOException {
        Path path = directory.resolve(name);
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
        return path;
    }

    /** Reads one model and one property file, then runs the step across inputs; lists every diagnostic. */
    private List<String> acrossInputs(String model, String property) throws IOException {
        found.clear();
        Budget budget = Budget.unlimited();
        try (ModelFile models = ModelReader.readCtm(write("M.ctm", model), "M.ctm", budget, found::add);
                PropertyFile properties = PropertyReader.readCtp(write("P.ctp", property), "P.ctp", budget,
                        found::add)) {
            assertTrue(models.parsed() && properties.parsed());
            try (CrossFileResult result = CrossFileStep.run(List.of(models), properties, budget, found::add)) {
                assertEquals(1, result.checkCount());
            }
        }
        assertEquals(0, budget.accountedMemory());
        return ModelReaderTest.listed(found);
    }

    @Test
    void anUnknownEventIsQuotedWholeUpTo32CodePointsAndCutAfter() throws IOException {
        String model = "dtg M { events a; state q; init q; }";
        String cut = "check C: '" + "b".repeat(32) + "...' is not an event of dtg M";
        assertEquals(List.of("1:19 E-CTP-UNKNOWN-NAME check C: '" + "b".repeat(32) + "' is not an event of dtg M"),
                acrossInputs(model, "check C on M { se(" + "b".repeat(32) + "); }"));
        assertEquals(List.of("1:19 E-CTP-UNKNOWN-NAME " + cut),
                acrossInputs(model, "check C on M { se(" + "b".repeat(33) + "); }"));
        assertEquals(List.of("1:19 E-CTP-UNKNOWN-NAME " + cut),
                acrossInputs(model, "check C on M { se(" + "b".repeat(1_000_000) + "); }"));
    }

    @Test
    void aComparisonAtomWithLongNamesKeepsItsOperatorAndBothCutNames() throws IOException {
        String e = "e".repeat(1000);
        String f = "f".repeat(1000);
        String g = "g".repeat(1000);
        Path path = write("P.ctp", "check C { clauseR(" + e + "," + f + "; trigger #" + e + " == #" + g
                + "; skip false; left true; within [0,1]; target true); }");
        found.clear();
        Budget budget = Budget.unlimited();
        PropertyReader.readCtp(path, "P.ctp", budget, found::add).close();
        String cutE = "e".repeat(32) + "...";
        assertEquals(List.of("1:2030 E-CTP-ATOM '#" + cutE + " == #" + "g".repeat(32) + "...' is not allowed in"
                + " trigger: only #" + cutE + " and #" + "f".repeat(32) + "... may be compared here"),
                ModelReaderTest.listed(found));
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aLabelOf4096CharactersIsTakenAndOneOf4097IsRefusedBeforeTheFileIsOpened() throws IOException {
        assertEquals(4096, ModelReader.MAX_FILE_LABEL);
        Path model = write("M.ctm", "dtg M { events a; state q; init q; }");
        Path property = write("P.ctp", "check C on M { se(a); }");
        String longest = "l".repeat(4096);
        Budget budget = Budget.unlimited();
        found.clear();
        try (ModelFile read = ModelReader.readCtm(model, longest, budget, found::add)) {
            assertTrue(read.parsed());
            assertEquals(longest, read.file());
        }
        try (PropertyFile read = PropertyReader.readCtp(property, longest, budget, found::add)) {
            assertTrue(read.parsed());
            assertEquals(longest, read.file());
        }
        assertEquals(List.of(), found);
        assertEquals(0, budget.accountedMemory());
        assertRefused(Budget.unlimited(), longest + "l");
        assertRefused(Budget.of(Budget.NO_LIMIT, 1000, Budget.NO_LIMIT), longest + "l");
    }

    /** Checks that a label is refused by every reading method, before the file is opened or charged. */
    private void assertRefused(Budget budget, String tooLong) {
        found.clear();
        // A path that does not exist: opening it would throw NoSuchFileException instead.
        Path missing = directory.resolve("missing.ctm");
        assertFalse(Files.exists(missing));
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> ModelReader.readCtm(missing, tooLong, budget, found::add));
        assertEquals("the file label has 4097 characters; at most 4096 are allowed", refused.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> PropertyReader.readCtp(missing, tooLong, budget, found::add));
        // The forms without a label name the file by its path, under the same bound.
        Path deep = directory.resolve("d".repeat(4097 - directory.toString().length() - 1));
        assertEquals(4097, deep.toString().length());
        assertThrows(IllegalArgumentException.class, () -> ModelReader.readCtm(deep, budget, found::add));
        assertThrows(IllegalArgumentException.class, () -> PropertyReader.readCtp(deep, budget, found::add));
        // The null checks come first.
        assertThrows(NullPointerException.class, () -> ModelReader.readCtm(missing, tooLong, null, found::add));
        assertThrows(NullPointerException.class, () -> PropertyReader.readCtp(missing, tooLong, budget, null));
        assertEquals(List.of(), found);
        assertEquals(0, budget.accountedMemory());
    }
}
