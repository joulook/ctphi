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

import java.util.Arrays;
import java.util.List;

/**
 * Builds one {@link Automaton}. Its locations and edges are added one by one, each followed by what
 * belongs to it; {@link #build} takes the tables of names and returns the immutable automaton. A
 * builder is confined to one thread, including {@link #close}.
 *
 * <p>Clocks, channels, events, propositions and locations are given by their numbers, from 0. The
 * builder does not know the tables of names before {@link #build}, which checks that every number
 * that was used has a name.
 *
 * <p><b>Resources.</b> The builder follows the contract of {@link Budget}. Its storage is reserved
 * before it is allocated and held until the builder is closed. {@link #build} hands the storage of
 * the automaton to it and closes the builder, whether it returns or throws; {@link #close} gives
 * back everything the builder still holds. After either, every method except {@code close},
 * {@code isClosed}, {@code accountedBytes} and the counts throws {@link IllegalStateException}. The
 * constructor and {@link #build} poll the budget. The insertions count their work on the builder's
 * meter; one that is refused with an exception adds nothing and leaves the builder usable, and one
 * that meets an {@link Error} closes it.
 *
 * <p><b>Accounted storage</b> while building: {@value #HEADER_BYTES} bytes for the headers of 15
 * arrays; per slot of capacity {@value #LOCATION_SLOT} bytes for a location, {@value #EDGE_SLOT} for
 * an edge, {@value #BOUND_SLOT} for an upper bound, and {@value #USE_SLOT} for a proposition of a
 * location, a reset and an event of an edge; the constants of the bounds, as
 * {@link GuardAtom#constantBytes} gives them; and the guards, as their caller accounted them. The
 * arrays begin with {@value #FIRST_CAPACITY} slots each and double.
 */
public final class AutomatonBuilder implements Accounted {

    /** The target of an edge whose target is set later. */
    public static final int NO_TARGET = -1;

    /** The largest array length that every JVM supports. */
    private static final int MAX_ARRAY_LENGTH = Integer.MAX_VALUE - 8;
    /** The slots of each array when the builder starts. */
    static final int FIRST_CAPACITY = 8;
    /** The headers of the builder's 15 arrays. */
    static final int HEADER_BYTES = 15 * 16;
    /** The begins of the propositions and of the bounds of a location. */
    static final int LOCATION_SLOT = 2 * 4;
    /** The clock, the strictness and the reference to the constant of a bound. */
    static final int BOUND_SLOT = 4 + 1 + 8;
    /** The source, target, channel, direction, guard, and begins of the resets and events of an edge. */
    static final int EDGE_SLOT = 3 * 4 + 1 + 8 + 2 * 4;
    /** One proposition of a location, one reset or one event of an edge. */
    static final int USE_SLOT = 4;
    /** The bytes the constructor reserves. */
    static final long INITIAL_BYTES =
            HEADER_BYTES + (long) FIRST_CAPACITY * (LOCATION_SLOT + BOUND_SLOT + EDGE_SLOT + 3 * USE_SLOT);
    /**
     * The fixed part of an automaton: the object with its 23 references and one number, the headers
     * of its 20 arrays, and its reservation.
     */
    static final long AUTOMATON_BYTES = 112 + 20 * 16 + 64;

    /**
     * A test hook, null otherwise: run just before the automaton is constructed, so that a test can
     * make the construction fail.
     */
    static volatile Runnable constructionHook;

    /** A growing array of numbers, all of one use. */
    private static final class Uses {
        private int[] values = new int[FIRST_CAPACITY];
        private int count;
        /** The largest number in it, or -1. */
        private int largest = -1;
    }

    private final Budget budget;
    private final Budget.Meter meter;
    private final Reservation storage;
    private boolean closed;
    /** The bytes of the constants of bounds and of the guards, held for the automaton. */
    private long retained;

    private int locationCount;
    private int[] labelBegins;
    private int[] boundBegins;
    private Uses labels;

    private int boundCount;
    private int[] boundClocks;
    private byte[] boundStrict;
    private Ext[] boundConstants;
    private int largestClock = -1;

    private int edgeCount;
    private int[] sources;
    private int[] targets;
    private int[] channels;
    private byte[] directions;
    private Object[] guards;
    private int[] resetBegins;
    private int[] emissionBegins;
    private Uses resets;
    private Uses emissions;
    private int largestChannel = -1;

    /**
     * Creates a builder that accounts its storage with {@code budget}.
     *
     * @param budget the budget
     * @throws NullPointerException if {@code budget} is null
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws LimitExceeded if the deadline has passed or the first storage does not fit the budget
     */
    public AutomatonBuilder(Budget budget) {
        PropertyArgs.nonNull(budget, "budget");
        this.budget = budget;
        this.meter = budget.meter();
        this.storage = budget.reserve(INITIAL_BYTES);
        boolean constructed = false;
        try {
            labelBegins = new int[FIRST_CAPACITY];
            boundBegins = new int[FIRST_CAPACITY];
            labels = new Uses();
            boundClocks = new int[FIRST_CAPACITY];
            boundStrict = new byte[FIRST_CAPACITY];
            boundConstants = new Ext[FIRST_CAPACITY];
            sources = new int[FIRST_CAPACITY];
            targets = new int[FIRST_CAPACITY];
            channels = new int[FIRST_CAPACITY];
            directions = new byte[FIRST_CAPACITY];
            guards = new Object[FIRST_CAPACITY];
            resetBegins = new int[FIRST_CAPACITY];
            emissionBegins = new int[FIRST_CAPACITY];
            resets = new Uses();
            emissions = new Uses();
            constructed = true;
        } finally {
            if (!constructed) {
                storage.close();
            }
        }
    }

    /**
     * Returns the number of locations added so far.
     *
     * @return the number
     */
    public int locationCount() {
        return locationCount;
    }

    /**
     * Returns the number of edges added so far.
     *
     * @return the number
     */
    public int edgeCount() {
        return edgeCount;
    }

    /**
     * Returns the bytes the builder holds accounted.
     *
     * @return the accounted bytes; 0 once the builder is closed or has built its automaton
     */
    @Override
    public long accountedBytes() {
        return storage.accountedBytes();
    }

    /**
     * Returns whether the builder has ended, by {@link #close} or {@link #build}.
     *
     * @return true if the builder is closed
     */
    @Override
    public boolean isClosed() {
        return closed;
    }

    /** Gives back everything the builder holds and closes it. Does nothing if it has ended. */
    @Override
    public void close() {
        if (!closed) {
            closed = true;
            storage.close();
            labelBegins = boundBegins = boundClocks = sources = targets = channels = null;
            resetBegins = emissionBegins = null;
            labels = resets = emissions = null;
            boundStrict = directions = null;
            boundConstants = null;
            guards = null;
        }
    }

    // ------------------------------------------------------------------ locations

    /**
     * Adds a location. The propositions and bounds added next belong to it, until the next
     * location is added.
     *
     * @return its number; locations are numbered from 0 in order of addition
     * @throws LimitExceeded if the budget or the largest array is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws IllegalStateException if the builder is closed
     */
    public int addLocation() {
        return insert(() -> {
            meter.tick();
            if (locationCount == labelBegins.length) {
                // The automaton has one offset more than it has locations.
                int capacity = capacity(locationCount, locationCount + 1L, MAX_ARRAY_LENGTH - 1, "locations");
                regrow((long) LOCATION_SLOT * locationCount, (long) LOCATION_SLOT * capacity, 2L * locationCount,
                        () -> {
                            int[] newLabels = Arrays.copyOf(labelBegins, capacity);
                            int[] newBounds = Arrays.copyOf(boundBegins, capacity);
                            labelBegins = newLabels;
                            boundBegins = newBounds;
                        });
            }
            labelBegins[locationCount] = labels.count;
            boundBegins[locationCount] = boundCount;
            return locationCount++;
        });
    }

    /**
     * Adds propositions to the last location.
     *
     * @param propositions the numbers of the propositions, in the first {@code count} elements
     * @param count how many
     * @throws NullPointerException if {@code propositions} is null
     * @throws IndexOutOfBoundsException if {@code count} is negative or above the array's length
     * @throws IllegalArgumentException if a number is negative
     * @throws LimitExceeded if the budget or the largest array is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws IllegalStateException if the builder is closed or has no location
     */
    public void addLabels(int[] propositions, int count) {
        insert(() -> {
            checkLast(locationCount, "location");
            addUses(labels, propositions, count, "propositions");
            return 0;
        });
    }

    /**
     * Adds an upper bound on a clock to the invariant of the last location.
     *
     * @param clock the number of the clock
     * @param strict true if the clock must stay below the constant, false if it may reach it
     * @param constant the constant, a natural number
     * @throws NullPointerException if {@code constant} is null
     * @throws IllegalArgumentException if {@code clock} is negative or {@code constant} is not a
     *     natural number
     * @throws LimitExceeded if the budget or the largest array is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws IllegalStateException if the builder is closed or has no location
     */
    public void addBound(int clock, boolean strict, Ext constant) {
        insert(() -> {
            checkLast(locationCount, "location");
            PropertyArgs.nonNull(constant, "constant");
            if (clock < 0) {
                throw new IllegalArgumentException("a negative clock number: " + clock);
            }
            if (!constant.isFinite() || constant.signum() < 0) {
                throw new IllegalArgumentException("not a natural number: " + constant);
            }
            meter.tick();
            if (boundCount == boundClocks.length) {
                int capacity = capacity(boundCount, boundCount + 1L, MAX_ARRAY_LENGTH, "upper bounds");
                regrow((long) BOUND_SLOT * boundCount, (long) BOUND_SLOT * capacity, 3L * boundCount, () -> {
                    int[] newClocks = Arrays.copyOf(boundClocks, capacity);
                    byte[] newStrict = Arrays.copyOf(boundStrict, capacity);
                    Ext[] newConstants = Arrays.copyOf(boundConstants, capacity);
                    boundClocks = newClocks;
                    boundStrict = newStrict;
                    boundConstants = newConstants;
                });
            }
            long bytes = GuardAtom.constantBytes(constant);
            storage.add(bytes);
            retained += bytes;
            boundClocks[boundCount] = clock;
            boundStrict[boundCount] = (byte) (strict ? 1 : 0);
            boundConstants[boundCount++] = constant;
            largestClock = Math.max(largestClock, clock);
            return 0;
        });
    }

    // ------------------------------------------------------------------ edges

    /**
     * Adds an edge without guard, channel, resets and events. Those given next belong to it, until
     * the next edge is added.
     *
     * @param source the number of its source, a location added before
     * @param target the number of its target, or {@link #NO_TARGET} if {@link #setTarget} gives it later
     * @return the number of the edge; edges are numbered from 0 in order of addition
     * @throws IllegalArgumentException if {@code source} is not a location added before, or
     *     {@code target} is neither one nor {@link #NO_TARGET}
     * @throws LimitExceeded if the budget or the largest array is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws IllegalStateException if the builder is closed
     */
    public int addEdge(int source, int target) {
        return insert(() -> {
            checkLocation(source);
            if (target != NO_TARGET) {
                checkLocation(target);
            }
            meter.tick();
            if (edgeCount == sources.length) {
                // The automaton has one offset more than it has edges.
                growEdges(capacity(edgeCount, edgeCount + 1L, MAX_ARRAY_LENGTH - 1, "edges"));
            }
            sources[edgeCount] = source;
            targets[edgeCount] = target;
            channels[edgeCount] = Automaton.NO_CHANNEL;
            resetBegins[edgeCount] = resets.count;
            emissionBegins[edgeCount] = emissions.count;
            return edgeCount++;
        });
    }

    private void growEdges(int capacity) {
        regrow((long) EDGE_SLOT * edgeCount, (long) EDGE_SLOT * capacity, 7L * edgeCount, () -> {
            int[] newSources = Arrays.copyOf(sources, capacity);
            int[] newTargets = Arrays.copyOf(targets, capacity);
            int[] newChannels = Arrays.copyOf(channels, capacity);
            byte[] newDirections = Arrays.copyOf(directions, capacity);
            Object[] newGuards = Arrays.copyOf(guards, capacity);
            int[] newResets = Arrays.copyOf(resetBegins, capacity);
            int[] newEmissions = Arrays.copyOf(emissionBegins, capacity);
            sources = newSources;
            targets = newTargets;
            channels = newChannels;
            directions = newDirections;
            guards = newGuards;
            resetBegins = newResets;
            emissionBegins = newEmissions;
        });
    }

    /**
     * Sets the target of an edge that was added without one.
     *
     * @param edge the number of the edge
     * @param target the number of its target, a location added before
     * @throws IllegalArgumentException if there is no such edge or location, or the edge has a target
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws LimitExceeded if the deadline has passed
     * @throws IllegalStateException if the builder is closed
     */
    public void setTarget(int edge, int target) {
        insert(() -> {
            if (edge < 0 || edge >= edgeCount || targets[edge] != NO_TARGET) {
                throw new IllegalArgumentException("no edge " + edge + " without a target");
            }
            checkLocation(target);
            meter.tick();
            targets[edge] = target;
            return 0;
        });
    }

    /**
     * Gives the last edge its guard. The builder takes over all bytes of {@code accounted}, which
     * must account the guard and its atoms, and leaves that reservation open and empty. If it
     * throws, the reservation is as before.
     *
     * @param guard the guard
     * @param accounted the reservation that accounts the guard and its atoms, and nothing else, on
     *     the budget of this builder
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if {@code accounted} belongs to another budget
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws LimitExceeded if the deadline has passed
     * @throws IllegalStateException if the builder or the reservation is closed, or the builder has
     *     no edge or its last edge has a guard
     */
    public void setGuard(BooleanFormula<GuardAtom> guard, Reservation accounted) {
        insert(() -> {
            checkLast(edgeCount, "edge");
            PropertyArgs.nonNull(guard, "guard");
            PropertyArgs.nonNull(accounted, "accounted");
            if (guards[edgeCount - 1] != null) {
                throw new IllegalStateException("the edge has a guard");
            }
            int largest = largestClock;
            for (int node = 0; node < guard.size(); node++) {
                meter.tick();
                if (guard.operator(node) == BooleanFormula.Operator.ATOM
                        && guard.atom(node) instanceof GuardAtom.ClockComparison comparison) {
                    largest = Math.max(largest, comparison.clock());
                }
            }
            long bytes = accounted.accountedBytes();
            accounted.moveTo(storage, bytes);
            retained += bytes;
            guards[edgeCount - 1] = guard;
            largestClock = largest;
            return 0;
        });
    }

    /**
     * Gives the last edge its channel.
     *
     * @param channel the number of the channel
     * @param direction the direction in which the edge uses it
     * @throws NullPointerException if {@code direction} is null
     * @throws IllegalArgumentException if {@code channel} is negative
     * @throws IllegalStateException if the builder is closed or has no edge, or its last edge has a
     *     channel
     */
    public void setChannel(int channel, Automaton.Direction direction) {
        insert(() -> {
            checkLast(edgeCount, "edge");
            PropertyArgs.nonNull(direction, "direction");
            if (channel < 0) {
                throw new IllegalArgumentException("a negative channel number: " + channel);
            }
            if (channels[edgeCount - 1] != Automaton.NO_CHANNEL) {
                throw new IllegalStateException("the edge has a channel");
            }
            channels[edgeCount - 1] = channel;
            directions[edgeCount - 1] = (byte) direction.ordinal();
            largestChannel = Math.max(largestChannel, channel);
            return 0;
        });
    }

    /**
     * Adds clocks that the last edge resets to 0.
     *
     * @param clocks the numbers of the clocks, in the first {@code count} elements
     * @param count how many
     * @throws NullPointerException if {@code clocks} is null
     * @throws IndexOutOfBoundsException if {@code count} is negative or above the array's length
     * @throws IllegalArgumentException if a number is negative
     * @throws LimitExceeded if the budget or the largest array is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws IllegalStateException if the builder is closed or has no edge
     */
    public void addResets(int[] clocks, int count) {
        insert(() -> {
            checkLast(edgeCount, "edge");
            addUses(resets, clocks, count, "resets");
            return 0;
        });
    }

    /**
     * Adds events that the last edge emits.
     *
     * @param events the numbers of the events, in the first {@code count} elements
     * @param count how many
     * @throws NullPointerException if {@code events} is null
     * @throws IndexOutOfBoundsException if {@code count} is negative or above the array's length
     * @throws IllegalArgumentException if a number is negative
     * @throws LimitExceeded if the budget or the largest array is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws IllegalStateException if the builder is closed or has no edge
     */
    public void addEmissions(int[] events, int count) {
        insert(() -> {
            checkLast(edgeCount, "edge");
            addUses(emissions, events, count, "events");
            return 0;
        });
    }

    // ------------------------------------------------------------------ the result

    /**
     * The tables of names of an automaton, each in the order of its numbers. The names of one table
     * must be distinct, which nothing checks.
     *
     * @param clocks the clocks
     * @param channels the channels
     * @param events the events
     * @param propositions the propositions of the locations
     * @param locations the texts of the locations
     */
    public record Tables(List<String> clocks, List<String> channels, List<String> events, List<String> propositions,
            List<String> locations) {

        /**
         * Checks the components, which are not copied: the lists must not change until the automaton
         * is built.
         *
         * @param clocks the clocks
         * @param channels the channels
         * @param events the events
         * @param propositions the propositions of the locations
         * @param locations the texts of the locations
         * @throws NullPointerException if an argument is null
         */
        public Tables {
            PropertyArgs.nonNull(clocks, "clocks");
            PropertyArgs.nonNull(channels, "channels");
            PropertyArgs.nonNull(events, "events");
            PropertyArgs.nonNull(propositions, "propositions");
            PropertyArgs.nonNull(locations, "locations");
        }
    }

    /**
     * Returns the automaton and closes the builder, also when it throws. The tables are copied. The
     * estimates of their texts, {@link Dtg#nameBytes} each, move from {@code texts} to the
     * automaton; if this throws, they are still in {@code texts}.
     *
     * @param name the name of the automaton
     * @param tables the tables of names
     * @param form what the texts of the locations are
     * @param initialLocation the number of the initial location
     * @param texts a reservation on the budget of this builder that accounts at least the texts of
     *     the tables
     * @return the automaton
     * @throws NullPointerException if an argument or a name of a table is null
     * @throws IllegalArgumentException if there is not one text per location, the initial location
     *     does not exist, a number that was used has no name in its table, or {@code texts} holds
     *     less than the texts or belongs to another budget
     * @throws IllegalStateException if the builder or {@code texts} is closed, or an edge has no target
     * @throws LimitExceeded if the budget is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     */
    public Automaton build(String name, Tables tables, Automaton.LocationForm form, int initialLocation,
            Reservation texts) {
        checkOpen();
        Reservation result = null;
        long moved = 0;
        try {
            PropertyArgs.nonNull(name, "name");
            PropertyArgs.nonNull(tables, "tables");
            PropertyArgs.nonNull(form, "form");
            PropertyArgs.nonNull(texts, "texts");
            Budget.Meter work = budget.meter();
            checkComplete(tables, initialLocation, work);
            result = budget.reserve(AUTOMATON_BYTES + Dtg.nameBytes(name));
            storage.moveTo(result, retained);
            retained = 0;
            Automaton.Parts parts = new Automaton.Parts();
            parts.name = name;
            parts.form = form;
            parts.initialLocation = initialLocation;
            parts.clocks = names(tables.clocks(), "clocks", result, work);
            parts.channels = names(tables.channels(), "channels", result, work);
            parts.events = names(tables.events(), "events", result, work);
            parts.propositions = names(tables.propositions(), "propositions", result, work);
            parts.locations = names(tables.locations(), "locations", result, work);
            parts.labelOffsets = offsets(labelBegins, locationCount, labels.count, result, work);
            parts.labels = ints(labels.values, labels.count, result, work);
            parts.boundOffsets = offsets(boundBegins, locationCount, boundCount, result, work);
            parts.boundClocks = ints(boundClocks, boundCount, result, work);
            parts.boundStrict = bytes(boundStrict, boundCount, result, work);
            result.add(8L * boundCount);
            work.add(boundCount);
            parts.boundConstants = Arrays.copyOf(boundConstants, boundCount);
            parts.sources = ints(sources, edgeCount, result, work);
            parts.targets = ints(targets, edgeCount, result, work);
            parts.edgeChannels = ints(channels, edgeCount, result, work);
            parts.edgeDirections = bytes(directions, edgeCount, result, work);
            result.add(8L * edgeCount);
            work.add(edgeCount);
            parts.guards = Arrays.copyOf(guards, edgeCount);
            parts.resetOffsets = offsets(resetBegins, edgeCount, resets.count, result, work);
            parts.resets = ints(resets.values, resets.count, result, work);
            parts.emissionOffsets = offsets(emissionBegins, edgeCount, emissions.count, result, work);
            parts.emissions = ints(emissions.values, emissions.count, result, work);
            long textBytes = textBytes(parts, work);
            texts.moveTo(result, textBytes);
            moved = textBytes;
            Runnable hook = constructionHook;
            if (hook != null) {
                hook.run();
            }
            Automaton automaton = new Automaton(parts, result);
            result = null;
            return automaton;
        } finally {
            if (result != null) {
                if (moved > 0) {
                    result.moveTo(texts, moved);
                }
                result.close();
            }
            close();
        }
    }

    private void checkComplete(Tables tables, int initialLocation, Budget.Meter work) {
        if (tables.locations().size() != locationCount) {
            throw new IllegalArgumentException(tables.locations().size() + " texts for " + locationCount
                    + " locations");
        }
        if (initialLocation < 0 || initialLocation >= locationCount) {
            throw new IllegalArgumentException("no initial location " + initialLocation);
        }
        checkNamed(largestClock, tables.clocks(), "clock");
        checkNamed(resets.largest, tables.clocks(), "clock");
        checkNamed(largestChannel, tables.channels(), "channel");
        checkNamed(emissions.largest, tables.events(), "event");
        checkNamed(labels.largest, tables.propositions(), "proposition");
        for (int edge = 0; edge < edgeCount; edge++) {
            work.tick();
            if (targets[edge] == NO_TARGET) {
                throw new IllegalStateException("edge " + edge + " has no target");
            }
        }
    }

    private static void checkNamed(int largest, List<String> table, String what) {
        if (largest >= table.size()) {
            throw new IllegalArgumentException(what + " " + largest + " has no name; there are " + table.size());
        }
    }

    private static String[] names(List<String> table, String what, Reservation target, Budget.Meter work) {
        target.add(8L * table.size());
        String[] copy = new String[table.size()];
        for (int i = 0; i < copy.length; i++) {
            work.tick();
            copy[i] = PropertyArgs.nonNull(table.get(i), what + "[" + i + "]");
        }
        return copy;
    }

    private static long textBytes(Automaton.Parts parts, Budget.Meter work) {
        long sum = 0;
        for (String[] table : new String[][] {parts.clocks, parts.channels, parts.events, parts.propositions,
                parts.locations}) {
            for (String text : table) {
                work.tick();
                sum += Dtg.nameBytes(text);
            }
        }
        return sum;
    }

    private static int[] ints(int[] values, int count, Reservation target, Budget.Meter work) {
        target.add(roundUp8(4L * count));
        work.add(count);
        return Arrays.copyOf(values, count);
    }

    private static byte[] bytes(byte[] values, int count, Reservation target, Budget.Meter work) {
        target.add(roundUp8(count));
        work.add(count);
        return Arrays.copyOf(values, count);
    }

    /** Returns the {@code count} begins and, after them, the end of the last row. */
    private static int[] offsets(int[] begins, int count, int end, Reservation target, Budget.Meter work) {
        target.add(roundUp8(4L * (count + 1L)));
        work.add(count);
        int[] offsets = new int[count + 1];
        System.arraycopy(begins, 0, offsets, 0, count);
        offsets[count] = end;
        return offsets;
    }

    // ------------------------------------------------------------------ insertions

    /** One insertion; returns the number of what it added, or 0. */
    private interface Insertion {
        int run();
    }

    /** Runs an insertion on the open builder and closes the builder if it meets an {@link Error}. */
    private int insert(Insertion insertion) {
        try {
            checkOpen();
            return insertion.run();
        } catch (Error e) {
            close();
            throw e;
        }
    }

    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("the builder is closed");
        }
    }

    private static void checkLast(int count, String what) {
        if (count == 0) {
            throw new IllegalStateException("no " + what + " was added");
        }
    }

    private void checkLocation(int location) {
        if (location < 0 || location >= locationCount) {
            throw new IllegalArgumentException("no location " + location);
        }
    }

    private void addUses(Uses uses, int[] numbers, int count, String what) {
        PropertyArgs.nonNull(numbers, what);
        if (count < 0 || count > numbers.length) {
            throw new IndexOutOfBoundsException(count + " elements of an array of " + numbers.length);
        }
        int largest = uses.largest;
        for (int i = 0; i < count; i++) {
            meter.tick();
            if (numbers[i] < 0) {
                throw new IllegalArgumentException("a negative number in the " + what + ": " + numbers[i]);
            }
            largest = Math.max(largest, numbers[i]);
        }
        meter.add(count);
        if (uses.count + (long) count > uses.values.length) {
            int old = uses.values.length;
            int capacity = capacity(old, uses.count + (long) count, MAX_ARRAY_LENGTH, what);
            regrow((long) USE_SLOT * old, (long) USE_SLOT * capacity, uses.count,
                    () -> uses.values = Arrays.copyOf(uses.values, capacity));
        }
        System.arraycopy(numbers, 0, uses.values, uses.count, count);
        uses.count += count;
        uses.largest = largest;
    }

    private static int capacity(int current, long needed, int most, String what) {
        if (needed > most) {
            throw new LimitExceeded(LimitExceeded.Kind.MEMORY,
                    "the " + what + " need " + needed + " array elements; at most " + most + " fit");
        }
        return (int) Math.min(most, Math.max(needed, 2L * current));
    }

    /**
     * Reserves {@code larger} bytes, counts the copy of {@code copied} elements, makes the larger
     * arrays, and gives back the {@code old} bytes; or, if that fails, the larger ones.
     */
    private void regrow(long old, long larger, long copied, Runnable copy) {
        storage.add(larger);
        boolean grown = false;
        try {
            meter.add(copied);
            copy.run();
            grown = true;
        } finally {
            storage.remove(grown ? old : larger);
        }
    }

    private static long roundUp8(long bytes) {
        return (bytes + 7) & ~7L;
    }
}
