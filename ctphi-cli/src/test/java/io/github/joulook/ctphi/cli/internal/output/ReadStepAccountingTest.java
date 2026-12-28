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

package io.github.joulook.ctphi.cli.internal.output;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.cli.internal.report.Report;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.syntax.api.ModelFile;
import io.github.joulook.ctphi.syntax.api.ModelReader;
import io.github.joulook.ctphi.syntax.api.PropertyFile;
import io.github.joulook.ctphi.syntax.api.PropertyReader;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests the accounting of reading against hand-derived byte counts, with a fault plan that fails or
 * records each reservation: the charges of maps of colliding names, the result of an empty or
 * failed file, the borrowed list of model paths, the totals of an accepted and a rejected run of
 * dtg checks, and the cleanup after a failure at each growth of the read step's lists, at each
 * hand-over and under each memory limit below the peak.
 */
class ReadStepAccountingTest {

    /** A build that reads and checks files but evaluates no check. */
    private static final int LEVEL_READER = 4;
    /** A build that also evaluates the checks of dtgs. */
    private static final int LEVEL_DTG_CHECKS = 12;

    /** The charge site of the two name maps of a dtg being read. */
    private static final String NAME_MAPS = "CtmParser.chargeNameMaps";
    /** The charge site of the map of the declaration names of a model file. */
    private static final String DECLARATION_NAMES = "CtmParser.chargeDeclarationNames";
    /** The charge site of the graph builder's map of names. */
    private static final String BUILDER_NAMES = "DtgBuilder.chargeNameMap";

    /** The checkpoints: before the first name, then at the k-th name. */
    private static final int[] CHECKPOINTS = {0, 9, 10, 11, 49, 64};

    @TempDir
    Path directory;

    /** The error a hand-over hook throws. */
    private static final class HandOverFailure extends Error {
        private static final long serialVersionUID = 1L;
    }

    /** The error a closing hook throws. */
    private static final class ClosingFailure extends Error {
        private static final long serialVersionUID = 1L;
    }

    @AfterEach
    void removeHooks() {
        HeldResults.closingHook = null;
        ReadStep.readingHook = null;
        ReadStep.handOverHook = null;
    }

    private Path file(String name, String text) throws IOException {
        Path path = directory.resolve(name);
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
        return path;
    }

    /** Returns the 64 names of 12 characters made of the pieces {@code Aa} and {@code BB}, which share one hash. */
    private static List<String> collidingNames() {
        List<String> names = new ArrayList<>();
        for (int bits = 0; bits < 64; bits++) {
            StringBuilder name = new StringBuilder();
            for (int piece = 5; piece >= 0; piece--) {
                name.append((bits >> piece & 1) == 0 ? "Aa" : "BB");
            }
            names.add(name.toString());
        }
        for (String name : names) {
            assertEquals(names.get(0).hashCode(), name.hashCode());
        }
        return names;
    }

    /** Reads a model file under a budget, closes the result, and returns whether it was parsed. */
    private static boolean read(Path model, Budget budget) throws IOException {
        try (ModelFile file = ModelReader.readCtm(model, model.toString(), budget, diagnostic -> { })) {
            return file.parsed();
        }
    }

    /** Reads the file once failing at each reservation in turn: each read fails and leaves 0 accounted. */
    private static void failEachReservation(Path model, int requests) throws IOException {
        for (int k = 1; k <= requests; k++) {
            MemoryFaults faults = MemoryFaults.failingAt(k);
            assertThrows(LimitExceeded.class, () -> read(model, faults.budget()), "request " + k);
            assertEquals(0, faults.budget().accountedMemory(), "after a failure at request " + k);
        }
    }

    @Test
    void theMapsOfCollidingNamesAreChargedTheirEntriesAndAllowances() throws IOException {
        List<String> names = collidingNames();
        Path events = file("M.ctm", "dtg M { events " + String.join(", ", names) + "; state q; init q; }\n");
        MemoryFaults recording = MemoryFaults.recording();
        assertTrue(read(events, recording.budget()));
        long[] maps = new long[CHECKPOINTS.length];
        long[] builder = new long[CHECKPOINTS.length];
        for (int i = 0; i < CHECKPOINTS.length; i++) {
            maps[i] = recording.sumAt(NAME_MAPS, 1 + CHECKPOINTS[i]);
            builder[i] = recording.sumAt(BUILDER_NAMES, 1 + CHECKPOINTS[i]);
        }
        // 2 * 416 + 96 k for the two maps of the dtg; 416 + (88 + 64) k for the builder's map.
        assertEquals(List.of(832L, 1696L, 1792L, 1888L, 5536L, 6976L), boxed(maps));
        assertEquals(List.of(416L, 1784L, 1936L, 2088L, 7864L, 10144L), boxed(builder));
        failEachReservation(events, recording.requests().size());
        sweepLimits(events);

        StringBuilder text = new StringBuilder("\n".repeat(199));
        for (String name : names) {
            text.append("dtg ").append(name).append(" { events; state q; init q; }\n");
        }
        Path declarations = file("D.ctm", text.toString());
        MemoryFaults many = MemoryFaults.recording();
        assertTrue(read(declarations, many.budget()));
        long[] declared = new long[CHECKPOINTS.length];
        for (int i = 0; i < CHECKPOINTS.length; i++) {
            declared[i] = many.sumAt(DECLARATION_NAMES, 1 + CHECKPOINTS[i]);
        }
        assertEquals(List.of(416L, 1280L, 1376L, 1472L, 5120L, 6560L), boxed(declared));
        assertEquals(64, many.countAt(BUILDER_NAMES), "one allowance per builder, no name");
        assertEquals(26624, many.sumAt(BUILDER_NAMES, 64));
        assertEquals(64 * 928, many.sumAt(NAME_MAPS, many.countAt(NAME_MAPS)), "allowances and the state q");
        failEachReservation(declarations, many.requests().size());
        sweepLimits(declarations);
    }

    private static List<Long> boxed(long[] values) {
        List<Long> list = new ArrayList<>();
        for (long value : values) {
            list.add(value);
        }
        return list;
    }

    @Test
    void aHeldResultOfAnEmptyOrFailedFileAccounts280() throws IOException {
        Budget budget = Budget.unlimited();
        Path empty = file("E.ctm", "");
        Path failed = file("F.ctm", "dtg");
        Path emptyProperties = file("E.ctp", "");
        // The object 48, its reservation 64 and its digest of 64 characters 168.
        try (ModelFile model = ModelReader.readCtm(empty, "E.ctm", budget, diagnostic -> { })) {
            assertTrue(model.parsed());
            assertEquals(280, model.accountedBytes());
            assertEquals(280, budget.accountedMemory());
        }
        try (ModelFile model = ModelReader.readCtm(failed, "F.ctm", budget, diagnostic -> { })) {
            assertFalse(model.parsed());
            assertEquals(280, model.accountedBytes());
            assertEquals(280, budget.accountedMemory());
        }
        try (PropertyFile properties = PropertyReader.readCtp(emptyProperties, "E.ctp", budget, diagnostic -> { })) {
            assertEquals(280, properties.accountedBytes());
            assertEquals(280, budget.accountedMemory());
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void theReadStepBorrowsTheListOfModelPaths() throws IOException {
        Path first = file("A.ctm", "dtg A { events a; state q; init q; }");
        Path second = file("B.ctm", "dtg B { events b; state q; init q; }");
        Path property = file("P.ctp", "");
        // The methods that take an element of the caller's list: the files must be read from it.
        List<String> takers = new ArrayList<>();
        List<String> mutable = new ArrayList<>(List.of(first.toString(), second.toString())) {
            @Override
            public String get(int index) {
                // The first frames are this method and its bridge.
                StackWalker.getInstance().walk(frames -> frames.dropWhile(f -> f.getMethodName().equals("get"))
                        .findFirst())
                        .ifPresent(frame -> takers.add(frame.getMethodName()));
                return super.get(index);
            }
        };
        AtomicReference<List<String>> seen = new AtomicReference<>();
        ReadStep.readingHook = seen::set;
        long[] mutableTotals = run(mutable, List.of(first, second), property);
        assertSame(mutable, seen.get(), "the step reads the caller's list, not a copy");
        assertTrue(takers.contains("read"), "each file is read from the caller's list: " + takers);
        long[] immutableTotals = run(List.of(first.toString(), second.toString()), List.of(first, second), property);
        assertEquals(immutableTotals[0], mutableTotals[0], "the same totals with either list");
        assertEquals(immutableTotals[1], mutableTotals[1]);

        Budget budget = Budget.unlimited();
        RunContext context = new RunContext(Report.Kind.CHECK, "test",
                ReadStepRoutes.inputs(List.of(first, second), property), budget);
        long before = budget.accountedMemory();
        List<String> withNull = new ArrayList<>();
        withNull.add(first.toString());
        withNull.add(null);
        seen.set(null);
        NullPointerException refused = assertThrows(NullPointerException.class, () -> ReadStep.run(context,
                context::diagnostic, withNull, property.toString(), ReadStep.NETWORK_NAME, null, false, LEVEL_READER));
        assertEquals("modelPaths[1]", refused.getMessage());
        assertEquals(null, seen.get(), "the list is refused before the step reads anything");
        assertEquals(before, budget.accountedMemory(), "nothing is read");
        context.release();
    }

    /** Runs the read step directly; returns the total with the outcome held and after it is closed. */
    private static long[] run(List<String> paths, List<Path> models, Path property) {
        Budget budget = Budget.unlimited();
        RunContext context = new RunContext(Report.Kind.CHECK, "test", ReadStepRoutes.inputs(models, property),
                budget);
        try {
            ReadStep.Outcome outcome = ReadStep.run(context, context::diagnostic, paths, property.toString(),
                    ReadStep.NETWORK_NAME, null, false, LEVEL_READER);
            long held = budget.accountedMemory();
            outcome.close();
            assertFalse(outcome.hasError());
            return new long[] {held, budget.accountedMemory()};
        } finally {
            context.release();
        }
    }

    @Test
    void aFailureAtEachGrowthAndHandOverOfManyFilesLeavesNothingAccounted() throws IOException {
        List<Path> models = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            models.add(file("M" + i + ".ctm", ""));
        }
        Path property = file("P.ctp", "");
        MemoryFaults recording = MemoryFaults.recording();
        assertEquals(List.of(), ReadStepRoutes.routeA(recording.budget(), LEVEL_READER, models, property, null, false)
                .selected());
        int failures = 0;
        for (MemoryFaults.Request request : recording.requests()) {
            String site = request.site();
            MemoryFaults faults = MemoryFaults.failingAt(request.number());
            // The route asserts that the total is back to its start after the failure.
            assertThrows(LimitExceeded.class, () -> ReadStepRoutes.routeA(faults.budget(), LEVEL_READER, models,
                    property, null, false), "request " + request.number() + " at " + site);
            assertEquals(site, faults.failed().orElseThrow().site());
            failures++;
        }
        assertEquals(recording.requests().size(), failures, "every recorded request is refused once");
        long growths = recording.requests().stream().filter(r -> r.site().startsWith("GrowingList.")).count();
        assertTrue(growths >= 2 * 7, "the two lists across files grow at least seven times each: " + growths);

        AtomicInteger handOvers = new AtomicInteger();
        ReadStep.handOverHook = what -> handOvers.incrementAndGet();
        ReadStepRoutes.routeA(Budget.unlimited(), LEVEL_READER, models, property, null, false);
        int total = handOvers.get();
        assertEquals(1000 + 4, total,
                "each model file, the property file, the selection sets, the cross-file result and the outcome");
        for (int n = 1; n <= total; n++) {
            int failing = n;
            AtomicInteger calls = new AtomicInteger();
            ReadStep.handOverHook = what -> {
                if (calls.incrementAndGet() == failing) {
                    throw new HandOverFailure();
                }
            };
            assertThrows(HandOverFailure.class, () -> ReadStepRoutes.routeA(Budget.unlimited(), LEVEL_READER,
                    models, property, null, false), "hand-over " + n);
        }

        // The first closing fails while 1000 results are held behind it, in a read that ends normally,
        // by a limit, and by an error. The route asserts each time that nothing stays accounted.
        ReadStep.handOverHook = null;
        AtomicInteger closings = failTheFirstClosing();
        assertThrows(ClosingFailure.class, () -> ReadStepRoutes.routeA(Budget.unlimited(), LEVEL_READER, models,
                property, null, false), "in place of the outcome");
        assertEquals(1003 + 1, closings.get(), "every result held, and the outcome that nobody else can close");

        closings = failTheFirstClosing();
        // The sets of the selection are made after all files are read.
        MemoryFaults refusing = MemoryFaults.failingAt(recording.requests().stream()
                .filter(request -> request.site().equals("ReadStep.chargeSelectionSets")).findFirst().orElseThrow()
                .number());
        assertThrows(ClosingFailure.class, () -> ReadStepRoutes.routeA(refusing.budget(), LEVEL_READER, models,
                property, null, false), "in place of the limit");
        assertTrue(refusing.failed().isPresent(), "the read ended by the limit");
        assertTrue(closings.get() > 1000, "every result held: " + closings);

        closings = failTheFirstClosing();
        ReadStep.handOverHook = what -> {
            if (what.equals("outcome")) {
                throw new HandOverFailure();
            }
        };
        assertThrows(HandOverFailure.class, () -> ReadStepRoutes.routeA(Budget.unlimited(), LEVEL_READER, models,
                property, null, false), "the earlier error stays");
        assertEquals(1003, closings.get(), "every result held");
    }

    /** Lets the first closing of a held result fail, after its bytes were given back; returns the count of closings. */
    private static AtomicInteger failTheFirstClosing() {
        AtomicInteger closings = new AtomicInteger();
        HeldResults.closingHook = closed -> {
            if (closings.incrementAndGet() == 1) {
                throw new ClosingFailure();
            }
        };
        return closings;
    }

    /** The totals of a direct run of the read step. */
    private record Totals(long held, long outcome, long closed, List<String> selected) { }

    /**
     * Runs the read step directly at the level of dtg checks and accepts or rejects the inputs.
     * Records the total when the step has returned, the outcome's own bytes, and the total once the
     * outcome is closed and the inputs are accepted or rejected; checks that the total is back to
     * its start once the context is released, also when the run fails.
     */
    private static Totals runChecks(Budget budget, List<Path> models, Path property, List<String> selection,
            boolean accepted) {
        long start = budget.accountedMemory();
        RunContext context = new RunContext(Report.Kind.CHECK, "test", ReadStepRoutes.inputs(models, property),
                budget);
        try {
            List<String> paths = models.stream().map(Path::toString).toList();
            // The context's own charges, counted apart: one record per input read and each diagnostic.
            long[] contextBytes = {0};
            ReadStep.Outcome outcome = ReadStep.run(context, diagnostic -> {
                context.diagnostic(diagnostic);
                contextBytes[0] += RunContext.diagnosticBytes(diagnostic);
            }, paths, property.toString(), ReadStep.NETWORK_NAME, selection, false, LEVEL_DTG_CHECKS);
            contextBytes[0] += (models.size() + 1) * (RunContext.OBJECT_BYTES + RunContext.text("0".repeat(64)));
            long held;
            long own;
            List<String> selected;
            // As a run does: the outcome stays open until the inputs are accepted or rejected.
            try {
                held = budget.accountedMemory();
                own = outcome.accountedBytes();
                selected = List.copyOf(outcome.selected());
                assertEquals(!accepted, outcome.hasError());
                assertEquals(start + contextBytes[0] + own, held,
                        "after the step: the context and the selected list only, every reader result closed");
                if (accepted) {
                    context.acceptChecks(outcome.selected());
                    for (String id : selected) {
                        contextBytes[0] += RunContext.ITEM_BYTES + RunContext.text(id);
                    }
                } else {
                    context.reject();
                }
                assertEquals(start + contextBytes[0] + own, budget.accountedMemory(),
                        "the context's own reservation beside the open outcome");
            } finally {
                outcome.close();
            }
            long closed = budget.accountedMemory();
            assertEquals(start + contextBytes[0], closed, "the context's own reservation alone");
            return new Totals(held, own, closed, selected);
        } finally {
            context.release();
            assertEquals(start, budget.accountedMemory(), "the run leaves nothing accounted");
        }
    }

    /** Writes three model files of 20 dtgs each and a property file of 20 checks, plus {@code extra}. */
    private List<Path> dtgChecks(String extra) throws IOException {
        List<Path> files = new ArrayList<>();
        for (int file = 0; file < 3; file++) {
            StringBuilder text = new StringBuilder();
            for (int k = 20 * file + 1; k <= 20 * file + 20; k++) {
                text.append("dtg D").append(k).append(" { events a, b; state q; init q; }\n");
            }
            files.add(file("M" + file + ".ctm", text.toString()));
        }
        StringBuilder checks = new StringBuilder();
        for (int k = 1; k <= 20; k++) {
            checks.append("check C").append(k).append(" on D").append(k).append(" { sd(a,b,0,1); }\n");
        }
        files.add(file("P.ctp", checks + extra));
        return files;
    }

    @Test
    void theDtgChecksAreAccountedAtEachPointOfAnAcceptedAndARejectedRun() throws IOException {
        List<String> selection = new ArrayList<>();
        long selectedBytes = 16;
        for (int k = 1; k <= 20; k += 2) {
            selection.add("C" + k);
            selectedBytes += 8 + Estimates.string(("C" + k).length());
        }
        for (boolean accepted : new boolean[] {true, false}) {
            List<Path> files = dtgChecks(accepted ? "" : "check X on D1 { sd(a,z,0,1); }\n");
            List<Path> models = files.subList(0, 3);
            Path property = files.get(3);
            Totals totals = runChecks(Budget.unlimited(), models, property, selection, accepted);
            assertEquals(selection, totals.selected());
            assertEquals(selectedBytes, totals.outcome(), "the outcome holds the selected list only");
            if (!accepted) {
                // The same inputs through a whole run: rejected, published, and nothing left.
                Budget budget = Budget.unlimited();
                ReadStepRoutes.Published published = ReadStepRoutes.routeR(budget, LEVEL_DTG_CHECKS, models,
                        property, selection, false, () -> { });
                assertTrue(published.rejected());
                assertEquals(OptionalInt.of(4), published.exit());
                assertEquals(List.of("P.ctp 21:22 error E-CTP-UNKNOWN-NAME check X: 'z' is not an event of dtg D1"),
                        published.diagnostics());
                assertEquals(totals.closed(), published.totalAfterRejection(),
                        "the context's own reservation after the rejection, as in the direct run");
                assertEquals(0, budget.accountedMemory());
            }

            // The peak of the unlimited run, measured at its requests: a limit one byte below it
            // fails cleanly, the peak itself suffices.
            MemoryFaults measuring = MemoryFaults.summing();
            runChecks(measuring.budget(), models, property, selection, accepted);
            long peak = measuring.peak();
            assertTrue(peak >= totals.held(), "the peak is at least the total after the step");
            LimitExceeded below = assertThrows(LimitExceeded.class,
                    () -> runChecks(limited(peak - 1), models, property, selection, accepted));
            assertEquals(LimitExceeded.Kind.MEMORY, below.kind());
            assertEquals(totals.closed(), runChecks(limited(peak), models, property, selection, accepted).closed());

            // A failure at each reservation, at the site that the recording run names for it.
            MemoryFaults recording = MemoryFaults.recording();
            runChecks(recording.budget(), models, property, selection, accepted);
            for (MemoryFaults.Request request : recording.requests()) {
                MemoryFaults faults = MemoryFaults.failingAt(request.number());
                assertThrows(LimitExceeded.class, () -> runChecks(faults.budget(), models, property, selection,
                        accepted), "request " + request.number() + " at " + request.site());
                assertEquals(request.site(), faults.failed().orElseThrow().site());
            }

            // An error at each hand-over.
            AtomicInteger handOvers = new AtomicInteger();
            ReadStep.handOverHook = what -> handOvers.incrementAndGet();
            runChecks(Budget.unlimited(), models, property, selection, accepted);
            int total = handOvers.get();
            assertTrue(total >= 4 + 2, "each file, the selection sets and the outcome: " + total);
            for (int n = 1; n <= total; n++) {
                int failing = n;
                AtomicInteger calls = new AtomicInteger();
                ReadStep.handOverHook = what -> {
                    if (calls.incrementAndGet() == failing) {
                        throw new HandOverFailure();
                    }
                };
                assertThrows(HandOverFailure.class, () -> runChecks(Budget.unlimited(), models, property, selection,
                        accepted), "hand-over " + n);
            }
            ReadStep.handOverHook = null;
        }
    }

    @Test
    void eachSetAndMapChargesItsAllowanceAndEachGrowthTheWholeNewArray() throws IOException {
        List<String> events = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            events.add("a" + i);
        }
        Path model = file("M.ctm", "dtg M { events " + String.join(", ", events) + "; state q; init q; }\n");
        String conjunction = "se(a0) && ".repeat(1000);
        Path property = file("P.ctp", "check C on M backend lbl budget (a0,a1) 1 { strongsync(a0,a1;1) && "
                + conjunction + "se(a1); }\ncheck D on M { se(a0); }\n");
        MemoryFaults recording = MemoryFaults.recording();
        Budget budget = recording.budget();
        RunContext context = new RunContext(Report.Kind.CHECK, "test",
                ReadStepRoutes.inputs(List.of(model), property), budget);
        try {
            ReadStep.run(context, context::diagnostic, List.of(model.toString()), property.toString(),
                    ReadStep.NETWORK_NAME, null, false, LEVEL_READER).close();
        } finally {
            context.release();
        }
        assertEquals(0, budget.accountedMemory());

        // The allowance of 416 bytes for the tables of a set or map comes first at its site.
        assertEquals(416, recording.sumAt("CheckRules.chargeCheckNames", 1));
        assertEquals(2 * 416, recording.sumAt("CheckRules.chargeOptionSets", 1));
        assertEquals(416, recording.sumAt("CrossFileRules.chargeIndexMap", 1));
        assertEquals(416, recording.sumAt("CrossFileRules.chargeNameMap", 1));
        assertEquals(416, recording.sumAt("CrossFileRules.chargePairSet", 1));
        // The events of strongsync: the allowance, then 72 per entry.
        assertEquals(416 + 72, recording.sumAt("CheckRules.chargeEventSet", 2));
        // Three sets of the selection without given names: per check an entry in each, and their allowances.
        assertEquals(3 * 72 * 2 + 3 * 416, recording.sumAt("ReadStep.chargeSelectionSets", 1));

        // A growth charges the whole new array, since the old one is still held while it is copied:
        // the last growth is for at least the final number of entries.
        assertTrue(largestAt(recording, "CtmParser$DtgReading.grow") >= 2 * 8 * 1000,
                "the vocabulary of 1000 events, two slots each");
        // 18 bytes per node of a formula, which has more than 2000 nodes here.
        assertTrue(largestAt(recording, "BooleanFormula$Builder.ensureRoom") >= 18 * 2000,
                "the formula of more than 2000 nodes");
    }

    /** The largest amount requested at a site. */
    private static long largestAt(MemoryFaults recording, String site) {
        return recording.requests().stream().filter(request -> request.site().equals(site))
                .mapToLong(MemoryFaults.Request::bytes).max()
                .orElseThrow(() -> new AssertionError("no request at " + site));
    }

    @Test
    void aListGrowthChargesTheWholeNewArray() throws IOException {
        List<Path> models = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            models.add(file("M" + i + ".ctm", ""));
        }
        MemoryFaults recording = MemoryFaults.recording();
        ReadStepRoutes.routeA(recording.budget(), LEVEL_READER, models, file("P.ctp", ""), null, false);
        // A list of 1000 entries has 1024 slots of 8 bytes after its last growth.
        assertEquals(8 * 1024, largestAt(recording, "GrowingList.grow"));
    }

    private static Budget limited(long memory) {
        return new Budget(Budget.NO_LIMIT, memory, Budget.NO_LIMIT, System::nanoTime);
    }

    /**
     * Reads a model file under every memory limit from 0 up: each read fails cleanly until the
     * peak, measured first on an unlimited read, and the peak suffices.
     */
    private static void sweepLimits(Path model) throws IOException {
        MemoryFaults measuring = MemoryFaults.summing();
        assertTrue(read(model, measuring.budget()));
        long peak = measuring.peak();
        for (long limit = 0; ; limit++) {
            Budget budget = limited(limit);
            try {
                assertTrue(read(model, budget));
                assertEquals(0, budget.accountedMemory());
                assertEquals(peak, limit, "the least limit that suffices is the measured peak");
                return;
            } catch (LimitExceeded e) {
                assertEquals(LimitExceeded.Kind.MEMORY, e.kind());
                assertEquals(0, budget.accountedMemory(), "a read that fails at limit " + limit + " keeps nothing");
            }
        }
    }
}
