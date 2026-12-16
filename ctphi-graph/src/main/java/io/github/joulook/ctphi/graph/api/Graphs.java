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
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.graph.internal.Divergence;
import io.github.joulook.ctphi.graph.internal.Reachability;
import io.github.joulook.ctphi.graph.internal.Tarjan;
import java.util.function.Consumer;

/**
 * Reachability, strongly connected components and divergence on a {@link Dtg}.
 *
 * <p>A state <em>diverges</em> if some infinite path from it takes infinitely many edges that admit
 * a positive duration, that is, edges whose upper endpoint is at least 1 or infinite; along such a
 * path time can grow beyond every bound.
 *
 * <p>Every method follows the contract of {@link Budget}: it polls on entry and counts its work, so
 * it raises {@link Interrupted} or {@link LimitExceeded} at once on an interrupted or expired budget
 * and otherwise at the next poll of its meter. It takes time linear in the number of states and edges
 * (plus, for {@link #divAvoiding}, the number of propositions and the total size of the distinct
 * labels) and uses no recursion. With n states, p propositions and l distinct labels, and w, wp
 * and wl the numbers of 64-bit words of bit sets over n, p and l elements, it holds at most these
 * bytes reserved at once, apart from the graph:
 *
 * <table class="striped">
 *   <caption>Peak accounted bytes</caption>
 *   <thead><tr><th>method</th><th>peak</th><th>kept by the result</th></tr></thead>
 *   <tbody>
 *     <tr><td>{@link #reach}</td><td>4n + 8w</td><td>8w</td></tr>
 *     <tr><td>{@link #scc}</td><td>28n + 8w</td><td>4n</td></tr>
 *     <tr><td>{@link #div}, {@link #divIn}</td><td>28n + 16w</td><td>8w</td></tr>
 *     <tr><td>{@link #divAvoiding}</td><td>16w + max(28n + 8w, 8wp + 8wl)</td><td>8w</td></tr>
 *   </tbody>
 * </table>
 *
 * <p>The result is {@link io.github.joulook.ctphi.core.api.Accounted} with the given budget and has
 * one holder, which closes it. Every method refuses a closed graph or set with
 * {@link IllegalStateException} on entry.
 */
public final class Graphs {

    private Graphs() {
    }

    /**
     * Returns the states reachable from {@code from}, including the members of {@code from}.
     *
     * @param graph the graph
     * @param from the start states
     * @param budget the budget
     * @return the reachable states
     * @throws NullPointerException if {@code graph}, {@code from} or {@code budget} is null
     * @throws IllegalArgumentException if {@code from} is not a set of states of {@code graph}
     * @throws IllegalStateException if {@code graph} or {@code from} is closed
     * @throws LimitExceeded if the budget is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     */
    public static StateSet reach(Dtg graph, StateSet from, Budget budget) {
        if (graph == null) {
            throw new NullPointerException("graph");
        }
        if (from == null) {
            throw new NullPointerException("from");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        checkStates(graph, from);
        Budget.Meter meter = budget.meter();
        return compute(graph, budget, result -> Reachability.forward(graph, from.words(), result, budget, meter));
    }

    /**
     * Returns the strongly connected components. They are numbered so that an edge between two
     * components leads to the smaller number; the search starts from the states in increasing order
     * and follows the edges of each state in their order, so the numbering is deterministic.
     *
     * @param graph the graph
     * @param budget the budget
     * @return the components
     * @throws NullPointerException if {@code graph} or {@code budget} is null
     * @throws IllegalStateException if {@code graph} is closed
     * @throws LimitExceeded if the budget is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     */
    public static Components scc(Dtg graph, Budget budget) {
        if (graph == null) {
            throw new NullPointerException("graph");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        checkOpen(graph);
        Budget.Meter meter = budget.meter();
        try (Tarjan components = Tarjan.run(graph, null, budget, meter)) {
            Reservation storage = components.takeComponentOf();
            boolean handedOver = false;
            try {
                Components result = new Components(components.count(), components.componentOf(), storage);
                handedOver = true;
                return result;
            } finally {
                if (!handedOver) {
                    storage.close();
                }
            }
        }
    }

    /**
     * Returns the divergent states.
     *
     * @param graph the graph
     * @param budget the budget
     * @return the states from which some path takes infinitely many edges of positive duration
     * @throws NullPointerException if {@code graph} or {@code budget} is null
     * @throws IllegalStateException if {@code graph} is closed
     * @throws LimitExceeded if the budget is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     */
    public static StateSet div(Dtg graph, Budget budget) {
        if (graph == null) {
            throw new NullPointerException("graph");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        checkOpen(graph);
        Budget.Meter meter = budget.meter();
        return compute(graph, budget, result -> Divergence.compute(graph, null, result, budget, meter));
    }

    /**
     * Returns the states from which some path diverges without visiting a state labeled with any
     * of the given propositions: the divergent states of the subgraph induced by the states whose
     * label contains none of them. Each distinct label is scanned once; the given array is scanned
     * twice, so repetitions cost time.
     *
     * @param graph the graph
     * @param propositions the propositions to avoid; repetitions are ignored
     * @param budget the budget
     * @return the divergent states that avoid the propositions
     * @throws NullPointerException if {@code graph}, {@code propositions} or {@code budget} is null
     * @throws IllegalArgumentException if a number is not a proposition of {@code graph}
     * @throws IllegalStateException if {@code graph} is closed
     * @throws LimitExceeded if the budget is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     */
    public static StateSet divAvoiding(Dtg graph, int[] propositions, Budget budget) {
        if (graph == null) {
            throw new NullPointerException("graph");
        }
        if (propositions == null) {
            throw new NullPointerException("propositions");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        checkOpen(graph);
        Budget.Meter meter = budget.meter();
        for (int proposition : propositions) {
            meter.tick();
            if (proposition < 0 || proposition >= graph.propositionCount()) {
                throw new IllegalArgumentException(proposition + " is not a proposition of the graph");
            }
        }
        int n = graph.stateCount();
        StateSet result = StateSet.ofEmpty(budget, n);
        boolean done = false;
        try {
            Reservation allowedBytes = budget.reserve(StateSet.bytes(n));
            try {
                long[] allowed = new long[StateSet.wordCount(n)];
                markAvoidingStates(graph, propositions, allowed, budget, meter);
                Divergence.compute(graph, allowed, result.words(), budget, meter);
            } finally {
                allowedBytes.close();
            }
            done = true;
            return result;
        } finally {
            if (!done) {
                result.close();
            }
        }
    }

    /** Sets in {@code allowed} the states whose label contains none of {@code propositions}. */
    private static void markAvoidingStates(Dtg graph, int[] propositions, long[] allowed, Budget budget,
            Budget.Meter meter) {
        int labels = graph.labelCount();
        long tableBytes = 8L * (StateSet.wordCount(graph.propositionCount()) + StateSet.wordCount(labels));
        Reservation tables = budget.reserve(tableBytes);
        try {
            long[] avoided = new long[StateSet.wordCount(graph.propositionCount())];
            for (int proposition : propositions) {
                meter.tick();
                avoided[proposition >>> 6] |= 1L << proposition;
            }
            // Bit l is set if label l contains no avoided proposition.
            long[] avoiding = new long[StateSet.wordCount(labels)];
            for (int label = 0; label < labels; label++) {
                meter.tick();
                boolean clear = true;
                for (int i = 0, size = graph.labelSize(label); clear && i < size; i++) {
                    meter.tick();
                    int proposition = graph.labelElement(label, i);
                    clear = (avoided[proposition >>> 6] & (1L << proposition)) == 0;
                }
                if (clear) {
                    avoiding[label >>> 6] |= 1L << label;
                }
            }
            for (int q = 0; q < graph.stateCount(); q++) {
                meter.tick();
                int label = graph.label(q);
                if ((avoiding[label >>> 6] & (1L << label)) != 0) {
                    allowed[q >>> 6] |= 1L << q;
                }
            }
        } finally {
            tables.close();
        }
    }

    /**
     * Returns the states from which some path diverges while it stays in {@code states}: the
     * divergent states of the subgraph induced by {@code states}.
     *
     * @param graph the graph
     * @param states the states the path must stay in
     * @param budget the budget
     * @return the divergent states of the subgraph
     * @throws NullPointerException if {@code graph}, {@code states} or {@code budget} is null
     * @throws IllegalArgumentException if {@code states} is not a set of states of {@code graph}
     * @throws IllegalStateException if {@code graph} or {@code states} is closed
     * @throws LimitExceeded if the budget is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     */
    public static StateSet divIn(Dtg graph, StateSet states, Budget budget) {
        if (graph == null) {
            throw new NullPointerException("graph");
        }
        if (states == null) {
            throw new NullPointerException("states");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        checkStates(graph, states);
        Budget.Meter meter = budget.meter();
        return compute(graph, budget, result -> Divergence.compute(graph, states.words(), result, budget, meter));
    }

    /** Fills a new, empty set of states of {@code graph} with {@code fill}; closes it if that fails. */
    private static StateSet compute(Dtg graph, Budget budget, Consumer<long[]> fill) {
        StateSet result = StateSet.ofEmpty(budget, graph.stateCount());
        boolean done = false;
        try {
            fill.accept(result.words());
            done = true;
            return result;
        } finally {
            if (!done) {
                result.close();
            }
        }
    }

    private static void checkOpen(Dtg graph) {
        if (graph.isClosed()) {
            throw new IllegalStateException("the graph is closed");
        }
    }

    private static void checkStates(Dtg graph, StateSet states) {
        checkOpen(graph);
        states.checkOpen();
        if (states.stateCount() != graph.stateCount()) {
            throw new IllegalArgumentException("a set of states of a graph with " + states.stateCount()
                    + " states, but the graph has " + graph.stateCount());
        }
    }
}
