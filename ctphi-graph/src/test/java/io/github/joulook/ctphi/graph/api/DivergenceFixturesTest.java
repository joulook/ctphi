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

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import org.junit.jupiter.api.Test;

/** The divergent states of five small graphs, worked out by hand. */
class DivergenceFixturesTest {

    @Test
    void aZeroDurationSelfLoopDoesNotDiverge() {
        Dtg graph = graph(1, edge(0, 0, 0, 0));
        assertEquals(set(1), Graphs.div(graph, Budget.unlimited()));
    }

    @Test
    void aSelfLoopThatMayTakeOneTimeUnitDiverges() {
        Dtg graph = graph(1, edge(0, 0, 0, 1));
        assertEquals(set(1, 0), Graphs.div(graph, Budget.unlimited()));
    }

    @Test
    void aPositiveEdgeIntoADeadEndDoesNotDiverge() {
        Dtg graph = graph(2, edge(0, 1, 1, 1));
        assertEquals(set(2), Graphs.div(graph, Budget.unlimited()));
    }

    @Test
    void aZeroDurationLoopBeforeADeadEndDoesNotDiverge() {
        // q0 {a} -[1,1]-> q1, q1 -[0,0]-> q1, q1 -[5,5]-> q2, and q2 has no edges.
        Dtg graph = graph(new String[][] {{"a"}, {}, {}}, edge(0, 1, 1, 1), edge(1, 1, 0, 0), edge(1, 2, 5, 5));
        assertEquals(set(3), Graphs.div(graph, Budget.unlimited()));
    }

    @Test
    void divergenceThatMustVisitAvoidedStatesIsLost() {
        // p -[0,0]-> p, p -[1,1]-> t, t -[1,1]-> t, and only t is labeled psi.
        Dtg graph = graph(new String[][] {{}, {"psi"}}, edge(0, 0, 0, 0), edge(0, 1, 1, 1), edge(1, 1, 1, 1));
        assertEquals(set(2, 0, 1), Graphs.div(graph, Budget.unlimited()));
        int psi = graph.proposition("psi").orElseThrow();
        assertEquals(set(2), Graphs.divAvoiding(graph, new int[] {psi}, Budget.unlimited()));
    }
}
