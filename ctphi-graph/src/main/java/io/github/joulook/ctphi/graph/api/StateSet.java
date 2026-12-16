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


package io.github.joulook.ctphi.graph.api;

import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import java.util.Arrays;
import java.util.function.IntPredicate;
import java.util.function.IntToLongFunction;

/**
 * An immutable set of states of a graph with a given number of states, stored as a bit set. Two
 * sets are equal if they have the same number of states and the same members.
 *
 * <p>The bit set, 8 bytes per 64 states, is {@link Accounted} with the budget given when the set
 * was made; the set has one holder, which closes it. A set is immutable apart from its accounting
 * and safe to read from several threads. Every operation that makes a set polls the budget on
 * entry, counts its work on a meter, and refuses a closed input set. {@link #of} takes time
 * linear in the number of states divided by 64 plus the number of members given, {@link #matching}
 * linear in the number of states, and the others linear in the number of states divided by 64.
 * {@link #toArray} and {@link #toString} create output that is not accounted.
 */
public final class StateSet implements Accounted {

    private final int stateCount;
    /** Bit q is set if q is a member; bits from stateCount on are clear. */
    private final long[] words;
    private final Reservation storage;

    /**
     * Creates a set that takes ownership of {@code words}, whose bits from {@code stateCount} on
     * must be clear, and of {@code storage}, which holds its {@link #bytes}.
     *
     * @param stateCount the number of states of the graph
     * @param words the members, as a bit set of {@code (stateCount + 63) / 64} words
     * @param storage the reservation of the bit set
     */
    StateSet(int stateCount, long[] words, Reservation storage) {
        this.stateCount = stateCount;
        this.words = words;
        this.storage = storage;
    }

    /**
     * Returns the bytes of the bit set of a set over {@code stateCount} states.
     *
     * @param stateCount the number of states
     * @return 8 bytes per started 64 states
     */
    static long bytes(int stateCount) {
        return 8L * wordCount(stateCount);
    }

    /**
     * Returns the number of {@code long} words of a bit set over {@code stateCount} states.
     *
     * @param stateCount the number of states
     * @return the number of words
     */
    static int wordCount(int stateCount) {
        return (int) (((long) stateCount + 63) >>> 6);
    }

    /**
     * Reserves and allocates an empty set over {@code stateCount} states, for the graph algorithms
     * to fill through {@link #words()} before they hand it out.
     *
     * @param budget the budget that accounts the set
     * @param stateCount the number of states
     * @return a new empty set
     */
    static StateSet ofEmpty(Budget budget, int stateCount) {
        return empty(budget, stateCount);
    }

    /** Reserves and allocates an empty bit set over {@code stateCount} states, as a new set. */
    private static StateSet empty(Budget budget, int stateCount) {
        if (stateCount < 0) {
            throw new IllegalArgumentException("negative number of states: " + stateCount);
        }
        Reservation storage = budget.reserve(bytes(stateCount));
        boolean handedOver = false;
        try {
            StateSet set = new StateSet(stateCount, new long[wordCount(stateCount)], storage);
            handedOver = true;
            return set;
        } finally {
            if (!handedOver) {
                storage.close();
            }
        }
    }

    /**
     * Returns the set of the given states of a graph with {@code stateCount} states.
     *
     * @param budget the budget that accounts the set
     * @param stateCount the number of states of the graph
     * @param states the members; repetitions are ignored
     * @return the set
     * @throws NullPointerException if {@code budget} or {@code states} is null
     * @throws IllegalArgumentException if {@code stateCount} is negative or a member is not a state
     * @throws LimitExceeded if the budget is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     */
    public static StateSet of(Budget budget, int stateCount, int... states) {
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (states == null) {
            throw new NullPointerException("states");
        }
        Budget.Meter meter = budget.meter();
        for (int state : states) {
            meter.tick();
            if (state < 0 || state >= stateCount) {
                throw new IllegalArgumentException(state + " is not a state; there are " + stateCount);
            }
        }
        StateSet set = empty(budget, stateCount);
        boolean done = false;
        try {
            for (int state : states) {
                meter.tick();
                set.words[state >>> 6] |= 1L << state;
            }
            done = true;
            return set;
        } finally {
            if (!done) {
                set.close();
            }
        }
    }

    /**
     * Returns the set whose bit set is a copy of {@code words}.
     *
     * @param budget the budget that accounts the set
     * @param stateCount the number of states of the graph
     * @param words the members: bit q of {@code words[q / 64]} is set if q is a member; exactly
     *     {@code (stateCount + 63) / 64} words, with the bits from {@code stateCount} on clear
     * @return the set
     * @throws NullPointerException if {@code budget} or {@code words} is null
     * @throws IllegalArgumentException if {@code words} is not as above or {@code stateCount} is
     *     negative
     * @throws LimitExceeded if the budget is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     */
    public static StateSet fromWords(Budget budget, int stateCount, long[] words) {
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (words == null) {
            throw new NullPointerException("words");
        }
        Budget.Meter meter = budget.meter();
        if (stateCount < 0 || words.length != wordCount(stateCount)) {
            throw new IllegalArgumentException(words.length + " words for " + stateCount + " states");
        }
        if (stateCount % 64 != 0 && (words[words.length - 1] & (-1L << stateCount)) != 0) {
            throw new IllegalArgumentException("a bit at or beyond state " + stateCount + " is set");
        }
        // One bulk copy, counted as its length.
        meter.add(words.length);
        StateSet set = empty(budget, stateCount);
        boolean done = false;
        try {
            System.arraycopy(words, 0, set.words, 0, words.length);
            done = true;
            return set;
        } finally {
            if (!done) {
                set.close();
            }
        }
    }

    /**
     * Returns the set of the states that satisfy {@code predicate}.
     *
     * @param budget the budget that accounts the set
     * @param stateCount the number of states of the graph
     * @param predicate the test, called once per state in increasing order
     * @return the set
     * @throws NullPointerException if {@code budget} or {@code predicate} is null
     * @throws IllegalArgumentException if {@code stateCount} is negative
     * @throws LimitExceeded if the budget is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     */
    public static StateSet matching(Budget budget, int stateCount, IntPredicate predicate) {
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (predicate == null) {
            throw new NullPointerException("predicate");
        }
        Budget.Meter meter = budget.meter();
        StateSet set = empty(budget, stateCount);
        boolean done = false;
        try {
            for (int q = 0; q < stateCount; q++) {
                meter.tick();
                if (predicate.test(q)) {
                    set.words[q >>> 6] |= 1L << q;
                }
            }
            done = true;
            return set;
        } finally {
            if (!done) {
                set.close();
            }
        }
    }

    /**
     * Returns the states in both sets.
     *
     * @param other a set over the same number of states
     * @param budget the budget that accounts the result
     * @return the intersection
     * @throws NullPointerException if {@code other} or {@code budget} is null
     * @throws IllegalArgumentException if the numbers of states differ
     * @throws IllegalStateException if either set is closed
     * @throws LimitExceeded if the budget is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     */
    public StateSet intersection(StateSet other, Budget budget) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        checkSameSize(other);
        return fill(budget, stateCount, i -> words[i] & other.words[i]);
    }

    /**
     * Returns the states in either set.
     *
     * @param other a set over the same number of states
     * @param budget the budget that accounts the result
     * @return the union
     * @throws NullPointerException if {@code other} or {@code budget} is null
     * @throws IllegalArgumentException if the numbers of states differ
     * @throws IllegalStateException if either set is closed
     * @throws LimitExceeded if the budget is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     */
    public StateSet union(StateSet other, Budget budget) {
        if (other == null) {
            throw new NullPointerException("other");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        checkSameSize(other);
        return fill(budget, stateCount, i -> words[i] | other.words[i]);
    }

    /**
     * Returns the states of the graph that are not in this set.
     *
     * @param budget the budget that accounts the result
     * @return the complement within the states of the graph
     * @throws NullPointerException if {@code budget} is null
     * @throws IllegalStateException if this set is closed
     * @throws LimitExceeded if the budget is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     */
    public StateSet complement(Budget budget) {
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        checkOpen();
        // The bits from stateCount on stay clear.
        long last = stateCount % 64 == 0 ? -1L : ~(-1L << stateCount);
        return fill(budget, stateCount, i -> ~words[i] & (i == words.length - 1 ? last : -1L));
    }

    private void checkSameSize(StateSet other) {
        checkOpen();
        other.checkOpen();
        if (other.stateCount != stateCount) {
            throw new IllegalArgumentException("sets over " + stateCount + " and " + other.stateCount + " states");
        }
    }

    /**
     * Refuses a closed set.
     *
     * @throws IllegalStateException if this set is closed
     */
    void checkOpen() {
        if (storage.isClosed()) {
            throw new IllegalStateException("the set of states is closed");
        }
    }

    /** Returns a new set whose word i is {@code word.applyAsLong(i)}, counting one unit per word. */
    private static StateSet fill(Budget budget, int stateCount, IntToLongFunction word) {
        Budget.Meter meter = budget.meter();
        StateSet result = empty(budget, stateCount);
        boolean done = false;
        try {
            for (int i = 0; i < result.words.length; i++) {
                meter.tick();
                result.words[i] = word.applyAsLong(i);
            }
            done = true;
            return result;
        } finally {
            if (!done) {
                result.close();
            }
        }
    }

    /**
     * Returns the bit set itself, not a copy, for reading by the graph algorithms.
     *
     * @return the bit set
     */
    long[] words() {
        return words;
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
     * Returns the number of states of the graph that this set is a set of.
     *
     * @return the number of states
     */
    public int stateCount() {
        return stateCount;
    }

    /**
     * Returns whether {@code state} is a member.
     *
     * @param state a state
     * @return true if it is a member
     * @throws IndexOutOfBoundsException if {@code state} is not a state
     */
    public boolean contains(int state) {
        if (state < 0 || state >= stateCount) {
            throw new IndexOutOfBoundsException("state " + state + " of a graph with " + stateCount + " states");
        }
        return (words[state >>> 6] & (1L << state)) != 0;
    }

    /**
     * Returns the number of members. Takes time linear in the number of states divided by 64.
     *
     * @return the number of members
     */
    public int size() {
        int size = 0;
        for (long word : words) {
            size += Long.bitCount(word);
        }
        return size;
    }

    /**
     * Returns the smallest member that is at least {@code from}, or -1 if there is none.
     *
     * @param from the state to start from; may be any non-negative number
     * @return the member, or -1
     * @throws IllegalArgumentException if {@code from} is negative
     */
    public int nextState(int from) {
        if (from < 0) {
            throw new IllegalArgumentException("negative state: " + from);
        }
        int index = from >>> 6;
        if (index >= words.length) {
            return -1;
        }
        long word = words[index] & (-1L << from);
        while (true) {
            if (word != 0) {
                return index * 64 + Long.numberOfTrailingZeros(word);
            }
            if (++index == words.length) {
                return -1;
            }
            word = words[index];
        }
    }

    /**
     * Returns the members in increasing order, in a new array that is not accounted, as the
     * contract of {@link Budget} lists; meant for output.
     *
     * @return a new array of the members
     */
    public int[] toArray() {
        int[] members = new int[size()];
        int i = 0;
        for (int q = nextState(0); q >= 0; q = nextState(q + 1)) {
            members[i++] = q;
        }
        return members;
    }

    /**
     * Returns whether {@code other} is a set of the same states of a graph with the same number of
     * states.
     *
     * @param other the object to compare with
     * @return true if they are equal
     */
    @Override
    public boolean equals(Object other) {
        return other instanceof StateSet set && stateCount == set.stateCount && Arrays.equals(words, set.words);
    }

    /**
     * Returns a hash code consistent with {@link #equals}.
     *
     * @return the hash code
     */
    @Override
    public int hashCode() {
        return 31 * stateCount + Arrays.hashCode(words);
    }

    /**
     * Returns the members in increasing order, for example {@code {0, 3}}.
     *
     * @return the text form of the set
     */
    @Override
    public String toString() {
        StringBuilder text = new StringBuilder("{");
        for (int q = nextState(0); q >= 0; q = nextState(q + 1)) {
            text.append(text.length() > 1 ? ", " : "").append(q);
        }
        return text.append('}').toString();
    }
}
