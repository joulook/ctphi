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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests, through the model reader, the diagnostics that wait for the end of a model file: a state
 * labelled with 40 undeclared elements gives 40 of them, so their list grows to the capacities 8,
 * 16, 32 and 64. Each growth reserves the whole new capacity while the old one is still held, and
 * then only the new one is held; each diagnostic's accounting is given back just before the sink
 * gets it; after a read the reader holds only its result; a sink that fails part way, or any memory
 * limit below the peak, leaves nothing. The bytes the reader holds outside the list are taken from
 * a control read of the same file without the pending diagnostics, and the list's own bytes are
 * derived from the lengths of each diagnostic's texts.
 */
class PendingDiagnosticsReadTest {

    private static final int PENDING = 40;
    private static final String SITE_ADD = "DiagnosticList.add";
    private static final String SITE_GROW = "GrowingList.grow";

    @TempDir
    Path directory;

    /** A failure of the sink, told apart from every failure of the reader. */
    private static final class SinkFailure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        SinkFailure() {
            super("the sink fails");
        }
    }

    /** Writes a dtg with one state labelled with the given 40 elements. */
    private Path model(String name, String[] elements) throws IOException {
        Path path = directory.resolve(name);
        Files.write(path, ("dtg M { events a; state q {" + String.join(", ", elements) + "}; init q; }\n")
                .getBytes(StandardCharsets.UTF_8));
        return path;
    }

    /** The model: 40 undeclared label elements of four characters, {@code z001} to {@code z040}. */
    private Path model() throws IOException {
        String[] elements = new String[PENDING];
        for (int i = 0; i < PENDING; i++) {
            elements[i] = String.format("z%03d", i + 1);
        }
        return model("m.ctm", elements);
    }

    /**
     * The control: the model with each label element replaced by the reserved word {@code true}, of
     * the same length. A reserved word is reported when it is read and only makes the dtg invalid,
     * as the first undeclared element does, so the read is the model's without the pending list.
     */
    private Path control() throws IOException {
        String[] elements = new String[PENDING];
        Arrays.fill(elements, "true");
        return model("c.ctm", elements);
    }

    /**
     * The bytes accounted for each pending diagnostic of {@code path}: the object, 64; its code
     * {@code E-CTM-UNDECLARED}, 64 + 2 * 16; its message {@code label 'z001' is not declared in dtg M},
     * 64 + 2 * 37; its file, 64 + 2 per character; and its slot in the sort, 8.
     */
    private static long payload(Path path) {
        return 64 + 96 + 138 + (64 + 2L * path.toString().length()) + 8;
    }

    /** The capacity of the list's slots, at 8 bytes each, after {@code added} diagnostics: 8, 16, 32, 64. */
    private static long capacity(long added) {
        return added == 0 ? 0 : added <= 8 ? 64 : added <= 16 ? 128 : added <= 32 ? 256 : 512;
    }

    /**
     * A sink that keeps each diagnostic, the budget's total and the number of memory requests made
     * so far when it is given, failing at a call.
     */
    private static final class Observing implements DiagnosticSink {
        final List<Diagnostic> given = new ArrayList<>();
        final List<Long> totals = new ArrayList<>();
        final List<Integer> requestsBefore = new ArrayList<>();
        private final MemoryFaults plan;
        private final int failing;

        Observing(MemoryFaults plan, int failing) {
            this.plan = plan;
            this.failing = failing;
        }

        @Override
        public void report(Diagnostic diagnostic) {
            given.add(diagnostic);
            totals.add(plan.budget().accountedMemory());
            requestsBefore.add(plan.requests().size());
            if (given.size() == failing) {
                throw new SinkFailure();
            }
        }
    }

    /**
     * A read of the model beside a complete read of the control. The model's read makes the
     * control's requests, the same sites and amounts in the same order, and besides them only the
     * pending list's: an add per diagnostic, each followed by the growth of the list's slots where
     * it grows. So the bytes held outside the pending list just before a request of the model's
     * read are those that the control holds just before its next request that is not the list's,
     * when nothing is given back in between.
     */
    private static final class Compared {
        final List<MemoryFaults.Request> requests;
        final List<MemoryFaults.Request> controlRequests;
        final MemoryFaults control;
        /** The numbers of the pending list's requests. */
        final Set<Long> list = new HashSet<>();

        Compared(MemoryFaults plan, MemoryFaults control, boolean complete) {
            this.requests = plan.requests();
            this.control = control;
            this.controlRequests = control.requests();
            for (MemoryFaults.Request request : requests) {
                if (request.site().equals(SITE_ADD)) {
                    list.add(request.number());
                    if (request.number() < requests.size()
                            && requests.get((int) request.number()).site().equals(SITE_GROW)) {
                        list.add(request.number() + 1);
                    }
                }
            }
            int other = 0;
            for (MemoryFaults.Request request : requests) {
                if (!list.contains(request.number())) {
                    MemoryFaults.Request same = controlRequests.get(other++);
                    assertEquals(same.site() + " " + same.bytes(), request.site() + " " + request.bytes(),
                            "request " + request.number() + " is the control's");
                }
            }
            if (complete) {
                assertEquals(controlRequests.size(), other, "the reads make the same other requests");
            }
        }

        /** The control's total just before its request at {@code index}, from 0. */
        long outsideBefore(int index) {
            return control.accountedBefore(controlRequests.get(index));
        }

        /** The number of the pending list's requests among the first {@code count} requests. */
        int listAmong(long count) {
            return (int) list.stream().filter(number -> number <= count).count();
        }

        /** The number of adds among the first {@code count} requests. */
        long addsAmong(long count) {
            return requests.stream().limit(count).filter(request -> request.site().equals(SITE_ADD)).count();
        }
    }

    /**
     * Checks the total at each call of the sink, the first included: the bytes held outside the
     * pending list, read from the control at its first request after the list was given, plus the
     * diagnostics not yet given and the 64 slots of the list; the given one's bytes are already
     * given back.
     */
    private static void assertGivenWithTheRestHeld(Observing sink, Compared compared, long payload, Path path) {
        for (int i = 0; i < sink.given.size(); i++) {
            Diagnostic diagnostic = sink.given.get(i);
            String name = String.format("z%03d", i + 1);
            assertEquals("E-CTM-UNDECLARED", diagnostic.code());
            assertEquals("label '" + name + "' is not declared in dtg M", diagnostic.message(), "in the order found");
            assertEquals(path.toString(), diagnostic.file());
            assertEquals(payload, 64 + (64 + 2L * diagnostic.code().length()) + (64 + 2L * diagnostic.message()
                    .length()) + (64 + 2L * diagnostic.file().length()) + 8, "the amount of " + name);
            int before = sink.requestsBefore.get(i);
            assertEquals(PENDING, compared.addsAmong(before), "every diagnostic is added before the first is given");
            long outside = compared.outsideBefore(before - compared.listAmong(before));
            assertEquals(outside + (PENDING - 1 - i) * payload + 512, sink.totals.get(i),
                    "the total when diagnostic " + (i + 1) + " is given");
        }
    }

    @Test
    void theListGrowsByWholeCapacitiesHeldTogetherAndHandsEachDiagnosticOver() throws IOException {
        MemoryFaults control = MemoryFaults.recording();
        List<Diagnostic> reserved = new ArrayList<>();
        ModelReader.readCtm(control(), control.budget(), reserved::add).close();
        assertEquals(PENDING, reserved.size());
        assertTrue(reserved.stream().allMatch(diagnostic -> diagnostic.code().equals("E-CTM-RESERVED")));
        assertEquals(0, control.budget().accountedMemory());

        Path path = model();
        long payload = payload(path);
        MemoryFaults plan = MemoryFaults.recording();
        Budget budget = plan.budget();
        Observing sink = new Observing(plan, -1);
        ModelFile result = ModelReader.readCtm(path, budget, sink);
        try {
            assertEquals(PENDING, sink.given.size());
            assertTrue(result.parsed());
            assertEquals(result.accountedBytes(), budget.accountedMemory(), "the reader holds only its result");
        } finally {
            result.close();
        }
        assertEquals(0, budget.accountedMemory());

        Compared compared = new Compared(plan, control, true);
        List<MemoryFaults.Request> requests = compared.requests;
        assertEquals(PENDING + 4, compared.list.size(), "40 adds and 4 growths");
        long given = sink.requestsBefore.get(0);
        int growths = 0;
        int other = 0;
        for (MemoryFaults.Request request : requests) {
            long added = compared.addsAmong(request.number() - 1);
            boolean listed = compared.list.contains(request.number());
            boolean growth = listed && request.site().equals(SITE_GROW);
            long held;
            if (request.number() > given) {
                held = 0;
            } else if (growth) {
                held = added * payload + capacity(added - 1);
            } else {
                held = added * payload + capacity(added);
            }
            if (listed && request.site().equals(SITE_ADD)) {
                assertEquals(payload, request.bytes(), "the amount of diagnostic " + (added + 1));
            }
            if (growth) {
                growths++;
                assertEquals(capacity(added), request.bytes(), "the new capacity at diagnostic " + added);
                // The old and the new slots are held together: none and 64, then 64 and 128 (192),
                // 128 and 256 (384), 256 and 512 (768).
                long[] together = {64, 192, 384, 768};
                assertEquals(together[growths - 1], held - added * payload + request.bytes(),
                        "the slots held at the growth at diagnostic " + added);
            }
            // The first add and its growth come before the dtg is made invalid, which gives back the
            // bytes of its builder before the control's next request.
            boolean first = listed && (added == 0 || growth && added == 1);
            if (!first) {
                assertEquals(compared.outsideBefore(other) + held, plan.accountedBefore(request),
                        "the total before request " + request.number() + " at " + request.site());
            }
            if (!listed) {
                other++;
            }
        }
        assertEquals(4, growths);
        assertGivenWithTheRestHeld(sink, compared, payload, path);
    }

    @Test
    void aSinkFailingAtItsTwentiethCallEndsTheReadWithNothingAccounted() throws IOException {
        MemoryFaults control = MemoryFaults.recording();
        ModelReader.readCtm(control(), control.budget(), diagnostic -> { }).close();
        Path path = model();
        MemoryFaults plan = MemoryFaults.recording();
        Budget budget = plan.budget();
        Observing sink = new Observing(plan, 20);
        assertThrows(SinkFailure.class, () -> ModelReader.readCtm(path, budget, sink));
        assertEquals(20, sink.given.size());
        assertGivenWithTheRestHeld(sink, new Compared(plan, control, false), payload(path), path);
        assertEquals(0, budget.accountedMemory(), "the 20 diagnostics not given and the capacity are given back");
    }

    @Test
    void everyMemoryLimitBelowThePeakFailsCleanly() throws IOException {
        Path path = model();
        MemoryFaults summing = MemoryFaults.summing();
        ModelReader.readCtm(path, summing.budget(), diagnostic -> { }).close();
        long peak = summing.peak();
        for (long limit = 0; limit < peak; limit++) {
            Budget budget = new Budget(Budget.NO_LIMIT, limit, Budget.NO_LIMIT, System::nanoTime);
            LimitExceeded stop = assertThrows(LimitExceeded.class,
                    () -> ModelReader.readCtm(path, budget, diagnostic -> { }), "limit " + limit);
            assertSame(LimitExceeded.Kind.MEMORY, stop.kind());
            assertEquals(0, budget.accountedMemory(), "a read that fails at limit " + limit + " keeps nothing");
        }
        Budget enough = new Budget(Budget.NO_LIMIT, peak, Budget.NO_LIMIT, System::nanoTime);
        List<Diagnostic> given = new ArrayList<>();
        ModelReader.readCtm(path, enough, given::add).close();
        assertEquals(PENDING, given.size());
        assertEquals(0, enough.accountedMemory());
    }
}
