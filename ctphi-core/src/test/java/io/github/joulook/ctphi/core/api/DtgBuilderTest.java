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


package io.github.joulook.ctphi.core.api;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalInt;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;

/** Tests building discrete timed graphs: edge order, intervals, labels, refusals and resources. */
class DtgBuilderTest {

    private static final BigInteger TWO_TO_64 = BigInteger.ONE.shiftLeft(64);
    private static final BigInteger TWO_TO_70 = BigInteger.ONE.shiftLeft(70);

    /** The accounted bytes of a graph, counted here from its arrays as documented. */
    private static long graphBytes(long states, long edges, long big, long labels, long elements, long propositions) {
        long offsets = 4 * (states + 1);
        long stateLabels = 4 * states;
        long edgeArrays = edges * (4 + 8 + 8) + 3 * 8 * ((edges + 63) / 64);
        long labelArrays = 4 * (labels + 1) + 4 * elements;
        long names = propositions * (8 + 8 + 4);
        return offsets + stateLabels + edgeArrays + 8 * big + labelArrays + names;
    }

    /** The documented estimate of a value beyond long: 40, plus 16 and 4 per 32 bits rounded up to 8. */
    private static long valueEstimate(BigInteger value) {
        long magnitude = 16 + 4 * ((value.bitLength() + 31) / 32);
        return 40 + (magnitude + 7) / 8 * 8;
    }

    /** The documented estimate of a name: 24, plus 16 and 2 per character rounded up to 8. */
    private static long nameEstimate(String name) {
        long characters = 16 + 2L * name.length();
        return 24 + (characters + 7) / 8 * 8;
    }

    private static int[] targetsOf(Dtg graph, int state) {
        int[] targets = new int[graph.edgeEnd(state) - graph.edgeStart(state)];
        for (int e = graph.edgeStart(state); e < graph.edgeEnd(state); e++) {
            targets[e - graph.edgeStart(state)] = graph.target(e);
        }
        return targets;
    }

    @Test
    void edgesAreGroupedBySourceInTheOrderTheyWereAdded() {
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        int q0 = builder.addState();
        int q1 = builder.addState();
        int q2 = builder.addState();
        builder.addEdge(q1, q0, 1, 1);
        builder.addEdge(q0, q2, 2, 2);
        builder.addEdge(q1, q1, 3, 3);
        builder.addEdge(q0, q0, 4, 4);
        builder.setInitialState(q1);
        Dtg graph = builder.build();
        assertEquals(3, graph.stateCount());
        assertEquals(4, graph.edgeCount());
        assertEquals(OptionalInt.of(q1), graph.initialState());
        assertArrayEquals(new int[] {q2, q0}, targetsOf(graph, q0));
        assertArrayEquals(new int[] {q0, q1}, targetsOf(graph, q1));
        assertArrayEquals(new int[] {}, targetsOf(graph, q2));
        assertEquals(2, graph.lowerLong(graph.edgeStart(q0)));
        assertEquals(4, graph.upperLong(graph.edgeStart(q0) + 1));
        assertEquals(1, graph.lowerLong(graph.edgeStart(q1)));
        assertEquals(3, graph.upperLong(graph.edgeStart(q1) + 1));
    }

    @Test
    void intervalsKeepEveryEndpointExactly() {
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        int q = builder.addState();
        builder.addEdge(q, q, 0, 0);
        builder.addEdge(q, q, 0, 1);
        builder.addUnboundedEdge(q, q, 3);
        builder.addEdge(q, q, 0, Long.MAX_VALUE);
        builder.addEdge(q, q, Ext.ZERO, Ext.of(TWO_TO_64));
        builder.addEdge(q, q, Ext.of(TWO_TO_70), Ext.POS_INF);
        builder.addEdge(q, q, Ext.of(TWO_TO_64), Ext.of(TWO_TO_70));
        builder.addEdge(q, q, Ext.of(7), Ext.of(7));
        builder.setInitialState(q);
        Dtg graph = builder.build();
        String[][] expected = {
            {"0", "0"}, {"0", "1"}, {"3", "inf"}, {"0", Long.toString(Long.MAX_VALUE)},
            {"0", TWO_TO_64.toString()}, {TWO_TO_70.toString(), "inf"},
            {TWO_TO_64.toString(), TWO_TO_70.toString()}, {"7", "7"},
        };
        boolean[] positive = {false, true, true, true, true, true, true, true};
        for (int e = 0; e < expected.length; e++) {
            assertEquals(expected[e][0], graph.lower(e).toString(), "lower endpoint of edge " + e);
            assertEquals(expected[e][1], graph.upper(e).toString(), "upper endpoint of edge " + e);
            assertEquals(positive[e], graph.hasPositiveDuration(e), "positive duration of edge " + e);
            assertEquals(expected[e][1].equals("inf"), graph.isUpperInfinite(e));
            boolean lowerFits = expected[e][0].length() < 19;
            assertEquals(lowerFits, graph.lowerFitsLong(e));
            if (lowerFits) {
                assertEquals(Long.parseLong(expected[e][0]), graph.lowerLong(e));
            } else {
                int edge = e;
                assertThrows(ArithmeticException.class, () -> graph.lowerLong(edge));
            }
            boolean upperFits = !expected[e][1].equals("inf") && new BigInteger(expected[e][1]).bitLength() < 64;
            assertEquals(upperFits, graph.upperFitsLong(e));
            if (upperFits) {
                assertEquals(Long.parseLong(expected[e][1]), graph.upperLong(e));
            } else {
                int edge = e;
                assertThrows(ArithmeticException.class, () -> graph.upperLong(edge));
            }
        }
        assertThrows(IndexOutOfBoundsException.class, () -> graph.lowerFitsLong(expected.length));
        assertThrows(IndexOutOfBoundsException.class, () -> graph.upperFitsLong(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> graph.hasPositiveDuration(expected.length));
    }

    @Test
    void endpointsBeyondLongSurviveEdgesAddedOutOfSourceOrder() {
        // Edge i goes from state (i * 7) % 5, so the sources are shuffled; every third edge has big endpoints.
        int states = 5;
        int edges = 60;
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        for (int q = 0; q < states; q++) {
            builder.addState();
        }
        Ext[][] intervals = new Ext[edges][];
        int[] sources = new int[edges];
        for (int i = 0; i < edges; i++) {
            BigInteger base = BigInteger.valueOf(i);
            Ext lower = i % 3 == 0 ? Ext.of(TWO_TO_64.add(base)) : Ext.of(i);
            Ext upper = i % 3 == 0 ? Ext.of(TWO_TO_70.add(base))
                    : i % 3 == 1 ? Ext.of(TWO_TO_64.add(base)) : Ext.POS_INF;
            intervals[i] = new Ext[] {lower, upper};
            sources[i] = (i * 7) % states;
            builder.addEdge(sources[i], (i + 1) % states, lower, upper);
        }
        builder.setInitialState(0);
        Dtg graph = builder.build();
        int[] next = new int[states];
        for (int q = 0; q < states; q++) {
            next[q] = graph.edgeStart(q);
        }
        for (int i = 0; i < edges; i++) {
            int e = next[sources[i]]++;
            assertEquals((i + 1) % states, graph.target(e));
            assertEquals(intervals[i][0], graph.lower(e), "lower endpoint of edge added as " + i);
            assertEquals(intervals[i][1], graph.upper(e), "upper endpoint of edge added as " + i);
            assertTrue(graph.hasPositiveDuration(e));
        }
    }

    @Test
    void edgesAddedInAnyOrderGiveTheSameGraph() {
        int[][] edges = {{2, 0}, {0, 1}, {2, 2}, {1, 0}, {0, 0}, {2, 1}};
        int[][] sorted = {{0, 1}, {0, 0}, {1, 0}, {2, 0}, {2, 2}, {2, 1}};
        Dtg shuffled = smallGraph(edges, false);
        Dtg inOrder = smallGraph(sorted, false);
        Dtg hinted = smallGraph(sorted, true);
        for (Dtg graph : new Dtg[] {shuffled, inOrder, hinted}) {
            assertArrayEquals(new int[] {1, 0}, targetsOf(graph, 0));
            assertArrayEquals(new int[] {0}, targetsOf(graph, 1));
            assertArrayEquals(new int[] {0, 2, 1}, targetsOf(graph, 2));
        }
    }

    private static Dtg smallGraph(int[][] edges, boolean hinted) {
        Budget budget = Budget.unlimited();
        DtgBuilder builder = hinted ? new DtgBuilder(budget, 3, edges.length) : new DtgBuilder(budget);
        for (int q = 0; q < 3; q++) {
            builder.addState();
        }
        for (int[] edge : edges) {
            builder.addEdge(edge[0], edge[1], edge[1], edge[1] + 1);
        }
        builder.setInitialState(0);
        Dtg graph = builder.build();
        assertEquals(graphBytes(3, edges.length, 0, 1, 0, 0), budget.accountedMemory());
        for (int e = 0; e < graph.edgeCount(); e++) {
            assertEquals(graph.target(e), graph.lowerLong(e));
            assertEquals(graph.target(e) + 1, graph.upperLong(e));
        }
        return graph;
    }

    @Test
    void anIntervalWithLowerAboveUpperIsRefused() {
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        int q = builder.addState();
        assertThrows(IllegalArgumentException.class, () -> builder.addEdge(q, q, 5, 4));
        assertThrows(IllegalArgumentException.class, () -> builder.addEdge(q, q, -1, 4));
        assertThrows(IllegalArgumentException.class, () -> builder.addEdge(q, q, Long.MIN_VALUE, Long.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> builder.addUnboundedEdge(q, q, -1));
        assertThrows(IllegalArgumentException.class, () -> builder.addEdge(q, q, Ext.of(TWO_TO_70), Ext.of(TWO_TO_64)));
        assertThrows(IllegalArgumentException.class, () -> builder.addEdge(q, q, Ext.POS_INF, Ext.POS_INF));
        assertThrows(IllegalArgumentException.class, () -> builder.addEdge(q, q, Ext.NEG_INF, Ext.ZERO));
        assertThrows(IllegalArgumentException.class, () -> builder.addEdge(q, q, Ext.ZERO, Ext.NEG_INF));
        assertThrows(IllegalArgumentException.class, () -> builder.addEdge(q, q + 1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> builder.addEdge(-1, q, 0, 0));
        assertEquals(0, builder.edgeCount());
        builder.setInitialState(q);
        assertEquals(0, builder.build().edgeCount());
    }

    @Test
    void labelsAreSortedSetsInternedInOrderOfFirstUse() {
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        int p = builder.proposition("p");
        int r = builder.proposition("r");
        assertEquals(p, builder.proposition("p"));
        int q0 = builder.addState(r, p, r);
        int q1 = builder.addState();
        int q2 = builder.addState(p, r);
        int q3 = builder.addState(r);
        assertThrows(IllegalArgumentException.class, () -> builder.addState(2));
        assertThrows(IllegalArgumentException.class, () -> builder.addState(-1));
        assertEquals(4, builder.stateCount());
        builder.setInitialState(q0);
        Dtg graph = builder.build();
        assertEquals(3, graph.labelCount());
        assertEquals(0, graph.label(q0));
        assertEquals(1, graph.label(q1));
        assertEquals(0, graph.label(q2));
        assertEquals(2, graph.label(q3));
        assertEquals(2, graph.labelSize(0));
        assertEquals(p, graph.labelElement(0, 0));
        assertEquals(r, graph.labelElement(0, 1));
        assertEquals(0, graph.labelSize(1));
        assertTrue(graph.labelContains(2, r));
        assertFalse(graph.labelContains(2, p));
        assertThrows(IndexOutOfBoundsException.class, () -> graph.labelElement(1, 0));
        assertEquals(2, graph.propositionCount());
        assertEquals("r", graph.propositionName(r));
        assertEquals(OptionalInt.of(r), graph.proposition("r"));
        assertEquals(OptionalInt.of(p), graph.proposition("p"));
        assertEquals(OptionalInt.empty(), graph.proposition("q"));
        assertEquals(OptionalInt.empty(), graph.proposition("s"));
    }

    @Test
    void labelsWithEqualArrayHashesAreInternedApart() {
        // [i, c - 31 i] all have the same Arrays.hashCode; a table keyed by that hash would degrade.
        int count = 3000;
        int c = 31 * count + count;
        assertEquals(Arrays.hashCode(new int[] {0, c}), Arrays.hashCode(new int[] {count - 1, c - 31 * (count - 1)}));
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        for (int i = 0; i <= c; i++) {
            builder.proposition("p" + i);
        }
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < count; i++) {
                builder.addState(i, c - 31 * i);
            }
        }
        builder.setInitialState(0);
        Dtg graph = builder.build();
        assertEquals(count, graph.labelCount());
        for (int i = 0; i < count; i++) {
            assertEquals(i, graph.label(i));
            assertEquals(i, graph.label(count + i));
            assertEquals(i, graph.labelElement(i, 0));
            assertEquals(c - 31 * i, graph.labelElement(i, 1));
        }
    }

    @Test
    void aGraphWithoutStatesHasNoInitialState() {
        Budget budget = Budget.unlimited();
        Dtg graph = new DtgBuilder(budget).build();
        assertEquals(0, graph.stateCount());
        assertEquals(0, graph.edgeCount());
        assertEquals(0, graph.labelCount());
        assertEquals(OptionalInt.empty(), graph.initialState());
        assertThrows(IndexOutOfBoundsException.class, () -> graph.edgeStart(0));
        assertEquals(graphBytes(0, 0, 0, 0, 0, 0), budget.accountedMemory());
        graph.close();
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void statesWithoutAnInitialStateAreRefusedWithoutClosing() {
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        builder.addState();
        assertThrows(IllegalStateException.class, builder::build);
        assertThrows(IllegalArgumentException.class, () -> builder.setInitialState(1));
        builder.setInitialState(0);
        assertEquals(1, builder.build().stateCount());
    }

    @Test
    void aBuilderEndsWithBuildOrClose() {
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        builder.setInitialState(builder.addState());
        builder.build();
        assertThrows(IllegalStateException.class, builder::build);
        assertThrows(IllegalStateException.class, () -> builder.addState());
        assertThrows(IllegalStateException.class, () -> builder.addEdge(0, 0, 0, 0));
        assertThrows(IllegalStateException.class, () -> builder.proposition("p"));
        assertThrows(IllegalStateException.class, () -> builder.setInitialState(0));
        builder.close();
        DtgBuilder closed = new DtgBuilder(Budget.unlimited());
        closed.close();
        assertThrows(IllegalStateException.class, closed::build);
    }

    @Test
    void theGraphHoldsExactlyItsOwnStorageUntilClosed() {
        Budget budget = Budget.unlimited();
        DtgBuilder builder = new DtgBuilder(budget);
        int p = builder.proposition("p");
        int r = builder.proposition("r");
        String longName = "s".repeat(100);
        builder.proposition(longName);
        int q0 = builder.addState(p, r);
        int q1 = builder.addState(r);
        builder.addState(p, r);
        for (int i = 0; i < 100; i++) {
            builder.addEdge(i % 3, q1, i, i + 1);
        }
        builder.addEdge(q0, q1, Ext.of(TWO_TO_64), Ext.of(TWO_TO_70));
        builder.setInitialState(q0);
        Dtg graph = builder.build();
        long expected = graphBytes(3, 101, 2, 2, 3, 3) + nameEstimate("p") + nameEstimate("r") + nameEstimate(longName)
                + valueEstimate(TWO_TO_64) + valueEstimate(TWO_TO_70);
        assertEquals(72, valueEstimate(TWO_TO_64));
        assertEquals(48, nameEstimate("p"));
        assertEquals(240, nameEstimate(longName));
        assertEquals(expected, graph.accountedBytes());
        assertEquals(expected, budget.accountedMemory());
        assertEquals(0, builder.accountedBytes());
        graph.close();
        graph.close();
        assertEquals(0, budget.accountedMemory());
        assertEquals(0, graph.accountedBytes());
        assertEquals(TWO_TO_70, graph.upper(graph.edgeEnd(q0) - 1).bigIntegerValue(), "still readable");
    }

    @Test
    void closingAnAbandonedBuilderGivesEverythingBack() {
        Budget budget = new Budget(Budget.NO_LIMIT, 5000, Budget.NO_LIMIT, () -> 0);
        DtgBuilder builder = new DtgBuilder(budget);
        int q = builder.addState(builder.proposition("p"));
        LimitExceeded e = assertThrows(LimitExceeded.class, () -> {
            for (int i = 0; i < 1000; i++) {
                builder.addEdge(q, q, 0, 0);
            }
        });
        assertEquals(LimitExceeded.Kind.MEMORY, e.kind());
        assertTrue(budget.accountedMemory() > 0);
        assertEquals(budget.accountedMemory(), builder.accountedBytes());
        builder.close();
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aRefusedInsertionLeavesTheBuilderUsable() {
        // Learn what one state costs, then allow a little more: too little for the first edges.
        Budget probe = Budget.unlimited();
        DtgBuilder probeBuilder = new DtgBuilder(probe);
        probeBuilder.addState();
        long oneState = probe.accountedMemory();
        probeBuilder.close();

        Budget budget = new Budget(Budget.NO_LIMIT, oneState + 100, Budget.NO_LIMIT, () -> 0);
        DtgBuilder builder = new DtgBuilder(budget);
        int q = builder.addState();
        assertThrows(LimitExceeded.class, () -> builder.addEdge(q, q, 1, 1));
        assertEquals(0, builder.edgeCount());
        assertEquals(oneState, builder.accountedBytes());
        builder.setInitialState(q);
        Dtg graph = builder.build();
        assertEquals(1, graph.stateCount());
        assertEquals(0, graph.edgeCount());
        assertEquals(graphBytes(1, 0, 0, 1, 0, 0), budget.accountedMemory());
    }

    @Test
    void aNullArgumentIsRefusedByNameAndLeavesTheBuilderUnchanged() {
        Budget budget = Budget.unlimited();
        DtgBuilder builder = new DtgBuilder(budget);
        int q = builder.addState(builder.proposition("p"));
        long held = builder.accountedBytes();
        assertEquals("name", assertThrows(NullPointerException.class, () -> builder.proposition(null)).getMessage());
        assertEquals("propositions",
                assertThrows(NullPointerException.class, () -> builder.addState((int[]) null)).getMessage());
        assertEquals("lower",
                assertThrows(NullPointerException.class, () -> builder.addEdge(q, q, null, Ext.of(1))).getMessage());
        assertEquals("upper",
                assertThrows(NullPointerException.class, () -> builder.addEdge(q, q, Ext.of(1), null)).getMessage());
        assertFalse(builder.isClosed());
        assertEquals(1, builder.stateCount());
        assertEquals(0, builder.edgeCount());
        assertEquals(1, budget.claimedStates());
        assertEquals(held, builder.accountedBytes());
        builder.setInitialState(q);
        Dtg graph = builder.build();
        assertEquals(1, graph.stateCount());
        assertEquals(0, graph.edgeCount());
    }

    @Test
    void anEndpointIsTurnedIntoTextOnlyWhenTheIntervalIsRefused() {
        AssertionError failure = new AssertionError("an injected failure");
        Ext loud = Ext.of(new BigInteger("18446744073709551616") {
            @Override
            public String toString() {
                throw failure;
            }
        });
        Budget budget = Budget.unlimited();
        DtgBuilder builder = new DtgBuilder(budget);
        builder.addState();
        builder.addState();
        // A valid interval never builds the text of its endpoints.
        builder.addEdge(0, 1, loud, Ext.POS_INF);
        assertEquals(1, builder.edgeCount());
        assertFalse(builder.isClosed());
        // A refused one does, inside the guard: the failure closes the builder.
        AssertionError thrown = assertThrows(AssertionError.class, () -> builder.addEdge(1, 0, loud, Ext.ZERO));
        assertSame(failure, thrown);
        assertTrue(builder.isClosed());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void lookingUpADeclaredPropositionPolls() {
        Budget budget = Budget.unlimited();
        DtgBuilder builder = new DtgBuilder(budget);
        int p = builder.proposition("p");
        budget.interrupt();
        assertThrows(Interrupted.class, () -> {
            for (int i = 0; i <= Budget.POLL_INTERVAL; i++) {
                assertEquals(p, builder.proposition("p"));
            }
        });
        assertFalse(builder.isClosed());
        builder.close();
    }

    @Test
    void aStateRefusedForMemoryIsNotClaimed() {
        Budget budget = new Budget(Budget.NO_LIMIT, DtgBuilder.NAME_TABLE_ALLOWANCE_BYTES, Budget.NO_LIMIT, () -> 0);
        DtgBuilder builder = new DtgBuilder(budget);
        LimitExceeded e = assertThrows(LimitExceeded.class, () -> builder.addState());
        assertEquals(LimitExceeded.Kind.MEMORY, e.kind());
        assertEquals(0, budget.claimedStates());
        assertEquals(0, builder.stateCount());
        builder.close();
    }

    @Test
    void aBuilderIsRefusedWhenTheAllowanceOfItsNameMapDoesNotFit() {
        Budget budget = new Budget(Budget.NO_LIMIT, 415, Budget.NO_LIMIT, () -> 0);
        LimitExceeded e = assertThrows(LimitExceeded.class, () -> new DtgBuilder(budget));
        assertEquals(LimitExceeded.Kind.MEMORY, e.kind());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void anEmptyBuilderAccountsTheAllowanceOfItsNameMap() {
        assertEquals(416, DtgBuilder.NAME_TABLE_ALLOWANCE_BYTES);
        Budget budget = new Budget(Budget.NO_LIMIT, 416, Budget.NO_LIMIT, () -> 0);
        DtgBuilder builder = new DtgBuilder(budget);
        assertEquals(416, budget.accountedMemory());
        builder.close();
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void theStateLimitStopsTheBuilderWithoutChangingIt() {
        Budget budget = new Budget(2, Budget.NO_LIMIT, Budget.NO_LIMIT, () -> 0);
        DtgBuilder builder = new DtgBuilder(budget);
        builder.addState();
        builder.addState();
        LimitExceeded e = assertThrows(LimitExceeded.class, () -> builder.addState(builder.proposition("new")));
        assertEquals(LimitExceeded.Kind.STATES, e.kind());
        assertEquals(2, builder.stateCount());
        builder.setInitialState(0);
        Dtg graph = builder.build();
        assertEquals(1, graph.labelCount(), "the label of the refused state was not interned");
    }

    @Test
    void anInterruptedBuildClosesTheBuilder() {
        Budget budget = Budget.unlimited();
        DtgBuilder builder = new DtgBuilder(budget);
        builder.setInitialState(builder.addState());
        budget.interrupt();
        assertThrows(Interrupted.class, builder::build);
        assertEquals(0, budget.accountedMemory());
        assertThrows(IllegalStateException.class, builder::build);
        assertThrows(Interrupted.class, () -> new DtgBuilder(budget));
    }

    @Test
    void anExpiredDeadlineStopsABuildWithoutEdges() {
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, new LongSupplier() {
            private long readings;

            @Override
            public long getAsLong() {
                return readings++ == 0 ? 0 : 1;
            }
        });
        DtgBuilder builder = new DtgBuilder(budget);
        builder.setInitialState(builder.addState());
        LimitExceeded e = assertThrows(LimitExceeded.class, builder::build);
        assertEquals(LimitExceeded.Kind.TIME, e.kind());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void sizesBeyondTheLargestArrayRaiseTheLimitWithoutAllocating() {
        int max = DtgBuilder.MAX_ARRAY_LENGTH;
        long near = 2_147_483_600L;
        LimitExceeded e = assertThrows(LimitExceeded.class,
                () -> DtgBuilder.newCapacity(near, near + 100, LimitExceeded.Kind.MEMORY, "labels"));
        assertEquals(LimitExceeded.Kind.MEMORY, e.kind());
        assertThrows(LimitExceeded.class, () -> DtgBuilder.newCapacity(max, max + 1L, LimitExceeded.Kind.STATES, "s"));
        assertEquals(max, DtgBuilder.newCapacity(max - 1L, max, LimitExceeded.Kind.MEMORY, "edges"));
        assertEquals(max, DtgBuilder.newCapacity(1L << 30, (1L << 30) + 1, LimitExceeded.Kind.MEMORY, "edges"));
        assertEquals(16, DtgBuilder.newCapacity(0, 1, LimitExceeded.Kind.MEMORY, "edges"));
        assertEquals(100, DtgBuilder.newCapacity(16, 100, LimitExceeded.Kind.MEMORY, "edges"));
        assertEquals(max, DtgBuilder.newCapacity(Integer.MAX_VALUE, 5, LimitExceeded.Kind.MEMORY, "edges"));
    }

    @Test
    void theHeapIndexArithmeticHoldsForTheLargestArrays() {
        // A heap of 2^30 + 1 elements: the last node with a child is 2^29 - 1, whose children are
        // 2^30 - 1 and 2^30; the child of the leaf 2^30 would be 2^31 + 1, beyond int.
        int size = (1 << 30) + 1;
        assertFalse(DtgBuilder.isLeaf((1 << 29) - 1, size));
        assertTrue(DtgBuilder.isLeaf(1 << 29, size));
        assertTrue(DtgBuilder.isLeaf(1 << 30, size));
        int[] sizes = {1, 2, 3, 4, 5, 16, 17, size - 1, size, Integer.MAX_VALUE - 1, Integer.MAX_VALUE};
        for (int n : sizes) {
            for (long root = Math.max(0, n / 2 - 3); root < Math.min(n, n / 2 + 3); root++) {
                boolean leaf = 2 * root + 1 >= n;
                assertEquals(leaf, DtgBuilder.isLeaf((int) root, n), "node " + root + " of " + n);
                if (!leaf) {
                    assertTrue(2 * (int) root + 1 > 0, "the child index of node " + root + " fits int");
                }
            }
            assertTrue(DtgBuilder.isLeaf(n - 1, n));
        }
    }

    @Test
    void sortingInPlaceGivesSortedLabelsAndFindsEveryName() {
        SplittableRandom random = new SplittableRandom(7);
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        int names = 500;
        int[] order = new int[names];
        for (int i = 0; i < names; i++) {
            order[i] = i;
        }
        for (int i = names - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            int swap = order[i];
            order[i] = order[j];
            order[j] = swap;
        }
        for (int i = 0; i < names; i++) {
            assertEquals(i, builder.proposition("name" + order[i]));
        }
        int[] label = new int[1000];
        for (int i = 0; i < label.length; i++) {
            label[i] = random.nextInt(names);
        }
        builder.setInitialState(builder.addState(label));
        Dtg graph = builder.build();
        int[] expected = Arrays.stream(label).distinct().sorted().toArray();
        assertEquals(expected.length, graph.labelSize(0));
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], graph.labelElement(0, i));
        }
        for (int i = 0; i < names; i++) {
            assertEquals(OptionalInt.of(i), graph.proposition("name" + order[i]));
        }
    }

    @Test
    void labelsOfEveryShapeAreSortedAndDeduplicated() {
        int propositions = 600;
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        for (int i = 0; i < propositions; i++) {
            builder.proposition("p" + i);
        }
        SplittableRandom random = new SplittableRandom(11);
        List<int[]> labels = new ArrayList<>();
        for (int length = 0; length <= 4 * DtgBuilder.INSERTION_SORT_MAX + 3; length++) {
            for (int pattern = 0; pattern < 9; pattern++) {
                int[] label = new int[length];
                for (int i = 0; i < length; i++) {
                    label[i] = switch (pattern) {
                        case 0 -> random.nextInt(propositions);
                        case 1 -> random.nextInt(Math.max(1, length / 3));
                        case 2 -> i;
                        case 3 -> i / 2;
                        case 4 -> length - 1 - i;
                        case 5 -> (length - 1 - i) / 2;
                        case 6 -> 7;
                        case 7 -> Math.min(i, length - 1 - i);
                        default -> i % 2;
                    };
                }
                int[] given = label.clone();
                builder.addState(label);
                assertArrayEquals(given, label, "the caller's array is unchanged");
                labels.add(label);
            }
        }
        builder.setInitialState(0);
        Dtg graph = builder.build();
        for (int q = 0; q < labels.size(); q++) {
            int[] expected = Arrays.stream(labels.get(q)).distinct().sorted().toArray();
            int label = graph.label(q);
            int[] actual = new int[graph.labelSize(label)];
            for (int i = 0; i < actual.length; i++) {
                actual[i] = graph.labelElement(label, i);
            }
            assertArrayEquals(expected, actual, "state " + q);
        }
    }

    @Test
    void sortingNamesCountsEveryStepOfASift() {
        // Two names in increasing order: a step and a comparison, then a swap and a step at the
        // leaf to build the heap, and one step to sort it; four units in all.
        AtomicLong readings = new AtomicLong();
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Long.MAX_VALUE - 1, () -> {
            readings.incrementAndGet();
            return 0;
        });
        Budget.Meter work = budget.meter();
        for (int i = 0; i < Budget.POLL_INTERVAL; i++) {
            String[] names = {"a", "b"};
            int[] numbers = {0, 1};
            DtgBuilder.heapSort(names, numbers, work);
            assertArrayEquals(new String[] {"a", "b"}, names);
            assertArrayEquals(new int[] {0, 1}, numbers);
        }
        assertEquals(1 + 4, readings.get());
    }

    @Test
    void anErrorWhileDeclaringAPropositionClosesTheBuilder() {
        for (int failAt = 2; failAt < 6; failAt++) {
            int fail = failAt;
            AtomicLong readings = new AtomicLong();
            Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Long.MAX_VALUE - 1, () -> {
                if (readings.incrementAndGet() == fail) {
                    throw new AssertionError("an injected failure");
                }
                return 0;
            });
            DtgBuilder builder = new DtgBuilder(budget);
            AssertionError e = assertThrows(AssertionError.class, () -> {
                for (int i = 0; ; i++) {
                    builder.proposition("p" + i);
                }
            });
            assertEquals("an injected failure", e.getMessage());
            assertTrue(builder.isClosed());
            assertEquals(0, budget.accountedMemory());
        }
    }

    @Test
    void accessorsCheckTheirArgumentsWithMessages() {
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        int p = builder.proposition("p");
        builder.setInitialState(builder.addState(p));
        builder.addState();
        builder.addEdge(0, 1, 0, 0);
        Dtg graph = builder.build();
        NullPointerException missing = assertThrows(NullPointerException.class, () -> graph.proposition(null));
        assertEquals("name", missing.getMessage());
        assertThrows(IndexOutOfBoundsException.class, () -> graph.propositionName(1));
        assertThrows(IndexOutOfBoundsException.class, () -> graph.labelContains(0, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> graph.labelContains(0, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> graph.label(2));
        assertThrows(IndexOutOfBoundsException.class, () -> graph.lower(1));
        // The two accessors of inner loops rely on the JVM's bounds check.
        assertThrows(ArrayIndexOutOfBoundsException.class, () -> graph.target(1));
        assertThrows(ArrayIndexOutOfBoundsException.class, () -> graph.hasPositiveDuration(1));
        assertFalse(graph.isClosed());
        graph.close();
        assertTrue(graph.isClosed());
    }

    @Test
    void aStateRefusedWhileGrowingTheStatesIsNotClaimed() {
        // Sixteen states fill the first capacity; the seventeenth needs more room than the limit allows.
        Budget probe = Budget.unlimited();
        DtgBuilder probeBuilder = new DtgBuilder(probe);
        for (int i = 0; i < 16; i++) {
            probeBuilder.addState();
        }
        long sixteenStates = probe.accountedMemory();
        probeBuilder.close();

        Budget budget = new Budget(Budget.NO_LIMIT, sixteenStates, Budget.NO_LIMIT, () -> 0);
        DtgBuilder builder = new DtgBuilder(budget);
        for (int i = 0; i < 16; i++) {
            builder.addState();
        }
        assertThrows(LimitExceeded.class, () -> builder.addState());
        assertEquals(16, budget.claimedStates());
        assertEquals(16, builder.stateCount());
        builder.close();
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void anEmptyBuilderDoesNotBuildOnAnInterruptedBudget() {
        Budget budget = Budget.unlimited();
        DtgBuilder builder = new DtgBuilder(budget);
        budget.interrupt();
        assertThrows(Interrupted.class, builder::build);
        assertTrue(builder.isClosed());
        assertEquals(0, budget.accountedMemory());
    }

    /**
     * Builds a graph of {@code states} states with labels given out of order, a proposition per
     * four states and six more, and {@code edges} edges out of source order.
     */
    private static Dtg script(DtgBuilder builder, int states, int edges) {
        int[] p = new int[6 + states / 4];
        for (int i = 0; i < p.length; i++) {
            p[i] = builder.proposition("proposition" + i);
        }
        for (int q = 0; q < states; q++) {
            builder.addState(p[q % p.length], p[(q * 5) % p.length], p[q % 3]);
        }
        for (int e = 0; e < edges; e++) {
            int from = (e * 7) % states;
            if (e % 5 == 0) {
                builder.addEdge(from, (e + 1) % states, Ext.of(TWO_TO_64.add(BigInteger.valueOf(e))), Ext.POS_INF);
            } else {
                builder.addEdge(from, (e + 3) % states, e % 2, e % 2 + e % 7);
            }
        }
        builder.setInitialState(0);
        return builder.build();
    }

    @Test
    void everyMemoryLimitBelowThePeakFailsCleanly() {
        long limit = 0;
        while (true) {
            Budget budget = new Budget(Budget.NO_LIMIT, limit, Budget.NO_LIMIT, () -> 0);
            DtgBuilder builder = null;
            try {
                builder = new DtgBuilder(budget);
                Dtg graph = script(builder, 40, 300);
                assertEquals(graph.accountedBytes(), budget.accountedMemory());
                graph.close();
                assertEquals(0, budget.accountedMemory());
                break;
            } catch (LimitExceeded e) {
                assertEquals(LimitExceeded.Kind.MEMORY, e.kind());
                if (builder != null) {
                    builder.close();
                }
                assertEquals(0, budget.accountedMemory(), "after a failure at the limit " + limit);
            }
            limit++;
        }
        assertTrue(limit > 1000, "the limit grew to " + limit);
    }

    @Test
    void anErrorAtAnyPollClosesTheBuilderAndGivesEverythingBack() {
        for (int failAt = 2; ; failAt++) {
            int fail = failAt;
            AtomicLong readings = new AtomicLong();
            Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Long.MAX_VALUE - 1, () -> {
                if (readings.incrementAndGet() == fail) {
                    throw new AssertionError("an injected failure");
                }
                return 0;
            });
            DtgBuilder builder = new DtgBuilder(budget);
            try {
                script(builder, 2000, 3000).close();
                assertEquals(0, budget.accountedMemory());
                assertTrue(failAt > 5, "the script polled only " + failAt + " times");
                return;
            } catch (AssertionError e) {
                assertEquals("an injected failure", e.getMessage());
                assertTrue(builder.isClosed(), "an Error closes the builder");
                assertEquals(0, budget.accountedMemory(), "after a failure at reading " + failAt);
            }
        }
    }

    @Test
    void anInterruptAtAnyPollLeavesTheBuilderUnchanged() {
        for (int interruptAt = 2; ; interruptAt++) {
            int at = interruptAt;
            AtomicLong readings = new AtomicLong();
            Budget[] holder = new Budget[1];
            Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Long.MAX_VALUE - 1, () -> {
                if (readings.incrementAndGet() == at) {
                    holder[0].interrupt();
                }
                return 0;
            });
            holder[0] = budget;
            DtgBuilder builder = new DtgBuilder(budget);
            int states = 0;
            int edges = 0;
            try {
                script(builder, 2000, 3000).close();
                return;
            } catch (Interrupted e) {
                if (!builder.isClosed()) {
                    states = builder.stateCount();
                    edges = builder.edgeCount();
                    assertEquals(states, budget.claimedStates());
                    builder.close();
                }
                assertEquals(0, budget.accountedMemory(), "after an interrupt at reading " + interruptAt);
                assertTrue(states <= 2000 && edges <= 3000);
            }
        }
    }

    @Test
    void interningPollsABoundedNumberOfTimesPerLabel() {
        // With a hash that spreads the labels, each insertion probes a few slots; a degenerate hash
        // would probe a number of slots that grows with the number of labels.
        int labels = 20_000;
        AtomicLong readings = new AtomicLong();
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Long.MAX_VALUE - 1, () -> {
            readings.incrementAndGet();
            return 0;
        });
        DtgBuilder builder = new DtgBuilder(budget);
        for (int i = 0; i < labels; i++) {
            builder.proposition("p" + i);
        }
        readings.set(0);
        for (int i = 0; i < labels; i++) {
            builder.addState(i);
        }
        assertTrue(readings.get() <= 32L * labels / Budget.POLL_INTERVAL, "readings " + readings);
        assertTrue(readings.get() >= 3L * labels / Budget.POLL_INTERVAL, "readings " + readings);
        builder.close();
    }
}
