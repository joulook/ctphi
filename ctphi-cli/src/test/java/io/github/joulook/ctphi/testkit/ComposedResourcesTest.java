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

package io.github.joulook.ctphi.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import io.github.joulook.ctphi.frontend.api.ComposedGraph;
import io.github.joulook.ctphi.frontend.internal.CompositionFaults;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;
import org.junit.jupiter.api.Test;

/** Tests the limits, the accounts, the failures and the work of a composition. */
class ComposedResourcesTest {

    /** One clock that counts to 100,001 in one location. */
    private static final String LONG_CHAIN = "network N { events ; clocks x; automaton A { location l;"
            + " location dead inv x <= 100000; init l; } }";

    private static Composed.Input metro() {
        return Composed.read(Composed.METRO_FILES, Budget.unlimited());
    }

    private static Composed.Input network(String text) {
        return Composed.read(text, Budget.unlimited());
    }

    private static Budget limits(long states, long memory) {
        return new Budget(states, memory, Budget.NO_LIMIT, () -> 0);
    }

    /** Checks that a composition fails with a limit of the given kind and holds nothing afterwards. */
    private static void stops(LimitExceeded.Kind kind, Composed.Input input, Budget budget) {
        LimitExceeded stop = assertThrows(LimitExceeded.class, () -> input.compose(budget));
        assertEquals(kind, stop.kind());
        assertEquals(0, budget.accountedMemory());
        assertFalse(input.network().isClosed());
    }

    // ------------------------------------------------------------------ limits

    private static void needsStates(int states, Composed.Input input) {
        try (input) {
            Budget enough = limits(states, Budget.NO_LIMIT);
            input.compose(enough).close();
            assertEquals(states, enough.claimedStates());
            Budget short1 = limits(states - 1, Budget.NO_LIMIT);
            stops(LimitExceeded.Kind.STATES, input, short1);
            assertEquals(states - 1, short1.claimedStates());
        }
    }

    @Test
    void theStateLimitIsExact() {
        needsStates(5, network(Composed.HANDSHAKE));
    }

    @Test
    void theStateLimitIsExactForComponentFiles() {
        needsStates(31, metro());
    }

    @Test
    void statesOfDeclaredGraphsCountToo() {
        String text = "dtg D { events z; state q0; state q1; state q2; init q0; }\n" + Composed.HANDSHAKE;
        Budget enough = limits(8, Budget.NO_LIMIT);
        try (Composed.Input input = Composed.read(text, enough)) {
            assertEquals(3, enough.claimedStates());
            input.compose(enough).close();
            assertEquals(8, enough.claimedStates());
        }
        Budget seven = limits(7, Budget.NO_LIMIT);
        try (Composed.Input input = Composed.read(text, seven)) {
            long before = seven.accountedMemory();
            LimitExceeded stop = assertThrows(LimitExceeded.class, () -> input.compose(seven));
            assertEquals(LimitExceeded.Kind.STATES, stop.kind());
            assertEquals(before, seven.accountedMemory());
        }
        LimitExceeded stop = assertThrows(LimitExceeded.class, () -> Composed.read(text, limits(2, Budget.NO_LIMIT)));
        assertEquals(LimitExceeded.Kind.STATES, stop.kind());
    }

    @Test
    void theStateLimitStopsAnExponentialSearchEarly() {
        StringBuilder text = new StringBuilder("network N { events ; clocks ;");
        for (int i = 0; i < 20; i++) {
            text.append(" automaton A").append(i).append(" { location l").append(i).append("; location m").append(i)
                    .append("; init l").append(i).append("; edge l").append(i).append(" -> m").append(i).append("; }");
        }
        try (Composed.Input input = network(text + " }")) {
            stops(LimitExceeded.Kind.STATES, input, limits(1000, 1_000_000));
        }
    }

    @Test
    void everyMemoryLimitBelowThePeakStopsTheComposition() {
        try (Composed.Input input = metro()) {
            MemoryFaults recording = MemoryFaults.recording();
            input.compose(recording.budget()).close();
            long peak = recording.peak();
            for (long limit = 0; limit < peak; limit++) {
                stops(LimitExceeded.Kind.MEMORY, input, limits(Budget.NO_LIMIT, limit));
            }
            Budget budget = limits(Budget.NO_LIMIT, peak);
            input.compose(budget).close();
            assertEquals(0, budget.accountedMemory());
        }
    }

    @Test
    void anExpiredOrInterruptedBudgetStopsOnEntry() {
        try (Composed.Input input = network(Composed.HANDSHAKE)) {
            Budget expired = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> 1);
            stops(LimitExceeded.Kind.TIME, input, expired);
            Budget interrupted = Budget.unlimited();
            interrupted.interrupt();
            assertThrows(Interrupted.class, () -> input.compose(interrupted));
            assertEquals(0, interrupted.accountedMemory());
            assertEquals(0, expired.claimedStates() + interrupted.claimedStates());
        }
    }

    // ------------------------------------------------------------------ accounts

    private static void accounts(long graph, long rest, Composed.Input input) {
        try (input) {
            long network = input.network().accountedBytes();
            Budget budget = Budget.unlimited();
            ComposedGraph composed = input.compose(budget);
            assertEquals(graph, composed.graph().accountedBytes());
            assertEquals(graph + rest, composed.accountedBytes());
            assertEquals(graph + rest, budget.accountedMemory());
            assertEquals(network, input.network().accountedBytes());
            composed.close();
            assertEquals(0, composed.accountedBytes());
            assertEquals(0, budget.accountedMemory());
        }
    }

    @Test
    void aHandshakeAccounts1136Bytes() {
        accounts(624, 512, network(Composed.HANDSHAKE));
    }

    @Test
    void anEdgeWithTwoOriginsAccounts852Bytes() {
        accounts(388, 464, network(Composed.TWO_ORIGINS));
    }

    @Test
    void theExampleOfTwoComponentsAccounts4396Bytes() {
        accounts(2900, 1496, metro());
    }

    @Test
    void aGraphOfSeveralBlocks() {
        accounts(2_837_720, 1_600_952, network(LONG_CHAIN));
    }

    @Test
    void anInvalidStartAccounts556Bytes() {
        accounts(292, 264, network(Composed.INVALID_START));
    }

    @Test
    void noRequestOfTheBlocksIsLargerThanOneBlock() {
        try (Composed.Input input = network(LONG_CHAIN)) {
            MemoryFaults recording = MemoryFaults.recording();
            input.compose(recording.budget()).close();
            List<MemoryFaults.Request> blocks = recording.requests().stream()
                    .filter(request -> request.site().startsWith("IntBlocks.")).toList();
            assertTrue(blocks.size() > 50, "requests: " + blocks.size());
            assertEquals(65_552, blocks.stream().mapToLong(MemoryFaults.Request::bytes).max().orElseThrow());
        }
    }

    /** Returns what a composition reserves for its own arrays and objects beside the blocks, in this order. */
    private static List<String> requests(Composed.Input input) {
        try (input) {
            MemoryFaults recording = MemoryFaults.recording();
            input.compose(recording.budget()).close();
            return recording.requests().stream().filter(request -> request.bytes() > 0
                    && request.site().matches("(Composition|CompiledNetwork|EventSets)\\..*"))
                    .map(request -> request.site() + " " + request.bytes()).toList();
        }
    }

    @Test
    void everyArrayBesideTheBlocksIsReserved() {
        // The fixed part; the first locations, the first edges and the caps; room for 16 events; two states of 4
        // numbers; one node of a guard; and labels of 2, 2, 4, 2 and 2 elements, in a new array when the size changes.
        assertEquals(List.of("Composition.run 248", "CompiledNetwork.<init> 32", "CompiledNetwork.<init> 16",
                "CompiledNetwork.<init> 8", "EventSets.makeRoom 80", "Composition.run 64", "Composition.search 24",
                "Composition.makeLabel 24", "Composition.makeLabel 32", "Composition.makeLabel 24"),
                requests(network(Composed.HANDSHAKE)));
        // The names of 8 numbered locations, each of 6 characters, while they are made.
        assertEquals(List.of("CompiledNetwork.declareLocation 56"),
                requests(metro()).stream().filter(request -> request.contains("declare")).distinct().toList());
        assertEquals(8, requests(metro()).stream().filter(request -> request.contains("declare")).count());
    }

    /** Returns the largest total seen at a poll of the search, and the total just before the graph is built. */
    private static long[] accountedInSearch(Composed.Input input) {
        long[] seen = {0, 0};
        Budget[] budget = {null};
        budget[0] = polled(poll -> seen[0] = Math.max(seen[0], seen[1] > 0 ? 0 : budget[0].accountedMemory()));
        try (input) {
            CompositionFaults.watching("graph", () -> seen[1] = budget[0].accountedMemory(),
                    () -> input.compose(budget[0]).close());
        }
        return seen;
    }

    @Test
    void theTemporariesOfTheSearchAreGivenBackBeforeTheGraphIsBuilt() {
        long[] seen = accountedInSearch(network(LONG_CHAIN));
        // The marks of 100,002 states take 7 blocks, and the index of their table, with 2 numbers for each, 13.
        assertTrue(seen[0] - seen[1] >= 20 * 65_552, seen[0] + " and " + seen[1]);
    }

    @Test
    void aLabelOfAnotherSizeReplacesTheOneBefore() {
        long[] totals = new long[2];
        for (int step = 1; step <= 2; step++) {
            // A cycle of 1,500 locations without a tick. Every edge has an event, or every second one.
            StringBuilder text = new StringBuilder("network N { events a; clocks x; automaton A {");
            for (int i = 0; i < 1500; i++) {
                text.append(" location l").append(i).append(" inv x <= 0;");
            }
            text.append(" init l0;");
            for (int i = 0; i < 1500; i++) {
                text.append(" edge l").append(i).append(" -> l").append((i + 1) % 1500)
                        .append(i % step == 0 ? " emit {a};" : ";");
            }
            totals[step - 1] = accountedInSearch(network(text + " } }"))[0];
        }
        assertTrue(totals[1] <= totals[0], totals[1] + " with labels of two sizes, " + totals[0] + " with one");
    }

    // ------------------------------------------------------------------ failures

    private static List<Composed.Input> examples() {
        return List.of(network(Composed.TWO_ORIGINS), network(Composed.THREE_ON_ONE_CHANNEL), metro(),
                network(Composed.INVALID_START));
    }

    @Test
    void aRefusalOfAnyReservationLeavesNothing() {
        for (Composed.Input input : examples()) {
            try (input) {
                MemoryFaults recording = MemoryFaults.recording();
                input.compose(recording.budget()).close();
                int requests = recording.requests().size();
                for (int k = 1; k <= requests; k++) {
                    MemoryFaults faults = MemoryFaults.failingAt(k);
                    stops(LimitExceeded.Kind.MEMORY, input, faults.budget());
                    assertEquals(k, faults.failed().orElseThrow().number());
                }
            }
        }
    }

    @Test
    void anErrorBeforeAnyConstructionLeavesNothing() {
        for (Composed.Input input : examples()) {
            try (input) {
                for (String what : List.of("directory", "block", "graph builder", "graph", "composed graph")) {
                    int failed = 0;
                    for (boolean failing = true; failing;) {
                        Budget budget = Budget.unlimited();
                        int number = failed + 1;
                        try {
                            CompositionFaults.before(what, number, () -> input.compose(budget).close());
                            failing = false;
                        } catch (AssertionError e) {
                            assertEquals("injected before " + what + " " + number, e.getMessage());
                            failed++;
                        }
                        assertEquals(0, budget.accountedMemory(), what + " " + number);
                    }
                    assertTrue(what.endsWith("k") || what.endsWith("y") ? failed > 5 : failed == 1, what + ": " + failed);
                }
            }
        }
    }

    @Test
    void theResultOutlivesTheNetwork() {
        Budget budget = Budget.unlimited();
        Composed.Input input = Composed.read(Composed.METRO_FILES, budget);
        ComposedGraph composed = input.compose(budget);
        List<String> before = new ArrayList<>();
        ComposedDump.dump(input.network(), composed, before);
        input.close();
        assertEquals(4396, budget.accountedMemory());
        assertFalse(composed.isClosed());
        assertFalse(composed.graph().isClosed());
        List<String> after = new ArrayList<>();
        ComposedDump.dump(input.network(), composed, after);
        assertEquals(before, after);
        composed.close();
        composed.close();
        assertTrue(composed.isClosed());
        assertTrue(composed.graph().isClosed());
        assertEquals(0, budget.accountedMemory());
    }

    // ------------------------------------------------------------------ work

    /** Returns a budget that calls {@code atPoll} with the number of each poll, from 1. */
    private static Budget polled(LongConsumer atPoll) {
        long[] polls = {0};
        return new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
            atPoll.accept(++polls[0]);
            return 0;
        });
    }

    private static final int SIDE = 1000;

    @Test
    void aMillionPairsOfOneStepArePolledAndKept() {
        String text = "network N { events ; clocks ; channels c; automaton A { location l; location m; init l;"
                + " edge l -> m sync c!;".repeat(SIDE) + " } automaton B { location u; location v; init u;"
                + " edge u -> v sync c?;".repeat(SIDE) + " } }";
        try (Composed.Input input = network(text)) {
            // The target of the pairs is the second and last state, so these polls come after the first pair.
            long[] seen = {0};
            Budget[] budget = {null};
            budget[0] = polled(poll -> seen[0] += budget[0].claimedStates() == 2 ? 1 : 0);
            try (ComposedGraph composed = input.compose(budget[0])) {
                assertTrue(seen[0] >= SIDE * SIDE / 1024, "polls: " + seen[0]);
                assertEquals(2, composed.graph().stateCount());
                assertEquals(3, composed.graph().edgeCount());
                assertEquals(248 + 16 + 64 + 56 + 12_004_432,
                        composed.accountedBytes() - composed.graph().accountedBytes());
                int count = 0;
                for (int origin = composed.firstOrigin(1); origin >= 0; origin = composed.nextOrigin(1, origin)) {
                    assertEquals(count / SIDE, composed.edgeOf(origin));
                    assertEquals(count % SIDE, composed.partnerEdgeOf(origin));
                    assertEquals(1, composed.partnerAutomatonOf(origin) - composed.automatonOf(origin));
                    count++;
                }
                assertEquals(SIDE * SIDE, count);
            }
            long[] later = {0};
            budget[0] = polled(poll -> {
                if (budget[0].claimedStates() == 2 && ++later[0] == 100) {
                    budget[0].interrupt();
                }
            });
            assertThrows(Interrupted.class, () -> input.compose(budget[0]));
            assertEquals(100, later[0]);
            assertEquals(0, budget[0].accountedMemory());
        }
    }

    /**
     * Stops a composition at every {@code step}-th poll up to the last one, by the deadline and by an
     * interrupt just before it. The number of polls differs a little from run to run with the seeds of the
     * hash functions, so a run may end before the poll at which it should stop; but only one of the last.
     */
    private static void stopsAtPolls(Composed.Input input, int step) {
        try (input) {
            long[] polls = {0};
            input.compose(polled(poll -> polls[0] = poll)).close();
            assertTrue(polls[0] >= 5, "polls: " + polls[0]);
            for (long k = 1; k <= polls[0]; k += step) {
                long last = k;
                long[] seen = {0};
                Budget deadline = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, last - 1, () -> ++seen[0]);
                boolean late = stopped(LimitExceeded.class, input, deadline);
                assertTrue(late ? seen[0] == k : seen[0] < k, seen[0] + " polls, not " + k);
                Budget[] budget = {null};
                long[] before = {0};
                budget[0] = polled(poll -> {
                    before[0] = poll;
                    if (poll == last - 1) {
                        budget[0].interrupt();
                    }
                });
                if (last == 1) {
                    budget[0].interrupt();
                }
                // An interrupted poll does not read the clock, so it is not counted.
                boolean interrupted = stopped(Interrupted.class, input, budget[0]);
                assertTrue(interrupted ? before[0] == k - 1 : before[0] < k, before[0] + " polls before " + k);
                assertTrue(late && interrupted || k > polls[0] - 2 - polls[0] / 50, "poll " + k + " of " + polls[0]);
            }
        }
    }

    /** Returns whether a composition ends with the expected exception; it holds nothing afterwards either way. */
    private static boolean stopped(Class<? extends RuntimeException> expected, Composed.Input input, Budget budget) {
        boolean stopped = false;
        try {
            input.compose(budget).close();
        } catch (LimitExceeded | Interrupted e) {
            assertEquals(expected, e.getClass());
            stopped = true;
        }
        assertEquals(0, budget.accountedMemory());
        return stopped;
    }

    @Test
    void aCompositionStopsAtEveryPoll() {
        stopsAtPolls(metro(), 1);
        stopsAtPolls(network(LONG_CHAIN.replace("100000", "20000")), 1);
        // Only every seventh poll: the time for all of them grows with the square of the length.
        stopsAtPolls(network(LONG_CHAIN), 7);
    }

    private static long pollsWithDeadEdges(int edges) {
        long[] polls = {0};
        try (Composed.Input input = network("network N { events ; clocks x; automaton A { location l;"
                + " location dead inv x <= 1000; init l;" + " edge dead -> dead;".repeat(edges) + " } }")) {
            input.compose(polled(poll -> polls[0] = poll)).close();
        }
        return polls[0];
    }

    @Test
    void edgesOfOtherLocationsCostNoWorkPerState() {
        long half = pollsWithDeadEdges(10_000);
        long whole = pollsWithDeadEdges(20_000);
        assertTrue(whole <= half + 20_000 * 20 / 1024, half + " and " + whole + " polls");
    }

    @Test
    void aDeeplyNestedGuardNeedsNoStack() {
        int depth = 100_000;
        for (String guard : List.of("!".repeat(depth) + "(x >= 1)", "(".repeat(depth) + "x >= 1" + ")".repeat(depth),
                "x >= 1" + " && x >= 1".repeat(depth - 1))) {
            try (Composed.Input input = network("network N { events ; clocks x; automaton A { location l; init l;"
                    + " edge l -> l guard " + guard + " reset x; } }");
                    ComposedGraph composed = input.compose(Budget.unlimited())) {
                assertEquals(3, composed.graph().stateCount());
                assertEquals(5, composed.graph().edgeCount());
            }
        }
    }
}
