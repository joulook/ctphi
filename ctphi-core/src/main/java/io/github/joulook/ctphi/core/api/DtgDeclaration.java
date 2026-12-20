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

/**
 * A {@code dtg} declaration, read: its graph, the names of its states, and how many of the
 * propositions of the graph are events.
 *
 * <p>States are numbered in the order of their declarations. The propositions of the graph are the
 * events in the order of their declaration, numbered from 0, then the other propositions, so a
 * proposition number denotes an event exactly when it is below {@link #eventCount}.
 *
 * <p>The graph accounts its own memory. The declaration accounts in addition the names of its
 * states, {@link #stateNameBytes} each, with a reservation that the reader made while it read
 * them and hands over to the declaration. {@link #close} closes both.
 */
public final class DtgDeclaration implements ModelDeclaration {

    private final String file;
    private final Name name;
    private final Dtg dtg;
    private final String[] stateNames;
    private final int eventCount;
    private final Reservation names;

    /**
     * Creates the declaration, which takes over the graph, the array of state names and the
     * reservation of the names: the caller no longer uses or closes them.
     *
     * @param file the path of the file that declares it, as given on the command line
     * @param name the name of the declaration, at its position
     * @param dtg the graph
     * @param stateNames the name of each state, indexed by state number
     * @param eventCount the number of events, the first propositions of the graph
     * @param names the reservation that accounts the state names
     * @throws NullPointerException if an argument or a state name is null
     * @throws IllegalArgumentException if the number of names is not the number of states, or
     *     {@code eventCount} is negative or above the number of propositions
     * @throws IllegalStateException if the graph or the reservation is closed
     */
    public DtgDeclaration(String file, Name name, Dtg dtg, String[] stateNames, int eventCount, Reservation names) {
        PropertyArgs.nonNull(file, "file");
        PropertyArgs.nonNull(name, "name");
        PropertyArgs.nonNull(dtg, "dtg");
        PropertyArgs.nonNull(stateNames, "stateNames");
        PropertyArgs.nonNull(names, "names");
        for (int i = 0; i < stateNames.length; i++) {
            if (stateNames[i] == null) {
                throw new NullPointerException("stateNames[" + i + "]");
            }
        }
        if (stateNames.length != dtg.stateCount()) {
            throw new IllegalArgumentException(stateNames.length + " state names for " + dtg.stateCount() + " states");
        }
        if (eventCount < 0 || eventCount > dtg.propositionCount()) {
            throw new IllegalArgumentException("event count " + eventCount + " for " + dtg.propositionCount()
                    + " propositions");
        }
        if (dtg.isClosed() || names.isClosed()) {
            throw new IllegalStateException("the graph or the reservation is closed");
        }
        this.file = file;
        this.name = name;
        this.dtg = dtg;
        this.stateNames = stateNames;
        this.eventCount = eventCount;
        this.names = names;
    }

    /**
     * Returns the bytes accounted for the name of one state: 8 for the reference and the estimate
     * of the string, as {@link Dtg} estimates the names of propositions. The estimate depends on
     * the length of the name only, so a reader can reserve it before it makes the string.
     *
     * @param length the number of characters of the name
     * @return the bytes
     * @throws IllegalArgumentException if {@code length} is negative
     */
    public static long stateNameBytes(int length) {
        return 8 + Dtg.nameBytes(length);
    }

    /**
     * Returns {@link ModelDeclaration.Kind#DTG}.
     *
     * @return the kind
     */
    @Override
    public Kind kind() {
        return Kind.DTG;
    }

    @Override
    public Name name() {
        return name;
    }

    @Override
    public String file() {
        return file;
    }

    /**
     * Returns the graph, which the declaration holds.
     *
     * @return the graph
     */
    public Dtg dtg() {
        return dtg;
    }

    /**
     * Returns the name of a state.
     *
     * @param state the state
     * @return its name
     * @throws IndexOutOfBoundsException if there is no such state
     */
    public String stateName(int state) {
        return stateNames[state];
    }

    /**
     * Returns the number of events: the propositions numbered below it are the events.
     *
     * @return the number of events
     */
    public int eventCount() {
        return eventCount;
    }

    /**
     * Returns the bytes of the graph and of the state names.
     *
     * @return the accounted bytes; 0 once closed
     */
    @Override
    public long accountedBytes() {
        return dtg.accountedBytes() + names.accountedBytes();
    }

    @Override
    public boolean isClosed() {
        return names.isClosed();
    }

    @Override
    public void close() {
        dtg.close();
        names.close();
    }
}
