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
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Reservation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * Tests the largest length of an array, 2<sup>31</sup> - 9, and two of the places that apply it.
 *
 * <p>Three other places call the same method and are not tested: the number of origins and the size of
 * a label in {@link Composition}, and the numbers of rows and of their elements in {@link RowTable}. They
 * take these numbers from what is stored, so a test would have to store more than two thousand million
 * numbers.
 */
class LengthsTest {

    private static final long LARGEST = 2_147_483_639L;

    private static void refused(String message, Executable action) {
        LimitExceeded refusal = assertThrows(LimitExceeded.class, action);
        assertEquals(LimitExceeded.Kind.MEMORY, refusal.kind());
        assertEquals(message, refusal.getMessage());
    }

    @Test
    void aLengthUpToTheLargestIsReturned() {
        assertEquals(0, Lengths.limited(0, "a list has", "entries"));
        assertEquals(2_147_483_639, Lengths.limited(LARGEST, "a list has", "entries"));
    }

    @Test
    void aLargerLengthIsRefused() {
        for (long length : new long[] {LARGEST + 1, 1L << 31, 1L << 32, Long.MAX_VALUE}) {
            refused("a list has more than 2147483639 entries", () -> Lengths.limited(length, "a list has", "entries"));
        }
    }

    @Test
    void theTablesOfANetworkAreLimited() {
        assertEquals(2_147_483_639, CompiledNetwork.limited(LARGEST, "locations"));
        refused("a network has more than 2147483639 locations",
                () -> CompiledNetwork.limited(LARGEST + 1, "locations"));
    }

    @Test
    void theRoomForEventsIsLimitedBeforeItIsReserved() {
        // Without the check, the reservation would be refused with another message.
        Budget budget = new Budget(Budget.NO_LIMIT, 1_000_000, Budget.NO_LIMIT, () -> 0);
        try (Reservation storage = budget.reserve(0)) {
            EventSets sets = new EventSets(storage, budget.meter(), 1);
            long before = storage.accountedBytes();
            refused("an edge emits more than 2147483639 events", () -> sets.makeRoom(LARGEST + 1));
            assertEquals(before, storage.accountedBytes());
        }
    }
}
