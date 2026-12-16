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

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgBuilder;

/** Small graphs for the tests, written as edge lists. */
final class TestGraphs {

    /** The upper endpoint that stands for infinity in an edge list. */
    static final long INF = -1;

    private TestGraphs() {
    }

    /**
     * Returns a graph with {@code stateCount} unlabeled states, initial state 0, and the given
     * edges, each {@code {from, to, lower, upper}} with {@link #INF} for an infinite upper endpoint.
     */
    static Dtg graph(int stateCount, long[]... edges) {
        return graph(new String[stateCount][0], edges);
    }

    /**
     * Returns a graph whose state q is labeled with the propositions {@code labels[q]}, with initial
     * state 0 and the given edges, as in {@link #graph(int, long[]...)}.
     */
    static Dtg graph(String[][] labels, long[]... edges) {
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        for (String[] label : labels) {
            int[] propositions = new int[label.length];
            for (int i = 0; i < label.length; i++) {
                propositions[i] = builder.proposition(label[i]);
            }
            builder.addState(propositions);
        }
        for (long[] edge : edges) {
            if (edge[3] == INF) {
                builder.addUnboundedEdge((int) edge[0], (int) edge[1], edge[2]);
            } else {
                builder.addEdge((int) edge[0], (int) edge[1], edge[2], edge[3]);
            }
        }
        if (labels.length > 0) {
            builder.setInitialState(0);
        }
        return builder.build();
    }

    /** Returns the set of the given states of a graph with {@code stateCount} states, on an unlimited budget. */
    static StateSet set(int stateCount, int... states) {
        return StateSet.of(Budget.unlimited(), stateCount, states);
    }

    /** Returns the edge {@code from -[lower, upper]-> to}. */
    static long[] edge(int from, int to, long lower, long upper) {
        return new long[] {from, to, lower, upper};
    }
}
