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
import io.github.joulook.ctphi.core.api.BooleanFormula;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Comparison;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgBuilder;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.GuardAtom;
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.core.api.Reservation;
import java.util.Optional;

/**
 * A network as tables of numbers for the search: its locations and its edges numbered through all
 * automata, one automaton after the other; its guards as nodes, operands before operators; its clocks
 * and events by their numbers in the network.
 *
 * <p><b>Large constants.</b> A value that a clock can reach in a graph is below 2<sup>31</sup> - 2,
 * since a clock of value v has gone through v + 1 states. So a constant is compared as at most
 * 2<sup>31</sup> - 1, with the same result as the exact one.
 */
final class CompiledNetwork {

    /** The action of an edge without a channel. The action of an edge that sends is the number of its channel. */
    static final int INTERNAL = -1;
    /** The action of an edge that receives on channel 0; on channel c it is c less. */
    private static final int RECEIVE = -2;

    private static final int LARGEST = Integer.MAX_VALUE;

    /** The numbers per edge: target in its automaton, action, set of events, first guard node, first reset. */
    private static final int EDGE = 5;
    private static final int TARGET = 0;
    private static final int ACTION = 1;
    private static final int EVENTS = 2;
    private static final int FIRST_NODE = 3;
    private static final int FIRST_RESET = 4;

    /** The numbers per location: first bound, first moving and first receiving edge in the list, proposition. */
    private static final int LOCATION = 4;
    private static final int FIRST_BOUND = 0;
    private static final int FIRST_MOVING = 1;
    private static final int FIRST_RECEIVING = 2;
    private static final int PROPOSITION = 3;

    /** The numbers per guard node: a kind, and its two arguments. The kinds from 0 are the comparisons. */
    private static final int NODE = 3;
    private static final int CONSTANT = Comparison.values().length;
    private static final int NOT = CONSTANT + 1;
    private static final int AND = CONSTANT + 2;
    private static final int OR = CONSTANT + 3;

    private final Network network;
    private final Budget.Meter meter;
    private final int automata;
    private final int clocks;
    private final IntBlocks edges;
    private final IntBlocks nodes;
    private final IntBlocks resets;
    /** Per bound its clock and the largest value allowed, -1 if there is none. */
    private final IntBlocks bounds;
    private final IntBlocks locations;
    /** The moving edges, that is the internal and the sending ones, by source; then the receiving ones by source. */
    private final IntBlocks edgesBySource;
    /** The first index of each channel in {@link #receivers}, and their number. */
    private final IntBlocks receiverOffsets;
    /** The automata with a receiving edge on each channel, in increasing order. */
    private final IntBlocks receivers;
    private final int[] firstLocations;
    private final int[] firstEdges;
    private final int[] caps;
    /** The number in the graph of the first proposition of the network. */
    private int firstProposition;
    private int largestGuard;
    private boolean closedConstraints = true;

    /**
     * Compiles a network and declares its names in the builder of the graph: the events, the locations
     * automaton by automaton, and the propositions.
     *
     * @param network the network, open
     * @param events the sets of events
     * @param builder the builder of the graph, still empty
     * @param storage the reservation that accounts the tables; its owner closes it
     * @param kept the reservation that accounts {@link #firstEdges} and {@link #caps} without their headers
     * @param meter the meter that counts the work
     * @throws IllegalArgumentException if a name has two meanings in a label
     */
    CompiledNetwork(Network network, EventSets events, DtgBuilder builder, Reservation storage, Reservation kept,
            Budget.Meter meter) {
        this.network = network;
        this.meter = meter;
        this.automata = network.automatonCount();
        this.clocks = network.clockCount();
        this.edges = new IntBlocks(storage);
        this.nodes = new IntBlocks(storage);
        this.resets = new IntBlocks(storage);
        this.bounds = new IntBlocks(storage);
        this.locations = new IntBlocks(storage);
        this.edgesBySource = new IntBlocks(storage);
        this.receiverOffsets = new IntBlocks(storage);
        this.receivers = new IntBlocks(storage);
        limited(automata + (long) clocks + 1, "numbers in one state");
        storage.add(16 + IntBlocks.arrayBytes(automata + 1L));
        this.firstLocations = new int[automata + 1];
        kept.add(IntBlocks.arrayBytes(automata + 1L));
        this.firstEdges = new int[automata + 1];
        kept.add(IntBlocks.arrayBytes(clocks));
        this.caps = new int[clocks];
        for (int a = 0; a < automata; a++) {
            meter.tick();
            Automaton automaton = network.automaton(a);
            firstLocations[a + 1] = limited((long) firstLocations[a] + automaton.locationCount(), "locations");
            firstEdges[a + 1] = limited((long) firstEdges[a] + automaton.edgeCount(), "edges of its automata");
        }
        for (int event = 0; event < network.eventCount(); event++) {
            meter.tick();
            builder.proposition(network.event(event));
        }
        compileLocations(builder, storage);
        declarePropositions(builder);
        compileEdges(events);
        sortEdgesBySource();
        findReceivers(storage.budget());
        for (int clock = 0; clock < clocks; clock++) {
            meter.tick();
            caps[clock] = Math.min(caps[clock], LARGEST - 1) + 1;
        }
    }

    /**
     * Returns a length in the tables of a network, if it is not too large.
     *
     * @param size the length
     * @param what what is counted, for the message
     * @return the length
     */
    static int limited(long size, String what) {
        return Lengths.limited(size, "a network has", what);
    }

    /** Compiles the locations with their bounds; the counters of their edges start at 0. */
    private void compileLocations(DtgBuilder builder, Reservation storage) {
        for (int a = 0; a < automata; a++) {
            Automaton automaton = network.automaton(a);
            for (int location = 0; location < automaton.locationCount(); location++) {
                meter.tick();
                locations.add(limited(bounds.length() / 2, "bounds"), meter);
                locations.add(0, meter);
                locations.add(0, meter);
                locations.add(declareLocation(builder, automaton, location, storage), meter);
                for (int i = 0; i < automaton.boundCount(location); i++) {
                    meter.tick();
                    int clock = network.clockNumber(a, automaton.boundClock(location, i));
                    int constant = compared(clock, automaton.boundConstant(location, i));
                    boolean strict = automaton.boundStrict(location, i);
                    closedConstraints &= !strict;
                    bounds.add(clock, meter);
                    bounds.add(strict ? constant - 1 : constant, meter);
                }
            }
        }
        locations.add(limited(bounds.length() / 2, "bounds"), meter);
        locations.add(0, meter);
        locations.add(0, meter);
        locations.add(0, meter);
    }

    /** Declares the name of a location: as written, or for a number the automaton's name, an @ and the number. */
    private int declareLocation(DtgBuilder builder, Automaton automaton, int location, Reservation storage) {
        String text = automaton.location(location);
        int proposition;
        if (automaton.locationForm() == Automaton.LocationForm.NAMED) {
            proposition = builder.proposition(text);
        } else {
            long bytes = Dtg.nameBytes(limited((long) text.length() + 1 + automaton.name().length(),
                    "characters in the name of a location"));
            storage.add(bytes);
            proposition = builder.proposition(automaton.name() + "@" + text);
            storage.remove(bytes);
        }
        if (proposition < network.eventCount()) {
            throw twoMeanings(proposition, "an event and a location");
        }
        return proposition;
    }

    private void declarePropositions(DtgBuilder builder) {
        int before = builder.propositionCount();
        for (int i = 0; i < network.propositionCount(); i++) {
            meter.tick();
            int proposition = builder.proposition(network.proposition(i));
            if (proposition < before) {
                throw twoMeanings(proposition, proposition < network.eventCount() ? "an event and a proposition"
                        : "a location and a proposition");
            }
        }
        firstProposition = before;
    }

    private static IllegalArgumentException twoMeanings(int proposition, String meanings) {
        return new IllegalArgumentException("name " + proposition + " of the network's events, locations and"
                + " propositions is the name of " + meanings);
    }

    /** Notes that a clock is compared with a constant, and returns the constant, at most {@link #LARGEST}. */
    private int compared(int clock, Ext constant) {
        int value = constant.fitsLong() ? (int) Math.min(LARGEST, constant.longValueExact()) : LARGEST;
        caps[clock] = Math.max(caps[clock], value);
        return value;
    }

    private void compileEdges(EventSets events) {
        for (int a = 0; a < automata; a++) {
            Automaton automaton = network.automaton(a);
            for (int edge = 0; edge < automaton.edgeCount(); edge++) {
                meter.tick();
                int action = INTERNAL;
                if (automaton.channelOf(edge) != Automaton.NO_CHANNEL) {
                    int channel = network.channelNumber(a, automaton.channelOf(edge));
                    action = network.direction(a, edge) == Automaton.Direction.SEND ? channel : RECEIVE - channel;
                }
                edges.add(automaton.target(edge), meter);
                edges.add(action, meter);
                edges.add(events.emitted(network, a, edge), meter);
                edges.add(limited(nodes.length() / NODE, "nodes in its guards"), meter);
                edges.add(limited(resets.length(), "resets"), meter);
                Optional<BooleanFormula<GuardAtom>> guard = automaton.guard(edge);
                if (guard.isPresent()) {
                    compileGuard(a, guard.get());
                }
                for (int i = 0; i < automaton.resetCount(edge); i++) {
                    meter.tick();
                    resets.add(network.clockNumber(a, automaton.reset(edge, i)), meter);
                }
                long counter = LOCATION * (long) location(a, automaton.source(edge))
                        + (isReceiving(action) ? FIRST_RECEIVING : FIRST_MOVING);
                locations.set(counter, locations.get(counter) + 1);
            }
        }
        edges.add(0, meter);
        edges.add(INTERNAL, meter);
        edges.add(EventSets.EMPTY, meter);
        edges.add(limited(nodes.length() / NODE, "nodes in its guards"), meter);
        edges.add(limited(resets.length(), "resets"), meter);
    }

    private void compileGuard(int automaton, BooleanFormula<GuardAtom> guard) {
        largestGuard = Math.max(largestGuard, guard.size());
        for (int node = 0; node < guard.size(); node++) {
            meter.tick();
            switch (guard.operator(node)) {
                case ATOM -> compileAtom(automaton, guard.atom(node));
                case NOT -> {
                    closedConstraints = false;
                    addNode(NOT, guard.operand(node), 0);
                }
                case AND -> addNode(AND, guard.operand(node), guard.secondOperand(node));
                case OR -> addNode(OR, guard.operand(node), guard.secondOperand(node));
            }
        }
    }

    private void compileAtom(int automaton, GuardAtom atom) {
        if (atom instanceof GuardAtom.ClockComparison comparison) {
            int clock = network.clockNumber(automaton, comparison.clock());
            closedConstraints &= comparison.comparison() != Comparison.LESS
                    && comparison.comparison() != Comparison.GREATER;
            addNode(comparison.comparison().ordinal(), clock, compared(clock, comparison.constant()));
        } else {
            addNode(CONSTANT, ((GuardAtom.Constant) atom).value() ? 1 : 0, 0);
        }
    }

    private void addNode(int kind, int first, int second) {
        nodes.add(kind, meter);
        nodes.add(first, meter);
        nodes.add(second, meter);
    }

    /** Lists the edges by their sources, the moving ones first, those of one source in their order. */
    private void sortEdgesBySource() {
        int end = 0;
        int count = locationCount();
        for (int field = FIRST_MOVING; field <= FIRST_RECEIVING; field++) {
            for (int location = 0; location <= count; location++) {
                meter.tick();
                long at = LOCATION * (long) location + field;
                end += locations.get(at);
                locations.set(at, end);
            }
        }
        edgesBySource.fill(end, 0, meter);
        // Each entry is now the end of the edges of a location, and is lowered to their start.
        for (int a = automata - 1; a >= 0; a--) {
            Automaton automaton = network.automaton(a);
            for (int edge = automaton.edgeCount() - 1; edge >= 0; edge--) {
                meter.tick();
                int number = firstEdges[a] + edge;
                long at = LOCATION * (long) location(a, automaton.source(edge))
                        + (isReceiving(action(number)) ? FIRST_RECEIVING : FIRST_MOVING);
                int index = locations.get(at) - 1;
                locations.set(at, index);
                edgesBySource.set(index, number);
            }
        }
    }

    /** Lists the automata that receive on each channel, each once per channel. */
    private void findReceivers(Budget budget) {
        int channels = network.channelCount();
        receiverOffsets.fill(channels + 1L, 0, meter);
        try (Reservation scratch = budget.reserve(0)) {
            // The automaton that was last seen to receive on each channel.
            IntBlocks last = new IntBlocks(scratch);
            last.fill(channels, automata, meter);
            for (int a = automata - 1; a >= 0; a--) {
                for (int edge = firstEdges[a]; edge < firstEdges[a + 1]; edge++) {
                    meter.tick();
                    int channel = RECEIVE - action(edge);
                    if (channel >= 0 && last.get(channel) != a) {
                        last.set(channel, a);
                        receiverOffsets.set(channel, receiverOffsets.get(channel) + 1);
                    }
                }
            }
            long end = 0;
            for (int channel = 0; channel <= channels; channel++) {
                meter.tick();
                end += receiverOffsets.get(channel);
                receiverOffsets.set(channel, limited(end, "receivers"));
            }
            receivers.fill(end, 0, meter);
            for (int channel = 0; channel < channels; channel++) {
                meter.tick();
                last.set(channel, automata);
            }
            for (int a = automata - 1; a >= 0; a--) {
                for (int edge = firstEdges[a]; edge < firstEdges[a + 1]; edge++) {
                    meter.tick();
                    int channel = RECEIVE - action(edge);
                    if (channel >= 0 && last.get(channel) != a) {
                        last.set(channel, a);
                        int index = receiverOffsets.get(channel) - 1;
                        receiverOffsets.set(channel, index);
                        receivers.set(index, a);
                    }
                }
            }
        }
    }

    private int locationCount() {
        return firstLocations[automata];
    }

    /**
     * Returns the number of the first edge of each automaton, and the number of all edges.
     *
     * @return the numbers
     */
    int[] firstEdges() {
        return firstEdges;
    }

    /**
     * Returns for each clock one more than the largest constant compared with it, at most 2<sup>31</sup>
     * - 1.
     *
     * @return the largest value of each clock
     */
    int[] caps() {
        return caps;
    }

    /**
     * Returns the number of nodes of the largest guard.
     *
     * @return the number, 0 without a guard
     */
    int largestGuard() {
        return largestGuard;
    }

    /**
     * Returns whether no guard has a negation or a strict comparison and no bound is strict.
     *
     * @return true if so
     */
    boolean closedConstraints() {
        return closedConstraints;
    }

    /**
     * Returns the number of a location among those of all automata.
     *
     * @param automaton the index of the automaton
     * @param location the number of the location in the automaton
     * @return the number
     */
    int location(int automaton, int location) {
        return firstLocations[automaton] + location;
    }

    /**
     * Returns the number in the graph of the proposition that a location's name is.
     *
     * @param location the number of the location among all
     * @return the number of the proposition
     */
    int locationProposition(int location) {
        return locations.get(LOCATION * (long) location + PROPOSITION);
    }

    /**
     * Returns the number in the graph of the first proposition of the network.
     *
     * @return the number
     */
    int firstProposition() {
        return firstProposition;
    }

    /**
     * Returns whether the clocks of a state, each {@code later} units later, satisfy the bounds of a
     * location.
     *
     * @param location the number of the location among all
     * @param row the state, its clock values after one number per automaton
     * @param later 0 or 1
     * @return true if every bound holds
     */
    boolean invariantHolds(int location, int[] row, int later) {
        int end = locations.get(LOCATION * (location + 1L) + FIRST_BOUND);
        for (int bound = locations.get(LOCATION * (long) location + FIRST_BOUND); bound < end; bound++) {
            meter.tick();
            if (row[automata + bounds.get(2L * bound)] + later > bounds.get(2L * bound + 1)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns the index in the list of {@link #listedEdge} of the first moving edge of a location; the
     * end is that of the next.
     *
     * @param location the number of the location among all
     * @return the index
     */
    int firstMoving(int location) {
        return locations.get(LOCATION * (long) location + FIRST_MOVING);
    }

    /**
     * Returns the index in the list of {@link #listedEdge} of the first receiving edge of a location;
     * the end is that of the next.
     *
     * @param location the number of the location among all
     * @return the index
     */
    int firstReceiving(int location) {
        return locations.get(LOCATION * (long) location + FIRST_RECEIVING);
    }

    /**
     * Returns an edge of the list of edges by their sources.
     *
     * @param index the index in the list
     * @return the number of the edge among all
     */
    int listedEdge(int index) {
        return edgesBySource.get(index);
    }

    /**
     * Returns the target of an edge, by its number in its automaton.
     *
     * @param edge the number of the edge among all
     * @return the number of the location in the automaton
     */
    int target(int edge) {
        return edges.get(EDGE * (long) edge + TARGET);
    }

    /**
     * Returns {@link #INTERNAL}, the channel on which an edge sends, or a number for one on which it
     * receives.
     *
     * @param edge the number of the edge among all
     * @return the action
     */
    int action(int edge) {
        return edges.get(EDGE * (long) edge + ACTION);
    }

    /**
     * Returns the action of the edges that receive on a channel.
     *
     * @param channel the number of the channel in the network
     * @return the action
     */
    static int receiving(int channel) {
        return RECEIVE - channel;
    }

    private static boolean isReceiving(int action) {
        return action <= RECEIVE;
    }

    /**
     * Returns the set of events that an edge emits.
     *
     * @param edge the number of the edge among all
     * @return the number of the set
     */
    int events(int edge) {
        return edges.get(EDGE * (long) edge + EVENTS);
    }

    /**
     * Returns the index in the list of {@link #receiver} of the first receiver on a channel; the end is
     * that of the next.
     *
     * @param channel the number of the channel in the network
     * @return the index
     */
    int firstReceiver(int channel) {
        return receiverOffsets.get(channel);
    }

    /**
     * Returns an automaton of the list of receivers by channel.
     *
     * @param index the index in the list
     * @return the index of the automaton
     */
    int receiver(int index) {
        return receivers.get(index);
    }

    /**
     * Sets the clocks that an edge resets to 0.
     *
     * @param edge the number of the edge
     * @param row the state, its clock values after one number per automaton
     */
    void reset(int edge, int[] row) {
        int end = edges.get(EDGE * (edge + 1L) + FIRST_RESET);
        for (int i = edges.get(EDGE * (long) edge + FIRST_RESET); i < end; i++) {
            meter.tick();
            row[automata + resets.get(i)] = 0;
        }
    }

    /**
     * Returns whether a state satisfies the guard of an edge. The nodes are evaluated in the order of
     * their numbers, without recursion.
     *
     * @param edge the number of the edge
     * @param row the state, its clock values after one number per automaton
     * @param truth room for {@link #largestGuard} values
     * @return true if the guard holds, or if there is none
     */
    boolean guardHolds(int edge, int[] row, boolean[] truth) {
        int first = edges.get(EDGE * (long) edge + FIRST_NODE);
        int size = edges.get(EDGE * (edge + 1L) + FIRST_NODE) - first;
        if (size == 0) {
            return true;
        }
        for (int node = 0; node < size; node++) {
            meter.tick();
            long at = NODE * ((long) first + node);
            int kind = nodes.get(at);
            int left = nodes.get(at + 1);
            int right = nodes.get(at + 2);
            if (kind < CONSTANT) {
                truth[node] = compare(COMPARISONS[kind], row[automata + left], right);
            } else if (kind == CONSTANT) {
                truth[node] = left != 0;
            } else if (kind == NOT) {
                truth[node] = !truth[left];
            } else if (kind == AND) {
                truth[node] = truth[left] && truth[right];
            } else {
                truth[node] = truth[left] || truth[right];
            }
        }
        return truth[size - 1];
    }

    private static final Comparison[] COMPARISONS = Comparison.values();

    private static boolean compare(Comparison comparison, int value, int constant) {
        return switch (comparison) {
            case LESS -> value < constant;
            case LESS_OR_EQUAL -> value <= constant;
            case EQUAL -> value == constant;
            case GREATER_OR_EQUAL -> value >= constant;
            case GREATER -> value > constant;
        };
    }
}
