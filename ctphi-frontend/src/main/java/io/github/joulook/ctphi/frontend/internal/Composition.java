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

package io.github.joulook.ctphi.frontend.internal;

import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgBuilder;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.core.api.Reservation;
import java.util.SplittableRandom;

/**
 * The computation of one composed graph. It holds everything it reserves until {@link #close}, which
 * gives back what {@link #handOver} has not passed on.
 *
 * <p>A state is a row of numbers: the location of each automaton, the value of each clock, and the set
 * of events of the step that led to it. The states are expanded in the order of their numbers, so the
 * table of the rows is the work list.
 */
public final class Composition implements AutoCloseable {

    /**
     * The fixed part of a composed graph: the object with its 7 references, 3 numbers and 2 flags, its
     * reservation, its 3 sequences and the headers of its 2 arrays.
     */
    private static final long FIXED_BYTES = 56 + 64 + 3 * 32 + 2 * 16;
    private static final int NONE = -1;
    /** The numbers per origin: the internal or sending edge, the receiving edge or -1, the next origin. */
    private static final int ORIGIN = 3;

    private final Network network;
    private final Budget budget;
    private final Budget.Meter meter;
    /** Accounts what the composed graph keeps besides its graph. */
    private final Reservation kept;
    /** Accounts the compiled network. */
    private final Reservation tables;
    /** Accounts the temporaries of the search. */
    private final Reservation scratch;
    private final IntBlocks rows;
    /** The last origin of each edge of the graph, or -1 for a tick. */
    private final IntBlocks lastOrigins;
    private final IntBlocks origins;
    private DtgBuilder builder;
    private CompiledNetwork compiled;
    private boolean invalidStart;
    private Dtg graph;
    private boolean handedOver;

    /** The number of automata, of clocks, and of numbers of a state. */
    private final int automata;
    private final int clocks;
    private final int width;
    private RowTable states;
    private EventSets eventSets;
    /** The number of the last step edge that leads to each state, or -1. */
    private IntBlocks marks;
    /** The state being expanded and the one being made. */
    private int[] source;
    private int[] target;
    private boolean[] truth;
    private int[] label;

    /**
     * Prepares the computation.
     *
     * @param network the network, open; it is only read
     * @param budget the budget
     * @param meter the meter that counts the work
     */
    public Composition(Network network, Budget budget, Budget.Meter meter) {
        this.network = network;
        this.budget = budget;
        this.meter = meter;
        this.automata = network.automatonCount();
        this.clocks = network.clockCount();
        this.width = automata + clocks + 1;
        this.kept = budget.reserve(0);
        this.tables = budget.reserve(0);
        this.scratch = budget.reserve(0);
        this.rows = new IntBlocks(kept);
        this.lastOrigins = new IntBlocks(kept);
        this.origins = new IntBlocks(kept);
    }

    /** Computes the graph and the tables that say where its states and edges come from. */
    public void run() {
        kept.add(FIXED_BYTES);
        SplittableRandom random = new SplittableRandom();
        Construction.before("graph builder");
        builder = new DtgBuilder(budget);
        eventSets = new EventSets(scratch, meter, random.nextLong());
        compiled = new CompiledNetwork(network, eventSets, builder, tables, kept, meter);
        scratch.add(2 * (16 + IntBlocks.arrayBytes(width)));
        source = new int[width];
        target = new int[width];
        for (int a = 0; a < automata; a++) {
            meter.tick();
            target[a] = network.automaton(a).initialLocation();
        }
        invalidStart = !invariantsHold(target, 0);
        if (invalidStart) {
            builder.addState();
        } else {
            search(random.nextLong());
        }
        builder.setInitialState(0);
        eventSets = null;
        states = null;
        marks = null;
        source = null;
        target = null;
        truth = null;
        label = null;
        scratch.close();
        Construction.before("graph");
        graph = builder.build();
        rows.cut(meter);
        lastOrigins.cut(meter);
        origins.cut(meter);
    }

    private void search(long seed) {
        states = new RowTable(width, rows, scratch, meter, seed);
        marks = new IntBlocks(scratch);
        scratch.add(16 + (compiled.largestGuard() + 7L & -8L));
        truth = new boolean[compiled.largestGuard()];
        targetState();
        for (int state = 0; state < states.count(); state++) {
            expand(state);
        }
    }

    private void expand(int state) {
        meter.add(1L + width);
        for (int i = 0; i < width; i++) {
            source[i] = states.get(state, i);
        }
        int firstEdge = builder.edgeCount();
        if (invariantsHold(source, 1)) {
            tick(state);
        }
        for (int a = 0; a < automata; a++) {
            meter.tick();
            int location = compiled.location(a, source[a]);
            int end = compiled.firstMoving(location + 1);
            for (int i = compiled.firstMoving(location); i < end; i++) {
                meter.tick();
                int edge = compiled.listedEdge(i);
                if (!compiled.guardHolds(edge, source, truth)) {
                    continue;
                }
                int action = compiled.action(edge);
                if (action == CompiledNetwork.INTERNAL) {
                    step(state, firstEdge, a, edge, NONE, NONE);
                } else {
                    handshakes(state, firstEdge, a, edge, action);
                }
            }
        }
    }

    /** Takes a sending edge, whose guard holds, with each receiving edge of another automaton. */
    private void handshakes(int state, int firstEdge, int sender, int edge, int channel) {
        int endOfReceivers = compiled.firstReceiver(channel + 1);
        for (int r = compiled.firstReceiver(channel); r < endOfReceivers; r++) {
            meter.tick();
            int receiver = compiled.receiver(r);
            if (receiver == sender) {
                continue;
            }
            int location = compiled.location(receiver, source[receiver]);
            int end = compiled.firstReceiving(location + 1);
            for (int i = compiled.firstReceiving(location); i < end; i++) {
                meter.tick();
                int partner = compiled.listedEdge(i);
                if (compiled.action(partner) == CompiledNetwork.receiving(channel)
                        && compiled.guardHolds(partner, source, truth)) {
                    step(state, firstEdge, sender, edge, receiver, partner);
                }
            }
        }
    }

    /** Lets one unit of time pass; each clock stops at its cap. */
    private void tick(int state) {
        meter.add(width);
        System.arraycopy(source, 0, target, 0, automata);
        for (int clock = 0; clock < clocks; clock++) {
            target[automata + clock] = Math.min(source[automata + clock] + 1, compiled.caps()[clock]);
        }
        target[width - 1] = EventSets.EMPTY;
        builder.addEdge(state, targetState(), 1, 1);
        lastOrigins.add(NONE, meter);
    }

    /**
     * Takes one edge, or two in a handshake, whose guards hold at the source, if the invariants hold at
     * the target. Only those of the moved locations are tested: the others held at the source, and
     * clocks are only reset.
     */
    private void step(int state, int firstEdge, int mover, int edge, int receiver, int partner) {
        meter.add(width);
        System.arraycopy(source, 0, target, 0, width);
        target[mover] = compiled.target(edge);
        compiled.reset(edge, target);
        if (partner != NONE) {
            target[receiver] = compiled.target(partner);
            compiled.reset(partner, target);
        }
        if (!compiled.invariantHolds(compiled.location(mover, target[mover]), target, 0) || partner != NONE
                && !compiled.invariantHolds(compiled.location(receiver, target[receiver]), target, 0)) {
            return;
        }
        target[width - 1] = partner == NONE ? compiled.events(edge)
                : eventSets.union(compiled.events(edge), compiled.events(partner));
        int to = targetState();
        int graphEdge = marks.get(to);
        if (graphEdge < firstEdge) {
            graphEdge = builder.edgeCount();
            builder.addEdge(state, to, 0, 0);
            lastOrigins.add(NONE, meter);
            marks.set(to, graphEdge);
        }
        addOrigin(graphEdge, edge, partner);
    }

    /** Adds an origin at the end of the ring of the origins of an edge, whose last one the edge refers to. */
    private void addOrigin(int graphEdge, int edge, int partner) {
        meter.tick();
        int origin = Lengths.limited(origins.length() / ORIGIN + 1, "the edges of a graph have", "origins") - 1;
        int last = lastOrigins.get(graphEdge);
        int next = origin;
        if (last != NONE) {
            next = origins.get(ORIGIN * (long) last + 2);
            origins.set(ORIGIN * (long) last + 2, origin);
        }
        origins.add(edge, meter);
        origins.add(partner, meter);
        origins.add(next, meter);
        lastOrigins.set(graphEdge, origin);
    }

    private boolean invariantsHold(int[] row, int later) {
        for (int a = 0; a < automata; a++) {
            meter.tick();
            if (!compiled.invariantHolds(compiled.location(a, row[a]), row, later)) {
                return false;
            }
        }
        return true;
    }

    /** Returns the number of the state in {@link #target}, and adds the state if it is new. */
    private int targetState() {
        int before = states.count();
        int state = states.number(target, width);
        if (state == before) {
            marks.add(NONE, meter);
            makeLabel();
            builder.addState(label);
        }
        return state;
    }

    /**
     * Writes the label of the state in {@link #target}: its events, the names of its locations and their
     * propositions. The array has the exact length that the graph builder asks for, and is kept while the
     * length stays the same.
     */
    private void makeLabel() {
        int set = target[width - 1];
        int events = eventSets.size(set);
        long size = (long) events + automata;
        for (int a = 0; a < automata; a++) {
            meter.tick();
            size += network.automaton(a).labelSize(target[a]);
        }
        int length = Lengths.limited(size, "a label has", "elements");
        if (label == null || label.length != length) {
            if (label != null) {
                long before = 16 + IntBlocks.arrayBytes(label.length);
                label = null;
                scratch.remove(before);
            }
            scratch.add(16 + IntBlocks.arrayBytes(length));
            label = new int[length];
        }
        meter.add(length);
        int at = 0;
        for (int i = 0; i < events; i++) {
            label[at++] = eventSets.event(set, i);
        }
        for (int a = 0; a < automata; a++) {
            label[at++] = compiled.locationProposition(compiled.location(a, target[a]));
        }
        for (int a = 0; a < automata; a++) {
            Automaton automaton = network.automaton(a);
            for (int i = 0; i < automaton.labelSize(target[a]); i++) {
                label[at++] = compiled.firstProposition()
                        + network.propositionNumber(a, automaton.label(target[a], i));
            }
        }
    }

    /**
     * Returns the graph.
     *
     * @return the graph
     */
    public Dtg graph() {
        return graph;
    }

    /**
     * Returns the reservation that accounts the tables that the result keeps.
     *
     * @return the reservation
     */
    public Reservation kept() {
        return kept;
    }

    /**
     * Returns the states, each as its locations, its clock values and one number more.
     *
     * @return the rows, one after the other; empty if the start is invalid
     */
    public IntBlocks rows() {
        return rows;
    }

    /**
     * Returns the last origin of each edge of the graph, -1 for a tick.
     *
     * @return the origins
     */
    public IntBlocks lastOrigins() {
        return lastOrigins;
    }

    /**
     * Returns the origins, each as its internal or sending edge, its receiving edge or -1, and the
     * next origin of the same edge; after the last one comes the first.
     *
     * @return the origins, one after the other
     */
    public IntBlocks origins() {
        return origins;
    }

    /**
     * Returns the number of the first edge of each automaton among those of all, and the number of all.
     *
     * @return the numbers
     */
    public int[] firstEdges() {
        return compiled.firstEdges();
    }

    /**
     * Returns the largest value of each clock.
     *
     * @return the values
     */
    public int[] caps() {
        return compiled.caps();
    }

    /**
     * Returns whether the start violates its invariant.
     *
     * @return true if it does
     */
    public boolean invalidStart() {
        return invalidStart;
    }

    /**
     * Returns whether no guard has a negation or a strict comparison and no bound is strict.
     *
     * @return true if so
     */
    public boolean closedConstraints() {
        return compiled.closedConstraints();
    }

    /** Leaves the graph and what {@link #kept} accounts to the result, as the last step. */
    public void handOver() {
        handedOver = true;
    }

    /** Gives back everything that was not handed over. */
    @Override
    public void close() {
        if (builder != null) {
            builder.close();
        }
        scratch.close();
        tables.close();
        if (!handedOver) {
            if (graph != null) {
                graph.close();
            }
            kept.close();
        }
    }
}
