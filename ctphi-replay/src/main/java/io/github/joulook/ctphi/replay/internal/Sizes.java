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

package io.github.joulook.ctphi.replay.internal;

import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.LimitExceeded;

/**
 * The accounted bytes of what the certificate reader and the checker keep. The figures are those of
 * the readers of the other input files; this module writes them again, since the readers' own
 * figures are not part of their public interface.
 */
final class Sizes {

    /** The header of an array. */
    static final long ARRAY = 16;
    /** One reference in an array or a list. */
    static final long SLOT = 8;
    /** One entry of a map, with its number, without the text of its key. */
    static final long MAP_ENTRY = 96;
    /** The tables of a map while it is small, once per map. */
    static final long MAP = 416;
    /** The first capacity of an array that grows. */
    static final int FIRST_CAPACITY = 16;
    /** The largest array the JVM allocates safely. */
    static final int MAX_ARRAY = Integer.MAX_VALUE - 8;

    private Sizes() {
    }

    /**
     * Returns the bytes of a string.
     *
     * @param length the number of characters
     * @return the bytes
     */
    static long string(int length) {
        return Dtg.nameBytes(length);
    }

    /**
     * Returns the bytes of an integer of any size.
     *
     * @param bits an upper bound of the length of its magnitude in bits
     * @return the bytes
     * @throws LimitExceeded if the JVM has no integers of that length
     */
    static long number(long bits) {
        if (bits > Integer.MAX_VALUE) {
            throw new LimitExceeded(LimitExceeded.Kind.MEMORY, "a value of the certificate has too many digits");
        }
        long magnitude = ARRAY + 4 * words(bits);
        return 40 + ((magnitude + 7) & ~7L);
    }

    /**
     * Returns the number of 32-bit words of an integer.
     *
     * @param bits the length of its magnitude in bits
     * @return the number of words
     */
    static long words(long bits) {
        return (bits + 31) >>> 5;
    }

    /**
     * Returns the next capacity of an array that is full.
     *
     * @param capacity the capacity
     * @return twice the capacity, or the largest array
     * @throws LimitExceeded if the array has the largest length already
     */
    static int grown(int capacity) {
        if (capacity == MAX_ARRAY) {
            throw new LimitExceeded(LimitExceeded.Kind.MEMORY,
                    "a certificate needs an array of more than " + MAX_ARRAY + " elements");
        }
        return (int) Math.min(MAX_ARRAY, 2L * capacity);
    }
}
