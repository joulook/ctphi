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

package io.github.joulook.ctphi.replay.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.MemoryFaults;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Runs a computation once for each way in which its budget can end it. */
final class Sweeps {

    private Sweeps() {
    }

    /** Fails each memory request once; the computation gives everything back itself. */
    static void everyRequest(Consumer<Budget> computation) {
        MemoryFaults recording = MemoryFaults.recording();
        computation.accept(recording.budget());
        assertEquals(0, recording.budget().accountedMemory());
        int count = recording.requests().size();
        assertTrue(count > 1, "the computation requests memory");
        for (int n = 1; n <= count; n++) {
            MemoryFaults failing = MemoryFaults.failingAt(n);
            LimitExceeded limit = assertThrows(LimitExceeded.class, () -> computation.accept(failing.budget()));
            assertEquals(LimitExceeded.Kind.MEMORY, limit.kind());
            assertEquals(n, failing.requests().size(), "nothing is requested after the failure");
            assertEquals(0, failing.budget().accountedMemory(), "after request " + failing.failed());
        }
    }

    /** Reaches a time limit, and an interrupt, at every poll. Returns the number of polls. */
    static long everyPoll(Consumer<Budget> computation) {
        Clock counting = new Clock(Long.MAX_VALUE, false);
        computation.accept(counting.budget);
        long polls = counting.readings.get();
        assertTrue(polls > 1, "the computation polls");
        for (long n = 1; n <= polls; n++) {
            Clock time = new Clock(n, false);
            LimitExceeded limit = assertThrows(LimitExceeded.class, () -> computation.accept(time.budget),
                    "poll " + n);
            assertEquals(LimitExceeded.Kind.TIME, limit.kind());
            assertEquals(n, time.readings.get(), "the time limit is seen at the poll that reads it");
            assertEquals(0, time.budget.accountedMemory());
            if (n < polls) {
                Clock interrupt = new Clock(n, true);
                assertThrows(Interrupted.class, () -> computation.accept(interrupt.budget), "poll " + n);
                assertEquals(n, interrupt.readings.get(), "the next poll sees the interrupt");
                assertEquals(0, interrupt.budget.accountedMemory());
            }
        }
        return polls;
    }

    /**
     * Returns the number of polls of a computation: one for its meter, and one whenever the work counted
     * since the last one reaches 1024 units.
     */
    static long polls(Consumer<Budget> computation) {
        Clock counting = new Clock(Long.MAX_VALUE, false);
        computation.accept(counting.budget);
        return counting.readings.get();
    }

    /** A clock that the budget reads at each poll and that acts at its n-th reading. */
    private static final class Clock implements LongSupplier {
        private final long acting;
        private final boolean interrupts;
        private final AtomicLong readings = new AtomicLong();
        private final Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, this);

        private Clock(long acting, boolean interrupts) {
            this.acting = acting;
            this.interrupts = interrupts;
        }

        @Override
        public long getAsLong() {
            long reading = readings.incrementAndGet();
            if (reading >= acting && !interrupts) {
                return 1;
            }
            if (reading == acting) {
                budget.interrupt();
            }
            return 0;
        }
    }
}
