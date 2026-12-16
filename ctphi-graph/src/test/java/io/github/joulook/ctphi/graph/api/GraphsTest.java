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

import static io.github.joulook.ctphi.graph.api.TestGraphs.INF;
import static io.github.joulook.ctphi.graph.api.TestGraphs.edge;
import static io.github.joulook.ctphi.graph.api.TestGraphs.graph;
import static io.github.joulook.ctphi.graph.api.TestGraphs.set;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgBuilder;
import io.github.joulook.ctphi.core.api.Ext;
import java.math.BigInteger;
import org.junit.jupiter.api.Test;

/** Tests reachability, components and the three forms of divergence on small and wide graphs. */
class GraphsTest {

    @Test
    void componentsAreNumberedInOrderOfCompletion() {
        // {0, 1} and {2, 3} are cycles; 1 -> 2 joins them; 4 is alone and reached from nothing.
        Dtg graph = graph(5, edge(0, 1, 0, 0), edge(1, 0, 0, 0), edge(1, 2, 0, 0), edge(2, 3, 0, 0),
                edge(3, 2, 0, 0), edge(4, 4, 0, 0));
        Components components = Graphs.scc(graph, Budget.unlimited());
        assertEquals(3, components.count());
        assertEquals(5, components.stateCount());
        int[] expected = {1, 1, 0, 0, 2};
        for (int q = 0; q < expected.length; q++) {
            assertEquals(expected[q], components.component(q), "component of " + q);
        }
    }

    @Test
    void reachFollowsEdgesForward() {
        Dtg graph = graph(4, edge(0, 1, 0, 0), edge(1, 2, 3, INF), edge(3, 0, 1, 1));
        assertEquals(set(4, 0, 1, 2), Graphs.reach(graph, set(4, 0), Budget.unlimited()));
        assertEquals(set(4, 2), Graphs.reach(graph, set(4, 2), Budget.unlimited()));
        assertEquals(set(4), Graphs.reach(graph, set(4), Budget.unlimited()));
        assertThrows(IllegalArgumentException.class, () -> Graphs.reach(graph, set(3), Budget.unlimited()));
    }

    @Test
    void theEmptyGraphHasNothing() {
        Dtg graph = graph(0);
        assertEquals(0, Graphs.scc(graph, Budget.unlimited()).count());
        assertEquals(set(0), Graphs.div(graph, Budget.unlimited()));
        assertEquals(set(0), Graphs.divIn(graph, set(0), Budget.unlimited()));
        assertEquals(set(0), Graphs.reach(graph, set(0), Budget.unlimited()));
    }

    @Test
    void aComponentWithOnlyZeroDurationEdgesDoesNotDiverge() {
        // 0 <-> 1 with [0,0], an unbounded edge out of the component, and a [0,1] edge into a [0,0] loop.
        Dtg graph = graph(4, edge(0, 1, 0, 0), edge(1, 0, 0, 0), edge(1, 2, 0, INF), edge(0, 3, 0, 1),
                edge(3, 3, 0, 0));
        assertEquals(set(4), Graphs.div(graph, Budget.unlimited()));
    }

    @Test
    void anyPositiveEdgeInsideAComponentMakesItsPredecessorsDiverge() {
        // 0 -> 1 -> 2 -> 1, where only 2 -> 1 may take time; 3 is reached from 2 but not back.
        Dtg graph = graph(4, edge(0, 1, 0, 0), edge(1, 2, 0, 0), edge(2, 1, 4, INF), edge(2, 3, 9, 9));
        assertEquals(set(4, 0, 1, 2), Graphs.div(graph, Budget.unlimited()));
    }

    @Test
    void endpointsBeyondLongArePositive() {
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        int q = builder.addState();
        builder.addEdge(q, q, Ext.ZERO, Ext.of(BigInteger.ONE.shiftLeft(70)));
        builder.setInitialState(q);
        assertEquals(set(1, 0), Graphs.div(builder.build(), Budget.unlimited()));
    }

    @Test
    void divAvoidingIgnoresLabeledStates() {
        // A positive cycle 1 <-> 2 through x-labeled 2, and a positive self-loop on 3 reached from 1.
        Dtg graph = graph(new String[][] {{}, {"y"}, {"x", "y"}, {}}, edge(0, 1, 0, 0), edge(1, 2, 1, 1),
                edge(2, 1, 1, 1), edge(1, 3, 0, 0), edge(3, 3, 2, 2));
        int x = graph.proposition("x").orElseThrow();
        int y = graph.proposition("y").orElseThrow();
        Budget budget = Budget.unlimited();
        assertEquals(set(4, 0, 1, 2, 3), Graphs.div(graph, budget));
        assertEquals(set(4, 0, 1, 3), Graphs.divAvoiding(graph, new int[] {x}, budget));
        assertEquals(set(4, 3), Graphs.divAvoiding(graph, new int[] {y, x, y}, budget));
        assertEquals(Graphs.div(graph, budget), Graphs.divAvoiding(graph, new int[0], budget));
        assertThrows(IllegalArgumentException.class, () -> Graphs.divAvoiding(graph, new int[] {2}, budget));
        assertThrows(IllegalArgumentException.class, () -> Graphs.divAvoiding(graph, new int[] {-1}, budget));
    }

    @Test
    void divInKeepsThePathInsideTheGivenStates() {
        Dtg graph = graph(4, edge(0, 1, 0, 0), edge(1, 2, 0, 0), edge(2, 2, 1, 1), edge(3, 2, 0, 0));
        Budget budget = Budget.unlimited();
        assertEquals(set(4, 0, 1, 2, 3), Graphs.div(graph, budget));
        assertEquals(set(4, 1, 2), Graphs.divIn(graph, set(4, 1, 2), budget));
        assertEquals(set(4), Graphs.divIn(graph, set(4, 0, 1, 3), budget));
        assertEquals(set(4, 2, 3), Graphs.divIn(graph, set(4, 0, 2, 3), budget));
        assertThrows(IllegalArgumentException.class, () -> Graphs.divIn(graph, set(5), budget));
    }

    @Test
    void manyEdgesIntoOneStateAreHandledInLinearTime() {
        int n = 200_000;
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        for (int q = 0; q < n; q++) {
            builder.addState();
        }
        for (int q = 1; q < n; q++) {
            builder.addEdge(q, 0, 0, 0);
            builder.addEdge(0, q, 0, 0);
        }
        builder.addEdge(0, 0, 1, 1);
        builder.setInitialState(0);
        Dtg graph = builder.build();
        Budget budget = Budget.unlimited();
        assertEquals(1, Graphs.scc(graph, budget).count());
        assertEquals(n, Graphs.div(graph, budget).size());
        assertEquals(n, Graphs.reach(graph, set(n, n - 1), budget).size());
    }

    @Test
    void stateSetsListAndCompareTheirMembers() {
        StateSet set = set(130, 129, 0, 64, 64);
        assertArrayEquals(new int[] {0, 64, 129}, set.toArray());
        assertEquals(3, set.size());
        assertEquals(64, set.nextState(1));
        assertEquals(-1, set.nextState(130));
        assertEquals(-1, set.nextState(Integer.MAX_VALUE));
        assertEquals("{0, 64, 129}", set.toString());
        assertEquals(set(130, 0, 64, 129), set);
        assertEquals(set(130, 0, 64, 129).hashCode(), set.hashCode());
        assertFalse(set.equals(set(131, 0, 64, 129)));
        assertThrows(IllegalArgumentException.class, () -> set(3, 3));
        assertThrows(IndexOutOfBoundsException.class, () -> set.contains(130));
    }

    @Test
    void graphOperationsRefuseNullArgumentsByName() {
        Dtg graph = graph(2, edge(0, 1, 1, 1));
        StateSet states = set(2, 0);
        Budget budget = Budget.unlimited();
        assertEquals("graph",
                assertThrows(NullPointerException.class, () -> Graphs.reach(null, states, budget)).getMessage());
        assertEquals("from",
                assertThrows(NullPointerException.class, () -> Graphs.reach(graph, null, budget)).getMessage());
        assertEquals("budget",
                assertThrows(NullPointerException.class, () -> Graphs.reach(graph, states, null)).getMessage());
        assertEquals("graph", assertThrows(NullPointerException.class, () -> Graphs.scc(null, budget)).getMessage());
        assertEquals("budget", assertThrows(NullPointerException.class, () -> Graphs.scc(graph, null)).getMessage());
        assertEquals("graph", assertThrows(NullPointerException.class, () -> Graphs.div(null, budget)).getMessage());
        assertEquals("budget", assertThrows(NullPointerException.class, () -> Graphs.div(graph, null)).getMessage());
        int[] none = {};
        assertEquals("graph",
                assertThrows(NullPointerException.class, () -> Graphs.divAvoiding(null, none, budget)).getMessage());
        assertEquals("propositions",
                assertThrows(NullPointerException.class, () -> Graphs.divAvoiding(graph, null, budget)).getMessage());
        assertEquals("budget",
                assertThrows(NullPointerException.class, () -> Graphs.divAvoiding(graph, none, null)).getMessage());
        assertEquals("graph",
                assertThrows(NullPointerException.class, () -> Graphs.divIn(null, states, budget)).getMessage());
        assertEquals("states",
                assertThrows(NullPointerException.class, () -> Graphs.divIn(graph, null, budget)).getMessage());
        assertEquals("budget",
                assertThrows(NullPointerException.class, () -> Graphs.divIn(graph, states, null)).getMessage());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void stateSetsRefuseNullArgumentsByName() {
        Budget budget = Budget.unlimited();
        StateSet states = StateSet.of(budget, 2, 0);
        long held = budget.accountedMemory();
        assertEquals("budget", assertThrows(NullPointerException.class, () -> StateSet.of(null, 2, 0)).getMessage());
        assertEquals("states",
                assertThrows(NullPointerException.class, () -> StateSet.of(budget, 2, (int[]) null)).getMessage());
        long[] words = {1};
        assertEquals("budget",
                assertThrows(NullPointerException.class, () -> StateSet.fromWords(null, 2, words)).getMessage());
        assertEquals("words",
                assertThrows(NullPointerException.class, () -> StateSet.fromWords(budget, 2, null)).getMessage());
        assertEquals("budget",
                assertThrows(NullPointerException.class, () -> StateSet.matching(null, 2, q -> true)).getMessage());
        assertEquals("predicate",
                assertThrows(NullPointerException.class, () -> StateSet.matching(budget, 2, null)).getMessage());
        assertEquals("other",
                assertThrows(NullPointerException.class, () -> states.intersection(null, budget)).getMessage());
        assertEquals("budget",
                assertThrows(NullPointerException.class, () -> states.intersection(states, null)).getMessage());
        assertEquals("other", assertThrows(NullPointerException.class, () -> states.union(null, budget)).getMessage());
        assertEquals("budget", assertThrows(NullPointerException.class, () -> states.union(states, null)).getMessage());
        assertEquals("budget", assertThrows(NullPointerException.class, () -> states.complement(null)).getMessage());
        assertFalse(states.equals(null));
        assertEquals(held, budget.accountedMemory());
    }
}
