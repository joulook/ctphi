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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Tests the limits of a budget, its reservations, its meters, and which exception each raises. */
class BudgetTest {

    private static Budget memoryLimit(long bytes) {
        return new Budget(Budget.NO_LIMIT, bytes, Budget.NO_LIMIT, () -> 0);
    }

    @Test
    void memoryMayReachTheLimitButNotExceedIt() {
        Budget budget = memoryLimit(100);
        Reservation first = budget.reserve(60);
        first.add(40);
        assertEquals(100, budget.accountedMemory());
        LimitExceeded e = assertThrows(LimitExceeded.class, () -> first.add(1));
        assertEquals(LimitExceeded.Kind.MEMORY, e.kind());
        assertEquals(100, first.accountedBytes(), "a refused request changes nothing");
        assertEquals(100, budget.accountedMemory());
        assertThrows(LimitExceeded.class, () -> budget.reserve(1));
        first.remove(1);
        Reservation second = budget.reserve(1);
        assertEquals(100, budget.accountedMemory());
        first.close();
        second.close();
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aReservationIsGivenBackExactlyOnce() {
        Budget budget = memoryLimit(1000);
        Reservation reservation = budget.reserve(300);
        assertFalse(reservation.isClosed());
        reservation.close();
        reservation.close();
        assertTrue(reservation.isClosed());
        assertEquals(0, budget.accountedMemory());
        assertEquals(0, reservation.accountedBytes());
        assertThrows(IllegalStateException.class, () -> reservation.add(1));
        assertThrows(IllegalStateException.class, () -> reservation.remove(0));
        assertThrows(IllegalStateException.class, () -> reservation.split(0));
    }

    @Test
    void splitAndMoveChangeTheOwnerButNotTheTotal() {
        Budget budget = memoryLimit(1000);
        Reservation whole = budget.reserve(100);
        Reservation part = whole.split(30);
        assertEquals(70, whole.accountedBytes());
        assertEquals(30, part.accountedBytes());
        assertEquals(100, budget.accountedMemory());
        Reservation target = budget.reserve(0);
        whole.moveTo(target, 20);
        assertEquals(50, whole.accountedBytes());
        assertEquals(20, target.accountedBytes());
        assertEquals(100, budget.accountedMemory());
        assertThrows(IllegalArgumentException.class, () -> whole.split(51));
        assertThrows(IllegalArgumentException.class, () -> whole.remove(-1));
        assertThrows(IllegalArgumentException.class, () -> whole.moveTo(memoryLimit(10).reserve(0), 1));
        whole.moveTo(whole, 50);
        assertEquals(50, whole.accountedBytes());
        target.close();
        assertThrows(IllegalStateException.class, () -> whole.moveTo(target, 1));
        assertThrows(IllegalStateException.class, () -> target.moveTo(whole, 0));
        assertEquals(50, whole.accountedBytes());
        part.close();
        whole.close();
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void statesMayReachTheLimitButNotExceedIt() {
        Budget budget = new Budget(3, Budget.NO_LIMIT, Budget.NO_LIMIT, () -> 0);
        budget.claimStates(3);
        LimitExceeded e = assertThrows(LimitExceeded.class, () -> budget.claimStates(1));
        assertEquals(LimitExceeded.Kind.STATES, e.kind());
        assertEquals(3, budget.claimedStates());
        assertDoesNotThrow(() -> budget.claimStates(0));
    }

    @Test
    void noLimitAcceptsTheLargestRequests() {
        Budget budget = Budget.unlimited();
        Reservation all = budget.reserve(Long.MAX_VALUE);
        budget.claimStates(Long.MAX_VALUE);
        budget.poll();
        assertThrows(LimitExceeded.class, () -> budget.reserve(1));
        all.close();
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void pollRaisesTimeOnlyAfterTheDeadline() {
        AtomicLong now = new AtomicLong(10);
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 10, now::get);
        budget.poll();
        now.set(11);
        LimitExceeded e = assertThrows(LimitExceeded.class, budget::poll);
        assertEquals(LimitExceeded.Kind.TIME, e.kind());
    }

    @Test
    void interruptWinsOverAnExpiredDeadline() {
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> 1);
        assertFalse(budget.isInterrupted());
        assertThrows(LimitExceeded.class, budget::poll);
        budget.interrupt();
        assertTrue(budget.isInterrupted());
        assertThrows(Interrupted.class, budget::poll);
        assertThrows(Interrupted.class, budget::meter);
    }

    @Test
    void aMeterPollsOnCreationAndOncePerInterval() {
        AtomicLong readings = new AtomicLong();
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Long.MAX_VALUE - 1, () -> {
            readings.incrementAndGet();
            return 0;
        });
        Budget.Meter meter = budget.meter();
        assertEquals(1, readings.get());
        for (int i = 1; i < Budget.POLL_INTERVAL; i++) {
            meter.tick();
        }
        assertEquals(1, readings.get());
        meter.tick();
        assertEquals(2, readings.get());
        meter.add(10L * Budget.POLL_INTERVAL);
        assertEquals(3, readings.get());
        meter.add(Budget.POLL_INTERVAL - 1);
        assertEquals(3, readings.get());
    }

    @Test
    void aMeterRefusesNegativeUnitsAndCannotOverflow() {
        AtomicLong readings = new AtomicLong();
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Long.MAX_VALUE - 1, () -> {
            readings.incrementAndGet();
            return 0;
        });
        Budget.Meter meter = budget.meter();
        meter.tick();
        assertThrows(IllegalArgumentException.class, () -> meter.add(-5));
        meter.add(Long.MAX_VALUE);
        assertEquals(2, readings.get());
        meter.add(Long.MAX_VALUE);
        assertEquals(3, readings.get());
        for (int i = 0; i < Budget.POLL_INTERVAL; i++) {
            meter.tick();
        }
        assertEquals(4, readings.get(), "ticks after a large add still poll");
    }

    @Test
    void transfersInOppositeDirectionsDoNotDeadlock() throws InterruptedException {
        // Each side holds enough for every transfer, so no transfer is refused.
        int rounds = 200_000;
        Budget budget = Budget.unlimited();
        Reservation x = budget.reserve(rounds);
        Reservation y = budget.reserve(rounds);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread forth = new Thread(() -> {
            for (int i = 0; i < rounds; i++) {
                x.moveTo(y, 1);
                y.split(0).close();
            }
        });
        Thread back = new Thread(() -> {
            for (int i = 0; i < rounds; i++) {
                y.moveTo(x, 1);
                x.accountedBytes();
            }
        });
        // Daemon threads, so that a deadlock fails the test instead of keeping the JVM alive.
        forth.setDaemon(true);
        back.setDaemon(true);
        forth.setUncaughtExceptionHandler((thread, e) -> failure.set(e));
        back.setUncaughtExceptionHandler((thread, e) -> failure.set(e));
        forth.start();
        back.start();
        forth.join(60_000);
        back.join(60_000);
        assertFalse(forth.isAlive() || back.isAlive(), "the transfers are stuck");
        assertNull(failure.get());
        assertEquals(rounds, x.accountedBytes());
        assertEquals(rounds, y.accountedBytes());
        assertEquals(2L * rounds, budget.accountedMemory());
        x.close();
        y.close();
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aBatchOfUnitsAdvancesTheMeterLikeSingleTicks() {
        AtomicLong readings = new AtomicLong();
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Long.MAX_VALUE - 1, () -> {
            readings.incrementAndGet();
            return 0;
        });
        Budget.Meter meter = budget.meter();
        assertEquals(1, readings.get());
        meter.add(1000);
        meter.add(Budget.POLL_INTERVAL - 1001);
        assertEquals(1, readings.get(), "one unit short of a batch");
        meter.tick();
        assertEquals(2, readings.get(), "the unit that completes the batch polls");
    }

    @Test
    void concurrentChangesOfOneReservationKeepTheTotalExact() throws InterruptedException {
        int rounds = 300_000;
        Budget budget = Budget.unlimited();
        Reservation shared = budget.reserve(0);
        Reservation other = budget.reserve(0);
        AtomicLong removed = new AtomicLong();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread adder = new Thread(() -> {
            for (int i = 0; i < rounds; i++) {
                shared.add(2);
            }
        });
        Thread taker = new Thread(() -> {
            for (int i = 0; i < rounds; i++) {
                try {
                    shared.remove(1);
                    removed.incrementAndGet();
                    shared.moveTo(other, 1);
                } catch (IllegalArgumentException e) {
                    // Nothing held at this moment.
                }
            }
        });
        runToEnd(failure, adder, taker);
        assertEquals(2L * rounds - removed.get(), budget.accountedMemory());
        assertEquals(budget.accountedMemory(), shared.accountedBytes() + other.accountedBytes());
        shared.close();
        other.close();
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void reservationsOfOneBudgetChangedAtOnceKeepTheTotalExact() throws InterruptedException {
        // Each thread grows and shrinks its own reservation, so only the budget's total is shared.
        int threads = 8;
        int rounds = 200_000;
        long limit = 6L * threads * 8;
        Budget budget = new Budget(Budget.NO_LIMIT, limit, Budget.NO_LIMIT, () -> 0);
        Reservation[] reservations = new Reservation[threads];
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicLong refused = new AtomicLong();
        Thread[] workers = new Thread[threads + 1];
        for (int t = 0; t < threads; t++) {
            Reservation own = budget.reserve(0);
            reservations[t] = own;
            int seed = t;
            workers[t] = new Thread(() -> {
                for (int i = 0; i < rounds; i++) {
                    long amount = 1 + (i * 7L + seed) % 8;
                    try {
                        own.add(amount);
                    } catch (LimitExceeded e) {
                        refused.incrementAndGet();
                    }
                    if (i % 3 != 0) {
                        own.remove(Math.min(own.accountedBytes(), amount));
                    }
                }
            });
        }
        workers[threads] = new Thread(() -> {
            // Sample while any worker runs; the workers start before the sampler.
            boolean running = true;
            while (running) {
                long seen = budget.accountedMemory();
                if (seen < 0 || seen > limit) {
                    throw new AssertionError("the total " + seen + " is outside [0, " + limit + "]");
                }
                running = false;
                for (int t = 0; t < threads; t++) {
                    running |= workers[t].isAlive();
                }
            }
        });
        runToEnd(failure, workers);
        long sum = 0;
        for (Reservation reservation : reservations) {
            sum += reservation.accountedBytes();
        }
        assertEquals(sum, budget.accountedMemory());
        assertTrue(refused.get() > 0, "the limit was reached");
        for (Reservation reservation : reservations) {
            reservation.close();
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aMoveToItselfChecksTheAmountAndTheState() {
        Budget budget = Budget.unlimited();
        Reservation reservation = budget.reserve(10);
        assertThrows(IllegalArgumentException.class, () -> reservation.moveTo(reservation, 11));
        assertThrows(IllegalArgumentException.class, () -> reservation.moveTo(reservation, -1));
        reservation.moveTo(reservation, 10);
        assertEquals(10, reservation.accountedBytes());
        assertEquals(10, budget.accountedMemory());
        reservation.close();
        assertThrows(IllegalStateException.class, () -> reservation.moveTo(reservation, 0));
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aMoveToNullIsRefusedByNameAndChangesNothing() {
        Budget budget = Budget.unlimited();
        Reservation reservation = budget.reserve(10);
        assertEquals("target",
                assertThrows(NullPointerException.class, () -> reservation.moveTo(null, 0)).getMessage());
        assertEquals(10, reservation.accountedBytes());
        assertEquals(10, budget.accountedMemory());
        reservation.close();
        assertEquals("target",
                assertThrows(NullPointerException.class, () -> reservation.moveTo(null, 0)).getMessage());
    }

    @Test
    void aReservationClosedWhileGrowingKeepsNothing() throws InterruptedException {
        Budget budget = Budget.unlimited();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        for (int round = 0; round < 2000; round++) {
            Reservation reservation = budget.reserve(0);
            Thread grower = new Thread(() -> {
                try {
                    while (true) {
                        reservation.add(8);
                    }
                } catch (IllegalStateException e) {
                    // Closed.
                }
            });
            Thread closer = new Thread(() -> {
                Thread.yield();
                reservation.close();
            });
            runToEnd(failure, grower, closer);
            assertEquals(0, reservation.accountedBytes());
            assertEquals(0, budget.accountedMemory(), "after round " + round);
        }
    }

    /** Runs the threads as daemons, so that a hang fails the test, and checks that none failed. */
    private static void runToEnd(AtomicReference<Throwable> failure, Thread... threads) throws InterruptedException {
        for (Thread thread : threads) {
            thread.setDaemon(true);
            thread.setUncaughtExceptionHandler((t, e) -> failure.set(e));
            thread.start();
        }
        for (Thread thread : threads) {
            thread.join(60_000);
            assertFalse(thread.isAlive(), "a thread is stuck");
        }
        assertNull(failure.get());
    }

    @Test
    void withoutDeadlineTheClockIsNeverRead() {
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT, () -> {
            throw new AssertionError("the clock was read");
        });
        budget.poll();
        budget.meter().add(1L << 40);
    }

    @Test
    void timeLimitFromNowExpires() {
        Budget expired = Budget.of(Budget.NO_LIMIT, Budget.NO_LIMIT, 0);
        long start = System.nanoTime();
        while (System.nanoTime() - start < 1_000_000) {
            Thread.onSpinWait();
        }
        assertThrows(LimitExceeded.class, expired::poll);
        Budget generous = Budget.of(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT);
        generous.poll();
    }

    @Test
    void invalidArgumentsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new Budget(-1, 0, 0, () -> 0));
        assertThrows(IllegalArgumentException.class, () -> new Budget(0, -1, 0, () -> 0));
        assertThrows(IllegalArgumentException.class, () -> Budget.of(0, 0, -1));
        assertThrows(NullPointerException.class, () -> new Budget(0, 0, 0, null));
        assertThrows(IllegalArgumentException.class, () -> Budget.unlimited().reserve(-1));
        assertThrows(IllegalArgumentException.class, () -> Budget.unlimited().claimStates(-1));
    }
}
