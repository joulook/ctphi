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
import java.util.Arrays;

/**
 * A growing sequence of numbers, stored in blocks of at most {@value #BLOCK_LENGTH} numbers. No array
 * grows with the whole sequence except the directory of the blocks. Once the first block is full, adding
 * numbers copies nothing but that directory; {@link #cut} copies the last block once more. A block takes
 * 65,552 bytes, so 15 of them fill the smallest region of the G1 collector, one mebibyte, up to 6.2 %,
 * and none is so large that the collector gives it regions of its own.
 *
 * <p>The first block starts with {@value #FIRST_LENGTH} slots and doubles; every later block is made
 * whole. The directory starts with {@value #FIRST_BLOCKS} references and doubles. An empty sequence
 * holds no array of its own.
 *
 * <p>The arrays are accounted, with their headers of 16 bytes, in a reservation of the user: 4 bytes
 * per slot and 8 per reference. A larger array is reserved before it is made, and the one it replaces
 * is given back after the copy. When a method throws, the user closes the reservation and gives up
 * the sequence.
 */
public final class IntBlocks {

    /** The number of numbers in a whole block, a power of two. */
    static final int BLOCK_LENGTH = 1 << 14;
    /** The number of slots of the first block at first. */
    static final int FIRST_LENGTH = 16;
    /** The number of references of the directory at first. */
    static final int FIRST_BLOCKS = 8;

    private static final int SHIFT = 14;
    private static final int MASK = BLOCK_LENGTH - 1;
    private static final long HEADER_BYTES = 16;
    private static final int[][] NONE = new int[0][];

    private final Reservation storage;
    private int[][] blocks = NONE;
    private long length;

    /**
     * Creates an empty sequence, which accounts nothing.
     *
     * @param storage the reservation that accounts the arrays; its owner closes it
     */
    public IntBlocks(Reservation storage) {
        this.storage = storage;
    }

    /**
     * Returns the bytes of an array of numbers without its header, rounded up to a multiple of 8.
     *
     * @param numbers the length of the array
     * @return the bytes
     */
    public static long arrayBytes(long numbers) {
        return (4 * numbers + 7) & -8L;
    }

    /**
     * Returns the number of numbers.
     *
     * @return the length
     */
    public long length() {
        return length;
    }

    /**
     * Returns a number.
     *
     * @param position its position, from 0 to below {@link #length}
     * @return the number
     */
    public int get(long position) {
        return blocks[(int) (position >>> SHIFT)][(int) position & MASK];
    }

    /**
     * Replaces a number.
     *
     * @param position its position, from 0 to below {@link #length}
     * @param value the new number
     */
    public void set(long position, int value) {
        blocks[(int) (position >>> SHIFT)][(int) position & MASK] = value;
    }

    /**
     * Adds a number at the end. The sequence must not have been cut.
     *
     * @param value the number
     * @param meter the meter that counts the copies
     */
    public void add(int value, Budget.Meter meter) {
        int block = (int) (length >>> SHIFT);
        int slot = (int) length & MASK;
        if (block == blocks.length || blocks[block] == null || slot == blocks[block].length) {
            makeRoom(block, meter);
        }
        blocks[block][slot] = value;
        length++;
    }

    /**
     * Adds a number several times, each counted as one unit of work.
     *
     * @param count how many times
     * @param value the number
     * @param meter the meter that counts the work
     */
    public void fill(long count, int value, Budget.Meter meter) {
        for (long i = 0; i < count; i++) {
            meter.tick();
            add(value, meter);
        }
    }

    /** Makes a slot for the next number, which is the first one of the block or beyond its slots. */
    private void makeRoom(int block, Budget.Meter meter) {
        if (block == blocks.length) {
            resizeDirectory(block, block == 0 ? FIRST_BLOCKS : 2 * block, meter);
        }
        int[] full = blocks[block];
        int slots = block > 0 ? BLOCK_LENGTH : full == null ? FIRST_LENGTH : 2 * full.length;
        resizeBlock(block, full == null ? 0 : full.length, slots, meter);
    }

    /**
     * Cuts the arrays to the length of the sequence: the last block and the directory are copied unless
     * they have exactly the slots they need. No number may be added afterwards.
     *
     * @param meter the meter that counts the copies
     */
    public void cut(Budget.Meter meter) {
        if (length == 0) {
            return;
        }
        int last = (int) ((length - 1) >>> SHIFT);
        int used = (int) ((length - 1) & MASK) + 1;
        if (blocks[last].length != used) {
            resizeBlock(last, used, used, meter);
        }
        if (blocks.length != last + 1) {
            resizeDirectory(last + 1, last + 1, meter);
        }
    }

    /** Puts a block of {@code slots} slots, with the first {@code kept} numbers of the old one, in its place. */
    private void resizeBlock(int block, int kept, int slots, Budget.Meter meter) {
        int[] old = blocks[block];
        meter.add(kept);
        storage.add(HEADER_BYTES + arrayBytes(slots));
        Construction.before("block");
        int[] made = new int[slots];
        if (old != null) {
            System.arraycopy(old, 0, made, 0, kept);
        }
        blocks[block] = made;
        if (old != null) {
            storage.remove(HEADER_BYTES + arrayBytes(old.length));
        }
    }

    /** Replaces the directory by one of {@code references} references, with the first {@code kept} of the old one. */
    private void resizeDirectory(int kept, int references, Budget.Meter meter) {
        int old = blocks.length;
        meter.add(kept);
        storage.add(HEADER_BYTES + 8L * references);
        Construction.before("directory");
        blocks = Arrays.copyOf(blocks, references);
        if (old > 0) {
            storage.remove(HEADER_BYTES + 8L * old);
        }
    }
}
