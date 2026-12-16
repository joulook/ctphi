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


package io.github.joulook.ctphi.graph.api;

import static io.github.joulook.ctphi.graph.api.TestGraphs.edge;
import static io.github.joulook.ctphi.graph.api.TestGraphs.graph;
import static io.github.joulook.ctphi.graph.api.TestGraphs.set;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgBuilder;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/**
 * Tests the resource contract of the graph operations: the exact peak of accounted memory, the
 * storage kept by results until they are closed, polling on entry, and polling in loops over states
 * without edges.
 */
class ResourceAccountingTest {

    private static long words(long bits) {
        return (bits + 63) / 64;
    }

    /** A graph of n states with a few edges, two labels and three propositions, built on its own budget. */
    private static Dtg sample(int n) {
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        int p = builder.proposition("p");
        int r = builder.proposition("r");
        builder.proposition("s");
        for (int q = 0; q < n; q++) {
            builder.addState(q % 2 == 0 ? new int[] {p} : new int[] {r});
        }
        for (int q = 0; q + 1 < n; q++) {
            builder.addEdge(q, q + 1, 0, q % 3);
        }
        builder.addEdge(n - 1, 0, 1, 1);
        builder.setInitialState(0);
        return builder.build();
    }

    private static Budget limit(long bytes) {
        return new Budget(Budget.NO_LIMIT, bytes, Budget.NO_LIMIT, () -> 0);
    }

    /**
     * Checks that {@code operation} succeeds with exactly {@code peak} bytes and fails with one byte
     * less, that a result holds {@code kept} bytes, and that closing it gives everything back.
     */
    private static void assertPeak(long peak, long kept, Function<Budget, Accounted> operation) {
        Budget exact = limit(peak);
        Accounted result = operation.apply(exact);
        assertEquals(kept, result.accountedBytes());
        assertEquals(kept, exact.accountedMemory());
        result.close();
        assertEquals(0, exact.accountedMemory());
        Budget oneByteShort = limit(peak - 1);
        LimitExceeded e = assertThrows(LimitExceeded.class, () -> operation.apply(oneByteShort));
        assertEquals(LimitExceeded.Kind.MEMORY, e.kind());
        assertEquals(0, oneByteShort.accountedMemory(), "a failed operation gives back what it reserved");
    }

    @Test
    void everyOperationReservesItsPeakExactlyAndItsResultKeepsItsShare() {
        int n = 1000;
        Dtg graph = sample(n);
        long w = words(n);
        StateSet half = StateSet.matching(Budget.unlimited(), n, q -> q < n / 2);
        int[] avoid = {graph.proposition("r").orElseThrow()};
        long labelAndPropositionWords = words(graph.labelCount()) + words(graph.propositionCount());

        assertPeak(4L * n + 8 * w, 8 * w, budget -> Graphs.reach(graph, half, budget));
        assertPeak(28L * n + 8 * w, 4L * n, budget -> Graphs.scc(graph, budget));
        assertPeak(28L * n + 16 * w, 8 * w, budget -> Graphs.div(graph, budget));
        assertPeak(28L * n + 16 * w, 8 * w, budget -> Graphs.divIn(graph, half, budget));
        assertPeak(16 * w + Math.max(28L * n + 8 * w, 8 * labelAndPropositionWords), 8 * w,
                budget -> Graphs.divAvoiding(graph, avoid, budget));
        assertPeak(8 * w, 8 * w, budget -> StateSet.of(budget, n, 1, 2, 3));
        assertPeak(8 * w, 8 * w, budget -> half.complement(budget));
        assertPeak(8 * w, 8 * w, budget -> half.intersection(half, budget));
        assertPeak(8 * w, 8 * w, budget -> half.union(half, budget));
    }

    @Test
    void anInterruptedBudgetStopsEveryOperationOnEntry() {
        Dtg graph = graph(1, edge(0, 0, 1, 1));
        StateSet one = set(1, 0);
        Budget budget = Budget.unlimited();
        budget.interrupt();
        List<Runnable> operations = List.of(
                () -> Graphs.reach(graph, one, budget),
                () -> Graphs.scc(graph, budget),
                () -> Graphs.div(graph, budget),
                () -> Graphs.divAvoiding(graph, new int[0], budget),
                () -> Graphs.divIn(graph, one, budget),
                () -> StateSet.of(budget, 1, 0),
                () -> StateSet.fromWords(budget, 1, new long[1]),
                () -> StateSet.matching(budget, 1, q -> true),
                () -> one.intersection(one, budget),
                () -> one.union(one, budget),
                () -> one.complement(budget));
        for (Runnable operation : operations) {
            assertThrows(Interrupted.class, operation::run);
        }
        assertEquals(0, budget.accountedMemory());
    }

    /** A budget whose clock counts its readings and never reaches the deadline. */
    private static Budget counting(AtomicLong readings) {
        return new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Long.MAX_VALUE - 1, () -> {
            readings.incrementAndGet();
            return 0;
        });
    }

    @Test
    void loopsOverStatesWithoutEdgesArePolled() {
        int n = 100_000;
        long batches = n / Budget.POLL_INTERVAL;
        Dtg isolated = graph(n);
        StateSet all = StateSet.matching(Budget.unlimited(), n, q -> true);
        StateSet none = set(n);

        AtomicLong readings = new AtomicLong();
        Graphs.reach(isolated, all, counting(readings)).close();
        assertTrue(readings.get() >= 2 * batches, "reach: " + readings);

        readings.set(0);
        Graphs.divIn(isolated, none, counting(readings)).close();
        assertTrue(readings.get() >= batches, "divIn with no allowed state: " + readings);

        readings.set(0);
        Graphs.scc(isolated, counting(readings)).close();
        assertTrue(readings.get() >= 2 * batches, "scc, one visit and one pop per state: " + readings);

        readings.set(0);
        StateSet.matching(counting(readings), n, q -> false).close();
        assertTrue(readings.get() >= batches, "matching: " + readings);
    }

    @Test
    void theDivergencePassAndTheAvoidingScanArePolled() {
        // A chain of zero-duration edges into a dead end: the search, then the pass over every edge.
        int n = 100_000;
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        for (int q = 0; q < n; q++) {
            builder.addState(builder.proposition("p" + q));
        }
        for (int q = 0; q + 1 < n; q++) {
            builder.addEdge(q, q + 1, 0, 0);
        }
        builder.setInitialState(0);
        Dtg chain = builder.build();
        AtomicLong sccReadings = new AtomicLong();
        Graphs.scc(chain, counting(sccReadings)).close();
        AtomicLong divReadings = new AtomicLong();
        Graphs.div(chain, counting(divReadings)).close();
        assertTrue(divReadings.get() >= sccReadings.get() + (2L * n - 1) / Budget.POLL_INTERVAL - 1,
                "div " + divReadings + " against scc " + sccReadings);
        AtomicLong avoidingReadings = new AtomicLong();
        Graphs.divAvoiding(chain, new int[0], counting(avoidingReadings)).close();
        assertTrue(avoidingReadings.get() >= divReadings.get() + (2L * n) / Budget.POLL_INTERVAL - 1,
                "divAvoiding " + avoidingReadings + " against div " + divReadings);
    }

    @Test
    void avoidingManyPropositionsDisjointFromManyLabelsIsLinear() {
        // n states with distinct one-element labels, and n other avoided propositions: n * n label
        // tests for a scan per avoided proposition, 2n steps for one scan of the labels.
        int n = 200_000;
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        for (int q = 0; q < n; q++) {
            builder.addState(builder.proposition("label" + q));
        }
        int[] avoid = new int[n];
        for (int i = 0; i < n; i++) {
            avoid[i] = builder.proposition("other" + i);
        }
        for (int q = 0; q < n; q++) {
            builder.addEdge(q, q, 1, 1);
        }
        builder.setInitialState(0);
        Dtg graph = builder.build();
        try (StateSet result = Graphs.divAvoiding(graph, avoid, Budget.unlimited())) {
            assertEquals(n, result.size());
        }
        int[] avoidLabels = {graph.proposition("label7").orElseThrow(), avoid[0], avoid[0]};
        try (StateSet result = Graphs.divAvoiding(graph, avoidLabels, Budget.unlimited())) {
            assertEquals(n - 1, result.size());
        }
    }

    @Test
    void setOperationsWorkOnBitsets() {
        Budget budget = Budget.unlimited();
        StateSet a = StateSet.of(budget, 130, 0, 64, 129);
        StateSet b = StateSet.matching(budget, 130, q -> q % 64 == 0);
        assertEquals(set(130, 0, 64), a.intersection(b, budget));
        assertEquals(set(130, 0, 64, 128, 129), a.union(b, budget));
        StateSet notA = a.complement(budget);
        assertEquals(127, notA.size());
        assertEquals(-1, notA.nextState(129));
        assertEquals(set(130), notA.intersection(a, budget));
        long[] words = new long[3];
        words[0] = 1;
        words[2] = 1L << 1;
        assertEquals(set(130, 0, 129), StateSet.fromWords(budget, 130, words));
        words[2] = 1L << 2;
        assertThrows(IllegalArgumentException.class, () -> StateSet.fromWords(budget, 130, words));
        assertThrows(IllegalArgumentException.class, () -> StateSet.fromWords(budget, 130, new long[2]));
        assertThrows(IllegalArgumentException.class, () -> a.union(set(131), budget));
        StateSet notThree = set(128, 3).complement(budget);
        assertEquals(127, notThree.size());
        assertEquals(set(128, 3), notThree.complement(budget));
    }

    /** The operations that make an accounted result, on a graph, a set over its states and propositions to avoid. */
    private static Map<String, Function<Budget, Accounted>> operations(Dtg graph, StateSet set, int[] avoid) {
        int n = graph.stateCount();
        Map<String, Function<Budget, Accounted>> operations = new LinkedHashMap<>();
        operations.put("reach", budget -> Graphs.reach(graph, set, budget));
        operations.put("scc", budget -> Graphs.scc(graph, budget));
        operations.put("div", budget -> Graphs.div(graph, budget));
        operations.put("divIn", budget -> Graphs.divIn(graph, set, budget));
        operations.put("divAvoiding", budget -> Graphs.divAvoiding(graph, avoid, budget));
        operations.put("of", budget -> StateSet.of(budget, n, 0, n - 1));
        operations.put("fromWords", budget -> StateSet.fromWords(budget, n, new long[(n + 63) / 64]));
        operations.put("matching", budget -> StateSet.matching(budget, n, q -> q % 3 == 0));
        operations.put("intersection", budget -> set.intersection(set, budget));
        operations.put("union", budget -> set.union(set, budget));
        operations.put("complement", budget -> set.complement(budget));
        return operations;
    }

    @Test
    void everyMemoryLimitBelowThePeakFailsCleanly() {
        int n = 100;
        Dtg graph = sample(n);
        StateSet half = StateSet.matching(Budget.unlimited(), n, q -> q < n / 2);
        int[] avoid = {graph.proposition("r").orElseThrow()};
        for (Map.Entry<String, Function<Budget, Accounted>> operation : operations(graph, half, avoid).entrySet()) {
            long limit = 0;
            while (true) {
                Budget budget = limit(limit);
                try {
                    operation.getValue().apply(budget).close();
                    break;
                } catch (LimitExceeded e) {
                    assertEquals(0, budget.accountedMemory(), operation.getKey() + " at the limit " + limit);
                }
                limit++;
            }
            assertTrue(limit > 0, operation.getKey());
        }
    }

    @Test
    void anErrorAtAnyPollGivesEverythingBack() {
        int n = 5000;
        Dtg graph = sample(n);
        StateSet half = StateSet.matching(Budget.unlimited(), n, q -> q < n / 2);
        int[] avoid = {graph.proposition("r").orElseThrow()};
        for (Map.Entry<String, Function<Budget, Accounted>> operation : operations(graph, half, avoid).entrySet()) {
            for (int failAt = 1; ; failAt++) {
                int fail = failAt;
                AtomicLong readings = new AtomicLong();
                Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Long.MAX_VALUE - 1, () -> {
                    if (readings.incrementAndGet() == fail) {
                        throw new AssertionError("an injected failure");
                    }
                    return 0;
                });
                try {
                    operation.getValue().apply(budget).close();
                    break;
                } catch (AssertionError e) {
                    assertEquals("an injected failure", e.getMessage());
                    assertEquals(0, budget.accountedMemory(), operation.getKey() + " failing at reading " + failAt);
                }
            }
        }
    }

    @Test
    void aFailingPredicateGivesTheSetBack() {
        Budget budget = Budget.unlimited();
        assertThrows(StackOverflowError.class, () -> StateSet.matching(budget, 1000, q -> {
            if (q == 500) {
                throw new StackOverflowError("an injected failure");
            }
            return true;
        }));
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void closedInputsAreRefused() {
        Dtg graph = sample(10);
        StateSet set = set(10, 1);
        Budget budget = Budget.unlimited();
        graph.close();
        for (Map.Entry<String, Function<Budget, Accounted>> operation : operations(graph, set, new int[0]).entrySet()) {
            String name = operation.getKey();
            if (List.of("reach", "scc", "div", "divIn", "divAvoiding").contains(name)) {
                assertThrows(IllegalStateException.class, () -> operation.getValue().apply(budget), name);
            }
        }
        Dtg open = sample(10);
        set.close();
        assertTrue(set.isClosed());
        StateSet other = set(10, 2);
        assertThrows(IllegalStateException.class, () -> Graphs.reach(open, set, budget));
        assertThrows(IllegalStateException.class, () -> Graphs.divIn(open, set, budget));
        assertThrows(IllegalStateException.class, () -> set.complement(budget));
        assertThrows(IllegalStateException.class, () -> set.union(other, budget));
        assertThrows(IllegalStateException.class, () -> other.intersection(set, budget));
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void reachCountsEveryEdgeOfAWideState() {
        // State 0 has an edge to each other state: n states, n - 1 edges, all reached.
        int n = 100_000;
        DtgBuilder builder = new DtgBuilder(Budget.unlimited(), n, n - 1);
        for (int q = 0; q < n; q++) {
            builder.addState();
        }
        for (int q = 1; q < n; q++) {
            builder.addEdge(0, q, 1, 1);
        }
        builder.setInitialState(0);
        Dtg star = builder.build();
        AtomicLong readings = new AtomicLong();
        Graphs.reach(star, set(n, 0), counting(readings)).close();
        // One unit per state tried as a start, per state taken from the queue and per edge.
        long units = n + n + (n - 1);
        assertTrue(readings.get() >= units / Budget.POLL_INTERVAL, "reach: " + readings);
    }

    @Test
    void theStatesOfOneLabelAreCountedWhenAvoiding() {
        // All states share the empty label, so the scan of labels is short and the scan of states is long.
        int n = 100_000;
        Dtg isolated = graph(n);
        AtomicLong divReadings = new AtomicLong();
        Graphs.div(isolated, counting(divReadings)).close();
        AtomicLong avoidingReadings = new AtomicLong();
        Graphs.divAvoiding(isolated, new int[0], counting(avoidingReadings)).close();
        assertTrue(avoidingReadings.get() >= divReadings.get() + n / Budget.POLL_INTERVAL - 1,
                "divAvoiding " + avoidingReadings + " against div " + divReadings);
    }

    @Test
    void theReturnsOfTheComponentSearchAreCounted() {
        // On one cycle the search goes down n states and returns up n states before it pops them.
        int n = 100_000;
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        for (int q = 0; q < n; q++) {
            builder.addState();
        }
        for (int q = 0; q < n; q++) {
            builder.addEdge(q, (q + 1) % n, 0, 0);
        }
        builder.setInitialState(0);
        Dtg cycle = builder.build();
        AtomicLong readings = new AtomicLong();
        Graphs.scc(cycle, counting(readings)).close();
        // One unit per root tried, per edge followed, per return and per state popped.
        long units = n + n + n + n;
        assertTrue(readings.get() >= units / Budget.POLL_INTERVAL, "scc: " + readings);
    }

    @Test
    void buildCountsTheEdgesOfEachPass() {
        // Few states and many edges in source order: the passes over the edges dominate.
        int edges = 200_000;
        AtomicLong readings = new AtomicLong();
        DtgBuilder builder = new DtgBuilder(counting(readings));
        for (int q = 0; q < 4; q++) {
            builder.addState();
        }
        for (int e = 0; e < edges; e++) {
            builder.addEdge(e * 4 / edges, e % 4, 0, 1);
        }
        builder.setInitialState(0);
        readings.set(0);
        builder.build().close();
        assertTrue(readings.get() >= edges / Budget.POLL_INTERVAL, "build: " + readings);
    }
}
