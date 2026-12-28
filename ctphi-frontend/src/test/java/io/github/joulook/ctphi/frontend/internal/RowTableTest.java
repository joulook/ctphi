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
import io.github.joulook.ctphi.core.api.Reservation;
import org.junit.jupiter.api.Test;

/** Tests that a table gives different rows different numbers and finds each again. */
class RowTableTest {

    private final Budget budget = Budget.unlimited();
    private final Budget.Meter meter = budget.meter();

    /** Adds rows that differ in one place only, and looks all up again after each number of rows in {@code checks}. */
    private void numbersRows(int count, RowTable table, int... checks) {
        int next = 0;
        for (int i = 0; i < count; i++) {
            assertEquals(i, table.number(row(i), 3));
            assertEquals(i + 1, table.count());
            if (next < checks.length && checks[next] == i + 1) {
                next++;
                findsAll(table);
            }
        }
        findsAll(table);
        assertEquals(checks.length, next);
    }

    private static int[] row(int i) {
        return new int[] {i % 2 == 0 ? i / 2 : 0, 0, i % 2 == 0 ? 0 : i / 2 + 1, 99};
    }

    private static void findsAll(RowTable table) {
        int count = table.count();
        for (int i = count - 1; i >= 0; i--) {
            assertEquals(i, table.number(row(i), 3));
            assertEquals(row(i)[2], table.get(i, 2));
        }
        assertEquals(count, table.count());
    }

    @Test
    void rowsOfOneHashAreToldApart() {
        try (Reservation storage = budget.reserve(0)) {
            numbersRows(1000, new RowTable(3, new IntBlocks(storage), storage, meter, 1, 0));
            numbersRows(1000, new RowTable(-1, new IntBlocks(storage), storage, meter, 1, 0));
        }
    }

    @Test
    void rowsAreFoundAfterEverySplit() {
        for (long seed = 0; seed < 20; seed++) {
            try (Reservation storage = budget.reserve(0)) {
                numbersRows(1000, new RowTable(3, new IntBlocks(storage), storage, meter, seed),
                        1, 15, 16, 17, 31, 32, 33, 63, 64, 65);
                numbersRows(1000, new RowTable(-1, new IntBlocks(storage), storage, meter, seed),
                        1, 15, 16, 17, 31, 32, 33, 63, 64, 65);
            }
        }
    }

    @Test
    void rowsOfDifferentLengths() {
        try (Reservation storage = budget.reserve(0)) {
            RowTable table = new RowTable(-1, new IntBlocks(storage), storage, meter, 5);
            int[] zeros = new int[50];
            for (int round = 0; round < 2; round++) {
                for (int length = 0; length <= 50; length++) {
                    assertEquals(length, table.number(zeros, length));
                    assertEquals(length, table.length(length));
                }
            }
        }
    }
}
