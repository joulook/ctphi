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

package io.github.joulook.ctphi.syntax.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * The diagnostics of a model file that wait for the end of the file are kept in a list whose
 * slots are reserved by capacity before it grows; when they are given to the sink, each one's
 * accounting is given back just before it is given, and a sink that fails part way leaves nothing
 * accounted once the parser is closed.
 */
class PendingDiagnosticsTest {

    /** More pending diagnostics than the capacities 8, 16, 32, 64 and 128 hold. */
    private static final int PENDING = 200;

    private static ByteArrayInputStream model() {
        StringBuilder text = new StringBuilder("dtg M { events a;");
        for (int i = 0; i < PENDING; i++) {
            text.append(" state s").append(i).append(" {u").append(i).append("};");
        }
        text.append(" init s0; }\n");
        return new ByteArrayInputStream(text.toString().getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void theListGrowsByReservingEachWholeCapacityAndGivesItAllToTheSink() throws IOException {
        MemoryFaults recorded = MemoryFaults.recording();
        Budget budget = recorded.budget();
        List<Diagnostic> given = new ArrayList<>();
        try (CtmParser parser = new CtmParser(model(), "m.ctm", budget, given::add)) {
            assertTrue(parser.parse());
        }
        assertEquals(PENDING, given.size());
        for (int i = 0; i < PENDING; i++) {
            assertTrue(given.get(i).message().contains("u" + i), "in the order found: " + given.get(i));
        }
        for (long slots : new long[] {16, 32, 64, 128, 256}) {
            long bytes = Estimates.SLOT * slots;
            long count = recorded.requests().stream()
                    .filter(request -> request.site().equals("GrowingList.grow") && request.bytes() == bytes)
                    .count();
            assertEquals(1, count, "the reservation of a capacity of " + slots + " slots");
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aSinkThatFailsPartWayLeavesNothingAccountedOnceTheParserIsClosed() throws IOException {
        for (int failing : new int[] {1, 9, 100, PENDING}) {
            Budget budget = Budget.unlimited();
            List<Diagnostic> given = new ArrayList<>();
            try (CtmParser parser = new CtmParser(model(), "m.ctm", budget, diagnostic -> {
                given.add(diagnostic);
                if (given.size() == failing) {
                    throw new LimitExceeded(LimitExceeded.Kind.MEMORY, "the sink is full");
                }
            })) {
                assertThrows(LimitExceeded.class, parser::parse);
                assertEquals(failing, given.size());
            }
            assertEquals(0, budget.accountedMemory(), "a sink failing at diagnostic " + failing);
        }
    }

    @Test
    void eachRefusedGrowthOrDiagnosticLeavesNothingAccounted() throws IOException {
        MemoryFaults recorded = MemoryFaults.recording();
        try (CtmParser parser = new CtmParser(model(), "m.ctm", recorded.budget(), d -> { })) {
            parser.parse();
        }
        List<MemoryFaults.Request> requests = recorded.requests().stream()
                .filter(request -> request.site().equals("DiagnosticList.add")
                        || request.site().equals("GrowingList.grow") && request.bytes() > Estimates.SLOT * 8)
                .toList();
        assertTrue(requests.size() >= PENDING + 5, "requests: " + requests.size());
        for (MemoryFaults.Request request : requests) {
            MemoryFaults faults = MemoryFaults.failingAt(request.number());
            try (CtmParser parser = new CtmParser(model(), "m.ctm", faults.budget(), d -> { })) {
                assertThrows(LimitExceeded.class, parser::parse, "request " + request.number());
            }
            assertEquals(0, faults.budget().accountedMemory(), "after a failure at request " + request.number());
        }
    }
}
