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
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Input-sized objects that the readers make for a moment are reserved before they are made: the
 * copy of a long state label given to the graph builder and the key of a budget pair of long
 * names. The inputs are free of diagnostics. Each reservation is found by its size among the
 * recorded requests, then refused; the refusal ends the read with the memory limit and nothing
 * accounted.
 */
class ReservationOrderTest {

    private static final int NAME = 20_000;

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** A model whose one state is labelled with {@code count} distinct propositions. */
    private static byte[] labelModel(int count) {
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < count; i++) {
            names.append(i == 0 ? "p" : ", p").append(i);
        }
        return utf8("dtg M { events a; props " + names + "; state q {" + names + "}; init q; }\n");
    }

    /** A model with two events whose names have {@code length} characters. */
    private static byte[] pairModel(int length) {
        return utf8("dtg M { events " + "x".repeat(length) + ", " + "y".repeat(length) + "; state q; init q; }\n");
    }

    /** A check of the pair model whose budget pair names its two events. */
    private static byte[] pairCheck(int length) {
        String x = "x".repeat(length);
        return utf8("check C on M backend lbl budget (" + "y".repeat(length) + ", " + x + ") 1 { se(" + x + "); }\n");
    }

    /** Returns the only recorded request of {@code bytes} at a site starting with {@code site}. */
    private static MemoryFaults.Request only(MemoryFaults recorded, String site, long bytes) {
        List<MemoryFaults.Request> found = recorded.requests().stream()
                .filter(request -> request.site().startsWith(site) && request.bytes() == bytes)
                .toList();
        assertEquals(1, found.size(), "requests of " + bytes + " at " + site + ": " + found);
        return found.get(0);
    }

    /** Fails the given request: the read ends with the memory limit there, with nothing accounted. */
    private static void refuse(MemoryFaults.Request request, Read read) {
        MemoryFaults faults = MemoryFaults.failingAt(request.number());
        LimitExceeded limit = assertThrows(LimitExceeded.class, () -> read.read(faults.budget(), new ArrayList<>()));
        assertEquals(LimitExceeded.Kind.MEMORY, limit.kind());
        assertEquals(request.site(), faults.failed().orElseThrow().site());
        assertEquals(request.bytes(), faults.failed().orElseThrow().bytes());
        assertEquals(0, faults.budget().accountedMemory());
    }

    /** A read with a budget whose diagnostics are kept in a list. */
    @FunctionalInterface
    private interface Read {
        void read(Budget budget, List<Diagnostic> diagnostics) throws IOException;
    }

    private static void model(byte[] bytes, Budget budget, List<Diagnostic> diagnostics) throws IOException {
        try (ModelFile file = ModelReader.readCtm(new ByteArrayInputStream(bytes), "m.ctm", budget,
                diagnostics::add)) {
            assertEquals(1, file.declarations().size());
        }
    }

    /** Reads both pair files and runs the cross-file rules on them, closing everything. */
    private static void crossFile(int length, Budget budget, List<Diagnostic> diagnostics) throws IOException {
        try (ModelFile model = ModelReader.readCtm(new ByteArrayInputStream(pairModel(length)), "m.ctm", budget,
                    diagnostics::add);
                PropertyFile checks = PropertyReader.readCtp(new ByteArrayInputStream(pairCheck(length)), "p.ctp",
                    budget, diagnostics::add);
                CrossFileResult result = CrossFileStep.run(List.of(model), checks, budget, diagnostics::add)) {
            assertEquals(1, result.checkCount());
            assertFalse(result.hasError(0));
        }
    }

    private static void label(int count, long copy) throws IOException {
        byte[] bytes = labelModel(count);
        MemoryFaults recorded = MemoryFaults.recording();
        List<Diagnostic> diagnostics = new ArrayList<>();
        model(bytes, recorded.budget(), diagnostics);
        assertEquals(List.of(), diagnostics);
        assertEquals(0, recorded.budget().accountedMemory());
        MemoryFaults.Request request = only(recorded, "CtmParser", copy);
        // The copy is reserved before the builder charges anything for the state.
        MemoryFaults.Request next = recorded.requests().get((int) request.number());
        assertTrue(next.site().startsWith("DtgBuilder"), "the request after the copy's: " + next);
        refuse(request, (budget, kept) -> model(bytes, budget, kept));
    }

    @Test
    void theLabelGivenToTheGraphBuilderIsReservedFirstAndGivenBack() throws IOException {
        label(1000, 4016);
        label(100_000, 400_016);
    }

    @Test
    void theKeyOfABudgetPairIsChargedBeforeItIsMadeWhenTheFileIsChecked() throws IOException {
        for (int length : new int[] {1000, NAME}) {
            long key = length == 1000 ? 4120 : Estimates.SET_ENTRY + Estimates.string(2 * length + 1);
            MemoryFaults recorded = MemoryFaults.recording();
            List<Diagnostic> diagnostics = new ArrayList<>();
            try (PropertyFile file = PropertyReader.readCtp(new ByteArrayInputStream(pairCheck(length)), "p.ctp",
                    recorded.budget(), diagnostics::add)) {
                assertFalse(file.checks().get(0).hasError());
            }
            assertEquals(List.of(), diagnostics);
            MemoryFaults.Request request = only(recorded, "CheckRules", key);
            refuse(request, (budget, kept) -> PropertyReader.readCtp(new ByteArrayInputStream(pairCheck(length)),
                    "p.ctp", budget, kept::add).close());
        }
    }

    @Test
    void theKeyOfABudgetPairIsChargedBeforeItIsMadeAcrossFiles() throws IOException {
        for (int length : new int[] {1000, NAME}) {
            long key = length == 1000 ? 4120 : Estimates.SET_ENTRY + Estimates.string(2 * length + 1);
            MemoryFaults recorded = MemoryFaults.recording();
            List<Diagnostic> diagnostics = new ArrayList<>();
            crossFile(length, recorded.budget(), diagnostics);
            assertEquals(List.of(), diagnostics);
            assertEquals(0, recorded.budget().accountedMemory());
            MemoryFaults.Request request = only(recorded, "CrossFileRules", key);
            refuse(request, (budget, kept) -> crossFile(length, budget, kept));
        }
    }
}
