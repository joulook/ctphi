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

package io.github.joulook.ctphi.core.api;

import java.util.Objects;
import java.util.Optional;

/**
 * One timed automaton of a {@link Network}, immutable. An {@link AutomatonBuilder} makes it.
 *
 * <p>An automaton has a name and four tables of names: its clocks, its channels, its events and the
 * propositions of its locations. The names of each table are distinct and numbered from 0, in the
 * order in which the builder was given them. The locations and the edges are numbered from 0 in the
 * order in which they were added, and one location is the initial one.
 *
 * <ul>
 *   <li>A location has a text, propositions, and upper bounds on clocks. The conjunction of its
 *       bounds is its invariant; a location without bounds has the invariant true.
 *   <li>An edge has a source, a target, a guard or none, the clocks it resets to 0, the events it
 *       emits, and at most one channel, with a direction. An edge without a guard has the guard
 *       true.
 * </ul>
 *
 * <p>The automaton accounts its memory; {@link #close} gives it back. Accessors do not check whether
 * the automaton is closed. They take constant time and do not poll.
 */
public final class Automaton implements Accounted {

    /** What {@link #channelOf} returns for an edge without a channel. */
    public static final int NO_CHANNEL = -1;

    /** What the texts of the locations of an automaton are. */
    public enum LocationForm {
        /** Natural numbers in decimal, without leading zeros. */
        NUMBERED,
        /** Names. */
        NAMED
    }

    /** The side that an edge takes in the handshake on its channel. */
    public enum Direction {
        /** The sending side. */
        SEND,
        /** The receiving side. */
        RECEIVE,
        /**
         * One of the two sides, not said which: {@link Network#direction} gives the side that the
         * edge takes in a network.
         */
        EITHER
    }

    private static final Direction[] DIRECTIONS = Direction.values();

    /** The contents of an automaton, which it takes over from the builder. */
    static final class Parts {
        /** The name of the automaton. */
        String name;
        /** What the texts of the locations are. */
        LocationForm form;
        /** The number of the initial location. */
        int initialLocation;
        /** The names of the clocks. */
        String[] clocks;
        /** The names of the channels. */
        String[] channels;
        /** The names of the events. */
        String[] events;
        /** The names of the propositions. */
        String[] propositions;
        /** The texts of the locations. */
        String[] locations;
        /** The first index in {@link #labels} of each location, and their number. */
        int[] labelOffsets;
        /** The propositions of the locations, one location after the other. */
        int[] labels;
        /** The number of the first bound of each location, and the number of bounds. */
        int[] boundOffsets;
        /** The clock of each bound. */
        int[] boundClocks;
        /** 1 for each strict bound, 0 for each other. */
        byte[] boundStrict;
        /** The constant of each bound. */
        Ext[] boundConstants;
        /** The source of each edge. */
        int[] sources;
        /** The target of each edge. */
        int[] targets;
        /** The channel of each edge, or {@link #NO_CHANNEL}. */
        int[] edgeChannels;
        /** The ordinal of the direction of each edge that has a channel. */
        byte[] edgeDirections;
        /** The guard of each edge, a {@code BooleanFormula<GuardAtom>}, or null. */
        Object[] guards;
        /** The first index in {@link #resets} of each edge, and their number. */
        int[] resetOffsets;
        /** The clocks that the edges reset, one edge after the other. */
        int[] resets;
        /** The first index in {@link #emissions} of each edge, and their number. */
        int[] emissionOffsets;
        /** The events that the edges emit, one edge after the other. */
        int[] emissions;
    }

    private final String name;
    private final LocationForm form;
    private final int initialLocation;
    private final String[] clocks;
    private final String[] channels;
    private final String[] events;
    private final String[] propositions;
    private final String[] locations;
    /** The propositions of location l are labels[labelOffsets[l]] to labels[labelOffsets[l + 1] - 1]. */
    private final int[] labelOffsets;
    private final int[] labels;
    /** The bounds of location l are numbered boundOffsets[l] to boundOffsets[l + 1] - 1. */
    private final int[] boundOffsets;
    private final int[] boundClocks;
    private final byte[] boundStrict;
    private final Ext[] boundConstants;
    private final int[] sources;
    private final int[] targets;
    /** The channel of each edge, or {@link #NO_CHANNEL}. */
    private final int[] edgeChannels;
    /** The ordinal of the direction of each edge that has a channel. */
    private final byte[] edgeDirections;
    /** The guard of each edge, a {@code BooleanFormula<GuardAtom>}, or null. */
    private final Object[] guards;
    /** The resets of edge e are resets[resetOffsets[e]] to resets[resetOffsets[e + 1] - 1]. */
    private final int[] resetOffsets;
    private final int[] resets;
    /** The events of edge e are emissions[emissionOffsets[e]] to emissions[emissionOffsets[e + 1] - 1]. */
    private final int[] emissionOffsets;
    private final int[] emissions;
    private final Reservation storage;

    /**
     * Takes over the arrays of {@code parts} and the reservation that accounts them.
     *
     * @param parts the contents
     * @param storage the reservation
     */
    Automaton(Parts parts, Reservation storage) {
        this.name = parts.name;
        this.form = parts.form;
        this.initialLocation = parts.initialLocation;
        this.clocks = parts.clocks;
        this.channels = parts.channels;
        this.events = parts.events;
        this.propositions = parts.propositions;
        this.locations = parts.locations;
        this.labelOffsets = parts.labelOffsets;
        this.labels = parts.labels;
        this.boundOffsets = parts.boundOffsets;
        this.boundClocks = parts.boundClocks;
        this.boundStrict = parts.boundStrict;
        this.boundConstants = parts.boundConstants;
        this.sources = parts.sources;
        this.targets = parts.targets;
        this.edgeChannels = parts.edgeChannels;
        this.edgeDirections = parts.edgeDirections;
        this.guards = parts.guards;
        this.resetOffsets = parts.resetOffsets;
        this.resets = parts.resets;
        this.emissionOffsets = parts.emissionOffsets;
        this.emissions = parts.emissions;
        this.storage = storage;
    }

    /**
     * Returns the name of the automaton.
     *
     * @return the name
     */
    public String name() {
        return name;
    }

    /**
     * Returns the number of clocks.
     *
     * @return the number
     */
    public int clockCount() {
        return clocks.length;
    }

    /**
     * Returns the name of a clock.
     *
     * @param clock the number of the clock
     * @return its name
     * @throws IndexOutOfBoundsException if there is no such clock
     */
    public String clock(int clock) {
        return clocks[clock];
    }

    /**
     * Returns the number of channels.
     *
     * @return the number
     */
    public int channelCount() {
        return channels.length;
    }

    /**
     * Returns the name of a channel.
     *
     * @param channel the number of the channel
     * @return its name
     * @throws IndexOutOfBoundsException if there is no such channel
     */
    public String channel(int channel) {
        return channels[channel];
    }

    /**
     * Returns the number of events.
     *
     * @return the number
     */
    public int eventCount() {
        return events.length;
    }

    /**
     * Returns the name of an event.
     *
     * @param event the number of the event
     * @return its name
     * @throws IndexOutOfBoundsException if there is no such event
     */
    public String event(int event) {
        return events[event];
    }

    /**
     * Returns the number of propositions.
     *
     * @return the number
     */
    public int propositionCount() {
        return propositions.length;
    }

    /**
     * Returns the name of a proposition.
     *
     * @param proposition the number of the proposition
     * @return its name
     * @throws IndexOutOfBoundsException if there is no such proposition
     */
    public String proposition(int proposition) {
        return propositions[proposition];
    }

    /**
     * Returns the number of locations.
     *
     * @return the number, at least 1
     */
    public int locationCount() {
        return locations.length;
    }

    /**
     * Returns the text of a location.
     *
     * @param location the number of the location
     * @return its number in decimal without leading zeros, or its name, as {@link #locationForm} says
     * @throws IndexOutOfBoundsException if there is no such location
     */
    public String location(int location) {
        return locations[location];
    }

    /**
     * Returns what the texts of the locations are, the same for all of them.
     *
     * @return the form
     */
    public LocationForm locationForm() {
        return form;
    }

    /**
     * Returns the initial location.
     *
     * @return its number
     */
    public int initialLocation() {
        return initialLocation;
    }

    /**
     * Returns the number of propositions of a location.
     *
     * @param location the number of the location
     * @return the number
     * @throws IndexOutOfBoundsException if there is no such location
     */
    public int labelSize(int location) {
        return size(labelOffsets, location, locations.length);
    }

    /**
     * Returns one proposition of a location.
     *
     * @param location the number of the location
     * @param index the index of the proposition, from 0 to below {@link #labelSize}
     * @return the number of the proposition
     * @throws IndexOutOfBoundsException if there is no such location or index
     */
    public int label(int location, int index) {
        return labels[at(labelOffsets, location, index, locations.length)];
    }

    /**
     * Returns the number of upper bounds of a location.
     *
     * @param location the number of the location
     * @return the number
     * @throws IndexOutOfBoundsException if there is no such location
     */
    public int boundCount(int location) {
        return size(boundOffsets, location, locations.length);
    }

    /**
     * Returns the clock of one upper bound of a location.
     *
     * @param location the number of the location
     * @param index the index of the bound, from 0 to below {@link #boundCount}
     * @return the number of the clock
     * @throws IndexOutOfBoundsException if there is no such location or index
     */
    public int boundClock(int location, int index) {
        return boundClocks[at(boundOffsets, location, index, locations.length)];
    }

    /**
     * Tells whether one upper bound of a location is strict.
     *
     * @param location the number of the location
     * @param index the index of the bound, from 0 to below {@link #boundCount}
     * @return true if the clock is below the constant, false if it is at most the constant
     * @throws IndexOutOfBoundsException if there is no such location or index
     */
    public boolean boundStrict(int location, int index) {
        return boundStrict[at(boundOffsets, location, index, locations.length)] != 0;
    }

    /**
     * Returns the constant of one upper bound of a location.
     *
     * @param location the number of the location
     * @param index the index of the bound, from 0 to below {@link #boundCount}
     * @return the constant, a natural number
     * @throws IndexOutOfBoundsException if there is no such location or index
     */
    public Ext boundConstant(int location, int index) {
        return boundConstants[at(boundOffsets, location, index, locations.length)];
    }

    /**
     * Returns the number of edges.
     *
     * @return the number
     */
    public int edgeCount() {
        return sources.length;
    }

    /**
     * Returns the source of an edge.
     *
     * @param edge the number of the edge
     * @return the number of the location
     * @throws IndexOutOfBoundsException if there is no such edge
     */
    public int source(int edge) {
        return sources[edge];
    }

    /**
     * Returns the target of an edge.
     *
     * @param edge the number of the edge
     * @return the number of the location
     * @throws IndexOutOfBoundsException if there is no such edge
     */
    public int target(int edge) {
        return targets[edge];
    }

    /**
     * Returns the guard of an edge.
     *
     * @param edge the number of the edge
     * @return the guard; empty if the edge has none, and so is always enabled at its source
     * @throws IndexOutOfBoundsException if there is no such edge
     */
    @SuppressWarnings("unchecked")
    public Optional<BooleanFormula<GuardAtom>> guard(int edge) {
        return Optional.ofNullable((BooleanFormula<GuardAtom>) guards[edge]);
    }

    /**
     * Returns the number of clocks that an edge resets.
     *
     * @param edge the number of the edge
     * @return the number
     * @throws IndexOutOfBoundsException if there is no such edge
     */
    public int resetCount(int edge) {
        return size(resetOffsets, edge, sources.length);
    }

    /**
     * Returns one clock that an edge resets.
     *
     * @param edge the number of the edge
     * @param index the index of the reset, from 0 to below {@link #resetCount}
     * @return the number of the clock
     * @throws IndexOutOfBoundsException if there is no such edge or index
     */
    public int reset(int edge, int index) {
        return resets[at(resetOffsets, edge, index, sources.length)];
    }

    /**
     * Returns the number of events that an edge emits.
     *
     * @param edge the number of the edge
     * @return the number
     * @throws IndexOutOfBoundsException if there is no such edge
     */
    public int emissionCount(int edge) {
        return size(emissionOffsets, edge, sources.length);
    }

    /**
     * Returns one event that an edge emits.
     *
     * @param edge the number of the edge
     * @param index the index of the emission, from 0 to below {@link #emissionCount}
     * @return the number of the event
     * @throws IndexOutOfBoundsException if there is no such edge or index
     */
    public int emission(int edge, int index) {
        return emissions[at(emissionOffsets, edge, index, sources.length)];
    }

    /**
     * Returns the channel of an edge.
     *
     * @param edge the number of the edge
     * @return the number of the channel, or {@link #NO_CHANNEL}
     * @throws IndexOutOfBoundsException if there is no such edge
     */
    public int channelOf(int edge) {
        return edgeChannels[edge];
    }

    /**
     * Returns the direction in which an edge uses its channel.
     *
     * @param edge the number of the edge
     * @return the direction
     * @throws IndexOutOfBoundsException if there is no such edge
     * @throws IllegalArgumentException if the edge has no channel
     */
    public Direction direction(int edge) {
        if (edgeChannels[edge] == NO_CHANNEL) {
            throw new IllegalArgumentException("edge " + edge + " has no channel");
        }
        return DIRECTIONS[edgeDirections[edge]];
    }

    @Override
    public long accountedBytes() {
        return storage.accountedBytes();
    }

    @Override
    public boolean isClosed() {
        return storage.isClosed();
    }

    @Override
    public void close() {
        storage.close();
    }


    private static int size(int[] offsets, int row, int rows) {
        Objects.checkIndex(row, rows);
        return offsets[row + 1] - offsets[row];
    }

    private static int at(int[] offsets, int row, int index, int rows) {
        return offsets[row] + Objects.checkIndex(index, size(offsets, row, rows));
    }
}
