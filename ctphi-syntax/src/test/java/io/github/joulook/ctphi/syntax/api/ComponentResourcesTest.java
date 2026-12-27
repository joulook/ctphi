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

import static io.github.joulook.ctphi.syntax.api.ComponentTexts.raw;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.ConstructionFaults;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Tests what the reading of component files accounts while it runs, how often it polls, and that
 * large and deeply nested files are read without recursion.
 */
class ComponentResourcesTest {

    private static final int MANY = 100_000;
    private static final int MILLION = 1_000_000;

    @AfterEach
    void removeTheHook() {
        ModelReader.constructionHook = null;
    }

    private static String repeat(int count, IntFunction<String> part) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) {
            text.append(part.apply(i));
        }
        return text.toString();
    }

    private static ComponentFile read(String text, Budget budget) {
        return ComponentTexts.read("A.tg", raw(text), budget, new ArrayList<>());
    }

    /** Returns the largest total accounted while a file is read; checks that nothing stays. */
    private static long peak(String text) {
        MemoryFaults plan = MemoryFaults.summing();
        read(text, plan.budget()).close();
        assertEquals(0, plan.budget().accountedMemory());
        return plan.peak();
    }

    private static Budget counting(long[] polls) {
        return new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
            polls[0]++;
            return 0;
        });
    }

    /** Returns the number of polls while a file is read. */
    private static long polls(String text) {
        long[] polls = {0};
        read(text, counting(polls)).close();
        return polls[0];
    }

    /** Returns how many more polls a text causes than a comment of its length. */
    private static long pollsBesidesBytes(String text) {
        return polls(text) - polls("/*" + "c".repeat(text.length() - 10) + "*/loc: 0");
    }

    // ------------------------------------------------------------------ memory

    @Test
    void namesWithEqualHashesAreChargedAsEntriesOfOneBin() {
        List<String> names = List.of("");
        for (int i = 0; i < 6; i++) {
            List<String> longer = new ArrayList<>();
            for (String name : names) {
                longer.add(name + "Aa");
                longer.add(name + "BB");
            }
            names = longer;
        }
        assertEquals(1, names.stream().mapToInt(String::hashCode).distinct().count());
        MemoryFaults recording = MemoryFaults.recording();
        try (ComponentFile file = read("#clocks " + String.join(" ", names) + " loc: 0", recording.budget())) {
            assertEquals(64, file.automaton().orElseThrow().clockCount());
        }
        // The entries of 64 clocks and one location; the allowance of each of the five tables.
        assertEquals(65 * 96, recording.sumAt("NameTable.chargeEntry", 65));
        assertEquals(65, recording.countAt("NameTable.chargeEntry"));
        assertEquals(5 * 416, recording.sumAt("NameTable.<init>", 5));
        // The marks of the clocks: each larger array is requested while the smaller one is held.
        List<MemoryFaults.Request> growths = recording.requests().stream()
                .filter(request -> request.site().equals("IntList.grow")).toList().subList(0, 4);
        assertEquals(List.of(48L, 80L, 144L, 272L), growths.stream().map(MemoryFaults.Request::bytes).toList());
        for (MemoryFaults.Request growth : growths) {
            MemoryFaults.Request entry = recording.requests().get((int) growth.number() - 2);
            assertEquals("NameTable.chargeEntry", entry.site());
            assertEquals(recording.accountedBefore(entry) + entry.bytes(), recording.accountedBefore(growth));
        }
    }

    @Test
    void constantsOfAGuardAndTargetsHeldForLaterAreCharged() {
        Budget budget = Budget.unlimited();
        try (ComponentFile file = read("loc: 0 trans: TRUE and TRUE => ; ; goto 0", budget)) {
            // The fixed part with the name, the location's name, the location, the edge, the formula of three
            // nodes, and its two constants.
            assertEquals(544 + 56 + 16 + 56 + 200 + 2 * 80, file.automaton().orElseThrow().accountedBytes());
        }
        MemoryFaults recording = MemoryFaults.recording();
        read("loc: 0 trans: TRUE => ; ; goto 1 TRUE => ; ; goto 0 TRUE => ; ; goto 1 loc: 1", recording.budget())
                .close();
        assertEquals(2 * (48 + 32 + Dtg.nameBytes(1)), recording.sumAt("TgParser.edge", 2));
        // Seventeen operands wait for their parentheses to be closed: the stack grows from 16 to 32.
        MemoryFaults stacks = MemoryFaults.recording();
        read("loc: 0 trans: " + "TRUE and (".repeat(16) + "TRUE" + ")".repeat(16) + " => ; ; goto 0", stacks.budget())
                .close();
        assertEquals(4 * 16 + 4 * 32, stacks.sumAt("FormulaStacks.pushOperand", 2));
    }

    @Test
    void anEdgeHasAListOfWaitingWarningsOnlyIfOneWaits() {
        MemoryFaults plain = MemoryFaults.recording();
        read("loc: 0", plain.budget()).close();
        MemoryFaults edges = MemoryFaults.recording();
        read("#sync a loc: 0 trans:" + " TRUE => a a b b ; ; goto 0".repeat(1000), edges.budget()).close();
        assertEquals(plain.countAt("DiagnosticList.<init>"), edges.countAt("DiagnosticList.<init>"));
        MemoryFaults waiting = MemoryFaults.recording();
        List<Diagnostic> found = new ArrayList<>();
        ComponentTexts.read("A.tg", raw("#sync a b loc: 0 trans: TRUE => a b a ; ; goto 0 TRUE => a b ; ; goto 0"),
                waiting.budget(), found).close();
        assertEquals(plain.countAt("DiagnosticList.<init>") + 1, waiting.countAt("DiagnosticList.<init>"));
        assertEquals(List.of("E-TG-SYNC-MULTI 1:35", "W-TG-LIST-DUP 1:37", "E-TG-SYNC-MULTI 1:60"),
                found.stream().map(ComponentTexts::brief).toList());
    }

    @Test
    void targetsAndClocksThatAreHeldForLaterAreAccounted() {
        String edges = repeat(MANY, i -> " TRUE => ; ; goto " + (i + 1));
        long pending = MANY * (48L + 32 + 8 + Dtg.nameBytes(1));
        assertTrue(peak("loc: 0 trans:" + edges + repeat(MANY, i -> " loc: " + (i + 1))) >= pending);
        assertTrue(peak("loc: 0 trans:" + edges) >= pending, "no target is defined");
        String atoms = repeat(MANY, i -> (i == 0 ? "" : " or ") + "u" + i + " < 1");
        long unknown = MANY * (96L + Dtg.nameBytes(2));
        assertTrue(peak("loc: 0 trans: " + atoms + " => ; ; goto 0") >= unknown, "clocks that are not declared");
    }

    @Test
    void longNamesAreCutInMessagesAndGivenBackAfterEveryRefusal() {
        String name = "n".repeat(MILLION);
        String text = "#clocks " + name + " " + name + " #sync s" + name + " loc: 0 prop: p" + name + " p" + name
                + " trans: q" + name + " < 1 => l" + name + " l" + name + " ; ; goto 0";
        List<Diagnostic> found = ComponentTexts.sink("A.tg", raw(text));
        assertEquals(5, found.size());
        for (Diagnostic diagnostic : found) {
            assertTrue(diagnostic.message().length() < 200, diagnostic.message());
        }
        MemoryFaults recording = MemoryFaults.recording();
        read(text, recording.budget()).close();
        for (int k = 1; k <= recording.requests().size(); k++) {
            MemoryFaults faults = MemoryFaults.failingAt(k);
            assertThrows(LimitExceeded.class, () -> read(text, faults.budget()));
            assertEquals(0, faults.budget().accountedMemory(), "after request " + k);
        }
    }

    @Test
    void anErrorBeforeTheResultIsMadeLeavesNothing() {
        Budget budget = Budget.unlimited();
        ModelReader.constructionHook = () -> {
            throw new AssertionError("injected");
        };
        assertThrows(AssertionError.class, () -> read(TgReaderTest.LOOP, budget));
        assertEquals(0, budget.accountedMemory());
        ModelReader.constructionHook = null;
        read(TgReaderTest.LOOP, budget).close();
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void anErrorBeforeAConstructionInTheCoreLeavesTheFilesAsTheyWere() {
        Budget budget = Budget.unlimited();
        assertThrows(AssertionError.class,
                () -> ConstructionFaults.before("automaton", () -> read(TgReaderTest.LOOP, budget)));
        assertEquals(0, budget.accountedMemory());
        for (String what : List.of("network", "network declaration")) {
            try (ComponentFile a = read(TgReaderTest.LOOP, budget);
                    ComponentFile b = ComponentTexts.read("B.tg",
                            raw("#sync go loc: 0 trans: TRUE => go ; ; goto 0"), budget, new ArrayList<>())) {
                assertEquals(3488, budget.accountedMemory());
                assertThrows(AssertionError.class, () -> ConstructionFaults.before(what,
                        () -> NetworkStep.run(List.of(a, b), "system", budget, found -> { })));
                assertEquals(3488, budget.accountedMemory(), what);
                assertEquals("c", a.automaton().orElseThrow().clock(0));
                assertEquals(1, b.automaton().orElseThrow().edgeCount());
                ModelDeclaration declaration = NetworkStep.run(List.of(a, b), "system", budget, found -> { });
                assertEquals(4272, budget.accountedMemory(), what);
                declaration.close();
            }
            assertEquals(0, budget.accountedMemory(), what);
        }
    }

    @Test
    void aBrokenStreamLeavesNothing() {
        Budget budget = Budget.unlimited();
        byte[] bytes = raw(TgReaderTest.LOOP);
        for (int end = 0; end < bytes.length; end += 7) {
            int last = end;
            InputStream broken = new InputStream() {
                private int next;

                @Override
                public int read() throws IOException {
                    if (next == last) {
                        throw new IOException("broken");
                    }
                    return bytes[next++];
                }
            };
            assertThrows(IOException.class, () -> TgReader.readTg(broken, "A.tg", budget, found -> { }));
            assertEquals(0, budget.accountedMemory());
        }
    }

    // ------------------------------------------------------------------ work and polls

    @Test
    void anInterruptedOrExpiredBudgetStopsAtOnce() {
        Budget interrupted = Budget.unlimited();
        interrupted.interrupt();
        assertThrows(Interrupted.class, () -> read("loc: 0", interrupted));
        Budget expired = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> 1);
        assertThrows(LimitExceeded.class, () -> read("loc: 0", expired));
        Budget budget = Budget.unlimited();
        try (ComponentFile file = read("loc: 0", budget)) {
            long before = budget.accountedMemory();
            budget.interrupt();
            assertThrows(Interrupted.class, () -> NetworkStep.run(List.of(file), "n", budget, found -> { }));
            assertEquals(before, budget.accountedMemory());
            assertTrue(file.automaton().isPresent());
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void everyFillingOfTheBufferPolls() {
        assertTrue(polls("/*" + "c".repeat(10_000_000) + "*/ loc: 0") >= 152);
        String digits = "#locs " + "9".repeat(10_000_000);
        assertEquals("E-TG-NUMBER", ComponentTexts.sink("A.tg", raw(digits)).get(0).code());
        assertTrue(polls(digits) >= 152);
    }

    @Test
    void everyElementOfAListIsCounted() {
        // The units per element are those that ComponentWorkTest checks one by one.
        long units = MILLION / 1024;
        // A file with an error is compared with one that has an error too.
        String skipped = "#foo" + " w".repeat(MILLION) + " loc: 0";
        assertTrue(polls(skipped) - polls("#foo /*" + "c".repeat(skipped.length() - 16) + "*/loc: 0") >= units,
                "skipped tokens");
        assertTrue(pollsBesidesBytes("loc: 0 prop:" + " P".repeat(MILLION)) >= 3 * units, "propositions");
        assertTrue(pollsBesidesBytes("loc: 0 trans: TRUE =>" + " a".repeat(MILLION) + " ; ; goto 0") >= 3 * units,
                "labels");
        assertTrue(pollsBesidesBytes("#clocks x loc: 0 trans: TRUE => ; RESET{" + " x".repeat(MILLION)
                + " } ; goto 0") >= 3 * units, "resets");
        assertTrue(pollsBesidesBytes("loc: 0 invar: " + "(".repeat(MILLION) + "TRUE" + ")".repeat(MILLION))
                >= 2 * units, "parentheses of an invariant");
        assertTrue(pollsBesidesBytes("#clocks" + repeat(MILLION, i -> " x" + i) + " loc: 0") >= 5 * units, "clocks");
        assertTrue(pollsBesidesBytes("#sync" + repeat(MILLION, i -> " x" + i) + " loc: 0") >= 8 * units,
                "labels, read and searched for unused ones");
    }

    @Test
    void theTargetsHeldForLaterAreCountedWhenTheyAreResolved() {
        String edges = " TRUE => ; ; goto 1".repeat(MILLION);
        long backward = polls("loc: 1 loc: 0 trans:" + edges);
        long forward = polls("loc: 0 trans:" + edges + " loc: 1");
        assertTrue(forward - backward >= 3L * MILLION / 1024, forward + " and " + backward);
    }

    @Test
    void everyPassOfTheNetworkStepIsCounted() {
        long[] polls = {0};
        Budget budget = counting(polls);
        String labels = repeat(MILLION, i -> " x" + i);
        try (ComponentFile a = ComponentTexts.read("A.tg", raw("#sync" + labels + " loc: 0"), budget,
                new ArrayList<>());
                ComponentFile b = ComponentTexts.read("B.tg", raw("#sync" + labels + " loc: 0"), budget,
                        new ArrayList<>())) {
            long before = polls[0];
            ModelDeclaration declaration = NetworkStep.run(List.of(a, b), "n", budget, found -> { });
            // The labels of both files are numbered, the distinct ones are judged, and the tables are made.
            assertTrue(polls[0] - before >= 14L * MILLION / 1024, "polls: " + (polls[0] - before));
            declaration.close();
        }
        assertEquals(0, budget.accountedMemory());
    }

    /** Returns the accounted total at every poll while a text is read, and at the end of the read. */
    private static List<Long> totalsAtPolls(String text) {
        List<Long> totals = new ArrayList<>();
        Budget[] budget = {null};
        budget[0] = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
            totals.add(budget[0] == null ? 0 : budget[0].accountedMemory());
            return 0;
        });
        ComponentFile file = read(text, budget[0]);
        totals.add(budget[0].accountedMemory());
        file.close();
        assertEquals(0, budget[0].accountedMemory());
        return totals;
    }

    @Test
    void fewLongNumbersAreConvertedBetweenTwoPolls() {
        int numbers = 600;
        // Two files of equal length and structure: only the values of the first need storage, 472 bytes
        // each. The long clock lets the storage of the current token grow alike in both.
        String start = "#clocks x " + "y".repeat(1000) + " loc: 0 trans: TRUE";
        List<Long> large = totalsAtPolls(start + (" or x < " + "9".repeat(1000)).repeat(numbers) + " => ; ; goto 0");
        List<Long> small = totalsAtPolls(start + (" or x < 9/*" + "c".repeat(995) + "*/").repeat(numbers)
                + " => ; ; goto 0");
        assertEquals(small.size(), large.size());
        long before = 0;
        long most = 0;
        for (int i = 0; i < large.size(); i++) {
            long converted = (large.get(i) - small.get(i)) / 472;
            assertEquals(472 * converted, large.get(i) - small.get(i), "at poll " + i);
            most = Math.max(most, converted - before);
            before = converted;
        }
        assertEquals(numbers, before);
        assertTrue(most >= 60, "a full buffer holds more than 60 numbers: " + most);
        // One full buffer, less than a poll's count of bytes from short reads, and one number carried over.
        assertTrue(1000 * most <= 65_536 + 1023 + 1000, "digits converted between two polls: " + 1000 * most);
    }

    @Test
    void aNumberOfMillionsOfDigitsIsNotKept() {
        String digits = "#clocks x loc: 0 trans: x < " + "9".repeat(10_000_000) + " => ; ; goto 0";
        List<Diagnostic> found = ComponentTexts.sink("A.tg", raw(digits));
        assertEquals(List.of("E-TG-NUMBER 1:29"), found.stream().map(ComponentTexts::brief).toList());
        assertTrue(polls(digits) >= 152);
        assertTrue(peak(digits) < 20_000, "only the first 1000 digits are held");
    }

    // ------------------------------------------------------------------ size

    @Test
    void largeAndDeeplyNestedFilesAreRead() {
        Budget budget = Budget.unlimited();
        String chain = repeat(MANY, i -> "loc: " + i + " trans: TRUE => a ; ; goto " + (i + 1) % MANY + "\n");
        try (ComponentFile file = read("#locs " + MANY + " #trans " + MANY + " " + chain, budget)) {
            Automaton automaton = file.automaton().orElseThrow();
            assertEquals(MANY, automaton.locationCount());
            assertEquals(MANY, automaton.edgeCount());
            assertEquals(0, automaton.target(MANY - 1));
        }
        try (ComponentFile file = read("#clocks x loc: 0 invar: " + "(".repeat(MANY) + "x < 1" + ")".repeat(MANY)
                + " trans: " + "(".repeat(MANY) + "x < 1" + ")".repeat(MANY) + " => ; ; goto 0 x < 1"
                + " and x < 1".repeat(MANY) + " => ; ; goto 0", budget)) {
            Automaton automaton = file.automaton().orElseThrow();
            assertEquals(1, automaton.boundCount(0));
            assertEquals(1, automaton.guard(0).orElseThrow().size());
            assertEquals(2 * MANY + 1, automaton.guard(1).orElseThrow().size());
        }
        try (ComponentFile file = read("#clocks " + MANY + repeat(MANY, i -> " x" + i) + " loc: 0", budget)) {
            assertFalse(file.hasError());
            assertEquals(MANY, file.automaton().orElseThrow().clockCount());
        }
        assertEquals(0, budget.accountedMemory());
    }
}
