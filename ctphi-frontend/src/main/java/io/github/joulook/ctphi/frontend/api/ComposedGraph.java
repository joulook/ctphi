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

import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.frontend.internal.Composition;
import io.github.joulook.ctphi.frontend.internal.IntBlocks;
import java.util.Objects;

/**
 * The graph that {@link NetworkComposer} builds from a network, with the locations and clock values of
 * its states and the edges of the network that each of its edges comes from. Immutable. It refers to the
 * automata, locations, clocks and edges of the network by their numbers and does not hold the network.
 *
 * <p>The events of a state are the propositions of its label below {@link #eventCount}.
 *
 * <p>An edge of the graph is a tick, or a step with one or more <em>origins</em>: each one an edge without
 * a channel, or a pair of a sending and a receiving edge. To visit them:
 *
 * <pre>{@code
 * for (int origin = composed.firstOrigin(edge); origin >= 0; origin = composed.nextOrigin(edge, origin)) {
 *     // composed.automatonOf(origin), composed.edgeOf(origin), ...
 * }
 * }</pre>
 *
 * <p>The object accounts its memory and that of its graph; {@link #close} gives back both. Accessors do
 * not check whether it is closed. They do not poll, and take constant time, or time logarithmic in the
 * number of automata for the automaton and the edge of an origin.
 */
public final class ComposedGraph implements Accounted {

    private static final int ORIGIN = 3;

    private final Dtg graph;
    private final Reservation storage;
    /** Per state its locations, its clock values, and one number without a meaning here. */
    private final IntBlocks rows;
    /** The last origin of each edge, or -1 for a tick. */
    private final IntBlocks lastOrigins;
    /** Per origin its first edge, its receiving edge or -1, and the next origin; after the last comes the first. */
    private final IntBlocks origins;
    /** The number of the first edge of each automaton among those of all, and the number of all. */
    private final int[] firstEdges;
    private final int[] caps;
    private final int automatonCount;
    private final int clockCount;
    private final int eventCount;
    private final boolean invalidStart;
    private final boolean closedConstraints;

    /**
     * Takes the results of a composition. The caller hands them over after this returns.
     *
     * @param composition the composition, finished
     * @param eventCount the number of events of the network
     */
    ComposedGraph(Composition composition, int eventCount) {
        this.graph = composition.graph();
        this.storage = composition.kept();
        this.rows = composition.rows();
        this.lastOrigins = composition.lastOrigins();
        this.origins = composition.origins();
        this.firstEdges = composition.firstEdges();
        this.caps = composition.caps();
        this.automatonCount = firstEdges.length - 1;
        this.clockCount = caps.length;
        this.eventCount = eventCount;
        this.invalidStart = composition.invalidStart();
        this.closedConstraints = composition.closedConstraints();
    }

    /**
     * Returns the graph. This object holds it: the caller must not close it, and it is closed with
     * this object.
     *
     * @return the graph
     */
    public Dtg graph() {
        return graph;
    }

    /**
     * Returns the number of events of the network. They are the propositions of the graph below it.
     *
     * @return the number
     */
    public int eventCount() {
        return eventCount;
    }

    /**
     * Returns whether the clock values 0 violate the invariant of the initial locations. The graph then
     * has one state, with an empty label, and no edge, and still every proposition.
     *
     * @return true if the start is invalid
     */
    public boolean invalidStart() {
        return invalidStart;
    }

    /**
     * Returns whether the constraints of the network are closed: no guard has a negation, {@code <} or
     * {@code >}, and no invariant has {@code <}, in any automaton, as written. The constants {@code true}
     * and {@code false} are closed.
     *
     * @return true if they are closed
     */
    public boolean closedConstraints() {
        return closedConstraints;
    }

    /**
     * Returns the number of automata of the network.
     *
     * @return the number
     */
    public int automatonCount() {
        return automatonCount;
    }

    /**
     * Returns the number of clocks of the network.
     *
     * @return the number
     */
    public int clockCount() {
        return clockCount;
    }

    /**
     * Returns the location of an automaton in a state.
     *
     * @param state the number of the state
     * @param automaton the index of the automaton
     * @return the number of the location in the automaton
     * @throws IllegalStateException if the start is invalid
     * @throws IndexOutOfBoundsException if there is no such state or automaton
     */
    public int location(int state, int automaton) {
        return number(state, Objects.checkIndex(automaton, automatonCount));
    }

    /**
     * Returns the value of a clock in a state. The value {@link #clockCap} stands for itself and all
     * larger ones.
     *
     * @param state the number of the state
     * @param clock the number of the clock in the network
     * @return the value, at most the cap
     * @throws IllegalStateException if the start is invalid
     * @throws IndexOutOfBoundsException if there is no such state or clock
     */
    public int clockValue(int state, int clock) {
        return number(state, automatonCount + Objects.checkIndex(clock, clockCount));
    }

    private int number(int state, int at) {
        if (invalidStart) {
            throw new IllegalStateException("the start is invalid, so its state has no locations and clock values");
        }
        return rows.get(Objects.checkIndex(state, graph.stateCount()) * (automatonCount + clockCount + 1L) + at);
    }

    /**
     * Returns the largest value of a clock: one more than the largest constant compared with it in the
     * network, but at most 2<sup>31</sup> - 1, which no clock of a graph reaches.
     *
     * @param clock the number of the clock in the network
     * @return the cap, at least 1
     * @throws IndexOutOfBoundsException if there is no such clock
     */
    public int clockCap(int clock) {
        return caps[clock];
    }

    /**
     * Returns whether an edge is a tick. Otherwise it is a step.
     *
     * @param edge the number of the edge in the graph
     * @return true for a tick
     * @throws IndexOutOfBoundsException if there is no such edge
     */
    public boolean isTick(int edge) {
        return lastOrigin(edge) < 0;
    }

    /**
     * Returns the first origin of an edge.
     *
     * @param edge the number of the edge in the graph
     * @return the number of the origin; -1 for a tick
     * @throws IndexOutOfBoundsException if there is no such edge
     */
    public int firstOrigin(int edge) {
        int last = lastOrigin(edge);
        return last < 0 ? -1 : origins.get(ORIGIN * (long) last + 2);
    }

    /**
     * Returns the origin of an edge that follows another one.
     *
     * @param edge the number of the edge in the graph
     * @param origin the number of an origin of that edge
     * @return the number of the next origin; -1 after the last
     * @throws IndexOutOfBoundsException if there is no such edge or origin
     */
    public int nextOrigin(int edge, int origin) {
        int next = origin(origin, 2);
        return origin == lastOrigin(edge) ? -1 : next;
    }

    /**
     * Returns the automaton of the edge without a channel, or of the sending edge, of an origin.
     *
     * @param origin the number of the origin
     * @return the index of the automaton
     * @throws IndexOutOfBoundsException if there is no such origin
     */
    public int automatonOf(int origin) {
        return owner(origin(origin, 0));
    }

    /**
     * Returns the edge without a channel, or the sending edge, of an origin.
     *
     * @param origin the number of the origin
     * @return the number of the edge in the automaton {@link #automatonOf}
     * @throws IndexOutOfBoundsException if there is no such origin
     */
    public int edgeOf(int origin) {
        return edgeInOwner(origin(origin, 0));
    }

    /**
     * Returns the automaton of the receiving edge of an origin.
     *
     * @param origin the number of the origin
     * @return the index of the automaton; -1 if the origin is an edge without a channel
     * @throws IndexOutOfBoundsException if there is no such origin
     */
    public int partnerAutomatonOf(int origin) {
        int edge = origin(origin, 1);
        return edge < 0 ? -1 : owner(edge);
    }

    /**
     * Returns the receiving edge of an origin.
     *
     * @param origin the number of the origin
     * @return the number of the edge in the automaton {@link #partnerAutomatonOf}; -1 if the origin is an
     *     edge without a channel
     * @throws IndexOutOfBoundsException if there is no such origin
     */
    public int partnerEdgeOf(int origin) {
        int edge = origin(origin, 1);
        return edge < 0 ? -1 : edgeInOwner(edge);
    }

    private int lastOrigin(int edge) {
        return lastOrigins.get(Objects.checkIndex(edge, graph.edgeCount()));
    }

    private int origin(int origin, int at) {
        return origins.get(ORIGIN * Objects.checkIndex((long) origin, origins.length() / ORIGIN) + at);
    }

    private int edgeInOwner(int edge) {
        return edge - firstEdges[owner(edge)];
    }

    /** Returns the automaton that has an edge, by the edge's number among those of all automata. */
    private int owner(int edge) {
        int low = 0;
        int high = automatonCount - 1;
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (firstEdges[middle] <= edge) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return low;
    }

    /**
     * Returns the bytes of this object's tables and of its graph.
     *
     * @return the accounted bytes; 0 once closed
     */
    @Override
    public long accountedBytes() {
        return storage.accountedBytes() + graph.accountedBytes();
    }

    @Override
    public boolean isClosed() {
        return storage.isClosed();
    }

    /** Gives back the bytes of the tables and closes the graph. Does nothing if already closed. */
    @Override
    public void close() {
        storage.close();
        graph.close();
    }
}
