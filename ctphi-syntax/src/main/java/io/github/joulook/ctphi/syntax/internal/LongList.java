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
import java.util.Arrays;

/**
 * A growing array of line numbers, accounted in a reservation of its user as {@link IntList} is,
 * with 8 bytes per slot of capacity.
 */
final class LongList {

    private static final long[] EMPTY = new long[0];

    private final Reservation storage;
    private final Budget.Meter meter;
    private long[] values = EMPTY;
    private int size;

    /**
     * Creates an empty list, which accounts nothing.
     *
     * @param storage the reservation that accounts the slots; its owner closes it
     * @param meter the meter that counts the copies
     */
    LongList(Reservation storage, Budget.Meter meter) {
        this.storage = storage;
        this.meter = meter;
    }

    /**
     * Adds a number.
     *
     * @param value the number
     * @throws LimitExceeded if the larger array exceeds the memory limit or the largest array
     */
    void add(long value) {
        if (size == values.length) {
            grow();
        }
        values[size++] = value;
    }

    /**
     * Returns a number.
     *
     * @param index its index, below the number of numbers added
     * @return the number
     */
    long get(int index) {
        return values[index];
    }

    /**
     * Replaces a number.
     *
     * @param index its index, below the number of numbers added
     * @param value the new number
     */
    void set(int index, long value) {
        values[index] = value;
    }

    private void grow() {
        if (size == GrowingList.MAX_CAPACITY) {
            throw new LimitExceeded(LimitExceeded.Kind.MEMORY,
                    "a list has more than " + GrowingList.MAX_CAPACITY + " entries");
        }
        int larger = size == 0 ? GrowingList.FIRST_CAPACITY : (int) Math.min(GrowingList.MAX_CAPACITY, 2L * size);
        storage.add(arrayBytes(larger));
        boolean grown = false;
        try {
            meter.add(size);
            values = Arrays.copyOf(values, larger);
            grown = true;
        } finally {
            if (!grown) {
                storage.remove(arrayBytes(larger));
            }
        }
        storage.remove(arrayBytes(size));
    }

    private static long arrayBytes(int slots) {
        return slots == 0 ? 0 : Estimates.ARRAY_HEADER + (long) Long.BYTES * slots;
    }
}
