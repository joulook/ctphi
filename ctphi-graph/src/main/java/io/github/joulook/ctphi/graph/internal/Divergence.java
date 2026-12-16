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


package io.github.joulook.ctphi.graph.internal;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.Reservation;

/**
 * Divergence within a set of allowed states: the states from which some infinite path stays among
 * the allowed states and takes infinitely many edges that admit a positive duration. Such a path
 * exists from a state exactly when the state reaches, among the allowed states, a strongly connected
 * component of the allowed states that contains an edge with upper endpoint at least 1 or infinite.
 * Takes time linear in the number of states and edges.
 */
public final class Divergence {

    private Divergence() {
    }

    /**
     * Returns the bytes that {@link #compute} holds reserved at most, for a graph with
     * {@code stateCount} states: those of {@link Tarjan}.
     *
     * @param stateCount the number of states
     * @return the number of bytes
     */
    public static long peakBytes(int stateCount) {
        return Tarjan.peakBytes(stateCount);
    }

    /**
     * Sets in {@code divergent} the divergent states of the subgraph induced by the allowed states.
     * Gives back all bytes it reserves before it returns or throws.
     *
     * @param graph the graph
     * @param allowed the allowed states as a bit set, or null for all states
     * @param divergent a clear bit set over the states, to fill
     * @param budget the budget that accounts the arrays
     * @param meter the meter that counts the work
     */
    public static void compute(Dtg graph, long[] allowed, long[] divergent, Budget budget, Budget.Meter meter) {
        try (Tarjan components = Tarjan.run(graph, allowed, budget, meter)) {
            int[] componentOf = components.componentOf();
            int[] order = components.order();
            // Bit c is set if component c reaches a component with a positive edge. An edge between
            // two components leads to a smaller number, so components are decided in increasing order.
            Reservation reachingBytes = budget.reserve(8L * Tarjan.wordCount(components.count()));
            try {
                long[] reaching = new long[Tarjan.wordCount(components.count())];
                int start = 0;
                while (start < components.orderLength()) {
                    int component = componentOf[order[start]];
                    int end = start;
                    boolean reaches = false;
                    while (end < components.orderLength() && componentOf[order[end]] == component) {
                        meter.tick();
                        int state = order[end++];
                        for (int edge = graph.edgeStart(state); !reaches && edge < graph.edgeEnd(state); edge++) {
                            meter.tick();
                            int target = componentOf[graph.target(edge)];
                            if (target == component) {
                                reaches = graph.hasPositiveDuration(edge);
                            } else if (target >= 0) {
                                reaches = (reaching[target >>> 6] & (1L << target)) != 0;
                            }
                        }
                    }
                    if (reaches) {
                        reaching[component >>> 6] |= 1L << component;
                        for (int i = start; i < end; i++) {
                            meter.tick();
                            divergent[order[i] >>> 6] |= 1L << order[i];
                        }
                    }
                    start = end;
                }
            } finally {
                reachingBytes.close();
            }
        }
    }
}
