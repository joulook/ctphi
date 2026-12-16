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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgBuilder;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Stops the search for components in the middle by the deadline and by the interrupt flag. The
 * clock of the budget counts its readings, one per poll, so the tests know that the search had
 * started and was not finished.
 */
class BudgetDuringSearchTest {

    /** A cycle long enough for several hundred polls of the budget. */
    private static final int LENGTH = 200_000;

    private static Dtg cycle() {
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        for (int q = 0; q < LENGTH; q++) {
            builder.addState();
        }
        for (int q = 0; q < LENGTH; q++) {
            builder.addEdge(q, (q + 1) % LENGTH, 0, q == 0 ? 1 : 0);
        }
        builder.setInitialState(0);
        return builder.build();
    }

    @Test
    void anExpiredDeadlineStopsTheSearchWithTime() {
        Dtg graph = cycle();
        AtomicInteger readings = new AtomicInteger();
        // The deadline is 0; the clock reads 0 five times and then 1.
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> readings.incrementAndGet() > 5 ? 1 : 0);
        LimitExceeded e = assertThrows(LimitExceeded.class, () -> Graphs.scc(graph, budget));
        assertEquals(LimitExceeded.Kind.TIME, e.kind());
        assertEquals(6, readings.get());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aSetInterruptFlagStopsTheSearchWithInterrupted() {
        Dtg graph = cycle();
        AtomicInteger readings = new AtomicInteger();
        AtomicReference<Budget> holder = new AtomicReference<>();
        // The clock never passes the deadline; its fifth reading sets the interrupt flag.
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Long.MAX_VALUE - 1, () -> {
            if (readings.incrementAndGet() == 5) {
                holder.get().interrupt();
            }
            return 0;
        });
        holder.set(budget);
        assertThrows(Interrupted.class, () -> Graphs.div(graph, budget));
        // The next poll tests the flag first and never reads the clock.
        assertEquals(5, readings.get());
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void theInterruptWinsWhenTheDeadlineHasAlsoPassed() {
        Dtg graph = cycle();
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 0, () -> 1);
        budget.interrupt();
        assertThrows(Interrupted.class, () -> Graphs.scc(graph, budget));
    }
}
