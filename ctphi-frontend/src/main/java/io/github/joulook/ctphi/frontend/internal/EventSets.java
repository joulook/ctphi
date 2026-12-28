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
import io.github.joulook.ctphi.core.api.Network;
import io.github.joulook.ctphi.core.api.Reservation;

/** The different sets of events that edges emit, numbered from 0. Set 0 is the empty one. */
final class EventSets {

    /** The number of the empty set. */
    static final int EMPTY = 0;

    private static final int FIRST_CAPACITY = 16;

    /** Each set as the row of its events in increasing order. */
    private final RowTable sets;
    private final Reservation storage;
    private final Budget.Meter meter;
    /** Room for the set that is being made. */
    private int[] made = new int[0];

    /**
     * Creates the table with the empty set.
     *
     * @param storage the reservation that accounts it; its owner closes it
     * @param meter the meter that counts the work
     * @param seed the seed of the hash function
     */
    EventSets(Reservation storage, Budget.Meter meter, long seed) {
        this.sets = new RowTable(-1, new IntBlocks(storage), storage, meter, seed);
        this.storage = storage;
        this.meter = meter;
        sets.number(made, 0);
    }

    /**
     * Returns the number of events of a set.
     *
     * @param set the number of the set
     * @return its size
     */
    int size(int set) {
        return sets.length(set);
    }

    /**
     * Returns one event of a set.
     *
     * @param set the number of the set
     * @param index the index of the event, in increasing order of the events
     * @return the number of the event in the network
     */
    int event(int set, int index) {
        return sets.get(set, index);
    }

    /**
     * Returns the set of the events that an edge emits.
     *
     * @param network the network
     * @param automaton the index of the automaton
     * @param edge the number of the edge in the automaton
     * @return the number of the set
     */
    int emitted(Network network, int automaton, int edge) {
        Automaton member = network.automaton(automaton);
        int count = member.emissionCount(edge);
        if (count == 0) {
            return EMPTY;
        }
        makeRoom(count);
        boolean increasing = true;
        for (int i = 0; i < count; i++) {
            meter.tick();
            made[i] = network.eventNumber(automaton, member.emission(edge, i));
            increasing &= i == 0 || made[i - 1] < made[i];
        }
        return sets.number(made, increasing ? count : sortedDistinct(count));
    }

    /**
     * Returns the union of two sets.
     *
     * @param left the number of one set
     * @param right the number of the other
     * @return the number of the union
     */
    int union(int left, int right) {
        if (left == right || right == EMPTY) {
            return left;
        }
        if (left == EMPTY) {
            return right;
        }
        int m = sets.length(left);
        int n = sets.length(right);
        makeRoom((long) m + n);
        int size = 0;
        int i = 0;
        int j = 0;
        while (i < m || j < n) {
            meter.tick();
            int a = i < m ? sets.get(left, i) : Integer.MAX_VALUE;
            int b = j < n ? sets.get(right, j) : Integer.MAX_VALUE;
            made[size++] = Math.min(a, b);
            if (a <= b) {
                i++;
            }
            if (b <= a) {
                j++;
            }
        }
        return sets.number(made, size);
    }

    /**
     * Makes room for the events of a set; what the room held is lost.
     *
     * @param size the number of events
     */
    void makeRoom(long size) {
        if (size <= made.length) {
            return;
        }
        int needed = Lengths.limited(size, "an edge emits", "events");
        int larger = (int) Math.max(Math.max(FIRST_CAPACITY, needed), Math.min(Lengths.MAX, 2L * made.length));
        storage.add(16 + IntBlocks.arrayBytes(larger));
        int before = made.length;
        made = new int[larger];
        if (before > 0) {
            storage.remove(16 + IntBlocks.arrayBytes(before));
        }
    }

    /** Sorts the first {@code size} events by heapsort, removes repetitions, and returns how many are left. */
    private int sortedDistinct(int size) {
        for (int root = size / 2 - 1; root >= 0; root--) {
            siftDown(root, size);
        }
        for (int end = size - 1; end > 0; end--) {
            int largest = made[0];
            made[0] = made[end];
            made[end] = largest;
            siftDown(0, end);
        }
        int distinct = 0;
        for (int i = 0; i < size; i++) {
            meter.tick();
            if (i == 0 || made[i] != made[i - 1]) {
                made[distinct++] = made[i];
            }
        }
        return distinct;
    }

    private void siftDown(int from, int size) {
        int root = from;
        int value = made[root];
        while (true) {
            meter.tick();
            long child = 2L * root + 1;
            if (child >= size) {
                break;
            }
            int larger = (int) child;
            if (larger + 1 < size && made[larger + 1] > made[larger]) {
                larger++;
            }
            if (made[larger] <= value) {
                break;
            }
            made[root] = made[larger];
            root = larger;
        }
        made[root] = value;
    }
}
