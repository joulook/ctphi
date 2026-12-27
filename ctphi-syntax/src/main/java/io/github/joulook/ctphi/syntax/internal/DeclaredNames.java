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
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import io.github.joulook.ctphi.syntax.internal.accounting.GrowingList;
import java.util.HashMap;
import java.util.Map;

/**
 * The names of one kind that a network declares, numbered from 0 in the order of their first
 * declaration, each with the line of that declaration.
 *
 * <p>Accounted in the reservation of its user: {@link Estimates#TABLE_ALLOWANCE} bytes when it is
 * made; per name {@link Estimates#MAP_ENTRY} and its text; {@link Estimates#SLOT} per slot of the
 * list of names; and the lines as {@link LongList} says. Each look-up and each new entry counts one
 * unit on the meter.
 */
final class DeclaredNames {

    /** What {@link #find} returns for a name that is not declared. */
    static final int NONE = -1;

    private final Reservation storage;
    private final Budget.Meter meter;
    private final Map<String, Integer> numbers = new HashMap<>();
    private final GrowingList<String> names;
    private final LongList lines;

    /**
     * Creates an empty table.
     *
     * @param storage the reservation that accounts the table; its owner closes it
     * @param meter the meter that counts the work
     * @throws LimitExceeded if the allowance exceeds the memory limit
     */
    DeclaredNames(Reservation storage, Budget.Meter meter) {
        chargeTable(storage);
        this.storage = storage;
        this.meter = meter;
        this.names = new GrowingList<>(storage, meter);
        this.lines = new LongList(storage, meter);
    }

    /** Charges the allowance of the map, at a place of its own, so that a test can tell it from the entries. */
    private static void chargeTable(Reservation storage) {
        storage.add(Estimates.TABLE_ALLOWANCE);
    }

    /** Charges one entry of the map, at a place of its own, so that a test can add these charges up. */
    private static void chargeEntry(Reservation storage) {
        storage.add(Estimates.MAP_ENTRY);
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
     * Adds a name that the table does not have.
     *
     * @param name the name
     * @param line the line of its declaration
     * @return its number
     * @throws LimitExceeded if the memory limit is reached
     */
    int add(String name, long line) {
        meter.tick();
        storage.add(Estimates.string(name.length()));
        chargeEntry(storage);
        int number = names.size();
        names.add(name);
        lines.add(line);
        numbers.put(name, number);
        return number;
    }

    /**
     * Returns the number of names.
     *
     * @return the number
     */
    int size() {
        return names.size();
    }

    /**
     * Returns a name.
     *
     * @param number its number
     * @return the name
     */
    String name(int number) {
        return names.get(number);
    }

    /**
     * Returns the line of the first declaration of a name.
     *
     * @param number the number of the name
     * @return the line
     */
    long line(int number) {
        return lines.get(number);
    }
}
