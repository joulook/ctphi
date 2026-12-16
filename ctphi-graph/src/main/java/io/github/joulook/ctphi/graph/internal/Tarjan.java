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
 * Strongly connected components by Tarjan's algorithm, with explicit stacks instead of recursion.
 * The search starts from the states in increasing order and follows the edges of each state in
 * their order, so the numbering is deterministic. Takes time linear in the number of states and
 * edges and counts one unit of work per root tried, per step of the search (an edge followed or a
 * return from a state) and per state popped.
 *
 * <p>While it runs it holds {@link #peakBytes} reserved: seven {@code int} arrays and one bit set
 * over the states. When it returns, it keeps only the component numbers and the completion order,
 * 8 bytes per state, which its owner gives back with {@link #close}.
 */
public final class Tarjan implements AutoCloseable {

    private final int[] componentOf;
    private final int[] order;
    private final int orderLength;
    private final int count;
    private final Reservation kept;

    private Tarjan(int[] componentOf, int[] order, int orderLength, int count, Reservation kept) {
        this.componentOf = componentOf;
        this.order = order;
        this.orderLength = orderLength;
        this.count = count;
        this.kept = kept;
    }

    /**
     * Returns the bytes that {@link #run} holds reserved at most, for a graph with
     * {@code stateCount} states.
     *
     * @param stateCount the number of states
     * @return 28 bytes per state and 8 bytes per started 64 states
     */
    public static long peakBytes(int stateCount) {
        return 28L * stateCount + 8 * wordCount(stateCount);
    }

    /**
     * Computes the strongly connected components of the subgraph induced by the allowed states.
     * Components are numbered in order of completion, so an edge between two components leads to
     * the smaller number.
     *
     * @param graph the graph
     * @param allowed the allowed states as a bit set, or null for all states
     * @param budget the budget that accounts the arrays
     * @param meter the meter that counts the work
     * @return the components, holding 8 bytes per state reserved
     */
    public static Tarjan run(Dtg graph, long[] allowed, Budget budget, Budget.Meter meter) {
        int n = graph.stateCount();
        Reservation all = budget.reserve(peakBytes(n));
        try {
            int[] componentOf = new int[n];
            int[] order = new int[n];
            // index[q] == 0: not yet visited; otherwise the visit number of q, from 1.
            int[] index = new int[n];
            int[] low = new int[n];
            int[] callStack = new int[n];
            int[] cursor = new int[n];
            int[] stack = new int[n];
            long[] onStack = new long[wordCount(n)];
            int counter = 0;
            int stackSize = 0;
            int orderLength = 0;
            int count = 0;
            for (int root = 0; root < n; root++) {
                meter.tick();
                if (!isSet(allowed, root)) {
                    componentOf[root] = -1;
                    continue;
                }
                if (index[root] != 0) {
                    continue;
                }
                int depth = 0;
                index[root] = low[root] = ++counter;
                stack[stackSize++] = root;
                onStack[root >>> 6] |= 1L << root;
                callStack[depth] = root;
                cursor[depth++] = graph.edgeStart(root);
                while (depth > 0) {
                    meter.tick();
                    int v = callStack[depth - 1];
                    int edge = cursor[depth - 1];
                    if (edge < graph.edgeEnd(v)) {
                        cursor[depth - 1] = edge + 1;
                        int w = graph.target(edge);
                        if (!isSet(allowed, w)) {
                            continue;
                        }
                        if (index[w] == 0) {
                            index[w] = low[w] = ++counter;
                            stack[stackSize++] = w;
                            onStack[w >>> 6] |= 1L << w;
                            callStack[depth] = w;
                            cursor[depth++] = graph.edgeStart(w);
                        } else if ((onStack[w >>> 6] & (1L << w)) != 0) {
                            low[v] = Math.min(low[v], index[w]);
                        }
                        continue;
                    }
                    depth--;
                    if (depth > 0) {
                        int parent = callStack[depth - 1];
                        low[parent] = Math.min(low[parent], low[v]);
                    }
                    if (low[v] == index[v]) {
                        int member;
                        do {
                            meter.tick();
                            member = stack[--stackSize];
                            onStack[member >>> 6] &= ~(1L << member);
                            componentOf[member] = count;
                            order[orderLength++] = member;
                        } while (member != v);
                        count++;
                    }
                }
            }
            Reservation kept = all.split(8L * n);
            boolean handedOver = false;
            try {
                Tarjan result = new Tarjan(componentOf, order, orderLength, count, kept);
                handedOver = true;
                return result;
            } finally {
                if (!handedOver) {
                    kept.close();
                }
            }
        } finally {
            all.close();
        }
    }

    /**
     * Returns the component of each state: a number from 0 to {@code count() - 1} for an allowed
     * state, and -1 for any other state. The array is owned by this object.
     *
     * @return the components by state
     */
    public int[] componentOf() {
        return componentOf;
    }

    /**
     * Moves the reservation of {@link #componentOf()}, 4 bytes per state, to a new owner.
     *
     * @return the reservation of the component numbers
     */
    public Reservation takeComponentOf() {
        return kept.split(4L * componentOf.length);
    }

    /**
     * Returns the allowed states in order of completion of their components; the states of one
     * component are consecutive. Only the first {@link #orderLength()} entries are used. The array
     * is owned by this object.
     *
     * @return the states in order of completion
     */
    public int[] order() {
        return order;
    }

    /**
     * Returns the number of allowed states, the used length of {@link #order()}.
     *
     * @return the number of allowed states
     */
    public int orderLength() {
        return orderLength;
    }

    /**
     * Returns the number of components.
     *
     * @return the number of components
     */
    public int count() {
        return count;
    }

    /** Gives back the bytes still held. */
    @Override
    public void close() {
        kept.close();
    }

    /**
     * Returns the number of {@code long} words of a bit set over {@code bits} bits.
     *
     * @param bits the number of bits
     * @return the number of words
     */
    static int wordCount(int bits) {
        return (int) (((long) bits + 63) >>> 6);
    }

    /**
     * Returns whether bit {@code state} of {@code set} is set; a null set contains every state.
     *
     * @param set a bit set, or null
     * @param state a state
     * @return true if the state is in the set
     */
    static boolean isSet(long[] set, int state) {
        return set == null || (set[state >>> 6] & (1L << state)) != 0;
    }
}
