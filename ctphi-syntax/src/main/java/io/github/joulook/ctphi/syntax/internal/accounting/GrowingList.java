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

package io.github.joulook.ctphi.syntax.internal.accounting;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A list being built, whose slots are accounted by capacity, {@link Estimates#SLOT} bytes each, in
 * a reservation that its owner holds.
 *
 * <p>Growth: before the list grows, its whole new capacity is reserved; then the list is grown to
 * exactly that capacity, which copies its entries (counted on the meter as their number), and only
 * then is the old capacity given back. If the growth fails, the new capacity is given back with
 * the same amount that reserved it, and the list is as it was. The first entry reserves
 * {@value #FIRST_CAPACITY} slots; an empty list accounts nothing.
 *
 * @param <E> the type of the entries
 */
public final class GrowingList<E> {

    /** The capacity reserved for the first entry. */
    public static final int FIRST_CAPACITY = 8;

    /** The largest capacity, as the JDK allows for an array. */
    public static final int MAX_CAPACITY = Integer.MAX_VALUE - 8;

    private final Reservation storage;
    private final Budget.Meter meter;
    private final ArrayList<E> entries = new ArrayList<>(0);
    private int capacity;

    /**
     * Creates an empty list.
     *
     * @param storage the reservation that accounts the slots; its owner closes it
     * @param meter the meter that counts the copies
     */
    public GrowingList(Reservation storage, Budget.Meter meter) {
        this.storage = storage;
        this.meter = meter;
    }

    /**
     * Adds an entry, growing the list first if it is full.
     *
     * @param entry the entry
     * @throws LimitExceeded if the new capacity exceeds the memory limit, or the list is as long
     *     as a list can be
     */
    public void add(E entry) {
        if (entries.size() == capacity) {
            grow();
        }
        entries.add(entry);
    }

    /**
     * Returns the number of entries.
     *
     * @return the size
     */
    public int size() {
        return entries.size();
    }

    /**
     * Returns whether the list has no entry.
     *
     * @return whether it is empty
     */
    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /**
     * Returns an entry.
     *
     * @param index its index
     * @return the entry
     */
    public E get(int index) {
        return entries.get(index);
    }

    /**
     * Returns a view of the entries, valid until the list changes.
     *
     * @return the entries
     */
    public List<E> view() {
        return Collections.unmodifiableList(entries);
    }

    /**
     * Returns the bytes the slots account: {@link Estimates#SLOT} per slot of capacity.
     *
     * @return the bytes
     */
    public long accountedBytes() {
        return Estimates.SLOT * capacity;
    }

    /**
     * Removes the first {@code count} entries; the capacity, and so the accounting, stays. It
     * neither polls nor counts, so that it can run in a {@code finally} block: the caller has
     * counted the entries it went through, and the entries that move forward are at most those
     * left behind by a failure.
     *
     * @param count the number of entries to remove, from 0 to {@link #size()}
     * @throws IndexOutOfBoundsException if {@code count} is negative or more than the size
     */
    public void removeFirst(int count) {
        entries.subList(0, count).clear();
    }

    /**
     * Empties the list and gives back the accounting of its slots, after a copy of it was made or
     * when it is no longer needed.
     */
    public void release() {
        long bytes = accountedBytes();
        entries.clear();
        entries.trimToSize();
        capacity = 0;
        storage.remove(bytes);
    }

    private void grow() {
        if (capacity == MAX_CAPACITY) {
            throw new LimitExceeded(LimitExceeded.Kind.MEMORY, "a list has more than " + MAX_CAPACITY + " entries");
        }
        int larger = capacity == 0 ? FIRST_CAPACITY : (int) Math.min(MAX_CAPACITY, 2L * capacity);
        storage.add(Estimates.SLOT * larger);
        boolean grown = false;
        try {
            meter.add(entries.size());
            entries.ensureCapacity(larger);
            grown = true;
        } finally {
            if (!grown) {
                storage.remove(Estimates.SLOT * larger);
            }
        }
        long old = accountedBytes();
        capacity = larger;
        storage.remove(old);
    }
}
