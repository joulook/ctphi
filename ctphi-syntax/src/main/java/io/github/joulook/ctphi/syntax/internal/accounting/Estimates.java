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

import io.github.joulook.ctphi.core.api.Dtg;
import java.math.BigInteger;

/**
 * The accounted estimates of the readers: the bytes reserved for each structure they keep or
 * build. Each estimate is at least the layout it stands for with compressed references (a 12-byte
 * object header, 4 bytes per reference, alignment to 8); some are deliberately larger, to stay
 * simple: names are charged 2 bytes per character, reference slots 8 bytes, and every list of one
 * or more entries {@code 40 + 8s}. Without compressed references the layouts are larger than these
 * estimates.
 *
 * <p>Maps and sets are keyed by names chosen by the input, so their entries are charged as tree-bin
 * nodes with the largest boxed value, and each map or set is charged once, when it is created, an
 * allowance for the small tables that a long bin doubles.
 */
public final class Estimates {

    /** One {@code Position} object. */
    public static final long POSITION = 32;
    /** One {@code Reservation} with its lock. */
    public static final long RESERVATION = 64;
    /** One object of a node, declaration, result or check-declaration class, of at most 36 bytes of fields. */
    public static final long OBJECT = 48;
    /** One reference slot of an array or a list, by capacity. */
    public static final long SLOT = 8;
    /** The header of an array. */
    public static final long ARRAY_HEADER = 16;
    /** One {@code Ext} object of a number. */
    public static final long EXT = 32;
    /** A written {@code Optional} of a name. */
    public static final long OPTIONAL = 16;
    /** The record of a name or number leaf, without its position and value. */
    public static final long LEAF_RECORD = 24;

    /** One entry of a map, with its boxed value and its share of the tables while it is resized. */
    public static final long MAP_ENTRY = 96;
    /** One entry of a set, with its share of the tables while it is resized. */
    public static final long SET_ENTRY = 72;
    /** The tables of a map or set while a long bin doubles a small table, charged once per map or set. */
    public static final long TABLE_ALLOWANCE = 416;

    /** A reader result object: the object, its reservation and its digest of 64 characters. */
    public static final long RESULT = OBJECT + RESERVATION + 168;
    /** The fixed objects of a check: its declaration object and its reservation. */
    public static final long CHECK_FIXED = OBJECT + RESERVATION;
    /** A node of a check's tree with a position of its own. */
    public static final long NODE = OBJECT + POSITION;
    /** A number leaf of a value that fits a {@code long}: its record, its {@code Ext} and its position. */
    public static final long NUMBER_LEAF = LEAF_RECORD + EXT + POSITION;
    /** A leaf of {@code inf} or {@code -inf}, whose {@code Ext} is shared. */
    public static final long INFINITY_LEAF = LEAF_RECORD + POSITION;
    /** The fixed part of a {@code Dtg}: the object, the headers of its 15 arrays and its reservation. */
    public static final long DTG_FIXED = 88 + 15 * ARRAY_HEADER + RESERVATION;

    private Estimates() {
    }

    /**
     * Returns the estimate of a string of {@code length} characters, the graph core's one definition.
     *
     * @param length the number of characters
     * @return the bytes
     */
    public static long string(int length) {
        return Dtg.nameBytes(length);
    }

    /**
     * Returns the estimate of a name leaf: its record, its position and its text.
     *
     * @param length the number of characters of the name
     * @return the bytes
     */
    public static long nameLeaf(int length) {
        return LEAF_RECORD + POSITION + string(length);
    }

    /**
     * Returns the estimate of the {@code BigInteger} of a value beyond {@code long}, as the graph
     * core estimates such a value.
     *
     * @param value the value
     * @return the bytes
     */
    public static long bigValue(BigInteger value) {
        long ints = (value.bitLength() + 31L) >>> 5;
        return 40 + roundUp8(16 + 4 * ints);
    }

    /**
     * Returns the estimate of a retained list of {@code size} entries: 0 for the shared empty list.
     *
     * @param size the number of entries
     * @return the bytes
     */
    public static long list(long size) {
        return size == 0 ? 0 : 40 + SLOT * size;
    }

    /**
     * Returns the estimate of a declaration object: the object, its reservation and its name leaf.
     *
     * @param nameLength the number of characters of the declared name
     * @return the bytes
     */
    public static long declaration(int nameLength) {
        return OBJECT + RESERVATION + nameLeaf(nameLength);
    }

    /**
     * Rounds up to a multiple of 8, the alignment of objects.
     *
     * @param bytes a number of bytes, not negative
     * @return the least multiple of 8 not below {@code bytes}
     */
    public static long roundUp8(long bytes) {
        return (bytes + 7) & ~7L;
    }
}
