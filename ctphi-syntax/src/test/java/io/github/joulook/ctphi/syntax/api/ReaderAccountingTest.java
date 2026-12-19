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

import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.DtgBuilder;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests that a read gives back everything it reserved on every way out: under every memory limit
 * up to the peak, at a time limit or an interrupt at every poll, and when the sink throws; and
 * what a read keeps when it succeeds.
 */
class ReaderAccountingTest {

    private static final String MODEL = "dtg M { events a; state q0 {a}; state q1; edge q0 -> q1 [1,1]; "
            + "edge q1 -> q1 [1,1]; init q0; }";
    private static final String PROPERTY = "check C { rank(g;e,f;[0,0]) && ranks{nn(e,f,[0,1])} && !card(g <= e); }";
    private static final DiagnosticSink QUIET = diagnostic -> { };

    @TempDir
    Path directory;

    /** A read of one file, which returns its result. */
    @FunctionalInterface
    private interface Read {
        Accounted read(Budget budget) throws IOException;
    }

    private Read model(String text) throws IOException {
        Path path = directory.resolve("m.ctm");
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
        return budget -> ModelReader.readCtm(path, budget, QUIET);
    }

    private Read property(String text) throws IOException {
        Path path = directory.resolve("p.ctp");
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
        return budget -> PropertyReader.readCtp(path, budget, QUIET);
    }

    private static Budget limited(long memory) {
        return new Budget(Budget.NO_LIMIT, memory, Budget.NO_LIMIT, System::nanoTime);
    }

    /** Returns the peak accounted total of an unlimited read, measured at its requests. */
    private static long peakOf(Read read) throws IOException {
        MemoryFaults plan = MemoryFaults.summing();
        read.read(plan.budget()).close();
        assertEquals(0, plan.budget().accountedMemory());
        return plan.peak();
    }

    /** Reads under every memory limit from 0 up: each fails cleanly until one suffices. */
    private static long sweep(Read read) throws IOException {
        for (long limit = 0; ; limit++) {
            Budget budget = limited(limit);
            try {
                Accounted result = read.read(budget);
                assertTrue(budget.accountedMemory() <= limit);
                result.close();
                assertEquals(0, budget.accountedMemory());
                for (long more = limit; more < limit + 64; more++) {
                    Budget larger = limited(more);
                    read.read(larger).close();
                    assertEquals(0, larger.accountedMemory());
                }
                return limit;
            } catch (LimitExceeded e) {
                assertEquals(LimitExceeded.Kind.MEMORY, e.kind());
                assertEquals(0, budget.accountedMemory(), "a read that fails at limit " + limit + " keeps nothing");
            }
        }
    }

    @Test
    void everyMemoryLimitBelowThePeakFailsCleanlyAndEveryOneAboveSucceeds() throws IOException {
        // The peak of an unlimited read, measured at its requests, before any limit is tried.
        long modelMeasured = peakOf(model(MODEL));
        long propertyMeasured = peakOf(property(PROPERTY));
        long modelPeak = sweep(model(MODEL));
        long propertyPeak = sweep(property(PROPERTY));
        assertEquals(modelMeasured, modelPeak, "the least limit that suffices is the measured peak");
        assertEquals(propertyMeasured, propertyPeak);
        System.out.println("peak accounted bytes: model " + modelPeak + ", property " + propertyPeak);
        assertTrue(modelPeak > 0 && propertyPeak > 0);
    }

    @Test
    void aSuccessfulReadKeepsTheGraphTheDeclarationTheResultAndItsList() throws IOException {
        Budget direct = Budget.unlimited();
        try (DtgBuilder builder = new DtgBuilder(direct)) {
            int a = builder.proposition("a");
            builder.addState(a);
            builder.addState();
            builder.addEdge(0, 1, Ext.ONE, Ext.ONE);
            builder.addEdge(1, 1, Ext.ONE, Ext.ONE);
            builder.setInitialState(0);
            builder.build();
        }
        long graph = direct.accountedMemory();
        Budget budget = Budget.unlimited();
        Accounted result = model(MODEL).read(budget);
        long retained = budget.accountedMemory();
        assertEquals(graph + 1064, retained,
                "the declaration (736), the result object (280) and its list of one entry (48) beyond the graph");
        result.close();
        assertEquals(0, budget.accountedMemory());
        long peak = sweep(model(MODEL));
        System.out.println("graph " + graph + ", retained " + retained + ", peak " + peak);
        assertTrue(peak >= retained, "every retained byte is held at once when the result is handed over");
    }

    /** A clock that the budget reads at each poll, which acts at its n-th reading. */
    private static final class Clock implements LongSupplier {
        private final long acting;
        private final boolean interrupts;
        private final AtomicLong readings = new AtomicLong();
        private Budget budget;

        private Clock(long acting, boolean interrupts) {
            this.acting = acting;
            this.interrupts = interrupts;
        }

        @Override
        public long getAsLong() {
            long reading = readings.incrementAndGet();
            if (reading >= acting && !interrupts) {
                return 1;
            }
            if (reading == acting) {
                budget.interrupt();
            }
            return 0;
        }
    }

    private static Clock clock(long acting, boolean interrupts) {
        Clock clock = new Clock(acting, interrupts);
        clock.budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, clock);
        return clock;
    }

    private static void everyPoll(Read read) throws IOException {
        Clock counting = clock(Long.MAX_VALUE, false);
        read.read(counting.budget).close();
        long polls = counting.readings.get();
        assertTrue(polls > 1, "the read polls");
        for (long n = 1; n <= polls; n++) {
            Clock time = clock(n, false);
            LimitExceeded limit = assertThrows(LimitExceeded.class, () -> read.read(time.budget), "poll " + n);
            assertEquals(LimitExceeded.Kind.TIME, limit.kind());
            assertEquals(n, time.readings.get(), "the time limit is seen at the poll that reads it");
            assertEquals(0, time.budget.accountedMemory());
            if (n < polls) {
                Clock interrupt = clock(n, true);
                assertThrows(Interrupted.class, () -> read.read(interrupt.budget), "poll " + n);
                assertEquals(n, interrupt.readings.get(), "the next poll sees the flag before the clock");
                assertEquals(0, interrupt.budget.accountedMemory());
            }
        }
        Budget interrupted = Budget.unlimited();
        interrupted.interrupt();
        assertThrows(Interrupted.class, () -> read.read(interrupted));
        assertEquals(0, interrupted.accountedMemory());
    }

    @Test
    void aTimeLimitOrAnInterruptAtAnyPollLeavesNothingAccounted() throws IOException {
        everyPoll(model(MODEL));
        everyPoll(property(PROPERTY));
    }

    /** The names {@code prefix0} to {@code prefix(count - 1)}, separated by commas. */
    private static String names(String prefix, int count) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) {
            text.append(i == 0 ? "" : ", ").append(prefix).append(i);
        }
        return text.toString();
    }

    @Test
    void eachCountedLoopOrCopyStopsAtAnyPollWithNothingAccounted() throws IOException {
        int n = 2048;
        StringBuilder declarations = new StringBuilder();
        for (int i = 0; i < n; i++) {
            declarations.append("dtg D").append(i).append(" { events a; state q; init q; }\n");
        }
        String checks = "check " + names("C", n).replace(", ", " { order(a,b); }\ncheck ") + " { order(a,b); }\n";
        // The pending diagnostics, an invalidation, a label scan and its copy, a repeated state's
        // scan, the final list of declarations; the list of checks and a retained member list.
        everyPoll(model("dtg M { events a; state q {" + names("u", n) + "}; init q; }\n"));
        everyPoll(model("dtg M { events " + names("e", n) + "; state q; init z; }\n"));
        everyPoll(model("dtg M { events a; props " + names("p", n) + "; state q {" + names("p", n)
                + "}; init q; }\n"));
        everyPoll(model("dtg M { events " + names("e", n) + "; state q; state q {" + names("e", n)
                + "}; init q; }\n"));
        everyPoll(model(declarations.toString()));
        everyPoll(property(checks));
        everyPoll(property("check C { strongsync(" + names("e", n) + "; 1); }\n"));
    }

    @Test
    void aReadOfANumberTooLongStopsAtAnyPollWithNothingAccounted() throws IOException {
        everyPoll(model("dtg M { events a; state q; edge q -> q [1, " + "9".repeat(1_000_000) + "]; init q; }"));
        everyPoll(property("check C { sd(a,b,0, " + "7".repeat(2_000_000) + "); }"));
    }

    @Test
    void aSinkThatThrowsLeavesNothingAccounted() throws IOException {
        Path path = directory.resolve("t.ctm");
        Files.writeString(path, "dtg M { events a; state q; edge q -> z [3,2]; init z; }");
        Budget budget = Budget.unlimited();
        IllegalStateException refused = new IllegalStateException("the sink refuses");
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> ModelReader.readCtm(path, budget, diagnostic -> {
                    throw refused;
                }));
        assertSame(refused, thrown);
        assertEquals(0, budget.accountedMemory());
        Path checks = directory.resolve("t.ctp");
        Files.writeString(checks, "check C { sd(a,a,0,1); }");
        assertSame(refused, assertThrows(IllegalStateException.class,
                () -> PropertyReader.readCtp(checks, budget, diagnostic -> {
                    throw refused;
                })));
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aHeldBackDiagnosticIsHandedOverWithoutChangingTheTotal() throws IOException {
        Path path = directory.resolve("h.ctm");
        Files.writeString(path, "dtg M { events a; state q; edge q -> z [3,2]; edge z -> y [0,1]; init z; }");
        Budget budget = Budget.unlimited();
        List<Long> after = new ArrayList<>();
        long[] kept = {0};
        try (ModelFile file = ModelReader.readCtm(path, budget, diagnostic -> {
            long amount = 64 + (64 + 2L * diagnostic.code().length()) + (64 + 2L * diagnostic.message().length())
                    + (64 + 2L * diagnostic.file().length()) + 8;
            budget.reserve(amount);
            kept[0] += amount;
            after.add(budget.accountedMemory());
        })) {
            assertTrue(file.parsed());
            assertTrue(after.size() >= 2, "the file has several errors: " + after);
            assertEquals(1, after.stream().distinct().count(),
                    "the reader gives back each diagnostic's amount just before the sink reserves the same: " + after);
        }
        assertEquals(kept[0], budget.accountedMemory(), "only what the sink kept stays");
    }

    @Test
    void aFileThatFailsKeepsOnlyItsResultObject() throws IOException {
        for (String text : new String[] {"", "\uFEFF", "dtg A { events a; state q; init q; }\ndtg B { events b",
            "dtg A { events a; state q; init q; } \u0000", "dtg % " + "// beyond the first buffer\n".repeat(10_000)}) {
            Budget budget = Budget.unlimited();
            try (ModelFile file = ModelReader.readCtm(write("f.ctm", text), budget, QUIET)) {
                assertEquals(280,budget.accountedMemory(), "retained for " + text.length() + " chars");
                assertEquals(280,file.accountedBytes());
                assertEquals(sha256(text), file.sha256(), "the whole file is still read for its digest");
            }
            assertEquals(0, budget.accountedMemory());
        }
        for (String text : new String[] {"", "\uFEFF"}) {
            Budget budget = Budget.unlimited();
            List<Diagnostic> given = new ArrayList<>();
            try (PropertyFile file = PropertyReader.readCtp(write("e.ctp", text), budget, given::add)) {
                assertEquals(List.of(), given, "an empty property file has no diagnostic");
                assertTrue(file.parsed());
                assertEquals(List.of(), file.checks());
                assertEquals(280,budget.accountedMemory(), "retained for " + text.length() + " chars");
                assertEquals(280,file.accountedBytes());
            }
            assertEquals(0, budget.accountedMemory());
        }
        Budget budget = Budget.unlimited();
        try (PropertyFile file = PropertyReader.readCtp(write("f.ctp", "check C { sd(a,b,0,1) }"), budget, QUIET)) {
            assertEquals(280,budget.accountedMemory());
            assertTrue(!file.parsed());
        }
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private Path write(String name, String text) throws IOException {
        Path path = directory.resolve(name);
        Files.writeString(path, text);
        return path;
    }
}
