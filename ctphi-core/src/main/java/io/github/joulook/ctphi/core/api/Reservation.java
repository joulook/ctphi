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

/**
 * A number of bytes accounted with a {@link Budget}, held by one owner. It is made by
 * {@link Budget#reserve}; it can grow and shrink, hand a part to a new owner with {@link #split},
 * move bytes to another reservation with {@link #moveTo}, and gives everything back once with
 * {@link #close}. A request that would exceed the memory limit changes nothing.
 *
 * <p>Every method is safe to call from any thread. Each reservation changes under its own lock,
 * and the budget's total by compare-and-set, so reservations of one budget do not wait for each
 * other. {@link #moveTo} takes the locks of both reservations in the order in which they were
 * made, so transfers in opposite directions cannot deadlock. {@link #accountedBytes} and
 * {@link #isClosed} read without locking.
 */
public final class Reservation implements Accounted {

    private final Budget budget;
    /** The position of this reservation in the order of its budget's reservations, for locking. */
    private final long rank;
    /** The lock of this reservation, private so that no caller can hold it. */
    private final Object lock = new Object();
    /** Written under the lock of this reservation. */
    private volatile long bytes;
    /** Written under the lock of this reservation. */
    private volatile boolean closed;

    /**
     * Creates an open reservation of 0 bytes.
     *
     * @param budget the budget
     * @param rank the position of the reservation in the order of the budget's reservations
     */
    Reservation(Budget budget, long rank) {
        this.budget = budget;
        this.rank = rank;
    }

    /**
     * Returns the budget this reservation belongs to.
     *
     * @return the budget
     */
    public Budget budget() {
        return budget;
    }

    /**
     * Returns the bytes held.
     *
     * @return the bytes held; 0 once closed
     */
    @Override
    public long accountedBytes() {
        return bytes;
    }

    @Override
    public boolean isClosed() {
        return closed;
    }

    /**
     * Reserves {@code more} bytes in addition. On failure nothing changes.
     *
     * @param more the number of bytes, not negative
     * @throws LimitExceeded of kind {@link LimitExceeded.Kind#MEMORY} if the memory limit would be
     *     exceeded
     * @throws IllegalArgumentException if {@code more} is negative
     * @throws IllegalStateException if the reservation is closed
     */
    public void add(long more) {
        synchronized (lock) {
            checkOpen();
            budget.allocate(more);
            bytes += more;
        }
    }

    /**
     * Gives back {@code fewer} of the bytes held.
     *
     * @param fewer the number of bytes, from 0 to {@link #accountedBytes()}
     * @throws IllegalArgumentException if {@code fewer} is negative or more than is held
     * @throws IllegalStateException if the reservation is closed
     */
    public void remove(long fewer) {
        synchronized (lock) {
            checkOpen();
            checkPart(fewer);
            budget.release(fewer);
            bytes -= fewer;
        }
    }

    /**
     * Moves {@code part} of the bytes held to a new reservation, for a new owner. The budget's
     * total does not change. The new reservation exists before any count changes, so on failure
     * nothing changes.
     *
     * @param part the number of bytes, from 0 to {@link #accountedBytes()}
     * @return the new reservation
     * @throws IllegalArgumentException if {@code part} is negative or more than is held
     * @throws IllegalStateException if the reservation is closed
     */
    public Reservation split(long part) {
        Reservation taker = budget.newReservation();
        moveTo(taker, part);
        return taker;
    }

    /**
     * Moves {@code part} of the bytes held to {@code target}, which then holds them. The budget's
     * total does not change.
     *
     * @param target the reservation that takes the bytes; of the same budget and open
     * @param part the number of bytes, from 0 to {@link #accountedBytes()}
     * @throws NullPointerException if {@code target} is null
     * @throws IllegalArgumentException if {@code part} is negative or more than is held, or if
     *     {@code target} belongs to another budget
     * @throws IllegalStateException if either reservation is closed
     */
    public void moveTo(Reservation target, long part) {
        if (target == null) {
            throw new NullPointerException("target");
        }
        if (target.budget != budget) {
            throw new IllegalArgumentException("the reservations belong to different budgets");
        }
        if (target == this) {
            synchronized (lock) {
                checkOpen();
                checkPart(part);
            }
            return;
        }
        Reservation first = rank < target.rank ? this : target;
        Reservation second = first == this ? target : this;
        synchronized (first.lock) {
            synchronized (second.lock) {
                checkOpen();
                target.checkOpen();
                checkPart(part);
                bytes -= part;
                target.bytes += part;
            }
        }
    }

    /** Gives back all bytes held and closes the reservation. Does nothing if already closed. */
    @Override
    public void close() {
        synchronized (lock) {
            if (!closed) {
                budget.release(bytes);
                bytes = 0;
                closed = true;
            }
        }
    }

    private void checkPart(long part) {
        if (part < 0 || part > bytes) {
            throw new IllegalArgumentException(part + " bytes of a reservation of " + bytes);
        }
    }

    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("the reservation is closed");
        }
    }
}
