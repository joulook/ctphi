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

package io.github.joulook.ctphi.syntax.internal;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The names of one kind in a component file, numbered from 0 in the order of their first
 * occurrence, each with a mark: the number of the last list in which it occurred.
 *
 * <p>The table accounts, in the reservation of its user, {@link Estimates#TABLE_ALLOWANCE} bytes
 * when it is made, {@link Estimates#MAP_ENTRY} per name, the marks as {@link IntList} says, and
 * {@link Estimates#SLOT} per slot of the list of listed names. The estimate of each text,
 * {@link Dtg#nameBytes}, goes to another reservation, which hands the texts of the listed names to
 * the automaton.
 */
final class NameTable {

    /** What {@link #find} returns for a name that the table does not have. */
    static final int NONE = -1;

    private final Reservation storage;
    private final Reservation texts;
    private final Budget.Meter meter;
    private final Map<String, Integer> numbers = new HashMap<>();
    private final IntList marks;
    private final GrowingList<String> listed;

    /**
     * Creates an empty table.
     *
     * @param storage the reservation that accounts the table; its owner closes it
     * @param texts the reservation that accounts the texts of the names; its owner closes it
     * @param meter the meter that counts the work
     * @throws LimitExceeded if the allowance exceeds the memory limit
     */
    NameTable(Reservation storage, Reservation texts, Budget.Meter meter) {
        storage.add(Estimates.TABLE_ALLOWANCE);
        this.storage = storage;
        this.texts = texts;
        this.meter = meter;
        this.marks = new IntList(storage, meter);
        this.listed = new GrowingList<>(storage, meter);
    }

    /**
     * Returns the number of a name.
     *
     * @param name the name
     * @return its number, or {@link #NONE}
     */
    int find(String name) {
        meter.tick();
        Integer number = numbers.get(name);
        return number == null ? NONE : number;
    }

    /**
     * Adds a name that the table does not have, and lists it. Every name added before it is listed.
     *
     * @param name the name
     * @return its number
     * @throws LimitExceeded if the memory limit is reached
     */
    int add(String name) {
        int number = addUnlisted(name);
        listed.add(name);
        return number;
    }

    /**
     * Adds a name that the table does not have, without listing it: it is used and not declared.
     *
     * @param name the name
     * @return its number, at least {@link #listedCount}
     * @throws LimitExceeded if the memory limit is reached
     */
    int addUnlisted(String name) {
        meter.tick();
        texts.add(Estimates.string(name.length()));
        chargeEntry(storage);
        int number = numbers.size();
        marks.add(0);
        numbers.put(name, number);
        return number;
    }

    /** Charges one entry of a map, at a place of its own, so that a test can add these charges up. */
    private static void chargeEntry(Reservation storage) {
        storage.add(Estimates.MAP_ENTRY);
    }

    /**
     * Marks a name with the number of a list, and tells whether it had this mark.
     *
     * @param number the number of the name
     * @param list the number of the list, from 1; larger than that of every list before it
     * @return whether the name occurred in this list before
     */
    boolean mark(int number, int list) {
        boolean marked = marks.get(number) == list;
        marks.set(number, list);
        return marked;
    }

    /**
     * Returns the number of listed names, which have the smallest numbers.
     *
     * @return the number
     */
    int listedCount() {
        return listed.size();
    }

    /**
     * Returns the listed names in the order of their numbers.
     *
     * @return a view of the names
     */
    List<String> listed() {
        return listed.view();
    }
}
