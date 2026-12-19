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
import java.util.HashMap;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * Builds one {@link Dtg}. Propositions, states and edges are added one by one; {@link #build} then
 * returns the immutable graph. A builder is confined to one thread, including {@link #close}.
 *
 * <p><b>Resources.</b> The builder follows the contract of {@link Budget}. Its storage is reserved
 * before it is allocated and held until the builder is closed; the builder is {@link Accounted}, so
 * it can be used with try-with-resources. {@link #build} hands the graph's storage to the graph
 * and closes the builder; {@link #close} gives back everything the builder still holds. Both are
 * the only ways the builder ends; after either, every method except {@code close}, {@code isClosed},
 * {@code accountedBytes} and the counts throws {@link IllegalStateException}. The constructors poll
 * the budget. The insertions count their work on the builder's meter.
 * An insertion refused with an exception leaves the builder usable; the qualifications for
 * failures of a builder are those of the contract.
 *
 * <p><b>Cost.</b> Adding an edge or a proposition takes amortized constant time. Adding a state
 * whose k propositions are given in increasing order takes expected time linear in k, with no
 * allocation when the label is already interned. Repetitions in a non-decreasing order are removed
 * in one more pass; propositions in any other order are first sorted in place, by insertion sort
 * up to {@value #INSERTION_SORT_MAX} of them and by heapsort, in time k log k, above. Labels are
 * interned in a hash table whose hash function is seeded at random per builder, so the expected
 * time does not depend on the labels; the numbering of labels does not depend on the seed. The
 * table holds at most 2<sup>29</sup> distinct labels, fewer than the largest number of states.
 * {@link #build} takes time linear in the size of the graph, plus p log p comparisons of names to
 * sort the p proposition names in place. Expected sizes given to the constructor let the builder
 * allocate its arrays once; if the edges were added in order of their source states and their
 * number fills the arrays exactly, the graph takes over the builder's edge arrays without copying.
 *
 * <p><b>Accounted storage</b> while building: 24 bytes and 3 bits per edge of capacity, 4 bytes per
 * state of capacity, 8 bytes per endpoint beyond {@code long} of capacity and an estimate of each
 * such value, 4 bytes per entry of the label arrays and of the label hash table, 8 bytes per
 * proposition name of capacity and an estimate of each name, an estimate of
 * {@value #PROPOSITION_ENTRY_BYTES} bytes per proposition for the map from names to numbers, and
 * {@value #NAME_TABLE_ALLOWANCE_BYTES} bytes once for that map's tables, charged when the builder
 * is created. The map is charged for tree bins and boxed numbers, since the names are chosen by
 * the input and names with equal hashes are easy to write. The estimates of values and names pass
 * to the graph; the map's charge is given back with the builder's storage.
 */
public final class DtgBuilder implements Accounted {

    /** The largest array length that every JVM supports. */
    static final int MAX_ARRAY_LENGTH = Integer.MAX_VALUE - 8;
    /** The longest label sorted by insertion sort; longer ones are sorted by heapsort. */
    static final int INSERTION_SORT_MAX = 128;

    /**
     * The estimated bytes of one entry of the map from proposition names to numbers: a tree-bin
     * node (56), its boxed number (16) and its share of the tables while the map is resized (16).
     */
    static final int PROPOSITION_ENTRY_BYTES = 88;
    /**
     * The estimated bytes of the tables of the map from proposition names to numbers, charged once:
     * the tables of 32 and 64 buckets that are alive together when a long bin doubles a small
     * table, (32 + 64) * 4, and their two array headers.
     */
    static final int NAME_TABLE_ALLOWANCE_BYTES = 416;
    /** The largest length of the label hash table, a power of two. */
    static final int MAX_LABEL_SLOTS = 1 << 30;
    private static final int MIN_CAPACITY = 16;

    private final Budget budget;
    private final Budget.Meter meter;
    private final Reservation storage;
    private final long seed;
    private boolean closed;

    private Map<String, Integer> propositionNumbers = new HashMap<>();
    private String[] propositionNames = new String[0];
    private int propositionCount;
    /** The estimates of the names and of the values beyond long, held for the graph. */
    private long estimates;

    private int[] stateLabels = new int[0];
    private int stateCount;
    private int initialState = -1;

    /**
     * The labels: label l has the elements labelElements[labelOffsets[l]] to
     * labelElements[labelOffsets[l + 1] - 1].
     */
    private int[] labelOffsets = new int[0];
    private int[] labelElements = new int[0];
    private int labelCount;
    private int labelElementCount;
    /** An open-addressing hash table of label numbers plus one; 0 is a free slot. Its length is a power of two. */
    private int[] labelSlots = new int[0];
    /** Room for sorting a label that is not given in increasing order. */
    private int[] scratch = new int[0];

    private int edgeCount;
    private int edgeCapacity;
    private int[] sources = new int[0];
    private int[] targets = new int[0];
    /** The endpoint slots, encoded as in {@link Dtg}. */
    private long[] lower = new long[0];
    private long[] upper = new long[0];
    private long[] upperInfinite = new long[0];
    private long[] bigLower = new long[0];
    private long[] bigUpper = new long[0];
    private boolean inSourceOrder = true;
    private BigInteger[] bigLowerValues = new BigInteger[0];
    private int bigLowerCount;
    private BigInteger[] bigUpperValues = new BigInteger[0];
    private int bigUpperCount;

    /**
     * Creates a builder that accounts its states and storage with {@code budget}.
     *
     * @param budget the budget
     * @throws NullPointerException if {@code budget} is null
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws LimitExceeded of kind {@link LimitExceeded.Kind#TIME} if the deadline has passed, or of
     *     kind {@link LimitExceeded.Kind#MEMORY} if the allowance for the tables of the map from
     *     names to numbers does not fit the budget
     */
    public DtgBuilder(Budget budget) {
        this(budget, 0, 0);
    }

    /**
     * Creates a builder that accounts its states and storage with {@code budget}, and reserves
     * room for the expected numbers of states and edges at once. More may be added. The room
     * includes the allowance for the tables of the map from names to numbers.
     *
     * @param budget the budget
     * @param expectedStates the expected number of states
     * @param expectedEdges the expected number of edges
     * @throws NullPointerException if {@code budget} is null
     * @throws IllegalArgumentException if an expected number is negative
     * @throws LimitExceeded if the room does not fit the budget or the largest array
     * @throws Interrupted if the interrupt flag of the budget is set
     */
    public DtgBuilder(Budget budget, int expectedStates, int expectedEdges) {
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (expectedStates < 0 || expectedEdges < 0) {
            throw new IllegalArgumentException("a negative expected size");
        }
        this.budget = budget;
        this.meter = budget.meter();
        this.seed = new SplittableRandom().nextLong();
        this.storage = budget.reserve(0);
        boolean constructed = false;
        try {
            chargeNameMap(NAME_TABLE_ALLOWANCE_BYTES);
            if (expectedStates > 0) {
                ensureStates(expectedStates);
            }
            if (expectedEdges > 0) {
                ensureEdges(expectedEdges);
            }
            constructed = true;
        } finally {
            if (!constructed) {
                storage.close();
            }
        }
    }

    /**
     * Returns the number of states added so far.
     *
     * @return the number of states
     */
    public int stateCount() {
        return stateCount;
    }

    /**
     * Returns the number of edges added so far.
     *
     * @return the number of edges
     */
    public int edgeCount() {
        return edgeCount;
    }

    /**
     * Returns the number of propositions declared so far.
     *
     * @return the number of propositions
     */
    public int propositionCount() {
        return propositionCount;
    }

    /**
     * Returns the bytes the builder holds accounted.
     *
     * @return the accounted bytes; 0 once the builder is closed or has built its graph
     */
    @Override
    public long accountedBytes() {
        return storage.accountedBytes();
    }

    /**
     * Returns whether the builder has ended, by {@link #close} or {@link #build}.
     *
     * @return true if the builder is closed
     */
    @Override
    public boolean isClosed() {
        return closed;
    }

    /**
     * Gives back everything the builder holds and closes it. Does nothing if it is already closed
     * or has built its graph.
     */
    @Override
    public void close() {
        if (!closed) {
            closed = true;
            storage.close();
            propositionNumbers = null;
            propositionNames = null;
            stateLabels = labelOffsets = labelElements = labelSlots = scratch = sources = targets = null;
            lower = upper = upperInfinite = bigLower = bigUpper = null;
            bigLowerValues = bigUpperValues = null;
        }
    }

    /**
     * Returns the number of the proposition named {@code name}, declaring it if it is new.
     * Propositions are numbered from 0 in order of declaration.
     *
     * @param name the name
     * @return the proposition number
     * @throws NullPointerException if {@code name} is null
     * @throws LimitExceeded if the budget or the largest array is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws IllegalStateException if the builder is closed
     */
    public int proposition(String name) {
        try {
            checkOpen();
            if (name == null) {
                throw new NullPointerException("name");
            }
            meter.tick();
            Integer number = propositionNumbers.get(name);
            if (number != null) {
                return number;
            }
            // The insertion into the map below, counted apart from the lookup.
            meter.tick();
            if (propositionCount == propositionNames.length) {
                int capacity = newCapacity(propositionNames.length, propositionCount + 1L, LimitExceeded.Kind.MEMORY,
                        "the propositions");
                meter.add(propositionCount);
                storage.add(8L * capacity);
                String[] grown = Arrays.copyOf(propositionNames, capacity);
                storage.remove(8L * propositionNames.length);
                propositionNames = grown;
            }
            long nameBytes = Dtg.nameBytes(name);
            chargeNameMap(PROPOSITION_ENTRY_BYTES + nameBytes);
            estimates += nameBytes;
            propositionNames[propositionCount] = name;
            propositionNumbers.put(name, propositionCount);
            return propositionCount++;
        } catch (Error e) {
            close();
            throw e;
        }
    }

    /**
     * Adds a state labeled with the given propositions; repetitions are ignored.
     *
     * @param propositions numbers returned by {@link #proposition}
     * @return the number of the new state; states are numbered from 0 in order of addition
     * @throws NullPointerException if {@code propositions} is null
     * @throws IllegalArgumentException if a number is not a declared proposition
     * @throws LimitExceeded if the budget or the numbering of states is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws IllegalStateException if the builder is closed
     */
    public int addState(int... propositions) {
        try {
            checkOpen();
            if (propositions == null) {
                throw new NullPointerException("propositions");
            }
            return insertState(propositions);
        } catch (Error e) {
            close();
            throw e;
        }
    }

    private int insertState(int[] propositions) {
        int size = propositions.length;
        meter.add(1L + size);
        boolean increasing = true;
        boolean nondecreasing = true;
        int previous = -1;
        for (int i = 0; i < size; i++) {
            int proposition = propositions[i];
            if (proposition < 0 || proposition >= propositionCount) {
                throw new IllegalArgumentException(proposition + " is not a declared proposition");
            }
            increasing &= previous < proposition;
            nondecreasing &= previous <= proposition;
            previous = proposition;
        }
        if (stateCount >= MAX_ARRAY_LENGTH - 1) {
            // The offsets of the graph need one entry more than there are states.
            throw new LimitExceeded(LimitExceeded.Kind.STATES,
                    "a graph has at most " + (MAX_ARRAY_LENGTH - 1) + " states");
        }
        int[] label = propositions;
        if (!increasing) {
            if (scratch.length < size) {
                scratch = grownInts(scratch, size, "a label");
            }
            meter.add(size);
            System.arraycopy(propositions, 0, scratch, 0, size);
            if (!nondecreasing) {
                sort(scratch, size);
            }
            meter.add(size);
            int distinct = 0;
            for (int i = 0; i < size; i++) {
                if (i == 0 || scratch[i] != scratch[i - 1]) {
                    scratch[distinct++] = scratch[i];
                }
            }
            label = scratch;
            size = distinct;
        }
        meter.add(size);
        long hash = hash(label, 0, size);
        int found = findLabel(label, size, hash);
        int slot = -1;
        if (found < 0) {
            ensureLabelRoom(size);
            slot = freeSlot(hash);
            // The copy of the new label below.
            meter.add(size);
        }
        ensureStates(stateCount + 1L);
        budget.claimStates(1);
        // Nothing below can fail or poll.
        if (found < 0) {
            found = insertLabel(label, size, slot);
        }
        stateLabels[stateCount] = found;
        return stateCount++;
    }

    /**
     * Adds an edge with the finite interval {@code [lower, upper]}.
     *
     * @param from the source state
     * @param to the target state
     * @param lower the lower endpoint, a natural number
     * @param upper the upper endpoint, at least {@code lower}
     * @throws IllegalArgumentException if a state does not exist or the interval is not as above
     * @throws LimitExceeded if the budget or the numbering of edges is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws IllegalStateException if the builder is closed
     */
    public void addEdge(int from, int to, long lower, long upper) {
        try {
            checkOpen();
            if (lower < 0 || upper < lower) {
                throw notAnInterval(lower, upper);
            }
            int edge = newEdge(from, to, false, false);
            this.lower[edge] = lower;
            this.upper[edge] = upper;
        } catch (Error e) {
            close();
            throw e;
        }
    }

    /**
     * Adds an edge with the unbounded interval {@code [lower, inf)}.
     *
     * @param from the source state
     * @param to the target state
     * @param lower the lower endpoint, a natural number
     * @throws IllegalArgumentException if a state does not exist or {@code lower} is negative
     * @throws LimitExceeded if the budget or the numbering of edges is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws IllegalStateException if the builder is closed
     */
    public void addUnboundedEdge(int from, int to, long lower) {
        try {
            checkOpen();
            if (lower < 0) {
                throw notAnInterval(lower, Ext.POS_INF);
            }
            int edge = newEdge(from, to, false, false);
            this.lower[edge] = lower;
            this.upper[edge] = Long.MAX_VALUE;
            upperInfinite[edge >>> 6] |= 1L << edge;
        } catch (Error e) {
            close();
            throw e;
        }
    }

    /**
     * Adds an edge with the interval {@code [lower, upper]}, or {@code [lower, inf)} if
     * {@code upper} is {@link Ext#POS_INF}. The endpoints may be of any size; each one beyond
     * {@code long} is accounted by an estimate of its size.
     *
     * @param from the source state
     * @param to the target state
     * @param lower the lower endpoint, a natural number
     * @param upper the upper endpoint: a natural number of at least {@code lower}, or
     *     {@link Ext#POS_INF}
     * @throws NullPointerException if {@code lower} or {@code upper} is null
     * @throws IllegalArgumentException if a state does not exist or the interval is not as above
     * @throws LimitExceeded if the budget or the numbering of edges is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     * @throws IllegalStateException if the builder is closed
     */
    public void addEdge(int from, int to, Ext lower, Ext upper) {
        try {
            checkOpen();
            if (lower == null) {
                throw new NullPointerException("lower");
            }
            if (upper == null) {
                throw new NullPointerException("upper");
            }
            if (!lower.isFinite() || lower.signum() < 0 || upper.isNegInf() || upper.compareTo(lower) < 0) {
                throw notAnInterval(lower, upper);
            }
            boolean bigLow = !lower.fitsLong();
            boolean bigHigh = upper.isFinite() && !upper.fitsLong();
            BigInteger low = bigLow ? lower.bigIntegerValue() : null;
            BigInteger high = bigHigh ? upper.bigIntegerValue() : null;
            long held = (bigLow ? Dtg.valueBytes(low) : 0) + (bigHigh ? Dtg.valueBytes(high) : 0);
            // An edge with endpoints of type long holds nothing and leaves the reservation alone.
            if (held > 0) {
                storage.add(held);
            }
            int edge;
            boolean added = false;
            try {
                edge = newEdge(from, to, bigLow, bigHigh);
                added = true;
            } finally {
                if (!added && held > 0) {
                    storage.remove(held);
                }
            }
            estimates += held;
            if (bigLow) {
                this.lower[edge] = bigLowerCount;
                bigLowerValues[bigLowerCount++] = low;
                bigLower[edge >>> 6] |= 1L << edge;
            } else {
                this.lower[edge] = lower.longValueExact();
            }
            if (upper.isPosInf()) {
                this.upper[edge] = Long.MAX_VALUE;
                upperInfinite[edge >>> 6] |= 1L << edge;
            } else if (bigHigh) {
                this.upper[edge] = bigUpperCount + 1L;
                bigUpperValues[bigUpperCount++] = high;
                bigUpper[edge >>> 6] |= 1L << edge;
            } else {
                this.upper[edge] = upper.longValueExact();
            }
        } catch (Error e) {
            close();
            throw e;
        }
    }

    /**
     * Sets the initial state. It must be set before {@link #build} unless there are no states.
     *
     * @param state an added state
     * @throws IllegalArgumentException if {@code state} was not added
     * @throws IllegalStateException if the builder is closed
     */
    public void setInitialState(int state) {
        try {
            checkOpen();
            checkState(state);
            initialState = state;
        } catch (Error e) {
            close();
            throw e;
        }
    }

    /**
     * Returns the graph and closes the builder. The edges of each state keep the order in which
     * they were added. The graph holds its own storage, accounted with the budget of the builder;
     * everything else the builder held is given back. Polls on entry.
     *
     * @return the graph
     * @throws IllegalStateException if there are states but no initial state, or if the builder is
     *     closed
     * @throws LimitExceeded if the budget is exhausted; the builder is then closed
     * @throws Interrupted if the interrupt flag of the budget is set; the builder is then closed
     */
    public Dtg build() {
        try {
            checkOpen();
            if (stateCount > 0 && initialState < 0) {
                throw new IllegalStateException("the initial state is not set");
            }
        } catch (Error e) {
            close();
            throw e;
        }
        Reservation graph = null;
        try {
            Budget.Meter work = budget.meter();
            Dtg.Parts parts = new Dtg.Parts();
            parts.stateCount = stateCount;
            parts.initialState = initialState;
            // The arrays that are exactly full pass to the graph with their storage; the others are copied.
            graph = budget.reserve(0);
            storage.moveTo(graph, estimates);
            parts.offsets = newInts(graph, stateCount + 1L);
            for (int e = 0; e < edgeCount; e++) {
                work.tick();
                parts.offsets[sources[e] + 1]++;
            }
            for (int q = 0; q < stateCount; q++) {
                work.tick();
                parts.offsets[q + 1] += parts.offsets[q];
            }
            placeEdges(parts, graph, work);
            parts.stateLabels = takeInts(graph, stateLabels, stateCount, work);
            parts.labelOffsets = takeInts(graph, labelOffsets, labelCount + 1, work);
            parts.labelElements = takeInts(graph, labelElements, labelElementCount, work);
            parts.bigLowerValues = takeReferences(graph, bigLowerValues, bigLowerCount, work);
            parts.bigUpperValues = takeReferences(graph, bigUpperValues, bigUpperCount, work);
            parts.propositionNames = takeReferences(graph, propositionNames, propositionCount, work);
            graph.add(8L * propositionCount);
            work.add(propositionCount);
            parts.sortedNames = parts.propositionNames.clone();
            graph.add(4L * propositionCount);
            parts.sortedNumbers = new int[propositionCount];
            for (int i = 0; i < propositionCount; i++) {
                work.tick();
                parts.sortedNumbers[i] = i;
            }
            heapSort(parts.sortedNames, parts.sortedNumbers, work);
            Dtg result = new Dtg(parts, graph);
            graph = null;
            return result;
        } finally {
            if (graph != null) {
                graph.close();
            }
            close();
        }
    }

    /** Fills the edge arrays of {@code parts}, grouped by source in order of addition. */
    private void placeEdges(Dtg.Parts parts, Reservation graph, Budget.Meter work) {
        int words = (int) Dtg.wordCount(edgeCount);
        if (inSourceOrder) {
            parts.targets = takeInts(graph, targets, edgeCount, work);
            parts.lower = takeLongs(graph, lower, edgeCount, work);
            parts.upper = takeLongs(graph, upper, edgeCount, work);
            parts.upperInfinite = takeLongs(graph, upperInfinite, words, work);
            parts.bigLower = takeLongs(graph, bigLower, words, work);
            parts.bigUpper = takeLongs(graph, bigUpper, words, work);
            return;
        }
        parts.targets = newInts(graph, edgeCount);
        parts.lower = newLongs(graph, edgeCount);
        parts.upper = newLongs(graph, edgeCount);
        parts.upperInfinite = newLongs(graph, words);
        parts.bigLower = newLongs(graph, words);
        parts.bigUpper = newLongs(graph, words);
        Reservation nextBytes = budget.reserve(4L * stateCount);
        try {
            work.add(stateCount);
            int[] next = Arrays.copyOf(parts.offsets, stateCount);
            for (int e = 0; e < edgeCount; e++) {
                work.tick();
                int p = next[sources[e]]++;
                parts.targets[p] = targets[e];
                parts.lower[p] = lower[e];
                parts.upper[p] = upper[e];
                copyBit(upperInfinite, e, parts.upperInfinite, p);
                copyBit(bigLower, e, parts.bigLower, p);
                copyBit(bigUpper, e, parts.bigUpper, p);
            }
        } finally {
            nextBytes.close();
        }
    }

    private static void copyBit(long[] from, int fromIndex, long[] to, int toIndex) {
        if ((from[fromIndex >>> 6] & (1L << fromIndex)) != 0) {
            to[toIndex >>> 6] |= 1L << toIndex;
        }
    }

    /** Reserves with {@code owner}, then allocates, an int array of {@code length}. */
    private static int[] newInts(Reservation owner, long length) {
        owner.add(4L * length);
        return new int[(int) length];
    }

    /** Reserves with {@code owner}, then allocates, a long array of {@code length}. */
    private static long[] newLongs(Reservation owner, long length) {
        owner.add(8L * length);
        return new long[(int) length];
    }

    /**
     * Returns the first {@code length} elements of a builder array for the graph: the array itself,
     * with its storage moved to {@code graph}, if it is exactly full; otherwise a copy reserved with
     * {@code graph} and counted on {@code work}.
     */
    private int[] takeInts(Reservation graph, int[] array, int length, Budget.Meter work) {
        if (array.length == length) {
            storage.moveTo(graph, 4L * length);
            return array;
        }
        work.add(length);
        graph.add(4L * length);
        return Arrays.copyOf(array, length);
    }

    private long[] takeLongs(Reservation graph, long[] array, int length, Budget.Meter work) {
        if (array.length == length) {
            storage.moveTo(graph, 8L * length);
            return array;
        }
        work.add(length);
        graph.add(8L * length);
        return Arrays.copyOf(array, length);
    }

    private <T> T[] takeReferences(Reservation graph, T[] array, int length, Budget.Meter work) {
        if (array.length == length) {
            storage.moveTo(graph, 8L * length);
            return array;
        }
        work.add(length);
        graph.add(8L * length);
        return Arrays.copyOf(array, length);
    }

    /** Validates an edge, makes room for it, and appends it with empty endpoint slots. */
    private int newEdge(int from, int to, boolean bigLow, boolean bigHigh) {
        checkState(from);
        checkState(to);
        meter.tick();
        ensureEdges(edgeCount + 1L);
        if (bigLow && bigLowerCount == bigLowerValues.length) {
            bigLowerValues = grownReferences(bigLowerValues, bigLowerCount + 1L);
        }
        if (bigHigh && bigUpperCount == bigUpperValues.length) {
            bigUpperValues = grownReferences(bigUpperValues, bigUpperCount + 1L);
        }
        // Nothing below can fail.
        inSourceOrder &= edgeCount == 0 || sources[edgeCount - 1] <= from;
        sources[edgeCount] = from;
        targets[edgeCount] = to;
        return edgeCount++;
    }

    /** Makes room for {@code needed} edges, reserving the grown arrays before the old ones are given back. */
    private void ensureEdges(long needed) {
        if (needed <= edgeCapacity) {
            return;
        }
        int capacity = newCapacity(edgeCapacity, needed, LimitExceeded.Kind.MEMORY, "the edges");
        long words = Dtg.wordCount(capacity);
        meter.add(4L * edgeCapacity + 3 * Dtg.wordCount(edgeCapacity));
        storage.add(edgeBytes(capacity, words));
        // An Error between here and the end closes the builder, so partly grown arrays are never used.
        sources = Arrays.copyOf(sources, capacity);
        targets = Arrays.copyOf(targets, capacity);
        lower = Arrays.copyOf(lower, capacity);
        upper = Arrays.copyOf(upper, capacity);
        upperInfinite = Arrays.copyOf(upperInfinite, (int) words);
        bigLower = Arrays.copyOf(bigLower, (int) words);
        bigUpper = Arrays.copyOf(bigUpper, (int) words);
        storage.remove(edgeBytes(edgeCapacity, Dtg.wordCount(edgeCapacity)));
        edgeCapacity = capacity;
    }

    private static long edgeBytes(long capacity, long words) {
        return 24 * capacity + 3 * 8 * words;
    }

    /** Makes room for {@code needed} states. */
    private void ensureStates(long needed) {
        if (needed > stateLabels.length) {
            stateLabels = grownInts(stateLabels, needed, "the states");
        }
    }

    /** Makes room for one more label of {@code size} elements, and for its slot in the hash table. */
    private void ensureLabelRoom(int size) {
        if (labelCount + 2L > labelOffsets.length) {
            labelOffsets = grownInts(labelOffsets, labelCount + 2L, "the labels");
        }
        if ((long) labelElementCount + size > labelElements.length) {
            labelElements = grownInts(labelElements, (long) labelElementCount + size, "the labels");
        }
        // The table stays at most half full.
        if (2L * (labelCount + 1) > labelSlots.length) {
            long capacity = Math.max(MIN_CAPACITY, 2L * labelSlots.length);
            if (capacity > MAX_LABEL_SLOTS) {
                throw new LimitExceeded(LimitExceeded.Kind.MEMORY, "a builder holds at most "
                        + MAX_LABEL_SLOTS / 2 + " distinct labels");
            }
            Reservation slotBytes = budget.reserve(4 * capacity);
            boolean handedOver = false;
            try {
                int[] slots = new int[(int) capacity];
                int mask = slots.length - 1;
                for (int l = 0; l < labelCount; l++) {
                    int start = labelOffsets[l];
                    int length = labelOffsets[l + 1] - start;
                    meter.add(1L + length);
                    int i = (int) hash(labelElements, start, length) & mask;
                    while (slots[i] != 0) {
                        meter.tick();
                        i = (i + 1) & mask;
                    }
                    slots[i] = l + 1;
                }
                slotBytes.moveTo(storage, 4 * capacity);
                handedOver = true;
                storage.remove(4L * labelSlots.length);
                labelSlots = slots;
            } finally {
                if (!handedOver) {
                    slotBytes.close();
                }
            }
        }
    }

    /** Returns the number of the label equal to label[0, size), or -1. */
    private int findLabel(int[] label, int size, long hash) {
        if (labelSlots.length == 0) {
            return -1;
        }
        int mask = labelSlots.length - 1;
        for (int i = (int) hash & mask; labelSlots[i] != 0; i = (i + 1) & mask) {
            meter.tick();
            int l = labelSlots[i] - 1;
            int start = labelOffsets[l];
            if (labelOffsets[l + 1] - start == size) {
                meter.add(size);
                if (Arrays.equals(labelElements, start, start + size, label, 0, size)) {
                    return l;
                }
            }
        }
        return -1;
    }

    /** Returns the free slot of the hash table where a new label with {@code hash} goes. */
    private int freeSlot(long hash) {
        int mask = labelSlots.length - 1;
        int i = (int) hash & mask;
        while (labelSlots[i] != 0) {
            meter.tick();
            i = (i + 1) & mask;
        }
        return i;
    }

    /** Appends label[0, size) as a new label in {@code slot}, and returns its number; the room is there. */
    private int insertLabel(int[] label, int size, int slot) {
        System.arraycopy(label, 0, labelElements, labelElementCount, size);
        labelOffsets[labelCount] = labelElementCount;
        labelElementCount += size;
        labelOffsets[labelCount + 1] = labelElementCount;
        labelSlots[slot] = labelCount + 1;
        return labelCount++;
    }

    /** Returns the seeded hash of elements[from, from + size); the caller counts its work. */
    private long hash(int[] elements, int from, int size) {
        long h = seed ^ size;
        for (int i = from; i < from + size; i++) {
            h = mix(h + elements[i]);
        }
        return mix(h);
    }

    /** The finalizer of SplitMix64: every input bit affects every output bit. */
    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    /**
     * Sorts values[0, size) in place: by insertion sort up to {@value #INSERTION_SORT_MAX}
     * elements, which is fast on short and nearly sorted labels, and by heapsort above. Each
     * counts its steps in batches before its loops.
     */
    private void sort(int[] values, int size) {
        if (size > INSERTION_SORT_MAX) {
            heapSort(values, size);
            return;
        }
        // At most size - 1 insertions of at most size - 1 steps each.
        meter.add((long) size * size);
        for (int i = 1; i < size; i++) {
            int value = values[i];
            int j = i;
            while (j > 0 && values[j - 1] > value) {
                values[j] = values[j - 1];
                j--;
            }
            values[j] = value;
        }
    }

    private void heapSort(int[] values, int size) {
        // A sift takes at most one step per level of the heap.
        int levels = Integer.SIZE - Integer.numberOfLeadingZeros(size);
        for (int root = size / 2 - 1; root >= 0; root--) {
            meter.add(levels);
            siftDown(values, root, size);
        }
        for (int end = size - 1; end > 0; end--) {
            meter.add(levels);
            int top = values[0];
            values[0] = values[end];
            values[end] = top;
            siftDown(values, 0, end);
        }
    }

    private static void siftDown(int[] values, int root, int size) {
        int value = values[root];
        while (true) {
            if (isLeaf(root, size)) {
                break;
            }
            int child = 2 * root + 1;
            if (child + 1 < size && values[child + 1] > values[child]) {
                child++;
            }
            if (values[child] <= value) {
                break;
            }
            values[root] = values[child];
            root = child;
        }
        values[root] = value;
    }

    /**
     * Sorts {@code names} in place by heapsort and permutes {@code numbers} alongside, counting one
     * unit per step of a sift and one per comparison of names. The names are distinct.
     *
     * @param names the names to sort
     * @param numbers the numbers to permute alongside, as many as there are names
     * @param work the meter that counts the work
     */
    static void heapSort(String[] names, int[] numbers, Budget.Meter work) {
        int size = names.length;
        for (int root = size / 2 - 1; root >= 0; root--) {
            siftDown(names, numbers, root, size, work);
        }
        for (int end = size - 1; end > 0; end--) {
            swap(names, numbers, 0, end);
            siftDown(names, numbers, 0, end, work);
        }
    }

    private static void siftDown(String[] names, int[] numbers, int root, int size, Budget.Meter work) {
        while (true) {
            work.tick();
            if (isLeaf(root, size)) {
                return;
            }
            int child = 2 * root + 1;
            if (child + 1 < size) {
                work.tick();
                if (names[child + 1].compareTo(names[child]) > 0) {
                    child++;
                }
            }
            work.tick();
            if (names[child].compareTo(names[root]) <= 0) {
                return;
            }
            swap(names, numbers, root, child);
            root = child;
        }
    }

    /**
     * Returns whether node {@code root} of a heap of {@code size} elements has no child. The test
     * comes before the index {@code 2 * root + 1} of the first child is computed: for a heap of more
     * than 2<sup>30</sup> elements that index overflows {@code int} at a leaf, but never at a node
     * with a child.
     *
     * @param root a node, from 0 to {@code size - 1}
     * @param size the number of elements of the heap
     * @return true if {@code root} is a leaf
     */
    static boolean isLeaf(int root, int size) {
        return root >= size >>> 1;
    }

    private static void swap(String[] names, int[] numbers, int i, int j) {
        String name = names[i];
        names[i] = names[j];
        names[j] = name;
        int number = numbers[i];
        numbers[i] = numbers[j];
        numbers[j] = number;
    }

    /** Returns a copy of {@code array} with room for {@code needed} elements, reserved before the copy. */
    private int[] grownInts(int[] array, long needed, String what) {
        int capacity = newCapacity(array.length, needed, LimitExceeded.Kind.MEMORY, what);
        meter.add(array.length);
        storage.add(4L * capacity);
        int[] grown = Arrays.copyOf(array, capacity);
        storage.remove(4L * array.length);
        return grown;
    }

    private BigInteger[] grownReferences(BigInteger[] array, long needed) {
        int capacity = newCapacity(array.length, needed, LimitExceeded.Kind.MEMORY, "the endpoints beyond long");
        meter.add(array.length);
        storage.add(8L * capacity);
        BigInteger[] grown = Arrays.copyOf(array, capacity);
        storage.remove(8L * array.length);
        return grown;
    }

    /**
     * Returns the capacity to grow an array of {@code current} elements to so that it holds
     * {@code needed}: at least double, at least {@value #MIN_CAPACITY}, at most the largest array.
     * All arithmetic is in {@code long}.
     *
     * @param current the current capacity
     * @param needed the number of elements needed
     * @param kind the kind of limit to raise if {@code needed} exceeds the largest array
     * @param what what the array holds, for the message
     * @return the new capacity
     * @throws LimitExceeded if {@code needed} exceeds the largest array length
     */
    static int newCapacity(long current, long needed, LimitExceeded.Kind kind, String what) {
        if (needed > MAX_ARRAY_LENGTH) {
            throw new LimitExceeded(kind, what + " need " + needed + " array elements; at most "
                    + MAX_ARRAY_LENGTH + " fit");
        }
        return (int) Math.min(MAX_ARRAY_LENGTH, Math.max(needed, Math.max(MIN_CAPACITY, 2 * current)));
    }

    private void checkState(int state) {
        if (state < 0 || state >= stateCount) {
            throw new IllegalArgumentException(state + " is not a state; there are " + stateCount);
        }
    }

    /** Returns the exception for endpoints that do not form an interval; their text is built only here. */
    private static IllegalArgumentException notAnInterval(Object lower, Object upper) {
        return new IllegalArgumentException("[" + lower + ", " + upper + "] is not an interval [n, m] of naturals"
                + " with n <= m, nor [n, inf)");
    }

    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("the builder is closed");
        }
    }

    /**
     * Charges the map from proposition names to numbers: its table allowance once, then each
     * entry with its name. Every charge of that map is made here, so that it has one site.
     */
    private void chargeNameMap(long bytes) {
        storage.add(bytes);
    }
}
