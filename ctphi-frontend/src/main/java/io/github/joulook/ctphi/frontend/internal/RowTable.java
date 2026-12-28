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

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Reservation;

/**
 * A table of different rows of numbers, numbered from 0 in the order in which they were added, that
 * finds the number of a row again. The rows either all have one length, or each has its own.
 *
 * <p>The index is a hash table with chains that grows evenly: it starts with {@value #FIRST_BUCKETS}
 * buckets, and from then on every new row adds one bucket, by splitting one of the others. So it has
 * about as many buckets as rows, a chain has a constant expected length, and, being stored in blocks,
 * a large table is never copied as a whole. The hash function takes a random seed per table, so that no
 * input is slow on purpose; the numbers of the rows do not depend on it.
 */
public final class RowTable {

    /** The number of buckets at first. */
    static final int FIRST_BUCKETS = 16;
    private static final long HASH_FACTOR = 0xbf58476d1ce4e5b9L;
    private static final int NONE = -1;

    private final IntBlocks rows;
    /** The length of every row, or -1 if each has its own. */
    private final int width;
    /** The first position of each row and the length of all, if each has its own length; else empty. */
    private final IntBlocks offsets;
    /** At 2i the first row of the chain of bucket i, at 2i + 1 the row after row i in its chain. */
    private final IntBlocks index;
    private final Budget.Meter meter;
    private final long seed;
    private final long factor;
    private int count;

    /**
     * Creates an empty table.
     *
     * @param width the length of every row, or -1 if each has its own
     * @param rows the empty sequence that takes the rows, one after the other
     * @param storage the reservation that accounts everything else; its owner closes it
     * @param meter the meter that counts the work
     * @param seed the seed of the hash function
     */
    public RowTable(int width, IntBlocks rows, Reservation storage, Budget.Meter meter, long seed) {
        this(width, rows, storage, meter, seed, HASH_FACTOR);
    }

    /**
     * Creates an empty table with a hash function of the caller's choice, for tests.
     *
     * @param width the length of every row, or -1 if each has its own
     * @param rows the empty sequence that takes the rows, one after the other
     * @param storage the reservation that accounts everything else; its owner closes it
     * @param meter the meter that counts the work
     * @param seed the seed of the hash function
     * @param factor the factor of the hash function; with 0 all rows have one hash
     */
    RowTable(int width, IntBlocks rows, Reservation storage, Budget.Meter meter, long seed, long factor) {
        this.width = width;
        this.rows = rows;
        this.offsets = new IntBlocks(storage);
        this.index = new IntBlocks(storage);
        this.meter = meter;
        this.seed = seed;
        this.factor = factor;
    }

    /**
     * Returns the number of rows.
     *
     * @return the number
     */
    public int count() {
        return count;
    }

    /**
     * Returns the length of a row.
     *
     * @param row the number of the row
     * @return its length
     */
    public int length(int row) {
        return width >= 0 ? width : offsets.get(row + 1L) - offsets.get(row);
    }

    /**
     * Returns one number of a row.
     *
     * @param row the number of the row
     * @param at the index of the number in the row
     * @return the number
     */
    public int get(int row, int at) {
        return rows.get(start(row) + at);
    }

    /**
     * Returns the number of a row, and adds the row if it is new; then its number is the
     * {@link #count} from before the call.
     *
     * @param row the array that holds the row from its first element on; it is copied
     * @param length the length of the row
     * @return the number of the row
     */
    public int number(int[] row, int length) {
        meter.add(length);
        long h = seed ^ length;
        for (int i = 0; i < length; i++) {
            h = mix(h + row[i]);
        }
        int hash = (int) mix(h);
        if (count > 0) {
            for (int r = index.get(2L * bucket(hash, buckets())); r != NONE; r = index.get(2L * r + 1)) {
                meter.add(1L + length);
                if (same(r, row, length)) {
                    return r;
                }
            }
        }
        add(row, length);
        int added = count++;
        if (added == 0) {
            index.fill(2L * FIRST_BUCKETS, NONE, meter);
        } else if (added >= FIRST_BUCKETS) {
            index.add(NONE, meter);
            index.add(NONE, meter);
            split(added);
        }
        long first = 2L * bucket(hash, buckets());
        index.set(2L * added + 1, index.get(first));
        index.set(first, added);
        return added;
    }

    private void add(int[] row, int length) {
        Lengths.limited(count + 1L, "a table has", "rows");
        if (width < 0) {
            Lengths.limited(rows.length() + length, "a table has", "numbers");
            if (count == 0) {
                offsets.add(0, meter);
            }
        }
        meter.add(length);
        for (int i = 0; i < length; i++) {
            rows.add(row[i], meter);
        }
        if (width < 0) {
            offsets.add((int) rows.length(), meter);
        }
    }

    /**
     * Moves the rows that belong to the new last bucket there. All of them come from one other bucket,
     * whose number is that of the new one without its highest bit.
     */
    private void split(int made) {
        long from = 2L * (made - Integer.highestOneBit(made));
        int previous = NONE;
        int next;
        for (int r = index.get(from); r != NONE; r = next) {
            next = index.get(2L * r + 1);
            if (bucket(hash(r), made + 1) == made) {
                index.set(previous == NONE ? from : 2L * previous + 1, next);
                index.set(2L * r + 1, index.get(2L * made));
                index.set(2L * made, r);
            } else {
                previous = r;
            }
        }
    }

    private int buckets() {
        return Math.max(FIRST_BUCKETS, count);
    }

    /** Returns the bucket of a hash among {@code buckets} buckets. */
    private static int bucket(int hash, int buckets) {
        int high = Integer.highestOneBit(buckets);
        int bucket = hash & (2 * high - 1);
        return bucket < buckets ? bucket : hash & (high - 1);
    }

    /** Returns the hash of a row of the table, the same as that of an array that holds it. */
    private int hash(int row) {
        int length = length(row);
        long start = start(row);
        meter.add(1L + length);
        long h = seed ^ length;
        for (int i = 0; i < length; i++) {
            h = mix(h + rows.get(start + i));
        }
        return (int) mix(h);
    }

    /** The finalizer of SplitMix64, with the factor of this table in the place of its first one. */
    private long mix(long z) {
        long h = (z ^ (z >>> 30)) * factor;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        return h ^ (h >>> 31);
    }

    private boolean same(int number, int[] row, int length) {
        if (length(number) != length) {
            return false;
        }
        long start = start(number);
        for (int i = 0; i < length; i++) {
            if (rows.get(start + i) != row[i]) {
                return false;
            }
        }
        return true;
    }

    private long start(int row) {
        return width >= 0 ? (long) row * width : offsets.get(row);
    }
}
