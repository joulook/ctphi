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


package io.github.joulook.ctphi.graph.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgBuilder;
import io.github.joulook.ctphi.core.api.Reservation;
import org.junit.jupiter.api.Test;

/** Tests what the component search keeps reserved after it returns. */
class ComponentSearchStorageTest {

    @Test
    void theSearchKeepsEightBytesPerStateUntilClosed() {
        int n = 1000;
        DtgBuilder builder = new DtgBuilder(Budget.unlimited());
        for (int q = 0; q < n; q++) {
            builder.addState();
        }
        for (int q = 0; q < n; q++) {
            builder.addEdge(q, (q * 7 + 1) % n, 0, 1);
        }
        builder.setInitialState(0);
        Dtg graph = builder.build();
        Budget budget = Budget.unlimited();
        try (Tarjan components = Tarjan.run(graph, null, budget, budget.meter())) {
            assertEquals(8L * n, budget.accountedMemory());
            Reservation taken = components.takeComponentOf();
            assertEquals(4L * n, taken.accountedBytes());
            assertEquals(8L * n, budget.accountedMemory());
            taken.close();
            assertEquals(4L * n, budget.accountedMemory());
        }
        assertEquals(0, budget.accountedMemory());
    }
}
