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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A network of timed automata, immutable: automata in a fixed order that share clocks, channels,
 * events and propositions by name. {@link NetworkDeclaration#of} makes it.
 *
 * <p>The network has four tables of names, of its clocks, channels, events and propositions, each
 * numbered from 0 without repetition. The order of each table is that of the automata, and within an
 * automaton that of its own table; a name stands at its first occurrence. The extra names that the
 * network was given come after them, in their order, without those already there. For each automaton
 * the network maps the numbers of the automaton to its own. A clock that several automata name is
 * one clock, which they share.
 *
 * <p>An edge without a channel moves alone. Two edges of two different automata on one channel, one
 * sending and the other receiving, move together in a binary handshake.
 *
 * <p>The network holds its automata and accounts its own tables; {@link #close} closes all of them.
 * Accessors do not check whether the network is closed. They take constant time and do not poll,
 * except {@link #accountedBytes}, which adds up the automata.
 */
public final class Network implements Accounted {

    /**
     * The fixed part of a network: the object with its 11 references, its reservation, and the
     * headers of its 10 arrays.
     */
    private static final long NETWORK_BYTES = 56 + 64 + 10 * 16;
    /** The part of each automaton: its slot, and the slots and headers of its 4 maps. */
    private static final long AUTOMATON_BYTES = 8 + 4 * 8 + 4 * 16;
    /** The estimate of one entry of a map from names to numbers, as for a graph's names and its boxed number. */
    private static final long MAP_ENTRY_BYTES = 96;
    private static final long MAP_ALLOWANCE_BYTES = DtgBuilder.NAME_TABLE_ALLOWANCE_BYTES;
    private static final int FIRST_CAPACITY = 8;
    private static final int MAX_ARRAY_LENGTH = Integer.MAX_VALUE - 8;

    private final Automaton[] automata;
    private final String[] clocks;
    private final String[] channels;
    private final String[] events;
    private final String[] propositions;
    private final int[][] clockMaps;
    private final int[][] channelMaps;
    private final int[][] eventMaps;
    private final int[][] propositionMaps;
    /** The index of the first automaton that has each channel; -1 for an extra name or a written direction. */
    private final int[] firstUsers;
    private final Reservation storage;

    private Network(Automaton[] automata, Table clocks, Table channels, Table events, Table propositions,
            int[] firstUsers, Reservation storage) {
        this.automata = automata;
        this.clocks = clocks.names;
        this.channels = channels.names;
        this.events = events.names;
        this.propositions = propositions.names;
        this.clockMaps = clocks.maps;
        this.channelMaps = channels.maps;
        this.eventMaps = events.maps;
        this.propositionMaps = propositions.maps;
        this.firstUsers = firstUsers;
        this.storage = storage;
    }

    /**
     * Makes a network of open automata. It takes them over only when it returns; when it throws, it
     * has given back what it reserved and has closed none.
     *
     * @param automata the automata
     * @param extra the names besides those of the automata
     * @param budget the budget
     * @param meter the meter that counts the work
     * @return the network
     */
    static Network of(List<Automaton> automata, NetworkDeclaration.ExtraNames extra, Budget budget,
            Budget.Meter meter) {
        int size = automata.size();
        Reservation storage = budget.reserve(NETWORK_BYTES + AUTOMATON_BYTES * size);
        boolean handedOver = false;
        try {
            meter.add(size);
            Automaton[] members = automata.toArray(new Automaton[size]);
            Table clocks = table(members, Names.CLOCKS, extra.clocks(), storage, meter);
            Table channels = table(members, Names.CHANNELS, extra.channels(), storage, meter);
            Table events = table(members, Names.EVENTS, extra.events(), storage, meter);
            Table propositions = table(members, Names.PROPOSITIONS, List.of(), storage, meter);
            int[] firstUsers = firstUsers(members, channels, storage, meter);
            NetworkDeclaration.beforeConstruction("network");
            Network network = new Network(members, clocks, channels, events, propositions, firstUsers, storage);
            handedOver = true;
            return network;
        } finally {
            if (!handedOver) {
                storage.close();
            }
        }
    }

    /** The four kinds of name that automata share. */
    private enum Names {
        CLOCKS, CHANNELS, EVENTS, PROPOSITIONS;

        int count(Automaton automaton) {
            return switch (this) {
                case CLOCKS -> automaton.clockCount();
                case CHANNELS -> automaton.channelCount();
                case EVENTS -> automaton.eventCount();
                case PROPOSITIONS -> automaton.propositionCount();
            };
        }

        String name(Automaton automaton, int number) {
            return switch (this) {
                case CLOCKS -> automaton.clock(number);
                case CHANNELS -> automaton.channel(number);
                case EVENTS -> automaton.event(number);
                case PROPOSITIONS -> automaton.proposition(number);
            };
        }
    }

    /** One table of names of the network, with the map of each automaton into it. */
    private record Table(String[] names, int[][] maps) {
    }

    /**
     * Makes one table of names. Its storage is added to {@code storage}; the map from names to
     * numbers and the growing table are accounted apart until it returns.
     */
    private static Table table(Automaton[] automata, Names kind, List<String> extra, Reservation storage,
            Budget.Meter meter) {
        Reservation scratch = storage.budget().reserve(MAP_ALLOWANCE_BYTES);
        try {
            Numbering numbering = new Numbering(scratch, meter);
            int[][] maps = new int[automata.length][];
            for (int a = 0; a < automata.length; a++) {
                meter.tick();
                int count = kind.count(automata[a]);
                storage.add(roundUp8(4L * count));
                int[] map = new int[count];
                for (int i = 0; i < count; i++) {
                    map[i] = numbering.number(kind.name(automata[a], i));
                }
                maps[a] = map;
            }
            for (String name : extra) {
                int before = numbering.count;
                numbering.number(PropertyArgs.nonNull(name, "extra name"));
                if (numbering.count > before) {
                    // The text of an extra name belongs to no automaton.
                    storage.add(Dtg.nameBytes(name));
                }
            }
            storage.add(8L * numbering.count);
            meter.add(numbering.count);
            return new Table(Arrays.copyOf(numbering.names, numbering.count), maps);
        } finally {
            scratch.close();
        }
    }

    /** Numbers names from 0 in the order in which they first come, accounted in a reservation of its user. */
    private static final class Numbering {
        private final Reservation storage;
        private final Budget.Meter meter;
        private final Map<String, Integer> numbers = new HashMap<>();
        private String[] names = new String[0];
        private int count;

        Numbering(Reservation storage, Budget.Meter meter) {
            this.storage = storage;
            this.meter = meter;
        }

        /** Returns the number of {@code name}, a new one if it has none. */
        int number(String name) {
            // The name, and its lookup in the map; below, its insertion.
            meter.add(2);
            Integer known = numbers.get(name);
            if (known != null) {
                return known;
            }
            meter.tick();
            if (count == names.length) {
                grow();
            }
            storage.add(MAP_ENTRY_BYTES);
            numbers.put(name, count);
            names[count] = name;
            return count++;
        }

        private void grow() {
            if (count == MAX_ARRAY_LENGTH) {
                throw new LimitExceeded(LimitExceeded.Kind.MEMORY,
                        "a network has more than " + MAX_ARRAY_LENGTH + " names of one kind");
            }
            int capacity = (int) Math.min(MAX_ARRAY_LENGTH, Math.max(FIRST_CAPACITY, 2L * count));
            storage.add(8L * capacity);
            meter.add(count);
            names = Arrays.copyOf(names, capacity);
            storage.remove(8L * count);
        }
    }

    /** The users of a channel, up to the third, in the low bits of its mark. */
    private static final int USERS = 3;
    /** The mark of a channel that an edge uses in direction {@link Automaton.Direction#EITHER}. */
    private static final int USED_EITHER = 4;
    /** The mark of a channel that an edge uses in a direction of its own. */
    private static final int USED_DIRECTED = 8;

    /**
     * Returns the first automaton that has each channel, and checks that the automata say enough to
     * give each edge a direction. A channel that an edge uses in a direction of its own gets -1. The
     * marks of the channels are accounted until it returns.
     */
    private static int[] firstUsers(Automaton[] automata, Table channels, Reservation storage, Budget.Meter meter) {
        int count = channels.names.length;
        storage.add(roundUp8(4L * count));
        meter.add(count);
        int[] first = new int[count];
        Arrays.fill(first, -1);
        Reservation scratch = storage.budget().reserve(16 + roundUp8(count));
        try {
            byte[] marks = new byte[count];
            for (int a = 0; a < automata.length; a++) {
                meter.tick();
                int[] map = channels.maps[a];
                for (int channel : map) {
                    meter.tick();
                    if (first[channel] < 0) {
                        first[channel] = a;
                    }
                    if ((marks[channel] & USERS) < USERS) {
                        marks[channel]++;
                    }
                }
                for (int edge = 0; edge < automata[a].edgeCount(); edge++) {
                    meter.tick();
                    int channel = automata[a].channelOf(edge);
                    if (channel != Automaton.NO_CHANNEL) {
                        marks[map[channel]] |= automata[a].direction(edge) == Automaton.Direction.EITHER
                                ? USED_EITHER : USED_DIRECTED;
                    }
                }
            }
            for (int channel = 0; channel < count; channel++) {
                meter.tick();
                int mark = marks[channel];
                if ((mark & USED_EITHER) != 0 && ((mark & USED_DIRECTED) != 0 || (mark & USERS) == USERS)) {
                    throw new IllegalArgumentException("the channel " + channel
                            + " has edges that do not say their direction, and "
                            + ((mark & USED_DIRECTED) != 0 ? "others that do" : "more than two automata"));
                }
                if ((mark & USED_DIRECTED) != 0) {
                    first[channel] = -1;
                }
            }
            return first;
        } finally {
            scratch.close();
        }
    }

    /**
     * Returns the number of automata.
     *
     * @return the number, at least 1
     */
    public int automatonCount() {
        return automata.length;
    }

    /**
     * Returns an automaton, which the network holds.
     *
     * @param automaton its index, from 0
     * @return the automaton
     * @throws IndexOutOfBoundsException if there is no such automaton
     */
    public Automaton automaton(int automaton) {
        return automata[automaton];
    }

    /**
     * Returns the number of clocks of the network.
     *
     * @return the number
     */
    public int clockCount() {
        return clocks.length;
    }

    /**
     * Returns the name of a clock of the network.
     *
     * @param clock the number of the clock in the network
     * @return its name
     * @throws IndexOutOfBoundsException if there is no such clock
     */
    public String clock(int clock) {
        return clocks[clock];
    }

    /**
     * Returns the number that a clock of an automaton has in the network.
     *
     * @param automaton the index of the automaton
     * @param clock the number of the clock in the automaton
     * @return its number in the network
     * @throws IndexOutOfBoundsException if there is no such automaton or clock
     */
    public int clockNumber(int automaton, int clock) {
        return clockMaps[automaton][clock];
    }

    /**
     * Returns the number of channels of the network.
     *
     * @return the number
     */
    public int channelCount() {
        return channels.length;
    }

    /**
     * Returns the name of a channel of the network.
     *
     * @param channel the number of the channel in the network
     * @return its name
     * @throws IndexOutOfBoundsException if there is no such channel
     */
    public String channel(int channel) {
        return channels[channel];
    }

    /**
     * Returns the number that a channel of an automaton has in the network.
     *
     * @param automaton the index of the automaton
     * @param channel the number of the channel in the automaton
     * @return its number in the network
     * @throws IndexOutOfBoundsException if there is no such automaton or channel
     */
    public int channelNumber(int automaton, int channel) {
        return channelMaps[automaton][channel];
    }

    /**
     * Returns the number of events of the network.
     *
     * @return the number
     */
    public int eventCount() {
        return events.length;
    }

    /**
     * Returns the name of an event of the network.
     *
     * @param event the number of the event in the network
     * @return its name
     * @throws IndexOutOfBoundsException if there is no such event
     */
    public String event(int event) {
        return events[event];
    }

    /**
     * Returns the number that an event of an automaton has in the network.
     *
     * @param automaton the index of the automaton
     * @param event the number of the event in the automaton
     * @return its number in the network
     * @throws IndexOutOfBoundsException if there is no such automaton or event
     */
    public int eventNumber(int automaton, int event) {
        return eventMaps[automaton][event];
    }

    /**
     * Returns the number of propositions of the network.
     *
     * @return the number
     */
    public int propositionCount() {
        return propositions.length;
    }

    /**
     * Returns the name of a proposition of the network.
     *
     * @param proposition the number of the proposition in the network
     * @return its name
     * @throws IndexOutOfBoundsException if there is no such proposition
     */
    public String proposition(int proposition) {
        return propositions[proposition];
    }

    /**
     * Returns the number that a proposition of an automaton has in the network.
     *
     * @param automaton the index of the automaton
     * @param proposition the number of the proposition in the automaton
     * @return its number in the network
     * @throws IndexOutOfBoundsException if there is no such automaton or proposition
     */
    public int propositionNumber(int automaton, int proposition) {
        return propositionMaps[automaton][proposition];
    }

    /**
     * Returns the direction in which an edge uses its channel: its own, or, if it says
     * {@link Automaton.Direction#EITHER}, that of {@link #channelDirection}.
     *
     * @param automaton the index of the automaton
     * @param edge the number of the edge in the automaton
     * @return {@link Automaton.Direction#SEND} or {@link Automaton.Direction#RECEIVE}
     * @throws IndexOutOfBoundsException if there is no such automaton or edge
     * @throws IllegalArgumentException if the edge has no channel
     */
    public Automaton.Direction direction(int automaton, int edge) {
        Automaton.Direction own = automata[automaton].direction(edge);
        return own == Automaton.Direction.EITHER
                ? channelDirection(automaton, automata[automaton].channelOf(edge)) : own;
    }

    /**
     * Returns the direction in which an automaton uses one of its channels when no edge of the network
     * says a direction for it: the first automaton of the network that has the channel sends, any
     * other receives. A channel on no edge has a direction too.
     *
     * @param automaton the index of the automaton
     * @param channel the number of the channel in the automaton
     * @return {@link Automaton.Direction#SEND} or {@link Automaton.Direction#RECEIVE}
     * @throws IndexOutOfBoundsException if there is no such automaton or channel
     * @throws IllegalArgumentException if an edge of the network uses the channel in the direction
     *     {@link Automaton.Direction#SEND} or {@link Automaton.Direction#RECEIVE}, so that no one
     *     direction belongs to the automaton
     */
    public Automaton.Direction channelDirection(int automaton, int channel) {
        int first = firstUsers[channelMaps[automaton][channel]];
        if (first < 0) {
            throw new IllegalArgumentException("the edges on channel " + channel + " of automaton " + automaton
                    + " have directions of their own");
        }
        return first == automaton ? Automaton.Direction.SEND : Automaton.Direction.RECEIVE;
    }

    /**
     * Returns the bytes of the network's tables and of its automata.
     *
     * @return the accounted bytes; 0 once closed
     */
    @Override
    public long accountedBytes() {
        long sum = storage.accountedBytes();
        for (Automaton automaton : automata) {
            sum += automaton.accountedBytes();
        }
        return sum;
    }

    @Override
    public boolean isClosed() {
        return storage.isClosed();
    }

    /** Gives back the bytes of the tables and closes the automata. Does nothing if already closed. */
    @Override
    public void close() {
        if (!storage.isClosed()) {
            storage.close();
            for (Automaton automaton : automata) {
                automaton.close();
            }
        }
    }

    /** Gives back the bytes of the tables only: the automata stay with their owner. */
    void closeTables() {
        storage.close();
    }

    private static long roundUp8(long bytes) {
        return (bytes + 7) & ~7L;
    }
}
