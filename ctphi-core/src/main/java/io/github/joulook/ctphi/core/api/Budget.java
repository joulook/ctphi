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

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * The resources of one computation: a number of states, an amount of accounted memory, a deadline,
 * and an interrupt flag that another thread may set. One budget is shared by all steps of the
 * computation.
 *
 * <h2>Scope</h2>
 *
 * <p>The rules below govern the <em>computations</em>, the exported operations that use a budget:
 * the constructors of {@code DtgBuilder}, its insertions {@code proposition}, {@code addState},
 * {@code addEdge} and {@code addUnboundedEdge}, and its {@code build}; the constructor of
 * {@code BooleanFormula.Builder}, its insertions and its {@code build}, and
 * {@code BooleanFormula.of}; the constructor of {@code AutomatonBuilder}, its insertions and its
 * {@code build}; {@code NetworkDeclaration.of}; the methods of {@code Graphs}; and the methods of
 * {@code StateSet} that return a new set. They also govern the storage that builders, graphs,
 * formulas, automata, networks, sets of states and components keep. {@link Ext} and its
 * arithmetic are outside the budget, as are the temporaries of JDK arithmetic; their values are
 * small unless the input is.
 *
 * <h2>Memory</h2>
 *
 * <ul>
 *   <li><b>Reserve before allocating.</b> Before a computation creates an array whose length
 *       depends on the input, it reserves the full length with {@link #reserve} or
 *       {@link Reservation#add}. A growing array is reserved anew before the copy and the old one is
 *       given back after it. A reservation that would exceed the memory limit raises
 *       {@link LimitExceeded} and reserves nothing.
 *   <li><b>Owners.</b> Reserved bytes belong to one {@link Reservation}. Builders, graphs, sets of
 *       states and components are {@link Accounted}: each has one holder, which closes it once,
 *       after its borrowers have finished. A computation may also keep bytes in a temporary owner
 *       that is not {@link Accounted}; it closes that owner, or hands its bytes to the result,
 *       before it returns.
 *   <li><b>Hand-over.</b> A computation keeps what it reserves for its result in a local
 *       {@link Reservation} and hands it to the result as its last step. A {@code finally} block
 *       gives it back otherwise, whatever is thrown, also an {@link Error}:
 *       <pre>{@code
 * Reservation storage = budget.reserve(bytes);
 * boolean handedOver = false;
 * try {
 *     long[] words = new long[length];
 *     // ... fill the words, counting the work on a meter ...
 *     StateSet result = new StateSet(stateCount, words, storage);
 *     handedOver = true;
 *     return result;
 * } finally {
 *     if (!handedOver) {
 *         storage.close();
 *     }
 * }
 * }</pre>
 *       Temporary storage is given back in a {@code finally} block in the same way. This keeps the
 *       accounts right while the stack unwinds; it does not make an {@link OutOfMemoryError}
 *       recoverable.
 *   <li><b>What is counted.</b> The payload of each array of the first rule: 1, 4 or 8 bytes per
 *       element, 8 per reference. An object of input-dependent size kept by reference (an endpoint
 *       beyond {@code long}, a proposition name, an entry of the map of names and, once per such
 *       map, an allowance for its tables) is counted by an estimate, stated where it is used, that
 *       includes its headers and assumes compressed object pointers. Nothing else is counted: not
 *       other headers or objects of fixed size, not the arrays a caller passes in, not the text of
 *       exception messages, not the output of {@code toArray} and {@code toString}, and not the
 *       JVM's own memory. Accounted memory is therefore not a bound on the heap, which may need
 *       room beyond the memory limit.
 * </ul>
 *
 * <p><b>Margin.</b> A measurement, not a guarantee: on JDK 17, each of four workloads was built
 * without size hints and its divergent states computed, once with the serial and once with the
 * default garbage collector. The smallest maximum heap that sufficed, as a multiple of the smallest
 * memory limit that sufficed, was:
 *
 * <table class="striped">
 *   <caption>Smallest heap over smallest memory limit</caption>
 *   <thead><tr><th>workload</th><th>serial</th><th>default</th></tr></thead>
 *   <tbody>
 *     <tr><td>10<sup>6</sup> states, 3 edges per state</td><td>1.05</td><td>1.28</td></tr>
 *     <tr><td>10<sup>7</sup> states, 3 edges per state</td><td>1.18</td><td>1.13</td></tr>
 *     <tr><td>a cycle of 10<sup>6</sup> edges with both endpoints beyond {@code long}</td>
 *         <td>0.98</td><td>1.00</td></tr>
 *     <tr><td>10<sup>6</sup> states, each with its own proposition of a 61-character name
 *         (measured when an entry of the map of names was estimated at 64 bytes, with no
 *         allowance for its tables)</td>
 *         <td>0.78</td><td>0.83</td></tr>
 *   </tbody>
 * </table>
 *
 * <p>The fixed part of each kept object is not counted. A caller that keeps very many small
 * results must leave room for it: about 100 bytes per set of states and a few hundred per graph,
 * so that a million kept sets of 64 states each need more than ten times their memory limit.
 *
 * <h2>States</h2>
 *
 * <p>Claims made with {@link #claimStates} add up over the life of the budget and are never given
 * back. A builder claims a state when it adds it.
 *
 * <h2>Time and interrupts</h2>
 *
 * <p>{@link #poll} tests the interrupt flag, then the deadline. A {@link Meter} counts units of work
 * and polls when the units since its last poll reach {@value #POLL_INTERVAL}. A <em>batch</em> is
 * the units counted by one {@link Meter#add}; a batch of any size polls at most once.
 *
 * <ul>
 *   <li>Every computation except the insertions polls on entry, so it fails on a budget that is
 *       already interrupted or expired. The insertions count on the builder's meter: after an
 *       interrupt, insertions may succeed while they count fewer than {@value #POLL_INTERVAL} units
 *       in all.
 *   <li>Each loop of a computation over states, edges, labels, label elements, propositions or the
 *       words of a bit set counts its iterations, one by one or in one batch before the loop.
 *   <li>A call of a bulk JVM primitive cannot be interrupted. A computation counts a copy or a
 *       comparison of one array as its length, and a comparison, a hash, or a map lookup or
 *       insertion of a string as one unit. Creating an array is not counted; its length is
 *       reserved.
 *   <li>No other exported operation polls, apart from {@link #poll}, {@link #meter} and the methods
 *       of {@link Meter}.
 *   <li>The number of polls of a computation may differ between runs, because the hash table of a
 *       builder is seeded at random; its results do not.
 * </ul>
 *
 * <h2>Failures</h2>
 *
 * <p>{@link LimitExceeded} and {@link Interrupted} stop a computation for lack of resources. The
 * exceptions for invalid arguments and states, such as {@link IllegalArgumentException} and
 * {@link IllegalStateException}, are raised as each method documents. A computation refuses a
 * closed {@link Accounted} input on entry with {@link IllegalStateException}; accessors and the
 * methods of {@link Object} do not check whether an object is closed, and other operations check
 * as each documents. A computation that throws returns nothing, gives back what it reserved
 * and leaves its inputs unchanged, with three qualifications for the graph builder,
 * {@code DtgBuilder}:
 *
 * <ul>
 *   <li>an insertion that throws an exception keeps the spare capacity it has grown;
 *   <li>an insertion or a {@code build} that meets an {@link Error} closes the builder and gives
 *       back everything;
 *   <li>a {@code build} that throws closes the builder, except a {@code build} without an initial
 *       state, which changes nothing.
 * </ul>
 *
 * <p>The formula builder, {@code BooleanFormula.Builder}, owns no reservation: it borrows the one
 * its caller gives it, and the caller closes that. Its insertions that throw keep the spare
 * capacity they have grown; its {@code build} that throws gives back what it reserved in its
 * target, changes nothing, and leaves the builder usable.
 *
 * <p>An insertion of the automaton builder, {@code AutomatonBuilder}, that throws behaves as one of the
 * graph builder; its {@code build} closes the builder whenever it throws.
 *
 * <h2>Threads</h2>
 *
 * <p>A budget and its reservations are safe for use by several threads. The totals change by
 * compare-and-set; each reservation has its own lock, and a transfer takes the locks of its two
 * reservations in a fixed order, so transfers cannot deadlock. A builder and a meter are
 * confined to one thread. Graphs, sets of states and components are immutable and safe to read
 * from several threads. The clock must be monotonic and safe to call from several threads.
 */
public final class Budget {

    /** The value of a limit that is never reached. */
    public static final long NO_LIMIT = Long.MAX_VALUE;

    /** The largest number of work units between two polls by a {@link Meter}. */
    public static final int POLL_INTERVAL = 1024;

    private final long stateLimit;
    private final long memoryLimit;
    private final long deadline;
    private final LongSupplier clock;
    /** The observer of memory requests; null except in tests of this package. */
    private final MemoryRequests requests;

    private final AtomicLong states = new AtomicLong();
    private final AtomicLong memory = new AtomicLong();
    private volatile boolean interrupted;
    /** The number of reservations made so far, which orders their locks. */
    private final AtomicLong reservations = new AtomicLong();

    /**
     * Creates a budget. The deadline is a reading of {@code clock}: the budget is exhausted once
     * the clock reads more than {@code deadline}. With {@code deadline} equal to {@link #NO_LIMIT}
     * the clock is never read.
     *
     * @param stateLimit the largest total number of states, or {@link #NO_LIMIT}
     * @param memoryLimit the largest accounted memory in bytes, or {@link #NO_LIMIT}
     * @param deadline the last clock reading at which work may go on, or {@link #NO_LIMIT}
     * @param clock the clock, for example {@code System::nanoTime}; monotonic and thread-safe
     * @throws IllegalArgumentException if a limit is negative
     * @throws NullPointerException if {@code clock} is null
     */
    public Budget(long stateLimit, long memoryLimit, long deadline, LongSupplier clock) {
        this(stateLimit, memoryLimit, deadline, clock, null);
    }

    /**
     * Creates a budget whose memory requests are first shown to {@code requests}, which may fail
     * any of them. Only tests in this package use it; no public type or method reaches it.
     *
     * @param stateLimit the largest total number of states, or {@link #NO_LIMIT}
     * @param memoryLimit the largest accounted memory in bytes, or {@link #NO_LIMIT}
     * @param deadline the last clock reading at which work may go on, or {@link #NO_LIMIT}
     * @param clock the clock, for example {@code System::nanoTime}; monotonic and thread-safe
     * @param requests the observer of memory requests, or null for none
     * @throws IllegalArgumentException if a limit is negative
     * @throws NullPointerException if {@code clock} is null
     */
    Budget(long stateLimit, long memoryLimit, long deadline, LongSupplier clock, MemoryRequests requests) {
        if (stateLimit < 0 || memoryLimit < 0) {
            throw new IllegalArgumentException("a limit is negative");
        }
        if (clock == null) {
            throw new NullPointerException("clock");
        }
        this.stateLimit = stateLimit;
        this.memoryLimit = memoryLimit;
        this.deadline = deadline;
        this.clock = clock;
        this.requests = requests;
    }

    /**
     * Returns a budget without limits. Its interrupt flag still works.
     *
     * @return a new budget without limits
     */
    public static Budget unlimited() {
        return new Budget(NO_LIMIT, NO_LIMIT, NO_LIMIT, System::nanoTime);
    }

    /**
     * Returns a budget whose deadline is {@code timeLimitNanos} from now on {@link System#nanoTime}.
     *
     * @param stateLimit the largest total number of states, or {@link #NO_LIMIT}
     * @param memoryLimit the largest accounted memory in bytes, or {@link #NO_LIMIT}
     * @param timeLimitNanos the time limit in nanoseconds, or {@link #NO_LIMIT}
     * @return a new budget
     * @throws IllegalArgumentException if a limit is negative
     */
    public static Budget of(long stateLimit, long memoryLimit, long timeLimitNanos) {
        if (timeLimitNanos < 0) {
            throw new IllegalArgumentException("a limit is negative");
        }
        if (timeLimitNanos == NO_LIMIT) {
            return new Budget(stateLimit, memoryLimit, NO_LIMIT, System::nanoTime);
        }
        // The clock reads the time elapsed since now, which does not wrap around as nanoTime may.
        long start = System.nanoTime();
        return new Budget(stateLimit, memoryLimit, timeLimitNanos, () -> System.nanoTime() - start);
    }

    /**
     * Sets the interrupt flag. Every later {@link #poll} throws {@link Interrupted}. The flag is
     * never cleared.
     */
    public void interrupt() {
        interrupted = true;
    }

    /**
     * Returns whether the interrupt flag is set.
     *
     * @return true if {@link #interrupt} was called
     */
    public boolean isInterrupted() {
        return interrupted;
    }

    /**
     * Checks the interrupt flag and then the deadline. Takes constant time.
     *
     * @throws Interrupted if the interrupt flag is set
     * @throws LimitExceeded of kind {@link LimitExceeded.Kind#TIME} if the deadline has passed
     */
    public void poll() {
        if (interrupted) {
            throw new Interrupted("the computation was interrupted");
        }
        if (deadline != NO_LIMIT && clock.getAsLong() > deadline) {
            throw new LimitExceeded(LimitExceeded.Kind.TIME, "the time limit is reached");
        }
    }

    /**
     * Polls once and returns a new meter for the work of one operation.
     *
     * @return a new meter
     * @throws Interrupted if the interrupt flag is set
     * @throws LimitExceeded of kind {@link LimitExceeded.Kind#TIME} if the deadline has passed
     */
    public Meter meter() {
        poll();
        return new Meter(this);
    }

    /**
     * Reserves {@code bytes} of memory for a new owner. The total may reach the memory limit but
     * not exceed it; a request that would exceed it reserves nothing. The owner exists before the
     * count changes, so a failure, also an {@link Error}, leaves nothing accounted.
     *
     * @param bytes the number of bytes, not negative
     * @return the reservation
     * @throws IllegalArgumentException if {@code bytes} is negative
     * @throws LimitExceeded of kind {@link LimitExceeded.Kind#MEMORY} if the total would exceed the
     *     memory limit
     */
    public Reservation reserve(long bytes) {
        Reservation reservation = newReservation();
        reservation.add(bytes);
        return reservation;
    }

    /**
     * Returns a new open reservation of 0 bytes, the next in the order of this budget's
     * reservations.
     *
     * @return the reservation
     */
    Reservation newReservation() {
        return new Reservation(this, reservations.getAndIncrement());
    }

    /**
     * Returns the accounted memory in bytes: the total of all open reservations.
     *
     * @return the accounted memory
     */
    public long accountedMemory() {
        return memory.get();
    }

    /**
     * Accounts {@code count} new states. The total may reach the state limit but not exceed it; a
     * request that would exceed it is not accounted. Claims are never given back.
     *
     * @param count the number of states, not negative
     * @throws IllegalArgumentException if {@code count} is negative
     * @throws LimitExceeded of kind {@link LimitExceeded.Kind#STATES} if the total would exceed the
     *     state limit
     */
    public void claimStates(long count) {
        claim(states, count, stateLimit, LimitExceeded.Kind.STATES);
    }

    /**
     * Returns the number of states claimed so far.
     *
     * @return the total of {@link #claimStates}
     */
    public long claimedStates() {
        return states.get();
    }

    /**
     * Accounts {@code bytes} more memory, for {@link Reservation}.
     *
     * @param bytes the number of bytes, not negative
     */
    void allocate(long bytes) {
        if (requests != null) {
            requests.request(bytes);
        }
        claim(memory, bytes, memoryLimit, LimitExceeded.Kind.MEMORY);
    }

    /**
     * An observer of the memory requests of a budget: every call of {@link #reserve} and of
     * {@link Reservation#add}, zero amounts included, in order. Only tests in this package
     * implement it.
     */
    interface MemoryRequests {

        /**
         * Observes one request before it is accounted. A request that this method fails with an
         * exception is not accounted.
         *
         * @param bytes the number of bytes requested
         */
        void request(long bytes);
    }

    /**
     * Gives back {@code bytes} of accounted memory, for {@link Reservation}.
     *
     * @param bytes the number of bytes, not negative and at most the accounted total
     */
    void release(long bytes) {
        if (bytes < 0) {
            throw new IllegalArgumentException("negative size: " + bytes);
        }
        // A plain loop, so that giving back allocates nothing.
        while (true) {
            long before = memory.get();
            if (before < bytes) {
                throw new IllegalStateException("releases " + bytes + " bytes, but only " + before + " are accounted");
            }
            if (memory.compareAndSet(before, before - bytes)) {
                return;
            }
        }
    }

    /** Adds {@code amount} to {@code total} unless that exceeds {@code limit}; the message is built only on failure. */
    private static void claim(AtomicLong total, long amount, long limit, LimitExceeded.Kind kind) {
        if (amount < 0) {
            throw new IllegalArgumentException("negative amount: " + amount);
        }
        while (true) {
            long before = total.get();
            if (before > limit - amount) {
                String what = kind == LimitExceeded.Kind.STATES
                        ? "the state limit of " + limit : "the memory limit of " + limit + " bytes";
                throw new LimitExceeded(kind, "the request for " + amount + " more exceeds " + what);
            }
            if (total.compareAndSet(before, before + amount)) {
                return;
            }
        }
    }

    /**
     * Counts the work of one operation and polls its budget when the units counted since the last
     * poll reach {@value Budget#POLL_INTERVAL}. A meter is confined to one thread.
     */
    public static final class Meter {

        private final Budget budget;
        /** The units counted since the last poll, from 0 to POLL_INTERVAL - 1. */
        private long pending;

        /**
         * Creates a meter.
         *
         * @param budget the budget to poll
         */
        Meter(Budget budget) {
            this.budget = budget;
        }

        /**
         * Counts one unit of work.
         *
         * @throws Interrupted if a poll finds the interrupt flag set
         * @throws LimitExceeded of kind {@link LimitExceeded.Kind#TIME} if a poll finds the deadline
         *     passed
         */
        public void tick() {
            if (++pending >= POLL_INTERVAL) {
                pollNow();
            }
        }

        /**
         * Counts {@code units} units of work. If they bring the count since the last poll to
         * {@value Budget#POLL_INTERVAL} or more, the meter polls once and starts counting from 0.
         *
         * @param units the number of units, not negative
         * @throws IllegalArgumentException if {@code units} is negative
         * @throws Interrupted if a poll finds the interrupt flag set
         * @throws LimitExceeded of kind {@link LimitExceeded.Kind#TIME} if a poll finds the deadline
         *     passed
         */
        public void add(long units) {
            if (units < 0) {
                throw new IllegalArgumentException("negative units: " + units);
            }
            // Compared before adding, so that no sum can overflow.
            if (units >= POLL_INTERVAL - pending) {
                pollNow();
            } else {
                pending += units;
            }
        }

        /** Polls and starts counting from 0; out of line, so that {@link #tick} stays small. */
        private void pollNow() {
            pending = 0;
            budget.poll();
        }
    }
}
