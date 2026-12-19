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

import java.math.BigInteger;
import java.util.Arrays;
import java.util.OptionalInt;

/**
 * An immutable discrete timed graph: finitely many states numbered from 0, each labeled with a set
 * of propositions, and directed edges, each labeled with an interval of durations {@code [n, m]} or
 * {@code [n, inf)} with naturals {@code n <= m}. A graph has an initial state unless it has no
 * states. Graphs are made with a {@link DtgBuilder}.
 *
 * <p>The edges of state {@code q} are the edge numbers {@code e} with
 * {@code edgeStart(q) <= e < edgeEnd(q)}, in the order in which they were added. Edges are stored in
 * compressed sparse row form, in primitive arrays. An endpoint is held as a {@code long}; one beyond
 * the range of {@code long} is held in a side table that the edge refers to directly. Each state
 * refers to one interned label, a sorted set of proposition numbers.
 *
 * <p>Every accessor takes constant time, except {@link #labelContains}, logarithmic in the size of
 * the label, and {@link #proposition(String)}, logarithmic in the number of propositions. The
 * primitive accessors ({@link #lowerLong}, {@link #upperLong}, {@link #hasPositiveDuration}) do
 * not allocate; {@link #lower} and {@link #upper} return an {@link Ext}. No accessor hands out an
 * internal array. Accessors check their arguments and throw with a message, except the two used
 * in the inner loops of graph algorithms, {@link #target} and {@link #hasPositiveDuration}, which
 * rely on the JVM's bounds check. Accessors do not check whether the graph is closed.
 *
 * <p>The storage is {@link Accounted} with the budget of the builder: 8 bytes per state, 20 per
 * edge and 3 bits per edge rounded up to whole {@code long} words, 8 per endpoint beyond
 * {@code long} and an estimate of the value ({@link #valueBytes}), 4 per label and per label
 * element, and 20 per proposition and an estimate of its name ({@link #nameBytes}), plus 8. The
 * graph has one holder, which closes it. A graph is immutable apart from its accounting and safe
 * to read from several threads.
 */
public final class Dtg implements Accounted {

    private final int stateCount;
    private final int initialState;
    /** For each state q, its edges are offsets[q] to offsets[q + 1] - 1; length stateCount + 1. */
    private final int[] offsets;
    private final int[] targets;
    /** The lower endpoint of each edge, or, if bit e of bigLower is set, its index in bigLowerValues. */
    private final long[] lower;
    /**
     * The upper endpoint of each edge; Long.MAX_VALUE if it is infinite; or, if bit e of bigUpper is
     * set, one more than its index in bigUpperValues. So the slot is at least 1 exactly when the edge
     * admits a positive duration.
     */
    private final long[] upper;
    private final long[] upperInfinite;
    private final long[] bigLower;
    private final long[] bigUpper;
    private final BigInteger[] bigLowerValues;
    private final BigInteger[] bigUpperValues;
    private final int[] stateLabels;
    /** The elements of label l are labelElements[labelOffsets[l]] to labelElements[labelOffsets[l + 1] - 1], sorted. */
    private final int[] labelOffsets;
    private final int[] labelElements;
    /** The name of each proposition. */
    private final String[] propositionNames;
    /** The names in increasing order, and the proposition number of each. */
    private final String[] sortedNames;
    private final int[] sortedNumbers;
    private final Reservation storage;

    /**
     * Creates a graph from the arrays of a builder, which hands them over and keeps no reference.
     *
     * @param parts the arrays of the graph
     * @param storage the reservation of exactly {@link #storageBytes} of the arrays
     */
    Dtg(Parts parts, Reservation storage) {
        this.stateCount = parts.stateCount;
        this.initialState = parts.initialState;
        this.offsets = parts.offsets;
        this.targets = parts.targets;
        this.lower = parts.lower;
        this.upper = parts.upper;
        this.upperInfinite = parts.upperInfinite;
        this.bigLower = parts.bigLower;
        this.bigUpper = parts.bigUpper;
        this.bigLowerValues = parts.bigLowerValues;
        this.bigUpperValues = parts.bigUpperValues;
        this.stateLabels = parts.stateLabels;
        this.labelOffsets = parts.labelOffsets;
        this.labelElements = parts.labelElements;
        this.propositionNames = parts.propositionNames;
        this.sortedNames = parts.sortedNames;
        this.sortedNumbers = parts.sortedNumbers;
        this.storage = storage;
    }

    /** The arrays of a graph, filled by {@link DtgBuilder}. */
    static final class Parts {
        /** The number of states. */
        int stateCount;
        /** The initial state, or -1 if there are no states. */
        int initialState;
        /** The edge offsets of the states. */
        int[] offsets;
        /** The target of each edge. */
        int[] targets;
        /** The lower endpoint slots. */
        long[] lower;
        /** The upper endpoint slots. */
        long[] upper;
        /** The edges with an infinite upper endpoint, as a bit set. */
        long[] upperInfinite;
        /** The edges with a lower endpoint beyond long, as a bit set. */
        long[] bigLower;
        /** The edges with a finite upper endpoint beyond long, as a bit set. */
        long[] bigUpper;
        /** The lower endpoints beyond long. */
        BigInteger[] bigLowerValues;
        /** The upper endpoints beyond long. */
        BigInteger[] bigUpperValues;
        /** The label of each state. */
        int[] stateLabels;
        /** The offsets of the labels. */
        int[] labelOffsets;
        /** The elements of the labels. */
        int[] labelElements;
        /** The proposition names, by number. */
        String[] propositionNames;
        /** The proposition names in increasing order. */
        String[] sortedNames;
        /** The proposition number of each name in sortedNames. */
        int[] sortedNumbers;

        /** Creates empty parts for the builder to fill. */
        Parts() {
        }
    }

    /**
     * Returns the bytes of storage that a graph of the given sizes accounts: 4 per state and 4 more
     * for its offset, 20 per edge plus three bits per edge rounded up to whole {@code long} words,
     * 8 per endpoint beyond {@code long}, 4 per label and one more, 4 per label element, 20 per
     * proposition (two references and an {@code int}), and the estimates of the values beyond
     * {@code long} and of the names.
     *
     * @param states the number of states
     * @param edges the number of edges
     * @param bigEndpoints the number of endpoints beyond the range of {@code long}
     * @param labels the number of distinct labels
     * @param labelElements the total size of the distinct labels
     * @param propositions the number of propositions
     * @param estimates the sum of {@link #valueBytes} over the endpoints beyond {@code long} and of
     *     {@link #nameBytes} over the names
     * @return the number of bytes
     */
    static long storageBytes(long states, long edges, long bigEndpoints, long labels, long labelElements,
            long propositions, long estimates) {
        return 4 * (states + 1) + 4 * states + 20 * edges + 3 * 8 * wordCount(edges) + 8 * bigEndpoints
                + 4 * (labels + 1) + 4 * labelElements + 20 * propositions + estimates;
    }

    /**
     * Returns the estimated bytes of an endpoint value beyond {@code long}: 40 for the object and
     * its magnitude array of 4 bytes per 32 bits and 16 more, rounded up to a multiple of 8. The
     * sizes assume compressed object pointers.
     *
     * @param value the value
     * @return the estimate in bytes
     */
    static long valueBytes(BigInteger value) {
        long ints = (value.bitLength() + 31L) >>> 5;
        return 40 + roundUp8(16 + 4 * ints);
    }

    /**
     * Returns the estimated bytes of a proposition name: 24 for the object and its character array
     * of at most 2 bytes per character and 16 more, rounded up to a multiple of 8. Without
     * compressed object pointers a string takes 32 bytes, not 24.
     *
     * @param name the name
     * @return the estimate in bytes
     */
    static long nameBytes(String name) {
        return nameBytes(name.length());
    }

    /**
     * Returns the estimated bytes of a name of {@code length} characters, as {@link #nameBytes(String)}.
     *
     * @param length the number of characters
     * @return the estimate in bytes
     * @throws IllegalArgumentException if {@code length} is negative
     */
    public static long nameBytes(int length) {
        if (length < 0) {
            throw new IllegalArgumentException("a negative length: " + length);
        }
        return 24 + roundUp8(16 + 2L * length);
    }

    private static long roundUp8(long bytes) {
        return (bytes + 7) & ~7L;
    }

    /**
     * Returns the number of {@code long} words of a bit set of {@code bits} bits.
     *
     * @param bits the number of bits
     * @return the number of words
     */
    static long wordCount(long bits) {
        return (bits + 63) >>> 6;
    }

    @Override
    public long accountedBytes() {
        return storage.accountedBytes();
    }

    @Override
    public boolean isClosed() {
        return storage.isClosed();
    }

    @Override
    public void close() {
        storage.close();
    }

    /**
     * Returns the number of states.
     *
     * @return the number of states
     */
    public int stateCount() {
        return stateCount;
    }

    /**
     * Returns the number of edges.
     *
     * @return the number of edges
     */
    public int edgeCount() {
        return targets.length;
    }

    /**
     * Returns the initial state.
     *
     * @return the initial state; empty if and only if the graph has no states
     */
    public OptionalInt initialState() {
        return initialState < 0 ? OptionalInt.empty() : OptionalInt.of(initialState);
    }

    /**
     * Returns the number of the first edge of {@code state}.
     *
     * @param state a state
     * @return the first edge number of the state
     * @throws IndexOutOfBoundsException if {@code state} is not a state
     */
    public int edgeStart(int state) {
        checkState(state);
        return offsets[state];
    }

    /**
     * Returns one more than the number of the last edge of {@code state}; it equals
     * {@link #edgeStart} if the state has no edges.
     *
     * @param state a state
     * @return the end of the edge numbers of the state
     * @throws IndexOutOfBoundsException if {@code state} is not a state
     */
    public int edgeEnd(int state) {
        checkState(state);
        return offsets[state + 1];
    }

    /**
     * Returns the state that {@code edge} leads to.
     *
     * @param edge an edge; not checked beyond the JVM's bounds check
     * @return the target state
     * @throws ArrayIndexOutOfBoundsException if {@code edge} is not an edge
     */
    public int target(int edge) {
        return targets[edge];
    }

    /**
     * Returns whether {@code edge} admits a positive duration, that is, whether its upper endpoint
     * is at least 1 or infinite. Takes constant time and does not allocate.
     *
     * @param edge an edge; not checked beyond the JVM's bounds check
     * @return true if the edge can take a positive amount of time
     * @throws ArrayIndexOutOfBoundsException if {@code edge} is not an edge
     */
    public boolean hasPositiveDuration(int edge) {
        return upper[edge] >= 1;
    }

    /**
     * Returns whether the lower endpoint of {@code edge} fits a {@code long}.
     *
     * @param edge an edge
     * @return true if {@link #lowerLong} returns it
     * @throws IndexOutOfBoundsException if {@code edge} is not an edge
     */
    public boolean lowerFitsLong(int edge) {
        checkEdge(edge);
        return !isSet(bigLower, edge);
    }

    /**
     * Returns the lower endpoint of {@code edge} as a {@code long}.
     *
     * @param edge an edge
     * @return the lower endpoint, a natural number
     * @throws ArithmeticException if it does not fit a {@code long}
     * @throws IndexOutOfBoundsException if {@code edge} is not an edge
     */
    public long lowerLong(int edge) {
        if (!lowerFitsLong(edge)) {
            throw new ArithmeticException("the lower endpoint of edge " + edge + " does not fit a long");
        }
        return lower[edge];
    }

    /**
     * Returns whether the upper endpoint of {@code edge} is finite and fits a {@code long}.
     *
     * @param edge an edge
     * @return true if {@link #upperLong} returns it
     * @throws IndexOutOfBoundsException if {@code edge} is not an edge
     */
    public boolean upperFitsLong(int edge) {
        checkEdge(edge);
        return !isSet(upperInfinite, edge) && !isSet(bigUpper, edge);
    }

    /**
     * Returns the upper endpoint of {@code edge} as a {@code long}.
     *
     * @param edge an edge
     * @return the upper endpoint
     * @throws ArithmeticException if it is infinite or does not fit a {@code long}
     * @throws IndexOutOfBoundsException if {@code edge} is not an edge
     */
    public long upperLong(int edge) {
        if (!upperFitsLong(edge)) {
            throw new ArithmeticException("the upper endpoint of edge " + edge + " is not a long value");
        }
        return upper[edge];
    }

    /**
     * Returns whether the interval of {@code edge} is unbounded, {@code [n, inf)}.
     *
     * @param edge an edge
     * @return true if the upper endpoint is infinite
     * @throws IndexOutOfBoundsException if {@code edge} is not an edge
     */
    public boolean isUpperInfinite(int edge) {
        checkEdge(edge);
        return isSet(upperInfinite, edge);
    }

    /**
     * Returns the lower endpoint of {@code edge}, a natural number.
     *
     * @param edge an edge
     * @return the lower endpoint
     * @throws IndexOutOfBoundsException if {@code edge} is not an edge
     */
    public Ext lower(int edge) {
        return lowerFitsLong(edge) ? Ext.of(lower[edge]) : Ext.of(bigLowerValues[(int) lower[edge]]);
    }

    /**
     * Returns the upper endpoint of {@code edge}: a natural number not below the lower endpoint, or
     * {@link Ext#POS_INF}.
     *
     * @param edge an edge
     * @return the upper endpoint
     * @throws IndexOutOfBoundsException if {@code edge} is not an edge
     */
    public Ext upper(int edge) {
        if (isUpperInfinite(edge)) {
            return Ext.POS_INF;
        }
        return isSet(bigUpper, edge) ? Ext.of(bigUpperValues[(int) upper[edge] - 1]) : Ext.of(upper[edge]);
    }

    /**
     * Returns the number of distinct labels of the states.
     *
     * @return the number of labels; labels are numbered from 0 in order of first use
     */
    public int labelCount() {
        return labelOffsets.length - 1;
    }

    /**
     * Returns the label of {@code state}.
     *
     * @param state a state
     * @return the number of its label
     * @throws IndexOutOfBoundsException if {@code state} is not a state
     */
    public int label(int state) {
        checkState(state);
        return stateLabels[state];
    }

    /**
     * Returns the number of propositions in {@code label}.
     *
     * @param label a label
     * @return its size
     * @throws IndexOutOfBoundsException if {@code label} is not a label
     */
    public int labelSize(int label) {
        checkLabel(label);
        return labelOffsets[label + 1] - labelOffsets[label];
    }

    /**
     * Returns the proposition at {@code index} of {@code label}; the propositions of a label are in
     * increasing order.
     *
     * @param label a label
     * @param index an index from 0 to {@code labelSize(label) - 1}
     * @return the proposition
     * @throws IndexOutOfBoundsException if {@code label} or {@code index} is out of range
     */
    public int labelElement(int label, int index) {
        int size = labelSize(label);
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index " + index + " of a label of size " + size);
        }
        return labelElements[labelOffsets[label] + index];
    }

    /**
     * Returns whether {@code label} contains {@code proposition}.
     *
     * @param label a label
     * @param proposition a proposition number
     * @return true if the label contains it
     * @throws IndexOutOfBoundsException if {@code label} is not a label or {@code proposition} is
     *     not a proposition
     */
    public boolean labelContains(int label, int proposition) {
        checkLabel(label);
        checkProposition(proposition);
        return Arrays.binarySearch(labelElements, labelOffsets[label], labelOffsets[label + 1], proposition) >= 0;
    }

    /**
     * Returns the number of propositions.
     *
     * @return the number of propositions; they are numbered from 0 in order of declaration
     */
    public int propositionCount() {
        return propositionNames.length;
    }

    /**
     * Returns the name of {@code proposition}.
     *
     * @param proposition a proposition number
     * @return its name
     * @throws IndexOutOfBoundsException if {@code proposition} is not a proposition
     */
    public String propositionName(int proposition) {
        checkProposition(proposition);
        return propositionNames[proposition];
    }

    /**
     * Returns the number of the proposition named {@code name}.
     *
     * @param name a name
     * @return its number, or empty if no proposition has that name
     * @throws NullPointerException if {@code name} is null
     */
    public OptionalInt proposition(String name) {
        if (name == null) {
            throw new NullPointerException("name");
        }
        int index = Arrays.binarySearch(sortedNames, name);
        return index < 0 ? OptionalInt.empty() : OptionalInt.of(sortedNumbers[index]);
    }

    private static boolean isSet(long[] bits, int index) {
        return (bits[index >>> 6] & (1L << index)) != 0;
    }

    private void checkState(int state) {
        if (state < 0 || state >= stateCount) {
            throw new IndexOutOfBoundsException("state " + state + " of a graph with " + stateCount + " states");
        }
    }

    private void checkEdge(int edge) {
        if (edge < 0 || edge >= targets.length) {
            throw new IndexOutOfBoundsException("edge " + edge + " of a graph with " + targets.length + " edges");
        }
    }

    private void checkProposition(int proposition) {
        if (proposition < 0 || proposition >= propositionNames.length) {
            throw new IndexOutOfBoundsException("proposition " + proposition + " of a graph with "
                    + propositionNames.length + " propositions");
        }
    }

    private void checkLabel(int label) {
        if (label < 0 || label >= labelOffsets.length - 1) {
            throw new IndexOutOfBoundsException("label " + label + " of a graph with " + labelCount() + " labels");
        }
    }
}
