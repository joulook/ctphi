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

package io.github.joulook.ctphi.frontend.api;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.frontend.internal.Composition;
import io.github.joulook.ctphi.frontend.internal.Construction;

/**
 * Builds the composed graph of a network of timed automata: the discrete timed graph of its reachable
 * states.
 *
 * <h2>States</h2>
 *
 * <p>A state has a location of each automaton, a value of each clock of the network, and the events of
 * the step that led to it. The start has the initial locations, the value 0 for every clock, and no
 * event. A clock counts up to its cap, one more than the largest constant that any guard or invariant
 * of the network compares it with, also one that is never reached; a clock that is compared with
 * nothing has the cap 1. All values from the cap on satisfy the same constraints.
 *
 * <h2>Edges</h2>
 *
 * <ul>
 *   <li>A <em>tick</em>, of duration 1, adds 1 to every clock below its cap. It is possible if the clocks
 *       then satisfy the invariants of all locations. Its target has no event.
 *   <li>A <em>step</em>, of duration 0, takes one edge without a channel, or a sending and a receiving
 *       edge of two different automata on one channel. The guards must hold before the step, and the
 *       invariants of the new locations after its resets. Its target has the events that the edges emit.
 * </ul>
 *
 * <p>Nothing else moves: independent edges of two automata are two steps, one after the other. An edge
 * on a channel without a partner never moves. A state from which nothing is possible has no edge.
 *
 * <h2>Labels</h2>
 *
 * <p>A state is labeled with its events, the names of its locations, and the propositions of its
 * locations. The name of a location is its text, or for a numbered location the name of its automaton,
 * {@code @} and the number. The propositions of the graph are numbered in this order: the events of
 * the network, the locations automaton by automaton, the propositions of the network; also those that
 * no state has.
 *
 * <h2>Order</h2>
 *
 * <p>The start is state 0, and the states are numbered in the order of a breadth-first search. The edges
 * of a state are found in this order: the tick; then for each automaton and each of its edges, in their
 * order, the step of that edge, if it has no channel, or if it sends, its steps with each other automaton
 * and each receiving edge of that one, in their order. Steps of one state with the same target are one
 * edge of the graph, which stands at the place of the first and keeps all as its origins. A tick and a
 * step with the same target are two edges.
 *
 * <p>So the numbers depend on the order of the automata and of the edges of each, and on nothing else.
 */
public final class NetworkComposer {

    private NetworkComposer() {
    }

    /**
     * Returns the composed graph of a network. The network is only read: the caller still closes it,
     * before or after the result, and the caller closes the result.
     *
     * <p>Every state is claimed from the budget when it is found, so that the state limit holds during
     * the search. If the clocks violate the invariant of the initial locations at the start, that is no
     * failure: see {@link ComposedGraph#invalidStart}, one state is claimed. When the method throws, it has
     * given back all memory it reserved; claimed states stay claimed.
     *
     * @param network the network
     * @param budget the budget
     * @return the composed graph
     * @throws NullPointerException if an argument is null
     * @throws IllegalStateException if the network is closed
     * @throws IllegalArgumentException if a name is that of two of these: an event, a location, a
     *     proposition of a location
     * @throws LimitExceeded if a limit of the budget is reached, or the graph, its origins or the
     *     network exceed the largest number of states, edges or numbers that one array can hold
     * @throws Interrupted if the budget is interrupted
     */
    public static ComposedGraph compose(Network network, Budget budget) {
        if (network == null) {
            throw new NullPointerException("network");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (network.isClosed()) {
            throw new IllegalStateException("the network is closed");
        }
        try (Composition composition = new Composition(network, budget, budget.meter())) {
            composition.run();
            Construction.before("composed graph");
            ComposedGraph result = new ComposedGraph(composition, network.eventCount());
            composition.handOver();
            return result;
        }
    }
}
