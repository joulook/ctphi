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

package io.github.joulook.ctphi.frontend.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.frontend.api.HandMadeNetworks;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests the exact numbers of units that the storage of a composition counts for its loops. */
class WorkTest {

    private long polls;
    private final Budget.Meter meter = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
        polls++;
        return 0;
    }).meter();
    private final Budget budget = Budget.unlimited();

    /** Returns the units counted since the last poll, and polls. */
    private long units() {
        long before = polls;
        long units = Budget.POLL_INTERVAL;
        while (polls == before) {
            meter.tick();
            units--;
        }
        return units;
    }

    @Test
    void copiesInBlocks() {
        try (Reservation storage = budget.reserve(0)) {
            IntBlocks blocks = new IntBlocks(storage);
            for (int i = 0; i < 16; i++) {
                blocks.add(i, meter);
            }
            assertEquals(0, units());
            blocks.add(16, meter);
            assertEquals(16, units());
            blocks.fill(10, 0, meter);
            assertEquals(10, units());
            blocks.cut(meter);
            // The numbers and the one block of the directory.
            assertEquals(27 + 1, units());
        }
    }

    @Test
    void copiesOfTheDirectory() {
        try (Reservation storage = budget.reserve(0)) {
            IntBlocks blocks = new IntBlocks(storage);
            for (int i = 0; i < 8 * IntBlocks.BLOCK_LENGTH; i++) {
                blocks.add(i, meter);
            }
            units();
            blocks.add(0, meter);
            assertEquals(8, units());
        }
    }

    @Test
    void searchesInATable() {
        try (Reservation storage = budget.reserve(0)) {
            // All rows have one hash, so the table is one chain.
            RowTable table = new RowTable(3, new IntBlocks(storage), storage, meter, 1, 0);
            int[] row = new int[3];
            table.number(row, 3);
            // Searched and added, and the 32 numbers of the index set, of which 16 are copied once.
            assertEquals(3 + 3 + 32 + 16, units());
            table.number(row, 3);
            // Searched, and compared with one row.
            assertEquals(3 + 4, units());
            for (row[0] = 1; row[0] < 5; row[0]++) {
                table.number(row, 3);
            }
            // Searched, compared with 1 to 4 rows, and added.
            assertEquals(4 * 3 + 10 * 4 + 4 * 3, units());
            for (row[0] = 5; row[0] < 16; row[0]++) {
                table.number(row, 3);
            }
            units();
            table.number(row, 3);
            // Searched, compared with 16 rows, and added; the index copied to add a bucket, and 16 rows hashed again.
            assertEquals(3 + 16 * 4 + 3 + 32 + 16 * 4, units());
        }
    }

    @Test
    void aRepeatedEvent() {
        long least = Long.MAX_VALUE;
        try (NetworkDeclaration declaration = HandMadeNetworks.network(budget,
                HandMadeNetworks.chain(budget, "A", List.of("a"), List.of(), "l", "m"))) {
            for (long seed = 0; seed < 50; seed++) {
                try (Reservation storage = budget.reserve(0)) {
                    EventSets sets = new EventSets(storage, meter, seed);
                    units();
                    assertEquals(1, sets.emitted(declaration.network(), 0, 0));
                    assertEquals(1, sets.size(1));
                    least = Math.min(least, units());
                }
            }
        }
        // Both events are read, sorted in two steps and compared; the set of one is searched and added. With some
        // seeds it is also compared with the empty set.
        assertEquals(2 + 2 + 2 + 1 + 1, least);
    }
}
